package vn.romfix.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.Icon;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;

final class IslandNotify {
    static final String CHANNEL = "island";
    static final int APP_ID = 9;

    private IslandNotify() {}

    static boolean supported(Context context) {
        if (Build.VERSION.SDK_INT < 26) return false;
        try {
            return Settings.System.getInt(context.getContentResolver(), "notification_focus_protocol", 0) >= 3;
        } catch (SecurityException e) {
            return false;
        }
    }

    // Xiaomi's provider performs a remote permission check. Call this on a worker.
    static boolean hasNativeAccess(Context context) {
        if (!supported(context)) return false;
        try {
            Bundle extras = new Bundle();
            extras.putString("package", context.getPackageName());
            Bundle result = context.getContentResolver().call(
                    Uri.parse("content://miui.statusbar.notification.public"), "canShowFocus", null, extras);
            return result != null && result.getBoolean("canShowFocus", false);
        } catch (RuntimeException e) {
            return false;
        }
    }

    static boolean channelEnabled(Context context) {
        if (Build.VERSION.SDK_INT < 26) return false;
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        NotificationChannel channel = manager.getNotificationChannel(CHANNEL);
        return manager.areNotificationsEnabled()
                && (channel == null || channel.getImportance() != NotificationManager.IMPORTANCE_NONE);
    }

    @android.annotation.TargetApi(26)
    private static Notification build(Context context, String pkg, String title, String text, PendingIntent tap, long durationMs) {
        ensureChannel(context);
        if (tap == null) {
            Intent open = new Intent(context, MainActivity.class);
            tap = PendingIntent.getActivity(
                    context, 0, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        }
        Icon logo = AppIcons.notificationLogo(context, pkg);
        String chip = text == null || text.isEmpty() ? title : text;
        Notification notification = new Notification.Builder(context, CHANNEL)
                .setContentTitle(title)
                .setContentText(text)
                .setSmallIcon(R.drawable.ic_logo)
                .setLargeIcon(logo)
                .setContentIntent(tap)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setTimeoutAfter(durationMs)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .build();
        // Ask for promotion on systems that support it.
        notification.extras.putBoolean("android.requestPromotedOngoing", true);
        notification.extras.putCharSequence("android.shortCriticalText", FixRules.shortText(chip));
        if (supported(context)) {
            notification.extras.putString("miui.focus.param", FixRules.islandParam(title, text, durationMs));
            Bundle pics = new Bundle();
            pics.putParcelable("miui.focus.pic_app", logo);
            notification.extras.putBundle("miui.focus.pics", pics);
        }
        return notification;
    }

    static boolean show(Context context, String pkg, String title, String text, PendingIntent tap, long durationMs) {
        if (Build.VERSION.SDK_INT < 26 || !supported(context) || !channelEnabled(context)) return false;
        if ((title == null || title.isEmpty()) && (text == null || text.isEmpty())) return false;
        if (title == null || title.isEmpty()) title = text;
        if (text == null) text = "";
        try {
            context.getSystemService(NotificationManager.class)
                    .notify(APP_ID, build(context, pkg, title, text, tap, durationMs));
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    static void cancel(Context context) {
        context.getSystemService(NotificationManager.class).cancel(APP_ID);
    }

    @android.annotation.TargetApi(26)
    private static void ensureChannel(Context context) {
        NotificationManager nm = context.getSystemService(NotificationManager.class);
        NotificationChannel channel = new NotificationChannel(
                CHANNEL, "HyperIsland", NotificationManager.IMPORTANCE_DEFAULT);
        channel.setSound(null, null);
        nm.createNotificationChannel(channel);
    }
}
