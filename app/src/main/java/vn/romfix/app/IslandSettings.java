package vn.romfix.app;

import android.app.Activity;
import android.app.Dialog;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ResolveInfo;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

import java.text.Collator;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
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
    private String awaiting;
    private boolean active;

    IslandSettings(Activity activity, Consumer<String> report) {
        this.activity = activity;
        this.report = report;
        listener = new ComponentName(activity, NotifyListener.class);
        toggle = activity.findViewById(R.id.island);
        status = activity.findViewById(R.id.island_status);
        action = activity.findViewById(R.id.island_action);
        activity.findViewById(R.id.island_apps).setOnClickListener(v -> chooseApps());
        View popups = activity.findViewById(R.id.island_popups);
        if (IslandNotify.focusSupported(activity)) {
            popups.setVisibility(View.VISIBLE);
            popups.setOnClickListener(v -> popupSettings());
        }
        activity.findViewById(R.id.island_usage).setOnClickListener(v -> requestUsageAccess());
        toggle.setOnClickListener(v -> {
            toggle.setChecked(active);
            if (active) turnOff();
            else turnOn();
        });
        action.setOnClickListener(v -> {
            if (!active) turnOff();
            else if (!NotifyListener.test()) {
                report.accept("Không gửi được thông báo thử. Kiểm tra quyền thông báo của Tiện ích ROM.");
                render();
            } else {
                // HyperOS hides an app's own Live Update island while that app is in foreground.
                report.accept("Đã gửi thử đảo hệ thống.");
                activity.moveTaskToBack(true);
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
            boolean granted = switch (step) {
                case Settings.ACTION_APPLICATION_DETAILS_SETTINGS -> true;
                case Settings.ACTION_APP_NOTIFICATION_SETTINGS -> nativeAccess && IslandNotify.channelEnabled(activity);
                default -> NotifyListener.hasAccess(activity);
            };
            if (granted) finishSetup();
            else report.accept("Chưa cấp quyền. Hãy bật lại công tắc khi bạn sẵn sàng.");
        }
        NotifyListener.ensureConnected(activity);
        render();
    }

    private void render() {
        if (!resumed || checking) return;
        boolean enabled = Repair.islandOn(activity);
        activity.findViewById(R.id.setup_guard_notice).setVisibility(Build.VERSION.SDK_INT >= 26
                && (GuardService.enabled(activity) || enabled) ? View.VISIBLE : View.GONE);
        String problem = null;
        if (!IslandNotify.supported(activity)) problem = "Máy chưa hỗ trợ đảo hệ thống.";
        else if (!IslandNotify.channelEnabled(activity)) problem = "Bật thông báo và kênh HyperIsland của Tiện ích ROM.";
        else if (!nativeAccess) problem = "Chưa được phép hiển thị trên đảo hệ thống.";
        else if (!NotifyListener.hasAccess(activity)) problem = "Thiếu quyền đọc thông báo. Bật lại để cấp quyền.";
        else if (!NotifyListener.connected()) problem = "Chưa kết nối dịch vụ đọc thông báo";
        active = enabled && problem == null;
        toggle.setEnabled(true);
        toggle.setChecked(active);
        Set<String> apps = Repair.islandApps(activity);
        String scope = apps == null ? activity.getString(R.string.island_all)
                : activity.getString(R.string.selected_apps, apps.size());
        if (!enabled) status.setText(activity.getString(R.string.island_help) + "\n" + scope);
        else if (!active) status.setText(problem);
        else status.setText(activity.getString(R.string.island_native_on, scope));
        boolean usage = ForegroundApp.hasAccess(activity);
        activity.findViewById(R.id.island_usage).setVisibility(enabled && !usage ? View.VISIBLE : View.GONE);
        if (active && usage) status.append("\n" + activity.getString(R.string.island_usage_on));
        action.setVisibility(enabled ? View.VISIBLE : View.GONE);
        action.setText(active ? "Thử đảo thông báo" : "Hủy cấu hình đảo");
    }

    private record App(String pkg, String label, Drawable icon) {}

    private void chooseApps() {
        Dialog dialog = DetailDialog.create(activity, activity.getString(R.string.island_apps), "Đang tải ứng dụng…");
        dialog.show();
        new Thread(() -> {
            List<App> apps = new ArrayList<>();
            try {
                Intent launcher = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
                Set<String> packages = new HashSet<>();
                for (ResolveInfo item : activity.getPackageManager().queryIntentActivities(launcher, 0)) {
                    packages.add(item.activityInfo.packageName);
                }
                if (ShizukuShell.ready()) packages.addAll(Repair.userPackages());
                packages.remove(activity.getPackageName());
                packages.remove("com.android.systemui");
                for (String pkg : packages) {
                    apps.add(new App(pkg, AppIcons.label(activity, pkg), AppIcons.icon(activity, pkg)));
                }
                Collator order = Collator.getInstance();
                apps.sort((a, b) -> order.compare(a.label, b.label));
            } catch (RuntimeException e) {
                apps.clear();
            }
            activity.runOnUiThread(() -> {
                if (!activity.isDestroyed() && dialog.isShowing()) showApps(dialog, apps);
            });
        }, "island-apps").start();
    }

    private void showApps(Dialog dialog, List<App> apps) {
        TextView message = dialog.findViewById(R.id.dialog_text);
        if (apps.isEmpty()) {
            message.setText("Không đọc được danh sách ứng dụng. Hãy thử lại.");
            return;
        }
        message.setVisibility(View.GONE);
        LinearLayout rows = dialog.findViewById(R.id.details);
        Set<String> saved = Repair.islandApps(activity);
        CheckBox all = new CheckBox(activity);
        all.setText(R.string.island_all);
        all.setChecked(saved == null);
        rows.addView(all);
        int size = Math.round(32 * activity.getResources().getDisplayMetrics().density);
        all.setMinHeight(size * 3 / 2);
        List<CheckBox> checks = new ArrayList<>();
        for (App app : apps) {
            CheckBox check = new CheckBox(activity);
            check.setText(app.label);
            check.setMinHeight(all.getMinHeight());
            if (app.icon != null) {
                app.icon.setBounds(0, 0, size, size);
                check.setCompoundDrawablesRelative(app.icon, null, null, null);
                check.setCompoundDrawablePadding(size / 3);
            }
            check.setChecked(saved == null || saved.contains(app.pkg));
            check.setOnClickListener(v -> all.setChecked(checks.stream().allMatch(CheckBox::isChecked)));
            checks.add(check);
            rows.addView(check);
        }
        all.setOnClickListener(v -> {
            for (CheckBox check : checks) check.setChecked(all.isChecked());
        });
        Button apply = dialog.findViewById(R.id.apply);
        apply.setVisibility(View.VISIBLE);
        apply.setOnClickListener(v -> {
            Set<String> selected = new HashSet<>();
            for (int i = 0; i < checks.size(); i++) {
                if (checks.get(i).isChecked()) selected.add(apps.get(i).pkg);
            }
            Repair.setIslandApps(activity, all.isChecked() ? null : selected);
            dialog.dismiss();
            render();
            if (active && IslandNotify.focusSupported(activity)) popupSettings();
        });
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

    private void turnOn() {
        if (!IslandNotify.supported(activity)) {
            report.accept("Máy chưa hỗ trợ đảo hệ thống.");
            return;
        }
        if (NotifyListener.hasAccess(activity)) {
            finishSetup();
            return;
        }
        String hint = Build.VERSION.SDK_INT >= 33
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
        if (Build.VERSION.SDK_INT >= 33) {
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
        if (!nativeAccess || !IslandNotify.channelEnabled(activity)) {
            report.accept("Bật thông báo và cho phép cập nhật trực tiếp của Tiện ích ROM.");
            openSettings(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, activity.getPackageName()), Settings.ACTION_APP_NOTIFICATION_SETTINGS);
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
        Repair.setIsland(activity, true);
        if (!GuardService.sync(activity)) report.accept("Android chưa cho phép giữ đảo chạy nền.");
        refresh();
        if (IslandNotify.focusSupported(activity)) popupSettings();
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
        Repair.setIsland(activity, false);
        GuardService.sync(activity);
        render();
        report.accept("Đã tắt đảo thông báo.");
        if (!IslandPopups.changed(activity).isEmpty()) popupSettings();
    }

    private void popupSettings() {
        boolean connected = ShizukuShell.ready();
        boolean on = Repair.islandOn(activity);
        String message = on
                ? "Tắt thông báo nổi của ứng dụng đã chọn để tránh hiện hai lần. Thông báo gốc vẫn nằm trong thanh thông báo."
                : "Bật lại thông báo nổi cho những ứng dụng đã được Tiện ích ROM tắt.";
        message += connected
                ? "\n\nMáy sẽ mở Cài đặt cho từng ứng dụng. Vui lòng không chạm màn hình trong lúc đồng bộ."
                : "\n\nKết nối gỡ lỗi để đồng bộ tự động hoặc chỉnh từng ứng dụng trong Cài đặt.";
        Dialog[] holder = new Dialog[1];
        holder[0] = DetailDialog.confirm(activity, "Thông báo nổi", message, "Đóng",
                connected ? "Đồng bộ" : "Mở cài đặt", v -> {
                    holder[0].dismiss();
                    if (!connected) {
                        try {
                            activity.startActivity(new Intent("miui.settings.FLOAT_NOTIFICATION_SETTINGS"));
                        } catch (ActivityNotFoundException | SecurityException e) {
                            report.accept("Mở Cài đặt → Thông báo → Thông báo nổi.");
                        }
                        return;
                    }
                    new Thread(() -> {
                        String result = IslandPopups.sync(activity);
                        activity.runOnUiThread(() -> {
                            if (!activity.isDestroyed()) report.accept(result);
                        });
                    }, "island-popups").start();
                });
        holder[0].show();
    }
}
