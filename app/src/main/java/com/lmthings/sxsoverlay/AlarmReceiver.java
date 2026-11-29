package com.lmthings.sxsoverlay;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import java.util.Locale;

/** Shows an alarm's notification when it comes due, and sets saved alarms again after a restart. */
public class AlarmReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent intent) {
        String action = intent.getAction();
        if (Intent.ACTION_BOOT_COMPLETED.equals(action) || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
            Alarms.restore(c);
            return;
        }
        if (!Alarms.ACTION_RING.equals(action)) return;
        String id = intent.getStringExtra("id");
        if (!Alarms.validId(id)) return;
        Alarms.done(c, id);

        NotificationManager nm = c.getSystemService(NotificationManager.class);
        String channel = Alarms.channel(c);
        Intent open = gameIntent(c);
        if (open == null) open = new Intent(c, MainActivity.class);
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent tap = PendingIntent.getActivity(c, id.hashCode(), open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification n = new Notification.Builder(c, channel)
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setContentTitle(intent.getStringExtra("title"))
                .setContentText(intent.getStringExtra("text"))
                .setStyle(new Notification.BigTextStyle().bigText(intent.getStringExtra("text")))
                .setContentIntent(tap)
                .setAutoCancel(true)
                .setCategory(Notification.CATEGORY_REMINDER)
                .build();
        nm.notify(id.hashCode(), n);
        // A dot on the bubble until the panel is next opened.
        OverlayService.markReady(c);
    }

    /** Sword x Staff, found by its name on the home screen, so tapping the alarm opens the game. */
    static Intent gameIntent(Context c) {
        PackageManager pm = c.getPackageManager();
        Intent main = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        for (ResolveInfo r : pm.queryIntentActivities(main, 0)) {
            String label = String.valueOf(r.loadLabel(pm)).toLowerCase(Locale.ROOT);
            if (label.contains("sword") && label.contains("staff")) return pm.getLaunchIntentForPackage(r.activityInfo.packageName);
        }
        return null;
    }
}
