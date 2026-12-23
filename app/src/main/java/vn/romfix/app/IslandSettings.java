package vn.romfix.app;

import android.app.Activity;
import android.app.Dialog;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.Switch;
import android.widget.TextView;

import java.util.function.Consumer;

final class IslandSettings {
    private final Activity activity;
    private final Consumer<String> report;
    private final ComponentName listener;
    private final Switch toggle;
    private final TextView status;
    private final Button action;
    private final Runnable connectionChanged = this::render;
    private boolean resumed;
    private boolean nativeAccess;
    private boolean checking;
    private boolean checked;
    private boolean requestedFloating;
    private String awaiting;
    private boolean active;

    IslandSettings(Activity activity, Consumer<String> report) {
        this.activity = activity;
        this.report = report;
        listener = new ComponentName(activity, NotifyListener.class);
        toggle = activity.findViewById(R.id.island);
        status = activity.findViewById(R.id.island_status);
        action = activity.findViewById(R.id.island_action);
        activity.findViewById(R.id.island_usage).setOnClickListener(v -> requestUsageAccess());
        toggle.setOnClickListener(v -> {
            toggle.setChecked(active);
            if (active) turnOff();
            else turnOn(!(nativeAccess && IslandNotify.channelEnabled(activity)));
        });
        activity.findViewById(R.id.island_mode).setOnClickListener(v -> {
            turnOn(!Repair.floatingIsland(activity));
        });
        action.setOnClickListener(v -> {
            if (!active) turnOff();
            else {
                if (!NotifyListener.test()) {
                    report.accept("Không hiển thị được đảo. Kiểm tra lại quyền thông báo và cửa sổ nổi.");
                    render();
                } else if (!Repair.floatingIsland(activity)) {
                    // HyperOS hides an app's own Live Update island while that app is in foreground.
                    report.accept("Đã gửi thử đảo hệ thống.");
                    activity.moveTaskToBack(true);
                }
            }
        });
    }

    void resume() {
        resumed = true;
        checked = false;
        NotifyListener.watch(connectionChanged);
    }

    void pause() {
        resumed = false;
        NotifyListener.unwatch(connectionChanged);
    }

    // Reading notifications and showing the island work without wireless debugging.
    void showIn(int slotId) {
        View panel = activity.findViewById(R.id.island_panel);
        ViewGroup slot = activity.findViewById(slotId);
        if (panel.getParent() != slot) {
            ((ViewGroup) panel.getParent()).removeView(panel);
            slot.addView(panel);
        }
        refresh();
    }

    private void refresh() {
        if (!resumed) return;
        if (IslandNotify.supported(activity) && !checked && !checking) {
            checking = true;
            new Thread(() -> {
                boolean access = IslandNotify.hasNativeAccess(activity);
                activity.runOnUiThread(() -> {
                    checking = false;
                    checked = true;
                    nativeAccess = access;
                    if (resumed) refresh();
                });
            }).start();
        }
        if (checking) {
            toggle.setEnabled(false);
            status.setText("Đang kiểm tra quyền đảo hệ thống…");
            return;
        }
        if (awaiting != null) {
            String step = awaiting;
            awaiting = null;
            if (Settings.ACTION_APPLICATION_DETAILS_SETTINGS.equals(step)) {
                finishSetup();
            } else {
                boolean granted = Settings.ACTION_MANAGE_OVERLAY_PERMISSION.equals(step)
                        ? Settings.canDrawOverlays(activity) : NotifyListener.hasAccess(activity);
                if (granted) finishSetup();
                else report.accept("Chưa cấp quyền. Hãy bật lại công tắc khi bạn sẵn sàng.");
            }
        }
        NotifyListener.ensureConnected(activity);
        render();
    }

