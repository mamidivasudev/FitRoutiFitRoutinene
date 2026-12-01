package com.fitroutine.app;

import android.app.Activity;
import android.app.NotificationManager;
import android.content.Intent;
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
import java.io.OutputStream;

public class MainActivity extends Activity {
    private static final int PICK = 1, SAVE = 2;
    private WebView web;
    private ValueCallback<Uri[]> picker;
    private String backup;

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
        web.loadUrl("file:///android_asset/index.html");

        ReminderReceiver.createChannel((NotificationManager) getSystemService(NOTIFICATION_SERVICE));
        if (Build.VERSION.SDK_INT >= 33) askNotifications();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (AlarmService.isRinging()) AlarmService.stop(this);
    }

    /** Activity.requestPermissions exists from Android 6. */
    private void askNotifications() {
        requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 3);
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
            getApplicationContext().getSharedPreferences("reminders", MODE_PRIVATE)
                    .edit().putBoolean("alarmMode", enabled).apply();
        }

        @JavascriptInterface
        public void test() {
            Reminders.set(getApplicationContext(), Reminders.TEST_ID,
                    System.currentTimeMillis() + 10000, "Test reminder: it works");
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
    }
}
