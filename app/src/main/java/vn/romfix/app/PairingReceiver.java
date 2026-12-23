package vn.romfix.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.RemoteInput;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;

/** Accepts the user's one-time reply without closing Android's pairing dialog. */
public final class PairingReceiver extends BroadcastReceiver {
    private static final String CHANNEL = "device_setup";
    private static final String INPUT = "pair_code";
    private static final int ID = 12;

    static boolean prompt(Context context) {
        return post(context, context.getString(R.string.adb_notification), true);
    }

    private static boolean post(Context context, String message, boolean reply) {
        if (Build.VERSION.SDK_INT < 30) return false;
        NotificationManager nm = context.getSystemService(NotificationManager.class);
        if (!nm.areNotificationsEnabled()) return false;
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Ghép đôi thiết bị",
                NotificationManager.IMPORTANCE_HIGH));
        if (nm.getNotificationChannel(CHANNEL).getImportance() == NotificationManager.IMPORTANCE_NONE) {
            return false;
        }
        PendingIntent open = PendingIntent.getActivity(context, ID,
                new Intent(context, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder builder = new Notification.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_logo)
                .setContentTitle(context.getString(R.string.app_name))
                .setContentText(message)
                .setStyle(new Notification.BigTextStyle().bigText(message))
                .setContentIntent(open)
                .setVisibility(Notification.VISIBILITY_SECRET)
                .setOnlyAlertOnce(true)
                .setAutoCancel(!reply)
                .setTimeoutAfter(reply ? 180000 : 12000);
        if (reply) {
            int flags = PendingIntent.FLAG_CANCEL_CURRENT | PendingIntent.FLAG_ONE_SHOT;
            if (Build.VERSION.SDK_INT >= 31) flags |= PendingIntent.FLAG_MUTABLE;
            PendingIntent send = PendingIntent.getBroadcast(context, ID,
                    new Intent(context, PairingReceiver.class), flags);
            RemoteInput input = new RemoteInput.Builder(INPUT)
                    .setLabel(context.getString(R.string.adb_reply_hint)).build();
            Notification.Action.Builder action = new Notification.Action.Builder(
                    null, context.getString(R.string.adb_reply), send)
                    .addRemoteInput(input).setAllowGeneratedReplies(false);
            if (Build.VERSION.SDK_INT >= 31) action.setAuthenticationRequired(true);
            builder.addAction(action.build());
        }
        try {
            nm.notify(ID, builder.build());
            return true;
        } catch (SecurityException ignored) {
            return false;
        }
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        Bundle result = RemoteInput.getResultsFromIntent(intent);
        if (result == null || Build.VERSION.SDK_INT < 30) return;
        String raw = result.getCharSequence(INPUT, "").toString().trim();
        String[] parts = raw.split("\\s+", 3);
        String code = parts[parts.length - 1];
        int port = parts.length == 2 ? FixRules.localPort(parts[0]) : 0;
        if (!FixRules.validPairCode(code) || parts.length > 2 || port < 0) {
            post(context, context.getString(R.string.adb_invalid), true);
            return;
        }
        PendingResult work = goAsync();
        Context app = context.getApplicationContext();
        post(app, app.getString(R.string.adb_busy), false);
        LocalAdb.connect(app, code, port, 0, message -> {
            try {
                post(app, message, !LocalAdb.ready() && !LocalAdb.paired(app));
            } finally {
                work.finish();
            }
        });
    }
}
