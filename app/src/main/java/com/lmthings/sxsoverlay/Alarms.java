package com.lmthings.sxsoverlay;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.provider.Settings;
import android.media.Ringtone;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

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
        return set(c, id, at, 0, title, text);
    }

    /**
     * Sets (or moves) an alarm that rings again every `every` ms after `at` (0 for once only), like
     * a reminder before each daily reset. Repeats are from 1 hour to 30 days apart.
     */
    static boolean set(Context c, String id, long at, long every, String title, String text) {
        long now = System.currentTimeMillis();
        if (!validId(id) || at <= now || at > now + 30L * 24 * 3_600_000) return false;
        if (every != 0 && (every < 3_600_000L || every > 30L * 24 * 3_600_000)) return false;
        title = clip(title, 80);
        text = clip(text, 200);
        // Saved as at, title, text and then the repeat, so alarms saved by 0.3.0 still read.
        prefs(c).edit().putString(id, at + "\n" + title + "\n" + text + (every > 0 ? "\n" + every : "")).apply();
        schedule(c, id, at, title, text);
        return true;
    }

    /** How often the alarm repeats (ms), or 0. */
    private static long every(String saved) {
        String[] p = saved == null ? new String[0] : saved.split("\n", 4);
        try {
            return p.length > 3 ? Long.parseLong(p[3]) : 0;
        } catch (NumberFormatException e) {
            return 0;
        }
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

    // ---- Sounds ----

    /** The sounds to choose from: six made for this app (res/raw), then the phone's own two. */
    static final String[] SOUNDS = {"chime", "bell", "marimba", "fanfare", "beeps", "sparkle", "phone", "alarm"};
    private static final String SOUND_PREFS = "alarm-settings";
    private static Ringtone playing;

    static String sound(Context c) {
        String s = c.getSharedPreferences(SOUND_PREFS, Context.MODE_PRIVATE).getString("sound", "chime");
        return known(s) ? s : "chime";
    }

    static boolean setSound(Context c, String s) {
        if (!known(s)) return false;
        c.getSharedPreferences(SOUND_PREFS, Context.MODE_PRIVATE).edit().putString("sound", s).apply();
        return true;
    }

    private static boolean known(String s) {
        for (String k : SOUNDS) if (k.equals(s)) return true;
        return false;
    }

    private static Uri soundUri(Context c, String s) {
        if ("phone".equals(s)) return RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION);
        if ("alarm".equals(s)) return RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM);
        int id = c.getResources().getIdentifier("snd_" + s, "raw", c.getPackageName());
        return Uri.parse("android.resource://" + c.getPackageName() + "/" + id);
    }

    /** The phone's alarm sound plays as an alarm, so it rings even when the phone is on silent. */
    private static AudioAttributes attributes(String s) {
        return new AudioAttributes.Builder()
                .setUsage("alarm".equals(s) ? AudioAttributes.USAGE_ALARM : AudioAttributes.USAGE_NOTIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build();
    }

    /**
     * Android fixes a notification channel's sound once it's made, so each sound has a channel of its
     * own ("Alarms: Chime"…), made the first time it's used. Returns the channel id for the chosen sound.
     */
    static String channel(Context c) {
        String s = sound(c);
        String id = "alarm-" + s;
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (nm.getNotificationChannel(id) == null) {
            String name = Character.toUpperCase(s.charAt(0)) + s.substring(1);
            if ("phone".equals(s)) name = "Phone's notification sound";
            if ("alarm".equals(s)) name = "Phone's alarm sound";
            NotificationChannel ch = new NotificationChannel(id, "Alarms: " + name, NotificationManager.IMPORTANCE_HIGH);
            ch.setDescription("Alarms you set in SxS Tools, like a Cart upgrade being ready, with this sound.");
            ch.setSound(soundUri(c, s), attributes(s));
            ch.enableVibration(true);
            nm.createNotificationChannel(ch);
        }
        return id;
    }

    /** Plays a sound once so it can be chosen by ear (stopped after a few seconds). */
    static void preview(Context c, String s) {
        if (!known(s)) return;
        new Handler(Looper.getMainLooper()).post(() -> {
            if (playing != null) playing.stop();
            Ringtone r = RingtoneManager.getRingtone(c, soundUri(c, s));
            if (r == null) return;
            r.setAudioAttributes(attributes(s));
            playing = r;
            r.play();
            new Handler(Looper.getMainLooper()).postDelayed(() -> {
                if (playing == r) {
                    r.stop();
                    playing = null;
                }
            }, 4000);
        });
    }

    /** It rang: forget it, or set it for next time if it repeats. */
    static void done(Context c, String id) {
        String saved = prefs(c).getString(id, null);
        long every = every(saved);
        if (every > 0) {
            String[] p = saved.split("\n", 4);
            try {
                long at = Long.parseLong(p[0]), now = System.currentTimeMillis();
                while (at <= now) at += every;
                prefs(c).edit().putString(id, at + "\n" + p[1] + "\n" + p[2] + "\n" + every).apply();
                schedule(c, id, at, p[1], p[2]);
                return;
            } catch (NumberFormatException ignored) {
                // Fall through and forget it.
            }
        }
        prefs(c).edit().remove(id).apply();
    }

    /** After a restart or an app update, set every saved alarm again (ringing any that came due meanwhile). */
    static void restore(Context c) {
        long now = System.currentTimeMillis();
        for (String id : prefs(c).getAll().keySet()) {
            String saved = String.valueOf(prefs(c).getString(id, ""));
            String[] p = saved.split("\n", 4);
            if (p.length < 3) continue;
            try {
                long at = Long.parseLong(p[0]);
                long every = every(saved);
                // A repeating alarm that came due while the phone was off goes on to its next time.
                if (every > 0 && at < now) {
                    while (at < now) at += every;
                    prefs(c).edit().putString(id, at + "\n" + p[1] + "\n" + p[2] + "\n" + every).apply();
                }
                schedule(c, id, Math.max(at, now + 5_000), p[1], p[2]);
            } catch (NumberFormatException ignored) {
                prefs(c).edit().remove(id).apply();
            }
        }
    }

    // ---- Checking that alarms can be heard ----

    /**
     * What would keep an alarm from being seen or heard, as a comma-separated list: "notifications"
     * (turned off for the app), "channel" (this sound's alarms turned off or silenced in Android's
     * settings), "dnd" (Do Not Disturb is on), "silent" (the phone is on vibrate or silent, and the
     * sound isn't the phone's alarm sound), "volume" (that sound's volume is at zero), "exact" (exact
     * alarms not allowed, so they may ring a few minutes late). Empty when all is well.
     */
    static String problems(Context c) {
        StringBuilder out = new StringBuilder();
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (!nm.areNotificationsEnabled()) add(out, "notifications");
        else {
            NotificationChannel ch = nm.getNotificationChannel(channel(c));
            if (ch != null && (ch.getImportance() < NotificationManager.IMPORTANCE_DEFAULT || ch.getSound() == null)) add(out, "channel");
        }
        if (nm.getCurrentInterruptionFilter() > NotificationManager.INTERRUPTION_FILTER_ALL) add(out, "dnd");
        AudioManager audio = c.getSystemService(AudioManager.class);
        boolean alarmSound = "alarm".equals(sound(c));
        if (!alarmSound && audio.getRingerMode() != AudioManager.RINGER_MODE_NORMAL) add(out, "silent");
        else if (audio.getStreamVolume(alarmSound ? AudioManager.STREAM_ALARM : AudioManager.STREAM_NOTIFICATION) == 0) add(out, "volume");
        if (Build.VERSION.SDK_INT >= 31 && !c.getSystemService(AlarmManager.class).canScheduleExactAlarms()) add(out, "exact");
        return out.toString();
    }

    private static void add(StringBuilder b, String s) {
        if (b.length() > 0) b.append(',');
        b.append(s);
    }

    /** Opens the Android settings screen that fixes a problem from problems(). */
    static void openSettings(Context c, String which) {
        Intent i;
        if ("channel".equals(which) && Build.VERSION.SDK_INT >= 26) {
            i = new Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, c.getPackageName())
                    .putExtra(Settings.EXTRA_CHANNEL_ID, channel(c));
        } else if ("dnd".equals(which)) {
            i = new Intent(Settings.ACTION_ZEN_MODE_PRIORITY_SETTINGS);
        } else if ("silent".equals(which) || "volume".equals(which)) {
            i = new Intent(Settings.ACTION_SOUND_SETTINGS);
        } else if ("exact".equals(which) && Build.VERSION.SDK_INT >= 31) {
            i = new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:" + c.getPackageName()));
        } else {
            i = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, c.getPackageName());
        }
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            c.startActivity(i);
        } catch (Exception e) {
            // Some phones lack that screen: the app's own settings page instead.
            c.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + c.getPackageName()))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        }
    }

    /** A test alarm, rung in 10 seconds exactly as a real one would be. */
    static boolean test(Context c) {
        return set(c, "test", System.currentTimeMillis() + 10_000, "Test alarm", "This is how your SxS Tools alarms ring.");
    }

    private static String clip(String s, int max) {
        if (s == null) return "";
        s = s.replace('\n', ' ').trim();
        return s.length() > max ? s.substring(0, max) : s;
    }
}
