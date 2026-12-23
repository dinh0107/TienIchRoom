package vn.romfix.app;

import android.app.KeyguardManager;
import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.text.TextUtils;
import android.view.Display;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class NotifyListener extends NotificationListenerService {
    private static NotifyListener live;
    private static final Set<Runnable> stateListeners = new LinkedHashSet<>();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final ForegroundApp foreground = new ForegroundApp();
    private final HashMap<String, StatusBarNotification> pending = new HashMap<>();
    private final Runnable checkOpenApp = this::checkOpenApp;
    private final Ranking ranking = new Ranking();
    private final Runnable expire = this::hideCurrent;
    private final BroadcastReceiver screenOff = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (live == NotifyListener.this) clearIsland(context);
        }
    };
    private FloatingIsland floating;
    private StatusBarNotification shown;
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
    public void onCreate() {
        super.onCreate();
        registerReceiver(screenOff, new IntentFilter(Intent.ACTION_SCREEN_OFF));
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
        unregisterReceiver(screenOff);
        disconnect();
        worker.shutdownNow();
        super.onDestroy();
    }

    private void disconnect() {
        if (live != this) return;
        clearIsland(this);
        live = null;
        for (Runnable callback : stateListeners) callback.run();
    }

    private void hideCurrent() {
        handler.removeCallbacks(expire);
        handler.removeCallbacks(checkOpenApp);
        shown = null;
        if (floating != null) floating.hide();
        IslandNotify.cancel(this);
    }

    static void clearIsland(Context context) {
        if (live == null) {
            IslandNotify.cancel(context);
            return;
        }
        live.pending.clear();
        live.hideCurrent();
    }

    static boolean test() {
        NotifyListener listener = live;
        if (listener == null || !Repair.islandOn(listener)) return false;
        clearIsland(listener);
        String title = listener.getString(R.string.island_test_title);
        String text = "Đảo sẽ tự ẩn sau 5 giây";
        return listener.display(listener.getPackageName(), title, text, null, FixRules.ISLAND_MS);
    }

    private boolean screenAvailable() {
        if (getSystemService(KeyguardManager.class).isKeyguardLocked()) return false;
        if (getSystemService(PowerManager.class).isInteractive()) return true;
        // HyperOS can keep the display on while mirroring in non-interactive mode.
        DisplayManager dm = getSystemService(DisplayManager.class);
        Display display = dm == null ? null : dm.getDisplay(Display.DEFAULT_DISPLAY);
        return display != null && display.getState() == Display.STATE_ON;
    }

    private boolean display(String pkg, String title, String text, PendingIntent tap, long durationMs) {
        if (!screenAvailable()) return false;
        return Repair.floatingIsland(this)
                ? floating.show(pkg, title, text, tap, durationMs)
                : IslandNotify.show(this, pkg, title, text, tap, durationMs);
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
        if (latest != null) checkAndShow(latest, FixRules.islandRemaining(latest.getPostTime(), now));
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
            onNotificationRemoved(sbn);
            return;
        }
        checkAndShow(sbn, FixRules.ISLAND_MS);
    }

    private void checkAndShow(StatusBarNotification sbn, long durationMs) {
        if (!screenAvailable()) return;
        long end = SystemClock.elapsedRealtime() + durationMs;
        pending.put(sbn.getKey(), sbn);
        worker.execute(() -> {
            String open = foreground.read(this);
            handler.post(() -> {
                if (!pending.remove(sbn.getKey(), sbn)) return;
                if (shown != null && shown.getPackageName().equals(open)) hideCurrent();
                long remaining = end - SystemClock.elapsedRealtime();
                if (remaining > 0 && !sbn.getPackageName().equals(open)) show(sbn, remaining);
            });
        });
    }

    // Watch only during the five seconds an island is visible.
    private void checkOpenApp() {
        StatusBarNotification previous = shown;
        worker.execute(() -> {
            String open = foreground.read(this);
            handler.post(() -> {
                if (shown != previous) return;
                if (previous.getPackageName().equals(open)) hideCurrent();
                else handler.postDelayed(checkOpenApp, 500);
            });
        });
    }

    private void show(StatusBarNotification sbn, long durationMs) {
        Notification source = sbn.getNotification();
        String pkg = sbn.getPackageName();
        Bundle extras = source.extras == null ? Bundle.EMPTY : source.extras;
        String title = value(extras.getCharSequence(Notification.EXTRA_TITLE));
        String text = message(extras);
        if (text.isEmpty()) text = value(source.tickerText);
        if (title.isEmpty() && text.isEmpty()) return;
        if (title.isEmpty()) title = AppIcons.label(this, pkg);

        int hash = 31 * title.hashCode() + text.hashCode();
        if (shown != null && sbn.getKey().equals(shown.getKey()) && hash == contentHash) return;
        if (display(pkg, title, text, source.contentIntent, durationMs)) {
            shown = sbn;
            contentHash = hash;
            handler.removeCallbacks(checkOpenApp);
            if (ForegroundApp.hasAccess(this)) handler.postDelayed(checkOpenApp, 500);
            handler.removeCallbacks(expire);
            handler.postDelayed(expire, durationMs);
        }
    }

    @Override
    public void onNotificationRemoved(StatusBarNotification sbn) {
        if (live != this || sbn == null) return;
        pending.remove(sbn.getKey());
        if (shown != null && sbn.getKey().equals(shown.getKey())) hideCurrent();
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
