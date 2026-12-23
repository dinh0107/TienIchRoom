package vn.romfix.app;

import android.app.Notification;
import android.app.NotificationManager;
import android.content.ComponentName;
import android.content.Context;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.text.TextUtils;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

public class NotifyListener extends NotificationListenerService {
    private static NotifyListener live;
    private static final Set<Runnable> stateListeners = new LinkedHashSet<>();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Ranking ranking = new Ranking();
    private final Runnable expire = this::hideCurrent;
    private FloatingIsland floating;
    private String shownKey;
    private int contentHash;

    static boolean hasAccess(Context context) {
        ComponentName listener = new ComponentName(context, NotifyListener.class);
        try {
            if (Build.VERSION.SDK_INT >= 27) {
                return context.getSystemService(NotificationManager.class).isNotificationListenerAccessGranted(listener);
            }
            String list = Settings.Secure.getString(context.getContentResolver(), "enabled_notification_listeners");
            if (list == null) return false;
            for (String name : list.split(":")) {
                if (listener.equals(ComponentName.unflattenFromString(name))) return true;
            }
        } catch (SecurityException e) {
            return connected();
        }
        return false;
    }

    static void ensureConnected(Context context) {
        if (connected() || !Repair.islandOn(context) || !hasAccess(context)) return;
        try {
            requestRebind(new ComponentName(context, NotifyListener.class));
        } catch (SecurityException ignored) {
            // Access can be revoked between checking and asking Android to reconnect.
        }
    }

    static void watch(Runnable callback) {
        stateListeners.add(callback);
    }

    static void unwatch(Runnable callback) {
        stateListeners.remove(callback);
    }

    static boolean connected() {
        return live != null;
    }

    @Override
    public void onListenerConnected() {
        live = this;
        if (floating == null) floating = new FloatingIsland(this);
        if (Repair.islandOn(this)) restoreRecent();
        for (Runnable callback : stateListeners) callback.run();
    }

    @Override
    public void onListenerDisconnected() {
        disconnect();
        Context app = getApplicationContext();
        handler.postDelayed(() -> ensureConnected(app), 1000);
    }

    @Override
    public void onDestroy() {
        disconnect();
        super.onDestroy();
    }

    private void disconnect() {
        if (live != this) return;
        reset();
        live = null;
        for (Runnable callback : stateListeners) callback.run();
    }

    private void hideCurrent() {
        handler.removeCallbacks(expire);
        shownKey = null;
        if (floating != null) floating.hide();
        IslandNotify.cancel(this);
    }

    private void reset() {
        handler.removeCallbacks(expire);
        shownKey = null;
        if (floating != null) floating.hide();
    }

    static void clearIsland(Context context) {
        if (live != null) live.reset();
        IslandNotify.cancel(context);
    }

    static boolean test() {
        NotifyListener listener = live;
        if (listener == null || !Repair.islandOn(listener)) return false;
        clearIsland(listener);
        String title = listener.getString(R.string.island_test_title);
        String text = "Đảo sẽ tự ẩn sau 5 giây";
        if (Repair.floatingIsland(listener)) {
            return listener.floating.show(listener.getPackageName(), title, text, null, FixRules.ISLAND_MS);
        }
        return IslandNotify.show(listener, listener.getPackageName(), title, text, null, FixRules.ISLAND_MS);
    }

    // Restore only the newest arrival from the last five seconds after a process restart.
    private void restoreRecent() {
        StatusBarNotification[] notifications;
        try {
            notifications = getActiveNotifications();
        } catch (SecurityException | IllegalStateException e) {
            return;
        }
        if (notifications == null) return;
        long now = System.currentTimeMillis();
        StatusBarNotification latest = null;
        for (StatusBarNotification item : notifications) {
            if (item == null || FixRules.islandRemaining(item.getPostTime(), now) <= 0 || !eligible(item)) continue;
            if (latest == null || item.getPostTime() > latest.getPostTime()) latest = item;
        }
        if (latest != null) show(latest, FixRules.islandRemaining(latest.getPostTime(), now));
    }

    private boolean eligible(StatusBarNotification sbn) {
        if (sbn == null) return false;
        Notification source = sbn.getNotification();
        if (source == null || source.visibility == Notification.VISIBILITY_SECRET) return false;
        if (!FixRules.mirrorApp(sbn.getPackageName(), getPackageName(), source.flags, sbn.getTag())) return false;
        Bundle extras = source.extras == null ? Bundle.EMPTY : source.extras;
        if (extras.containsKey("miui.focus.param")) return false; // Already has its own native HyperIsland.
        RankingMap map = getCurrentRanking();
        if (map != null && map.getRanking(sbn.getKey(), ranking)) {
            if (ranking.isAmbient()) return false;
            if (Build.VERSION.SDK_INT >= 24 && ranking.getImportance() < NotificationManager.IMPORTANCE_DEFAULT) {
                return false;
            }
        }
        return true;
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        if (live != this || !Repair.islandOn(this) || sbn == null) return;
        if (!eligible(sbn)) {
            if (sbn.getKey().equals(shownKey)) hideCurrent();
            return;
        }
        show(sbn, FixRules.ISLAND_MS);
    }

    private boolean show(StatusBarNotification sbn, long durationMs) {
        Notification source = sbn.getNotification();
        String pkg = sbn.getPackageName();
        Bundle extras = source.extras == null ? Bundle.EMPTY : source.extras;
        String title = value(extras.getCharSequence(Notification.EXTRA_TITLE));
        String text = message(extras);
        if (text.isEmpty()) text = value(source.tickerText);
        if (title.isEmpty() && text.isEmpty()) return false;
        if (title.isEmpty()) title = AppIcons.label(this, pkg);

        int hash = 31 * title.hashCode() + text.hashCode();
        if (sbn.getKey().equals(shownKey) && hash == contentHash) return true;
        boolean shown = Repair.floatingIsland(this)
                ? floating.show(pkg, title, text, source.contentIntent, durationMs)
                : IslandNotify.show(this, pkg, title, text, source.contentIntent, durationMs);
        if (shown) {
            shownKey = sbn.getKey();
            contentHash = hash;
            handler.removeCallbacks(expire);
            handler.postDelayed(expire, durationMs);
        }
        return shown;
    }

    @Override
    public void onNotificationRemoved(StatusBarNotification sbn) {
        if (live == this && sbn != null && sbn.getKey().equals(shownKey)) hideCurrent();
    }

    private static String message(Bundle extras) {
        CharSequence text = extras.getCharSequence(Notification.EXTRA_TEXT);
        if (TextUtils.isEmpty(text)) text = extras.getCharSequence(Notification.EXTRA_BIG_TEXT);
        if (TextUtils.isEmpty(text)) {
            CharSequence[] lines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES);
            if (lines != null && lines.length > 0) text = lines[lines.length - 1];
        }
        if (TextUtils.isEmpty(text) && Build.VERSION.SDK_INT >= 30) {
            android.os.Parcelable[] raw = extras.getParcelableArray(Notification.EXTRA_MESSAGES);
            if (raw != null) {
                List<Notification.MessagingStyle.Message> messages =
                        Notification.MessagingStyle.Message.getMessagesFromBundleArray(raw);
                if (!messages.isEmpty()) text = messages.get(messages.size() - 1).getText();
            }
        }
        return value(text);
    }

    private static String value(CharSequence text) {
        return text == null ? "" : text.toString().trim();
    }
}
