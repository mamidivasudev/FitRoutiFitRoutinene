package com.fitroutine.app;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONObject;

/** Stores the upcoming reminders and hands them to AlarmManager. */
final class Reminders {
    private static final int IMMUTABLE = 0x04000000; // PendingIntent.FLAG_IMMUTABLE
    static final int TEST_ID = 10000;
    static final int NAG_ID = 10001;

    static synchronized void replace(Context c, String json) {
        SharedPreferences p = c.getSharedPreferences("reminders", Context.MODE_PRIVATE);
        cancel(c, p.getInt("count", 0));
        if ("[]".equals(json)) cancelOne(c, NAG_ID);
        int count = 0;
        try {
            count = new JSONArray(json).length();
        } catch (Exception e) {
            json = "[]";
        }
        p.edit().putString("list", json).putInt("count", count).apply();
        scheduleStored(c);
    }

    static synchronized void scheduleStored(Context c) {
        SharedPreferences p = c.getSharedPreferences("reminders", Context.MODE_PRIVATE);
        boolean alarmMode = p.getBoolean("alarmMode", true);
        try {
            JSONArray list = new JSONArray(p.getString("list", "[]"));
            for (int i = 0; i < list.length(); i++) {
                JSONObject o = list.getJSONObject(i);
                long at = o.getLong("at");
                if (at > System.currentTimeMillis()) {
                    boolean loud = o.optBoolean("loud", true);
                    set(c, i, at, o.getString("title"), o.optString("task"), o.optString("date"), loud, alarmMode && loud);
                }
            }
        } catch (Exception ignored) {
            // A damaged list is replaced the next time the app opens.
        }
    }

    static void set(Context c, int id, long at, String title, String task, String date, boolean loud) {
        boolean alarmMode = c.getSharedPreferences("reminders", Context.MODE_PRIVATE).getBoolean("alarmMode", true);
        set(c, id, at, title, task, date, loud, alarmMode && loud);
    }

    static void set(Context c, int id, long at, String title, String task, String date, boolean loud, boolean asAlarmClock) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        PendingIntent pi = pending(c, id, title, task, date, loud);
        try {
            if (asAlarmClock) {
                PendingIntent show = PendingIntent.getActivity(c, 0, new Intent(c, MainActivity.class),
                        PendingIntent.FLAG_UPDATE_CURRENT | IMMUTABLE);
                am.setAlarmClock(new AlarmManager.AlarmClockInfo(at, show), pi);
            } else {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
            }
        } catch (SecurityException e) { // exact alarms not allowed: may ring late
            try {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
            } catch (SecurityException ignored) {
                am.set(AlarmManager.RTC_WAKEUP, at, pi);
            }
        }
    }

    private static PendingIntent pending(Context c, int id, String title, String task, String date, boolean loud) {
        Intent i = new Intent(c, ReminderReceiver.class).putExtra("title", title).putExtra("id", id)
                .putExtra("task", task).putExtra("date", date).putExtra("loud", loud);
        return PendingIntent.getBroadcast(c, id, i, PendingIntent.FLAG_UPDATE_CURRENT | IMMUTABLE);
    }

    private static void cancel(Context c, int count) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        for (int i = 0; i < count; i++) am.cancel(pending(c, i, "", "", "", false));
    }

    static void cancelOne(Context c, int id) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        am.cancel(pending(c, id, "", "", "", false));
    }
}
