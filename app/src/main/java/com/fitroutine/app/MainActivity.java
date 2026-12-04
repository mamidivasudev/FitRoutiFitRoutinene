package com.fitroutine.app;

import android.app.Activity;
import android.app.NotificationManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.widget.Toast;
import org.json.JSONObject;
import java.io.OutputStream;

public class MainActivity extends Activity implements SensorEventListener {
    private static final int PICK = 1, SAVE = 2;
    private WebView web;
    private ValueCallback<Uri[]> picker;
    private String backup;
    private SensorManager sensorMgr;
    private Sensor stepDetector;
    private Sensor accel;
    private boolean shaking = false;
    private long lastShakeMs = 0;
    private long lastViolentMs = 0;
    private volatile boolean overLock = false;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        web = new WebView(this);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        web.addJavascriptInterface(new Bridge(), "Android");
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams params) {
                if (picker != null) picker.onReceiveValue(null);
                picker = cb;
                Intent i = new Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
                startActivityForResult(i, PICK);
                return true;
            }
        });
        // Android 15+ draws apps behind the system bars, so pad the page away from them.
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF0A5C3C);
        root.addView(web);
        root.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override
            public WindowInsets onApplyWindowInsets(View v, WindowInsets in) {
                v.setPadding(in.getSystemWindowInsetLeft(), in.getSystemWindowInsetTop(),
                        in.getSystemWindowInsetRight(), in.getSystemWindowInsetBottom());
                return in.consumeSystemWindowInsets();
            }
        });
        setContentView(root);
        getWindow().setStatusBarColor(0xFF0A5C3C);
        getWindow().setNavigationBarColor(0xFFFFFFFF);
        getWindow().getDecorView().setSystemUiVisibility(0x10); // dark navigation bar icons
        showOverLockScreen(AlarmService.isRinging());
        web.loadUrl("file:///android_asset/index.html");

        ReminderReceiver.createChannel((NotificationManager) getSystemService(NOTIFICATION_SERVICE));
        askPermissions();
        sensorMgr = (SensorManager) getSystemService(SENSOR_SERVICE);
        if (sensorMgr != null) {
            stepDetector = sensorMgr.getDefaultSensor(Sensor.TYPE_STEP_DETECTOR);
            accel = sensorMgr.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        showOverLockScreen(AlarmService.isRinging());
        if (AlarmService.isRinging()) {
            SharedPreferences p = getSharedPreferences("reminders", MODE_PRIVATE);
            boolean hasMission = p.getBoolean("noStop", false)
                    || p.getBoolean("shake", false)
                    || p.getBoolean("math", true)
                    || p.getBoolean("hold", false);
            if (!hasMission) {
                AlarmService.stop(this);
            } else {
                notifyAlarmState(true, AlarmService.getCurrentTitle());
            }
        } else {
            notifyAlarmState(false, "");
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        showOverLockScreen(AlarmService.isRinging());
    }

    /** Lets the alarm page appear on a locked phone, only while an alarm is ringing. */
    private void showOverLockScreen(boolean show) {
        overLock = show;
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(show);
            setTurnScreenOn(show);
        }
    }

    @Override
    protected void onPause() {
        stopShakeListener();
        super.onPause();
    }

    private void notifyAlarmState(boolean ringing, String title) {
        if (web == null) return;
        String js = "window.onAlarmState&&window.onAlarmState(" + ringing + "," + JSONObject.quote(title == null ? "" : title) + ")";
        web.post(() -> web.evaluateJavascript(js, null));
    }

    private boolean hasStepPermission() {
        return Build.VERSION.SDK_INT < 29
                || checkSelfPermission("android.permission.ACTIVITY_RECOGNITION") == PackageManager.PERMISSION_GRANTED;
    }

    private void startShakeListener() {
        if (shaking || sensorMgr == null) return;
        Sensor target = (stepDetector != null && hasStepPermission()) ? stepDetector : accel;
        if (target == null) return;
        shaking = sensorMgr.registerListener(this, target, SensorManager.SENSOR_DELAY_UI);
    }

    private void stopShakeListener() {
        if (!shaking || sensorMgr == null) return;
        sensorMgr.unregisterListener(this);
        shaking = false;
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        if (!shaking) return;
        if (event.sensor.getType() == Sensor.TYPE_STEP_DETECTOR) {
            if (event.values.length > 0 && event.values[0] > 0) {
                if (web != null) web.post(() -> web.evaluateJavascript("window.onShakeStep&&window.onShakeStep()", null));
            }
            return;
        }
        if (event.values.length < 3) return;
        double mag = Math.sqrt(event.values[0] * event.values[0]
                + event.values[1] * event.values[1]
                + event.values[2] * event.values[2]);
        double delta = Math.abs(mag - SensorManager.GRAVITY_EARTH);
        long now = System.currentTimeMillis();
        // Reject sharp hand-shaking spikes and enforce walking cadence on the accelerometer fallback.
        if (delta > 11.0) {
            lastViolentMs = now;
            return;
        }
        if (now - lastViolentMs < 1500) return;
        if (delta > 2.2 && now - lastShakeMs >= 400) {
            lastShakeMs = now;
            if (web != null) web.post(() -> web.evaluateJavascript("window.onShakeStep&&window.onShakeStep()", null));
        }
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) { }

    /** Requests runtime permissions needed for notifications and step detection. */
    private void askPermissions() {
        java.util.ArrayList<String> req = new java.util.ArrayList<>();
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) {
            req.add("android.permission.POST_NOTIFICATIONS");
        }
        if (Build.VERSION.SDK_INT >= 29
                && checkSelfPermission("android.permission.ACTIVITY_RECOGNITION") != PackageManager.PERMISSION_GRANTED) {
            req.add("android.permission.ACTIVITY_RECOGNITION");
        }
        if (!req.isEmpty()) requestPermissions(req.toArray(new String[0]), 3);
        if (Build.VERSION.SDK_INT >= 34) {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            SharedPreferences p = getSharedPreferences("reminders", MODE_PRIVATE);
            if (nm != null && !nm.canUseFullScreenIntent() && !p.getBoolean("askedFullScreen", false)) {
                p.edit().putBoolean("askedFullScreen", true).apply();
                Toast.makeText(this, "Enable full-screen notifications so alarms appear on your lock screen", Toast.LENGTH_LONG).show();
                try {
                    startActivity(new Intent("android.settings.MANAGE_APP_USE_FULL_SCREEN_INTENT",
                            Uri.parse("package:" + getPackageName())));
                } catch (Exception ignored) { }
            }
        }
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        Uri uri = result == RESULT_OK && data != null ? data.getData() : null;
        if (request == PICK && picker != null) {
            picker.onReceiveValue(uri == null ? null : new Uri[]{uri});
            picker = null;
        }
        if (request == SAVE && uri != null && backup != null) {
            try {
                OutputStream out = getContentResolver().openOutputStream(uri);
                out.write(backup.getBytes("UTF-8"));
                out.close();
                Toast.makeText(this, "Backup saved", Toast.LENGTH_SHORT).show();
            } catch (Exception e) {
                Toast.makeText(this, "Could not save backup", Toast.LENGTH_LONG).show();
            }
        }
    }

    /** Methods the page can call. Only the bundled page is ever loaded. */
    private class Bridge {
        @JavascriptInterface
        public void schedule(String json) {
            Reminders.replace(getApplicationContext(), json);
        }

        @JavascriptInterface
        public void setAlarmMode(boolean enabled) {
            SharedPreferences p = getApplicationContext().getSharedPreferences("reminders", MODE_PRIVATE);
            boolean prev = p.getBoolean("alarmMode", true);
            if (prev != enabled) {
                p.edit().putBoolean("alarmMode", enabled).apply();
                Reminders.scheduleStored(getApplicationContext());
            }
        }

        @JavascriptInterface
        public void setMissionConfig(boolean noStop, boolean shake, boolean math, boolean hold, boolean nag) {
            getApplicationContext().getSharedPreferences("reminders", MODE_PRIVATE).edit()
                    .putBoolean("noStop", noStop)
                    .putBoolean("shake", shake)
                    .putBoolean("math", math)
                    .putBoolean("hold", hold)
                    .putBoolean("nag", nag)
                    .apply();
        }

        @JavascriptInterface
        public boolean isAlarmRinging() {
            boolean ringing = AlarmService.isRinging();
            if (!ringing && overLock) runOnUiThread(() -> showOverLockScreen(false));
            return ringing;
        }

        @JavascriptInterface
        public String getAlarmTitle() {
            return AlarmService.getCurrentTitle();
        }

        @JavascriptInterface
        public String getAlarmInfo() {
            return AlarmService.getCurrentInfo();
        }

        @JavascriptInterface
        public boolean canShake() {
            return stepDetector != null || accel != null;
        }

        @JavascriptInterface
        public void stopAlarm() {
            runOnUiThread(() -> stopShakeListener());
            AlarmService.stop(getApplicationContext());
        }

        @JavascriptInterface
        public void startShake() {
            runOnUiThread(() -> startShakeListener());
        }

        @JavascriptInterface
        public void stopShake() {
            runOnUiThread(() -> stopShakeListener());
        }

        @JavascriptInterface
        public void test() {
            Reminders.set(getApplicationContext(), Reminders.TEST_ID,
                    System.currentTimeMillis() + 10000, "Test reminder: it works", "", "", true);
        }

        @JavascriptInterface
        public void settings() {
            startActivity(new Intent("android.settings.APPLICATION_DETAILS_SETTINGS",
                    Uri.parse("package:" + getPackageName())));
        }

        @JavascriptInterface
        public void exportBackup(String json) {
            backup = json;
            Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("application/json").putExtra(Intent.EXTRA_TITLE, "fitroutine-backup.json");
            startActivityForResult(i, SAVE);
        }

        @JavascriptInterface
        public void exportCsv(String csv) {
            backup = csv;
            Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("text/csv").putExtra(Intent.EXTRA_TITLE, "fitroutine-progress.csv");
            startActivityForResult(i, SAVE);
        }
    }
}
