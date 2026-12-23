package vn.romfix.app;

import android.Manifest;
import android.app.AppOpsManager;
import android.app.usage.UsageEvents;
import android.app.usage.UsageEventsQuery;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Process;
import android.os.SystemClock;

final class ForegroundApp {
    private long since;
    private String current;

    static boolean hasAccess(Context context) {
        int mode = context.getSystemService(AppOpsManager.class).checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.getPackageName());
        return mode == AppOpsManager.MODE_ALLOWED || (mode == AppOpsManager.MODE_DEFAULT
                && context.checkSelfPermission(Manifest.permission.PACKAGE_USAGE_STATS) == PackageManager.PERMISSION_GRANTED);
    }

    // Called on one worker. Only keep the latest app in memory, never a usage history.
    String read(Context context) {
        long now = System.currentTimeMillis();
        if (since == 0 || since > now || now - since > 86_400_000L) {
            current = null;
            since = now - Math.min(SystemClock.elapsedRealtime(), 86_400_000L);
        }
        UsageEvents events = null;
        try {
            if (hasAccess(context)) events = query(context.getSystemService(UsageStatsManager.class), now);
        } catch (SecurityException ignored) {
            // Usage access can be revoked between the check and query.
        }
        if (events == null) {
            since = 0;
            current = null;
            return null;
        }
        UsageEvents.Event event = new UsageEvents.Event();
        while (events.getNextEvent(event)) {
            if (event.getEventType() == UsageEvents.Event.MOVE_TO_FOREGROUND) {
                current = event.getPackageName();
            } else if (event.getEventType() == UsageEvents.Event.MOVE_TO_BACKGROUND
                    && event.getPackageName().equals(current)) {
                current = null;
            }
        }
        // Re-read the transition if Android was still publishing it.
        since = now - 2000;
        return current;
    }

    private UsageEvents query(UsageStatsManager manager, long now) {
        if (Build.VERSION.SDK_INT < 35) return manager.queryEvents(since, now + 1);
        return manager.queryEvents(new UsageEventsQuery.Builder(since, now + 1)
                .setEventTypes(UsageEvents.Event.ACTIVITY_RESUMED, UsageEvents.Event.ACTIVITY_PAUSED)
                .build());
    }
}
