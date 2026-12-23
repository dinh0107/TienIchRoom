package vn.romfix.app;

import android.app.KeyguardManager;
import android.app.PendingIntent;
import android.content.Context;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.util.Log;
import android.view.Display;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.TextView;

final class FloatingIsland {
    private final Context context;
    private final WindowManager windows;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable timeout = this::hide;
    private View pill;

    FloatingIsland(Context context) {
        this.context = context;
        windows = context.getSystemService(WindowManager.class);
    }

    private boolean screenVisible() {
        if (context.getSystemService(PowerManager.class).isInteractive()) return true;
        // HyperOS sets wakefulness=Hangup (non-interactive) while screen mirroring keeps display ON.
        DisplayManager dm = context.getSystemService(DisplayManager.class);
        Display display = dm == null ? null : dm.getDisplay(Display.DEFAULT_DISPLAY);
        return display != null && display.getState() == Display.STATE_ON;
    }

    boolean show(String pkg, String title, String text, PendingIntent tap, long durationMs) {
        hide();
        if (!Settings.canDrawOverlays(context)
                || context.getSystemService(KeyguardManager.class).isKeyguardLocked()
                || !screenVisible()) return false;
        View view = LayoutInflater.from(context).inflate(R.layout.floating_island, null);
        ImageView logo = view.findViewById(R.id.island_icon);
        logo.setImageDrawable(AppIcons.islandLogo(context, pkg));
        logo.setContentDescription(AppIcons.label(context, pkg));
        ((TextView) view.findViewById(R.id.island_title)).setText(title);
        TextView message = view.findViewById(R.id.island_text);
        message.setText(text);
        if (text.isEmpty()) message.setVisibility(View.GONE);
        view.setOnClickListener(v -> {
            hide();
            if (tap == null) return;
            try {
                tap.send();
            } catch (PendingIntent.CanceledException ignored) {
                // The source app removed its notification.
            }
        });

        int type = Build.VERSION.SDK_INT >= 26 ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
        // Stay below StatusBar so the pill is never drawn under status icons or blocked from taps.
        int flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
        // Only the built-in test message may appear in screenshots.
        if (!context.getPackageName().equals(pkg)) flags |= WindowManager.LayoutParams.FLAG_SECURE;
        WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, type,
                flags, PixelFormat.TRANSLUCENT);
        params.setTitle(context.getString(R.string.island_title));
        params.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        params.y = Math.round(context.getResources().getDisplayMetrics().density * 4);
        try {
            windows.addView(view, params);
        } catch (WindowManager.BadTokenException | SecurityException | WindowManager.InvalidDisplayException e) {
            Log.w("FloatingIsland", "Cannot add island window: " + e.getClass().getSimpleName());
            return false;
        }
        pill = view;
        view.setAlpha(0f);
        view.setScaleX(0.7f);
        view.animate().alpha(1f).scaleX(1f).setDuration(170).start();
        handler.postDelayed(timeout, durationMs);
        return true;
    }

    void hide() {
        handler.removeCallbacks(timeout);
        if (pill == null) return;
        try {
            windows.removeViewImmediate(pill);
        } catch (IllegalArgumentException ignored) {
            // Window removed by Android when overlay access was revoked.
        }
        pill = null;
    }
}
