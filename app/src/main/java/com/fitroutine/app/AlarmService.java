package com.fitroutine.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.media.Ringtone;
import android.media.RingtoneManager;
import android.media.ToneGenerator;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;

/** Foreground service that plays a continuous alarm tone and vibrates until stopped or timed out. */
public class AlarmService extends Service {
    static final String ACTION_START = "com.fitroutine.app.ALARM_START";
    static final String ACTION_STOP = "com.fitroutine.app.ALARM_STOP";
    private static final String ALARM_CHANNEL = "routine_alarm";
    private static final int NOTIF_ID = 20001;
    private static final long AUTO_STOP_MS = 60_000L;

    private static volatile boolean ringing = false;
    private static volatile String currentTitle = "";
    private static volatile String currentTask = "";
    private static volatile String currentDate = "";

    private MediaPlayer player;
    private Ringtone ringtone;
    private ToneGenerator toneGen;
    private Vibrator vibrator;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final java.util.ArrayDeque<AlarmItem> queue = new java.util.ArrayDeque<>();
    private final Runnable autoStop = () -> {
        if (ringing && getSharedPreferences("reminders", MODE_PRIVATE).getBoolean("nag", false)) {
            Reminders.set(this, Reminders.NAG_ID, System.currentTimeMillis() + 120_000L, currentTitle,
                    currentTask, currentDate, true);
        }
        startNextOrStop();
    };