    private void render() {
        if (!resumed || checking) return;
        boolean enabled = Repair.islandOn(activity);
        activity.findViewById(R.id.setup_guard_notice).setVisibility(Build.VERSION.SDK_INT >= 26
                && (GuardService.enabled(activity) || enabled) ? View.VISIBLE : View.GONE);
        boolean floating = Repair.floatingIsland(activity);
        String problem = null;
        if (!NotifyListener.hasAccess(activity)) problem = "Thiếu quyền đọc thông báo. Bật lại để cấp quyền.";
        else if (floating && !Settings.canDrawOverlays(activity)) problem = "Thiếu quyền hiển thị trên ứng dụng khác";
        else if (!floating && (!nativeAccess || !IslandNotify.channelEnabled(activity))) {
            problem = "Chưa có quyền đảo hệ thống. Bật lại để dùng đảo nổi.";
        } else if (!NotifyListener.connected()) problem = "Chưa kết nối dịch vụ đọc thông báo";
        active = enabled && problem == null;
        toggle.setEnabled(true);
        toggle.setChecked(active);
        if (!enabled) status.setText(R.string.island_help);
        else if (!active) status.setText(problem);
        else status.setText(floating ? R.string.island_floating_on : R.string.island_native_on);
        boolean usage = ForegroundApp.hasAccess(activity);
        activity.findViewById(R.id.island_usage).setVisibility(enabled && !usage ? View.VISIBLE : View.GONE);
        if (active && usage) status.append("\n" + activity.getString(R.string.island_usage_on));
        Button mode = activity.findViewById(R.id.island_mode);
        mode.setVisibility(active && nativeAccess && IslandNotify.channelEnabled(activity)
                ? View.VISIBLE : View.GONE);
        mode.setText(floating ? R.string.use_system_island : R.string.use_floating_island);
        action.setVisibility(enabled ? View.VISIBLE : View.GONE);
        action.setText(active ? "Thử đảo thông báo" : "Hủy cấu hình đảo");
    }

    private void requestUsageAccess() {
        Dialog[] holder = new Dialog[1];
        holder[0] = DetailDialog.confirm(activity, activity.getString(R.string.island_usage),
                activity.getString(R.string.island_usage_help), "Hủy", "Mở cài đặt", v -> {
                    holder[0].dismiss();
                    openSettings(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS,
                            Uri.parse("package:" + activity.getPackageName())), Settings.ACTION_USAGE_ACCESS_SETTINGS);
                });
        holder[0].show();
    }

    private void turnOn(boolean floating) {
        requestedFloating = floating;
        boolean needsOverlay = requestedFloating && !Settings.canDrawOverlays(activity);
        boolean needsListener = !NotifyListener.hasAccess(activity);
        if (!needsOverlay && !needsListener) {
            finishSetup();
            return;
        }
        String hint = needsListener && Build.VERSION.SDK_INT >= 33
                ? "\n\nNếu công tắc bị mờ (Restricted Setting), hãy bấm thử 1 lần vào công tắc đó rồi mở Thông tin ứng dụng để bật “Cho phép cài đặt bị hạn chế”."
                : "";
        Dialog[] holder = new Dialog[1];
        holder[0] = DetailDialog.confirm(
                activity,
                "Bật đảo thông báo",
                activity.getString(R.string.island_access) + hint,
                "Hủy",
                "Tiếp tục",
                v -> {
                    holder[0].dismiss();
                    finishSetup();
                });
        if (needsListener && Build.VERSION.SDK_INT >= 33) {
            Button info = new Button(activity, null, 0, R.style.SecondaryButton);
            info.setText("Mở Thông tin ứng dụng");
            android.widget.LinearLayout.LayoutParams lp = new android.widget.LinearLayout.LayoutParams(
                    android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.topMargin = Math.round(12 * activity.getResources().getDisplayMetrics().density);
            info.setOnClickListener(v -> {
                holder[0].dismiss();
                openAppInfo();
            });
            ((android.widget.LinearLayout) holder[0].findViewById(R.id.details)).addView(info, lp);
        }
        holder[0].show();
    }

    private void openAppInfo() {
        openSettings(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:" + activity.getPackageName())), Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
    }

    private void finishSetup() {
        if (requestedFloating && !Settings.canDrawOverlays(activity)) {
            openSettings(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + activity.getPackageName())), Settings.ACTION_MANAGE_OVERLAY_PERMISSION);
            return;
        }
        if (!NotifyListener.hasAccess(activity)) {
            Intent intent = new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS);
            if (Build.VERSION.SDK_INT >= 30) {
                intent = new Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                        .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, listener.flattenToString());
            }
            openSettings(intent, Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS);
            return;
        }
        Repair.setIsland(activity, true, requestedFloating);
        if (!GuardService.sync(activity)) report.accept("Android chưa cho phép giữ đảo chạy nền.");
        refresh();
    }

    private void openSettings(Intent intent, String fallback) {
        awaiting = Settings.ACTION_USAGE_ACCESS_SETTINGS.equals(fallback) ? null : fallback;
        try {
            activity.startActivity(intent);
        } catch (ActivityNotFoundException | SecurityException e) {
            try {
                activity.startActivity(new Intent(fallback));
            } catch (ActivityNotFoundException | SecurityException unavailable) {
                awaiting = null;
                report.accept("Không mở được mục này. Hãy cấp quyền trong Cài đặt.");
            }
        }
    }

    private void turnOff() {
        awaiting = null;
        Repair.setIsland(activity, false, false);
        GuardService.sync(activity);
        render();
        report.accept("Đã tắt đảo thông báo.");
    }
}
