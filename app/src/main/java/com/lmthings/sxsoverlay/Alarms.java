package com.lmthings.sxsoverlay;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

/**
 * Alarms the site sets (like "Cart upgrade ready at 7:27 PM"). Android's alarm clock rings them on
 * time even with the bubble stopped or the phone asleep; they're kept so a restart can set them again.
 */
final class Alarms {
    static final String ACTION_RING = "com.lmthings.sxsoverlay.ALARM";
    private static final String PREFS = "alarms";

    private Alarms() {}

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** Only short, plain ids: they name the alarm, nothing more. */
    static boolean validId(String id) {
        return id != null && id.matches("[a-z0-9-]{1,32}");
    }

    private static PendingIntent ring(Context c, String id, String title, String text) {
        Intent i = new Intent(c, AlarmReceiver.class).setAction(ACTION_RING)
                .putExtra("id", id).putExtra("title", title).putExtra("text", text);
        return PendingIntent.getBroadcast(c, id.hashCode(), i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    /** Sets (or moves) an alarm. False for a time already past or too far ahead. */
    static boolean set(Context c, String id, long at, String title, String text) {
        long now = System.currentTimeMillis();
        if (!validId(id) || at <= now || at > now + 30L * 24 * 3_600_000) return false;
        title = clip(title, 80);
        text = clip(text, 200);
        prefs(c).edit().putString(id, at + "\n" + title + "\n" + text).apply();
        schedule(c, id, at, title, text);
        return true;
    }

    private static void schedule(Context c, String id, long at, String title, String text) {
        AlarmManager am = c.getSystemService(AlarmManager.class);
        PendingIntent pi = ring(c, id, title, text);
        if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) {
            // Exact alarms not allowed: still rings, just possibly a few minutes late.
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
            return;
        }
        PendingIntent show = PendingIntent.getActivity(c, 2, new Intent(c, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        am.setAlarmClock(new AlarmManager.AlarmClockInfo(at, show), pi);
    }

    static void cancel(Context c, String id) {
        if (!validId(id)) return;
        String saved = prefs(c).getString(id, null);
        prefs(c).edit().remove(id).apply();
        String[] p = saved == null ? new String[] {"0", "", ""} : saved.split("\n", 3);
        c.getSystemService(AlarmManager.class).cancel(ring(c, id, p.length > 1 ? p[1] : "", p.length > 2 ? p[2] : ""));
    }

    /** When the alarm rings, or 0 when none is set (or it already rang). */
    static long at(Context c, String id) {
        if (!validId(id)) return 0;
        String saved = prefs(c).getString(id, null);
        if (saved == null) return 0;
        try {
            long at = Long.parseLong(saved.split("\n", 2)[0]);
            return at > System.currentTimeMillis() ? at : 0;
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** It rang: forget it. */
    static void done(Context c, String id) {
        prefs(c).edit().remove(id).apply();
    }

    /** After a restart or an app update, set every saved alarm again (ringing any that came due meanwhile). */
    static void restore(Context c) {
        long now = System.currentTimeMillis();
        for (String id : prefs(c).getAll().keySet()) {
            String[] p = String.valueOf(prefs(c).getString(id, "")).split("\n", 3);
            if (p.length < 3) continue;
            try {
                long at = Long.parseLong(p[0]);
                schedule(c, id, Math.max(at, now + 5_000), p[1], p[2]);
            } catch (NumberFormatException ignored) {
                prefs(c).edit().remove(id).apply();
            }
        }
    }

    private static String clip(String s, int max) {
        if (s == null) return "";
        s = s.replace('\n', ' ').trim();
        return s.length() > max ? s.substring(0, max) : s;
    }
}