    private static final class AlarmItem {
        final String title, task, date;
        AlarmItem(String title, String task, String date) {
            this.title = title;
            this.task = task;
            this.date = date;
        }
    }
    private final Runnable beepLoop = new Runnable() {
        @Override
        public void run() {
            if (!ringing || toneGen == null) return;
            try {
                toneGen.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 600);
            } catch (Exception ignored) { }
            handler.postDelayed(this, 1000);
        }
    };

    static boolean isRinging() {
        return ringing;
    }

    static String getCurrentTitle() {
        return currentTitle;
    }

    static String getCurrentInfo() {
        try {
            return new org.json.JSONObject().put("task", currentTask).put("date", currentDate).toString();
        } catch (org.json.JSONException e) {
            return "{}";
        }
    }

    static void stop(Context c) {
        Reminders.cancelOne(c, Reminders.NAG_ID);
        Intent i = new Intent(c, AlarmService.class).setAction(ACTION_STOP);
        c.startService(i);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : ACTION_START;
        if (ACTION_STOP.equals(action)) {
            Reminders.cancelOne(this, Reminders.NAG_ID);
            startNextOrStop();
            return START_NOT_STICKY;
        }

        String title = intent != null ? intent.getStringExtra("title") : null;
        if (title == null || title.isEmpty()) title = "Time for your routine";
        String task = intent != null ? intent.getStringExtra("task") : null;
        String date = intent != null ? intent.getStringExtra("date") : null;
        String safeTask = task == null ? "" : task;
        String safeDate = date == null ? "" : date;

        if (ringing) {
            if (!(title.equals(currentTitle) && safeTask.equals(currentTask) && safeDate.equals(currentDate))) {
                boolean dup = false;
                for (AlarmItem item : queue) {
                    if (title.equals(item.title) && safeTask.equals(item.task) && safeDate.equals(item.date)) {
                        dup = true;
                        break;
                    }
                }
                if (!dup) queue.addLast(new AlarmItem(title, safeTask, safeDate));
            }
            return START_NOT_STICKY;
        }

        startAlarm(title, safeTask, safeDate);
        return START_NOT_STICKY;
    }

    private void startAlarm(String title, String task, String date) {
        currentTitle = title;
        currentTask = task;
        currentDate = date;

        createAlarmChannel();
        Notification notif = buildNotification(title);
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        } else {
            startForeground(NOTIF_ID, notif);
        }

        ringing = true;
        startPlayback();
        startVibration();

        handler.removeCallbacks(autoStop);
        handler.postDelayed(autoStop, AUTO_STOP_MS);
    }

    private void startNextOrStop() {
        AlarmItem next = queue.pollFirst();
        if (next != null) {
            startAlarm(next.title, next.task, next.date);
        } else {
            stopAlarm();
        }
    }

    private void createAlarmChannel() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm == null) return;
        NotificationChannel ch = new NotificationChannel(
                ALARM_CHANNEL, "Routine alarms", NotificationManager.IMPORTANCE_HIGH);
        ch.setSound(null, null);
        ch.enableVibration(false);
        nm.createNotificationChannel(ch);
    }

    private Notification buildNotification(String title) {
        PendingIntent open = PendingIntent.getActivity(
                this, 0, new Intent(this, MainActivity.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        PendingIntent fullScreen = PendingIntent.getActivity(
                this, 2, new Intent(this, MainActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        boolean noStop = getSharedPreferences("reminders", MODE_PRIVATE).getBoolean("noStop", false);
        Notification.Builder b = new Notification.Builder(this, ALARM_CHANNEL)
                .setSmallIcon(R.drawable.bell)
                .setContentTitle("FitRoutine Alarm")
                .setContentText(noStop ? title + " (Open app to complete)" : title)
                .setCategory(Notification.CATEGORY_ALARM)
                .setOngoing(true)
                .setAutoCancel(!noStop)
                .setContentIntent(open)
                .setFullScreenIntent(fullScreen, true);

        if (!noStop) {
            Intent stopIntent = new Intent(this, AlarmService.class).setAction(ACTION_STOP);
            PendingIntent stopPi = PendingIntent.getService(
                    this, 1, stopIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            b.addAction(new Notification.Action.Builder(null, "Stop", stopPi).build());
        }
        return b.build();
    }

    private void startPlayback() {
        stopPlayback();
        AudioAttributes attrs = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build();

        int[] types = {
                RingtoneManager.TYPE_ALARM,
                RingtoneManager.TYPE_RINGTONE,
                RingtoneManager.TYPE_NOTIFICATION
        };

        for (int type : types) {
            Uri uri = RingtoneManager.getDefaultUri(type);
            if (uri == null) continue;
            if (tryMediaPlayer(uri, attrs)) return;
            if (tryRingtone(uri, attrs)) return;
        }

        // Guaranteed fallback tone if device has no accessible default ringtone URI
        try {
            toneGen = new ToneGenerator(AudioManager.STREAM_ALARM, 100);
            handler.post(beepLoop);
        } catch (Exception ignored) { }
    }

    private boolean tryMediaPlayer(Uri uri, AudioAttributes attrs) {
        MediaPlayer mp = null;
        try {
            mp = new MediaPlayer();
            mp.setAudioAttributes(attrs);
            mp.setDataSource(this, uri);
            mp.setLooping(true);
            mp.prepare();
            mp.start();
            player = mp;
            return true;
        } catch (Exception ignored) {
            if (mp != null) {
                try { mp.release(); } catch (Exception e) { }
            }
            return false;
        }
    }

    private boolean tryRingtone(Uri uri, AudioAttributes attrs) {
        try {
            Ringtone r = RingtoneManager.getRingtone(this, uri);
            if (r == null) return false;
            r.setAudioAttributes(attrs);
            if (Build.VERSION.SDK_INT >= 28) r.setLooping(true);
            r.play();
            ringtone = r;
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    private void startVibration() {
        vibrator = (Vibrator) getSystemService(VIBRATOR_SERVICE);
        if (vibrator != null && vibrator.hasVibrator()) {
            vibrator.vibrate(VibrationEffect.createWaveform(new long[]{0, 500, 500}, 0));
        }
    }

    private void stopPlayback() {
        handler.removeCallbacks(beepLoop);
        if (player != null) {
            try {
                if (player.isPlaying()) player.stop();
            } catch (Exception ignored) { }
            try {
                player.release();
            } catch (Exception ignored) { }
            player = null;
        }
        if (ringtone != null) {
            try {
                if (ringtone.isPlaying()) ringtone.stop();
            } catch (Exception ignored) { }
            ringtone = null;
        }
        if (toneGen != null) {
            try {
                toneGen.stopTone();
                toneGen.release();
            } catch (Exception ignored) { }
            toneGen = null;
        }
    }

    private void stopAlarm() {
        ringing = false;
        handler.removeCallbacks(autoStop);
        stopPlayback();
        if (vibrator != null) {
            try {
                vibrator.cancel();
            } catch (Exception ignored) { }
            vibrator = null;
        }
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    @Override
    public void onDestroy() {
        ringing = false;
        queue.clear();
        handler.removeCallbacks(autoStop);
        stopPlayback();
        if (vibrator != null) {
            try {
                vibrator.cancel();
            } catch (Exception ignored) { }
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
