package vn.romfix.app;

import android.app.Notification;
import android.app.NotificationManager;
import android.content.ComponentName;
import android.content.Context;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.text.TextUtils;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

public class NotifyListener extends NotificationListenerService {
    private static NotifyListener live;
    private static final Set<Runnable> stateListeners = new LinkedHashSet<>();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable next = this::showNext;
    // Keep only keys. Updates to a queued notification share its place in line.
    private final Set<String> pending = new LinkedHashSet<>();
    private final Set<String> ongoing = new LinkedHashSet<>();
    private FloatingIsland floating;
    private String shownKey;
    private int contentHash;
    private long shownUntil;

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

    private void reset() {
        handler.removeCallbacks(next);
        pending.clear();
        ongoing.clear();
        shownKey = null;
        floating.hide();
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

    // Restore only arrivals from the last five seconds after a process restart.
    private void restoreRecent() {
        StatusBarNotification[] notifications;
        try {
            notifications = getActiveNotifications();
        } catch (SecurityException | IllegalStateException e) {
            return;
        }
        if (notifications == null) return;
        long now = System.currentTimeMillis();
        List<StatusBarNotification> recent = new ArrayList<>();
        for (StatusBarNotification item : notifications) {
            if (item != null && FixRules.islandRemaining(item.getPostTime(), now) > 0) recent.add(item);
        }
        recent.sort(Comparator.comparingLong(StatusBarNotification::getPostTime));
        for (StatusBarNotification item : recent) {
            enqueue(item, FixRules.islandRemaining(item.getPostTime(), now));
        }
    }

    private boolean eligible(StatusBarNotification sbn) {
        if (sbn == null) return false;
        Notification source = sbn.getNotification();
        return source != null && source.visibility != Notification.VISIBILITY_SECRET
                && FixRules.mirrorApp(sbn.getPackageName(), getPackageName(), source.flags, sbn.getTag());
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        if (live != this || !Repair.islandOn(this) || sbn == null) return;
        enqueue(sbn, FixRules.ISLAND_MS);
    }

    private void enqueue(StatusBarNotification sbn, long durationMs) {
        String key = sbn.getKey();
        if (!eligible(sbn)) {
            remove(key);
            return;
        }
        // Update a visible timer or download in place without restarting its five seconds.
        boolean persistent = (sbn.getNotification().flags
                & (Notification.FLAG_ONGOING_EVENT | Notification.FLAG_FOREGROUND_SERVICE)) != 0;
        if (persistent) {
            if (!ongoing.add(key) && !key.equals(shownKey)) return;
        } else {
            ongoing.remove(key);
        }
        if (shownKey == null || (key.equals(shownKey) && !persistent && pending.isEmpty())) {
            show(sbn, durationMs);
        } else if (key.equals(shownKey)) {
            long remaining = shownUntil - SystemClock.elapsedRealtime();
            if (remaining > 0) show(sbn, remaining);
        } else {
            pending.add(key);
        }
    }

    private void showNext() {
        handler.removeCallbacks(next);
        shownKey = null;
        if (live != this || !Repair.islandOn(this)) return;
        while (!pending.isEmpty()) {
            String key = pending.iterator().next();
            pending.remove(key);
            StatusBarNotification[] active;
            try {
                active = getActiveNotifications(new String[]{key});
            } catch (SecurityException | IllegalStateException e) {
                reset();
                return;
            }
            if (active != null && active.length > 0 && eligible(active[0])
                    && show(active[0], FixRules.ISLAND_MS)) return;
        }
    }

    private boolean show(StatusBarNotification sbn, long durationMs) {
        Notification source = sbn.getNotification();
        String pkg = sbn.getPackageName();
        Bundle extras = source.extras == null ? Bundle.EMPTY : source.extras;
        String title = value(extras.getCharSequence(Notification.EXTRA_TITLE));
        String text = message(extras);
        if (text.isEmpty()) text = value(source.tickerText);
        if (title.isEmpty()) title = AppIcons.label(this, pkg);

        int hash = 31 * title.hashCode() + text.hashCode();
        if (sbn.getKey().equals(shownKey) && hash == contentHash) return true;
        boolean shown = Repair.floatingIsland(this)
                ? floating.show(pkg, title, text, source.contentIntent, durationMs)
                : IslandNotify.show(this, pkg, title, text, source.contentIntent, durationMs);
        if (shown) {
            shownKey = sbn.getKey();
            contentHash = hash;
            shownUntil = SystemClock.elapsedRealtime() + durationMs;
            handler.removeCallbacks(next);
            handler.postDelayed(next, durationMs);
        }
        return shown;
    }

    @Override
    public void onNotificationRemoved(StatusBarNotification sbn) {
        if (live == this && sbn != null) remove(sbn.getKey());
    }

    private void remove(String key) {
        pending.remove(key);
        ongoing.remove(key);
        if (!key.equals(shownKey)) return;
        floating.hide();
        IslandNotify.cancel(this);
        showNext();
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
