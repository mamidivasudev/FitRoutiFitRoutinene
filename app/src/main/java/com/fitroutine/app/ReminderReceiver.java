package com.fitroutine.app;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

public class ReminderReceiver extends BroadcastReceiver {
    static final String CHANNEL = "routine";

    @Override
    public void onReceive(Context c, Intent in) {
        boolean alarmMode = c.getSharedPreferences("reminders", Context.MODE_PRIVATE)
                .getBoolean("alarmMode", true);
        if (alarmMode && in.getBooleanExtra("loud", true)) {
            Intent svc = new Intent(c, AlarmService.class)
                    .setAction(AlarmService.ACTION_START)
                    .putExtra("title", in.getStringExtra("title"))
                    .putExtra("task", in.getStringExtra("task"))
                    .putExtra("date", in.getStringExtra("date"))
                    .putExtra("id", in.getIntExtra("id", 0));
            try {
                c.startForegroundService(svc);
                return;
            } catch (Exception ignored) {
                // Fall back to standard notification if foreground service start is blocked.
            }
        }

        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        createChannel(nm);
        Notification.Builder b = new Notification.Builder(c);
        if (Build.VERSION.SDK_INT >= 26) {
            try {
                Notification.Builder.class.getMethod("setChannelId", String.class).invoke(b, CHANNEL);
            } catch (Exception ignored) { }
        }
        PendingIntent open = PendingIntent.getActivity(c, 0, new Intent(c, MainActivity.class),
                PendingIntent.FLAG_UPDATE_CURRENT | 0x04000000);
        b.setSmallIcon(R.drawable.bell)
                .setContentTitle("FitRoutine")
                .setContentText(in.getStringExtra("title"))
                .setContentIntent(open)
                .setAutoCancel(true)
                .setPriority(Notification.PRIORITY_HIGH)
                .setDefaults(Notification.DEFAULT_ALL);
        nm.notify(in.getIntExtra("id", 0), b.build());
    }

    /** Notification channels exist from Android 8; reflection keeps old SDKs able to compile. */
    static void createChannel(NotificationManager nm) {
        if (Build.VERSION.SDK_INT < 26) return;
        try {
            Class<?> type = Class.forName("android.app.NotificationChannel");
            Object channel = type.getConstructor(String.class, CharSequence.class, int.class)
                    .newInstance(CHANNEL, "Routine reminders", 4);
            NotificationManager.class.getMethod("createNotificationChannel", type).invoke(nm, channel);
        } catch (Exception ignored) { }
    }
}
