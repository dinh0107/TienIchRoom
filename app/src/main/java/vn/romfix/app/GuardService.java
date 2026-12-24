package vn.romfix.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.database.ContentObserver;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import rikka.shizuku.Shizuku;

public class GuardService extends Service {
    private static final int NOTE_ID = 7;
    static final String CHANNEL = "guard";
    private static final long INTERVAL_MS = 5 * 60 * 1000L;
    private static volatile boolean running;
    private static volatile int lastProblem = -1;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Runnable tick = this::check;
    private final Runnable localChanged = () -> {
        if (!LocalAdb.connecting() && (LocalAdb.ready() || !enabled(this))) scheduleCheck();
    };
    private final Runnable listenerChanged = () -> {
        if (!enabled(this)) scheduleCheck();
    };
    private final Shizuku.OnBinderReceivedListener connected = this::scheduleCheck;
    private final Shizuku.OnBinderDeadListener disconnected = this::scheduleCheck;
    private final Shizuku.OnRequestPermissionResultListener permissionChanged =
            (request, result) -> scheduleCheck();
    private final ContentObserver developerChanged = new ContentObserver(handler) {
        @Override
        public void onChange(boolean selfChange) {
            handler.removeCallbacks(tick);
            handler.postDelayed(tick, 800);
        }
    };
    private boolean islandPrepared;
    private boolean busy;
    private boolean pending;
    private boolean destroyed;
    private String lastText;

    static boolean enabled(Context context) {
        return Repair.prefs(context).getBoolean(Repair.KEY_GUARD, false);
    }

    private static boolean needed(Context context) {
        return enabled(context) || (Repair.islandOn(context) && NotifyListener.hasAccess(context));
    }

    static boolean setEnabled(Context context, boolean on) {
        Repair.prefs(context).edit().putBoolean(Repair.KEY_GUARD, on).apply();
        return sync(context);
    }

    static boolean restore(Context context) {
        return running || !needed(context) || sync(context);
    }

    static void accessChanged(Context context, int problem) {
        if (running && enabled(context) && lastProblem >= 0 && lastProblem != problem) sync(context);
    }

    // Island-only mode keeps the listener available without changing other apps' settings.
    static boolean sync(Context context) {
        Intent service = new Intent(context, GuardService.class);
        if (!needed(context)) {
            context.stopService(service);
            return true;
        }
        try {
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(service);
            else context.startService(service);
            return true;
        } catch (IllegalStateException | SecurityException e) {
            Log.w("GuardService", "Android declined background startup", e);
            return false;
        }
    }

    static void ensureChannel(Context context) {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationChannel channel = new NotificationChannel(CHANNEL, context.getString(R.string.guard),
                NotificationManager.IMPORTANCE_LOW);
        channel.setShowBadge(false);
        context.getSystemService(NotificationManager.class).createNotificationChannel(channel);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        ensureChannel(this);
        showState("Đang kiểm tra thông báo…");
        running = true;
        NotifyListener.watch(listenerChanged);
        LocalAdb.watch(localChanged);
        Shizuku.addBinderReceivedListener(connected);
        Shizuku.addBinderDeadListener(disconnected);
        Shizuku.addRequestPermissionResultListener(permissionChanged);
        ToolAccess.observe(this, developerChanged);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (!needed(this)) {
            stopSelf(startId);
            return START_NOT_STICKY;
        }
        scheduleCheck();
        return START_STICKY;
    }

    private void scheduleCheck() {
        handler.removeCallbacks(tick);
        handler.post(tick);
    }

    private void check() {
        if (destroyed) return;
        if (!needed(this)) {
            stopSelf();
            return;
        }
        NotifyListener.ensureConnected(this);
        // Pairing can finish after the island was enabled, even with the activity closed.
        boolean prepare = Repair.islandOn(this) && ShizukuShell.ready()
                && !"0".equals(ToolAccess.developerSetting(this));
        if (prepare && !islandPrepared) worker.execute(() -> Repair.prepareIsland(this));
        islandPrepared = prepare;
        if (busy) {
            pending = true;
            return;
        }
        if (!enabled(this)) {
            showState(NotifyListener.connected() ? "Đảo thông báo đang hoạt động" : "Đang kết nối lại đảo thông báo…");
            handler.postDelayed(tick, INTERVAL_MS);
            return;
        }
        busy = true;
        LocalAdb.restore(this);
        worker.execute(() -> {
            String state;
            try {
                int problem = ToolAccess.problemOnWorker(this);
                boolean resumed = lastProblem > 0 && problem == 0;
                lastProblem = problem;
                if (problem != 0) {
                    state = getString(problem);
                } else {
                    if (resumed) handler.post(() -> {
                        if (!destroyed && !pending && enabled(this)) showState("Đang kiểm tra thông báo…");
                    });
                    Repair.repairNotify(this);
                    state = "Đang giữ thông báo cho các ứng dụng đã chọn";
                }
            } catch (Exception e) {
                Log.w("GuardService", "Notification check failed", e);
                state = "Kiểm tra chưa thành công, sẽ thử lại";
            }
            String result = state;
            handler.post(() -> {
                if (destroyed) return;
                busy = false;
                if (!pending && enabled(this)) showState(result);
                handler.removeCallbacks(tick);
                handler.postDelayed(tick, pending ? 0 : INTERVAL_MS);
                pending = false;
            });
        });
    }

    private void showState(String text) {
        if (text.equals(lastText)) return;
        Notification.Builder builder = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL) : new Notification.Builder(this);
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        int title = enabled(this) ? R.string.protection : R.string.island_title;
        Notification notification = builder.setContentTitle(getString(title))
                .setContentText(text)
                .setContentIntent(open)
                .setSmallIcon(R.drawable.ic_logo)
                .setVisibility(Notification.VISIBILITY_SECRET)
                .setOnlyAlertOnce(true)
                .setOngoing(true)
                .build();
        if (lastText != null) {
            getSystemService(NotificationManager.class).notify(NOTE_ID, notification);
        } else if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTE_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(NOTE_ID, notification);
        }
        lastText = text;
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        NotifyListener.ensureConnected(this);
        super.onTaskRemoved(rootIntent);
    }

    @Override
    public void onDestroy() {
        destroyed = true;
        running = false;
        lastProblem = -1;
        NotifyListener.unwatch(listenerChanged);
        LocalAdb.unwatch(localChanged);
        Shizuku.removeBinderReceivedListener(connected);
        Shizuku.removeBinderDeadListener(disconnected);
        Shizuku.removeRequestPermissionResultListener(permissionChanged);
        getContentResolver().unregisterContentObserver(developerChanged);
        handler.removeCallbacksAndMessages(null);
        worker.shutdownNow();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
