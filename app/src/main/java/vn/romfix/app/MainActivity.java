package vn.romfix.app;

import android.Manifest;
import android.content.ActivityNotFoundException;
import android.app.Activity;
import android.app.ActivityManager;
import android.app.Dialog;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.database.ContentObserver;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.text.SpannableString;
import android.text.style.RelativeSizeSpan;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.StatFs;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import rikka.shizuku.Shizuku;

import static android.provider.Settings.Global.DEVELOPMENT_SETTINGS_ENABLED;

public class MainActivity extends Activity {
    private static final int REQ_SHIZUKU = 1001;
    private static final int REQ_NOTIFY = 1002;

    private TextView status;
    private TextView developerStatus;
    private Button developerOff;
    private int developerCheck;
    private TextView banner;
    private final Runnable hideBanner = () -> banner.setVisibility(View.GONE);
    private int googleCheck;
    private LinearLayout targets;
    private LinearLayout available;
    private LinearLayout themes;
    private EditText pkgInput;
    private View pageOverview;
    private View pageTheme;
    private View pageNotify;
    private Button tabOverview;
    private Button tabTheme;
    private Button tabNotify;
    private Button grant;
    private Button addSelected;
    private IslandSettings island;
    private WirelessSetup wireless;
    private final Runnable localChanged = this::refresh;
    private boolean toolsReady;
    private boolean loadedThemes;
    private boolean requestedNotificationPermission;
    private boolean appsLoaded;
    private final List<String> loadedApps = new ArrayList<>();
    private final HashSet<String> selected = new HashSet<>();

    private final Runnable recheckConnection = () -> {
        LocalAdb.restore(this);
        refreshDeveloperStatus();
    };
    private final ContentObserver developerObserver = new ContentObserver(new Handler(Looper.getMainLooper())) {
        @Override
        public void onChange(boolean selfChange) {
            // Android publishes the setting just before restarting its debugging service.
            status.removeCallbacks(recheckConnection);
            status.postDelayed(recheckConnection, 800);
            if ("0".equals(ToolAccess.developerSetting(MainActivity.this))) refreshDeveloperStatus();
        }
    };
    private final Shizuku.OnBinderReceivedListener binderReceived = this::refresh;
    private final Shizuku.OnBinderDeadListener binderDead = this::refresh;
    private final Shizuku.OnRequestPermissionResultListener permissionResult =
            (requestCode, grantResult) -> refresh();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        View screen = findViewById(R.id.screen);
        int maxWidth = getResources().getDimensionPixelSize(R.dimen.content_width);
        if (getResources().getDisplayMetrics().widthPixels > maxWidth) {
            screen.setLayoutParams(new android.widget.FrameLayout.LayoutParams(
                    maxWidth, android.view.ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER_HORIZONTAL));
        }
        status = findViewById(R.id.status);
        String version = AppUpdate.currentVersion(this);
        if (!version.isEmpty()) ((TextView) findViewById(R.id.app_version)).setText("v" + version);
        developerStatus = findViewById(R.id.dev_status);
        developerOff = findViewById(R.id.dev_off);
        banner = findViewById(R.id.banner);
        targets = findViewById(R.id.targets);
        available = findViewById(R.id.available);
        themes = findViewById(R.id.themes);
        pkgInput = findViewById(R.id.pkg);
        pageOverview = findViewById(R.id.page_overview);
        pageTheme = findViewById(R.id.page_theme);
        pageNotify = findViewById(R.id.page_notify);
        tabOverview = findViewById(R.id.tab_overview);
        tabTheme = findViewById(R.id.tab_theme);
        tabNotify = findViewById(R.id.tab_notify);
        grant = findViewById(R.id.grant);
        wireless = new WirelessSetup(this, this::showResult);
        addSelected = findViewById(R.id.add_selected);
        island = new IslandSettings(this, this::showResult);
        findViewById(R.id.setup_dev).setOnClickListener(v -> openDeveloperSetup());
        findViewById(R.id.setup_refresh).setOnClickListener(v -> refresh());
        findViewById(R.id.setup_guard_off).setOnClickListener(v -> {
            setGuard(false);
            refresh();
        });

        tabOverview.setOnClickListener(v -> showTab(0));
        tabTheme.setOnClickListener(v -> showTab(1));
        tabNotify.setOnClickListener(v -> showTab(2));
        grant.setOnClickListener(v -> requestShizuku());
        findViewById(R.id.device).setClipToOutline(true);
        findViewById(R.id.notify_header).setClipToOutline(true);
        findViewById(R.id.battery).setClipToOutline(true);
        findViewById(R.id.storage).setClipToOutline(true);
        findViewById(R.id.device).setOnClickListener(v -> showDetails(R.string.device_details, deviceInfo()));
        findViewById(R.id.storage).setOnClickListener(v -> showDetails(R.string.storage, storageInfo()));
        findViewById(R.id.battery).setOnClickListener(v -> showBattery());
        findViewById(R.id.notifications_link).setOnClickListener(v -> showTab(2));
        Button importMtz = findViewById(R.id.import_mtz);
        if (!ThemeFix.supported(this)) {
            loadedThemes = true;
            tabTheme.setText(R.string.language);
            ((TextView) findViewById(R.id.theme_heading)).setText(R.string.language);
            ((TextView) findViewById(R.id.theme_help)).setText(R.string.language_help);
            findViewById(R.id.themes_progress).setVisibility(View.GONE);
            importMtz.setText(R.string.language_settings);
            importMtz.setOnClickListener(v -> {
                try {
                    startActivity(new Intent(Settings.ACTION_LOCALE_SETTINGS));
                } catch (ActivityNotFoundException | SecurityException e) {
                    showResult("Hãy chọn Ngôn ngữ trong Cài đặt hệ thống.");
                }
            });
        } else {
            Button language = findViewById(R.id.theme_language);
            language.setVisibility(View.VISIBLE);
            language.setOnClickListener(v -> runProgress(getString(R.string.theme_language),
                    p -> Repair.applyLocale(this, p)));
            importMtz.setOnClickListener(v -> pickDownloadMtz());
        }
        findViewById(R.id.refresh).setOnClickListener(v -> {
            v.setRotation(0);
            v.animate().rotation(360).setDuration(450).start();
            refresh();
        });
        banner.setOnClickListener(v -> hideBanner.run());
        developerOff.setOnClickListener(v -> {
            Dialog[] holder = new Dialog[1];
            holder[0] = DetailDialog.confirm(
                    this,
                    "Tắt tùy chọn nhà phát triển?",
                    "Đảo thông báo vẫn hoạt động khi đóng ứng dụng. Bạn cần bật lại tùy chọn này để đồng bộ thông báo nổi hoặc chạy công cụ giữ nền.",
                    "Hủy",
                    "Tắt",
                    ok -> {
                        holder[0].dismiss();
                        disableDeveloper();
                    });
            holder[0].show();
        });
        findViewById(R.id.repair).setOnClickListener(v -> runProgress("Sửa thông báo", p -> {
            Repair.repairNotify(this, p);
            boolean started = GuardService.setEnabled(getApplicationContext(), true);
            return started ? "Đã sửa thông báo và bật giữ nền." : getString(R.string.guard_failed);
        }));
        findViewById(R.id.guard).setOnClickListener(v -> {
            if (requireTools()) setGuard(!GuardService.enabled(this));
        });
        if (Build.VERSION.SDK_INT >= 26) {
            findViewById(R.id.guard_notice).setOnClickListener(v -> openGuardChannel());
            findViewById(R.id.setup_guard_notice).setOnClickListener(v -> openGuardChannel());
        } else {
            findViewById(R.id.guard_notice_row).setVisibility(View.GONE);
        }
        if (savedInstanceState != null && savedInstanceState.containsKey("selected")) {
            selected.addAll(savedInstanceState.getStringArrayList("selected"));
        }
        updateAddSelected();
        addSelected.setOnClickListener(v -> addSelectedApps());
        findViewById(R.id.add).setOnClickListener(v -> addPackage(pkgInput.getText().toString().trim()));
        findViewById(R.id.load).setOnClickListener(v -> loadApps());

        Shizuku.addBinderReceivedListenerSticky(binderReceived);
        Shizuku.addBinderDeadListener(binderDead);
        Shizuku.addRequestPermissionResultListener(permissionResult);
        getSystemService(NotificationManager.class).cancel(8);
        showTab(savedInstanceState == null ? 0 : savedInstanceState.getInt("tab", 0));
        AppUpdate.check(this);
    }

    @Override
    protected void onResume() {
        super.onResume();
        island.resume();
        LocalAdb.watch(localChanged);
        LocalAdb.restore(this);
        ToolAccess.observe(this, developerObserver);
        refresh();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putInt("tab", pageTheme.getVisibility() == View.VISIBLE ? 1 : pageNotify.getVisibility() == View.VISIBLE ? 2 : 0);
        outState.putStringArrayList("selected", new ArrayList<>(selected));
    }

    @Override
    protected void onPause() {
        getContentResolver().unregisterContentObserver(developerObserver);
        status.removeCallbacks(recheckConnection);
        LocalAdb.unwatch(localChanged);
        island.pause();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        banner.removeCallbacks(hideBanner);
        Shizuku.removeBinderReceivedListener(binderReceived);
        Shizuku.removeBinderDeadListener(binderDead);
        Shizuku.removeRequestPermissionResultListener(permissionResult);
        super.onDestroy();
    }

    private void showTab(int next) {
        pageOverview.setVisibility(next == 0 ? View.VISIBLE : View.GONE);
        pageTheme.setVisibility(next == 1 ? View.VISIBLE : View.GONE);
        pageNotify.setVisibility(next == 2 ? View.VISIBLE : View.GONE);
        paintTab(tabOverview, next == 0);
        paintTab(tabTheme, next == 1);
        paintTab(tabNotify, next == 2);
        if (next == 2 && toolsReady && ShizukuShell.ready() && !appsLoaded) loadApps(false);
        View page = next == 0 ? pageOverview : next == 1 ? pageTheme : pageNotify;
        page.setAlpha(0.65f);
        page.setTranslationY(dp(5));
        page.animate().alpha(1f).translationY(0f).setDuration(165).start();
    }

    private void paintTab(Button button, boolean on) {
        int color = getColor(on ? R.color.accent : R.color.tab_idle);
        button.setSelected(on);
        button.setBackgroundResource(on ? R.drawable.tab_on : R.drawable.tab_off);
        button.setTextColor(color);
        button.setCompoundDrawableTintList(ColorStateList.valueOf(color));
    }

    private void refresh() {
        runOnUiThread(() -> {
            if (isDestroyed()) return;
            refreshDeveloperStatus();
        });
    }

    private void updateSetup(String state) {
        ToolAccess.Connection connection = ToolAccess.connection(this);
        boolean ready = connection == ToolAccess.Connection.READY;
        boolean devOn = "1".equals(state);
        int problem = ToolAccess.problem(state, connection);
        toolsReady = problem == 0;
        int color = getColor(toolsReady ? R.color.green : R.color.amber);
        status.setText(toolsReady ? getString(R.string.adb_ready)
                : getString(R.string.setup_progress, (devOn ? 1 : 0) + (ready ? 1 : 0)));
        status.setTextColor(color);
        status.setCompoundDrawableTintList(ColorStateList.valueOf(color));
        status.setBackgroundResource(toolsReady ? R.drawable.status_ready : R.drawable.status_pending);
        if (state != null || !ready) GuardService.accessChanged(this, problem);
        // A ROM may skip the app-update broadcast. Restore an opted-in service even
        // while setup is visible so it can report the exact missing prerequisite.
        if (!GuardService.restore(this)) showResult(getString(R.string.guard_failed));
        findViewById(R.id.page_setup).setVisibility(toolsReady ? View.GONE : View.VISIBLE);
        findViewById(R.id.tools).setVisibility(toolsReady ? View.VISIBLE : View.GONE);
        findViewById(R.id.navigation).setVisibility(toolsReady ? View.VISIBLE : View.GONE);
        island.showIn(toolsReady ? R.id.notify_island_slot : R.id.setup_island_slot);
        if (!toolsReady) {
            ++googleCheck;
            boolean devOff = "0".equals(state);
            ((TextView) findViewById(R.id.setup_reason)).setText(LocalAdb.connecting() && !devOff ? R.string.adb_busy : problem);
            TextView dev = findViewById(R.id.setup_dev_status);
            dev.setText(devOn ? R.string.dev_on : devOff ? R.string.dev_off : R.string.dev_unknown);
            dev.setTextColor(getColor(devOn ? R.color.green : R.color.muted));
            ImageView devIcon = findViewById(R.id.setup_dev_icon);
            devIcon.setBackgroundResource(devOn ? R.drawable.bubble_green : R.drawable.bubble_amber);
            devIcon.setImageTintList(ColorStateList.valueOf(getColor(devOn ? R.color.green : R.color.amber)));
            findViewById(R.id.setup_dev).setVisibility(devOff ? View.VISIBLE : View.GONE);
            findViewById(R.id.setup_dev_help).setVisibility(devOff ? View.VISIBLE : View.GONE);
            wireless.render(connection, devOff);
            grant.setVisibility(!devOff && !ready && ShizukuShell.binderAlive() ? View.VISIBLE : View.GONE);
            findViewById(R.id.setup_guard_off).setVisibility(GuardService.enabled(this) ? View.VISIBLE : View.GONE);
            return;
        }
        if (!loadedThemes) {
            loadedThemes = true;
            new ThemeGallery(this, themes, this::openTheme, this::showResult).load();
        }
        if (!requestedNotificationPermission && Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestedNotificationPermission = true;
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIFY);
        }
        paintGuard();
        refreshDevice();
        renderTargets();
        if (pageNotify.getVisibility() == View.VISIBLE && !appsLoaded) loadApps(false);
        TextView google = findViewById(R.id.google_status);
        int check = ++googleCheck;
        google.setText("Đang kiểm tra…");
        new Thread(() -> {
            String summary = Repair.googleSummary();
            runOnUiThread(() -> {
                if (check == googleCheck && !isDestroyed()) google.setText(summary);
            });
        }).start();
    }

    private boolean requireTools() {
        if (toolsReady && ShizukuShell.ready() && !"0".equals(ToolAccess.developerSetting(this))) return true;
        refresh();
        return toolsReady;
    }

    private void openDeveloperSetup() {
        try {
            startActivity(new Intent(Settings.ACTION_DEVICE_INFO_SETTINGS));
        } catch (ActivityNotFoundException | SecurityException e) {
            startActivity(new Intent(Settings.ACTION_SETTINGS));
        }
    }

    private void pickDownloadMtz() {
        if (!requireTools()) return;
        showResult("Đang tìm file .mtz trong Download…");
        new Thread(() -> {
            List<String> files = ThemeFix.listDownloads();
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                if (files.isEmpty()) {
                    showResult("Không thấy file .mtz nào trong /sdcard/Download.");
                    return;
                }
                Dialog dialog = DetailDialog.create(this, "Chọn file .mtz",
                        "Chọn gói để mở trong Chủ đề Xiaomi rồi nhấn Áp dụng.");
                LinearLayout list = dialog.findViewById(R.id.details);
                for (String path : files) {
                    String name = path.substring(path.lastIndexOf('/') + 1);
                    Button item = new Button(this, null, 0, R.style.SecondaryButton);
                    item.setText(name);
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                    lp.topMargin = dp(8);
                    item.setOnClickListener(v -> {
                        dialog.dismiss();
                        runProgress("Mở " + name, p -> ThemeFix.openFile(this, path, p));
                    });
                    list.addView(item, lp);
                }
                dialog.show();
            });
        }).start();
    }

    private void requestShizuku() {
        if (!ShizukuShell.binderAlive() || ShizukuShell.ready()) {
            refresh();
            return;
        }
        try {
            if (Shizuku.shouldShowRequestPermissionRationale()) {
                showResult("Mở Shizuku và cấp quyền cho ứng dụng.");
            }
            Shizuku.requestPermission(REQ_SHIZUKU);
        } catch (IllegalStateException | SecurityException e) {
            refresh();
        }
    }

    @Override
    public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        if (request == WirelessSetup.NOTIFICATION_REQUEST) {
            requestedNotificationPermission = true;
            if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) wireless.openSettings();
            else showResult(getString(R.string.adb_alert_disabled));
        }
    }

    private void openTheme(ThemeFix.Item item) {
        runProgress(item.title, p -> ThemeFix.openTheme(this, item.asset, p));
    }

    private void refreshDeveloperStatus() {
        if (isDestroyed()) return;
        int check = ++developerCheck;
        String state = ToolAccess.developerSetting(this);
        if (state != null || !ShizukuShell.ready()) {
            showDeveloperStatus(state);
            return;
        }
        updateSetup(null);
        new Thread(() -> {
            String value = ToolAccess.readOnWorker(this);
            runOnUiThread(() -> {
                if (check == developerCheck && !isDestroyed()) showDeveloperStatus(value);
            });
        }).start();
    }

    private void showDeveloperStatus(String state) {
        boolean on = "1".equals(state);
        boolean off = "0".equals(state);
        developerStatus.setText(on ? R.string.dev_on : off ? R.string.dev_off : R.string.dev_unknown);
        developerStatus.setTextColor(getColor(on ? R.color.green : off ? R.color.amber : R.color.muted));
        developerOff.setVisibility(on ? View.VISIBLE : View.GONE);
        updateSetup(state);
    }

    private void disableDeveloper() {
        if (!requireTools()) return;
        ++developerCheck;
        developerOff.setEnabled(false);
        developerStatus.setText(R.string.dev_turning_off);
        new Thread(() -> {
            ShizukuShell.runQuiet("settings put global " + DEVELOPMENT_SETTINGS_ENABLED + " 0");
            String result = ToolAccess.readOnWorker(this);
            runOnUiThread(() -> {
                developerOff.setEnabled(true);
                showDeveloperStatus(result);
                if ("1".equals(result)) {
                    Toast.makeText(this, R.string.dev_failed, Toast.LENGTH_SHORT).show();
                }
            });
        }).start();
    }

    private void refreshDevice() {
        String name = prop("ro.product.marketname");
        if (name.isEmpty()) name = Build.MODEL.startsWith("sdk_") ? "Máy ảo Android" : Build.MODEL;
        ((TextView) findViewById(R.id.device_name)).setText(name);
        String os = "Android " + Build.VERSION.RELEASE;
        String hyper = prop("ro.mi.os.version.name");
        if (!hyper.isEmpty()) os += "  ·  HyperOS " + hyper.replaceFirst("^OS", "");
        ((TextView) findViewById(R.id.device_os)).setText(os);
        Locale locale = getResources().getConfiguration().getLocales().get(0);
        ((TextView) findViewById(R.id.language)).setText(locale.getDisplayLanguage(Locale.forLanguageTag("vi")));

        Intent battery = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        int level = battery == null ? -1 : battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = battery == null ? -1 : battery.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
        int pct = level < 0 || scale <= 0 ? -1 : Math.round(100f * level / scale);
        ((TextView) findViewById(R.id.battery_value)).setText(pct < 0 ? "—" : pct + "%");
        ((ProgressBar) findViewById(R.id.battery_bar)).setProgress(Math.max(0, pct));

        StatFs fs = new StatFs(Environment.getDataDirectory().getAbsolutePath());
        long used = fs.getTotalBytes() - fs.getAvailableBytes();
        String amount = gigabytes(used);
        SpannableString usage = new SpannableString(amount + " / " + gigabytes(fs.getTotalBytes()) + " GB");
        usage.setSpan(new RelativeSizeSpan(0.52f), amount.length(), usage.length(), 0);
        ((TextView) findViewById(R.id.storage_value)).setText(usage);
        ProgressBar bar = findViewById(R.id.storage_bar);
        bar.setProgress(Math.round(100f * used / Math.max(1, fs.getTotalBytes())));
    }

    private String gigabytes(long bytes) {
        double gb = bytes / 1073741824.0;
        return String.format(Locale.forLanguageTag("vi"), gb < 10 ? "%.1f" : "%.0f", gb);
    }

    private String[][] storageInfo() {
        StatFs fs = new StatFs(Environment.getDataDirectory().getAbsolutePath());
        return new String[][] {
                {"Đã dùng", gigabytes(fs.getTotalBytes() - fs.getAvailableBytes()) + " GB"},
                {"Còn trống", gigabytes(fs.getAvailableBytes()) + " GB"},
                {"Tổng cộng", gigabytes(fs.getTotalBytes()) + " GB"}
        };
    }

    private void showDetails(int title, String[][] rows) {
        Dialog dialog = DetailDialog.create(this, getString(title), "");
        DetailDialog.showRows(dialog, rows);
        dialog.show();
    }

    private void showBattery() {
        Dialog dialog = DetailDialog.create(this, getString(R.string.battery), "Đang đọc thông tin pin…");
        dialog.show();
        new Thread(() -> {
            String[][] info = batteryInfo();
            runOnUiThread(() -> {
                if (dialog.isShowing()) DetailDialog.showRows(dialog, info);
            });
        }).start();
    }

    private String[][] deviceInfo() {
        ActivityManager.MemoryInfo mem = new ActivityManager.MemoryInfo();
        getSystemService(ActivityManager.class).getMemoryInfo(mem);
        String hyper = prop("ro.mi.os.version.incremental");
        return new String[][] {
                {"Hãng", Build.MANUFACTURER},
                {"Tên máy", prop("ro.product.marketname")},
                {"Mã máy", Build.MODEL},
                {"Android", Build.VERSION.RELEASE},
                {"HyperOS", hyper},
                {"MIUI", hyper.isEmpty() ? prop("ro.miui.ui.version.name") : ""},
                {"RAM", (mem.totalMem / (1024 * 1024)) + " MB"},
                {"Bộ nhớ trống", gigabytes(new StatFs(Environment.getDataDirectory().getAbsolutePath()).getAvailableBytes()) + " GB"}
        };
    }

    private String[][] batteryInfo() {
        Intent battery = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        int level = battery == null ? -1 : battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = battery == null ? 100 : battery.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
        int cycles = battery == null ? -1 : battery.getIntExtra(BatteryManager.EXTRA_CYCLE_COUNT, -1);
        if (cycles < 0) cycles = (int) readLong("/sys/class/power_supply/battery/cycle_count");
        int health = -1;
        try {
            // Device framework exposes state of health as property 10; SDK 35 does not name it.
            health = ((BatteryManager) getSystemService(BATTERY_SERVICE)).getIntProperty(10);
        } catch (Throwable ignored) {
        }
        if (health <= 0 || health > 100) {
            long full = readLong("/sys/class/power_supply/battery/charge_full");
            long design = readLong("/sys/class/power_supply/battery/charge_full_design");
            health = FixRules.percent(full, design);
        }
        int statusHealth = battery == null ? -1 : battery.getIntExtra(BatteryManager.EXTRA_HEALTH, -1);
        boolean measured = health > 0 && health <= 100;
        String condition = measured ? health + "%"
                : statusHealth == BatteryManager.BATTERY_HEALTH_GOOD ? "Tốt" : "Chưa có dữ liệu";
        int pct = scale > 0 && level >= 0 ? Math.round(level * 100f / scale) : -1;
        return new String[][] {
                {"Mức pin", pct < 0 ? "Chưa có dữ liệu" : pct + "%"},
                {"Sức khỏe pin", condition},
                {"Độ chai", measured ? (100 - health) + "%" : "Chưa có dữ liệu"},
                {"Số chu kỳ sạc", cycles < 0 ? "Chưa có dữ liệu" : String.valueOf(cycles)}
        };
    }

    private long readLong(String path) {
        long local = readFileLong(path);
        if (local >= 0) return local;
        if (!ShizukuShell.ready()) return -1;
        return FixRules.parseLong(ShizukuShell.runQuiet("cat " + path));
    }

    private static long readFileLong(String path) {
        File file = new File(path);
        if (!file.canRead()) return -1;
        try (BufferedReader reader = new BufferedReader(new FileReader(file))) {
            return FixRules.parseLong(reader.readLine());
        } catch (Exception e) {
            return -1;
        }
    }

    private static String prop(String key) {
        try {
            Class<?> cls = Class.forName("android.os.SystemProperties");
            String value = (String) cls.getMethod("get", String.class, String.class).invoke(null, key, "");
            return value == null ? "" : value.trim();
        } catch (Exception e) {
            return "";
        }
    }

    private void openGuardChannel() {
        if (Build.VERSION.SDK_INT < 26) return;
        GuardService.ensureChannel(this);
        try {
            startActivity(new Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName())
                    .putExtra(Settings.EXTRA_CHANNEL_ID, GuardService.CHANNEL));
        } catch (ActivityNotFoundException | SecurityException e) {
            showResult(getString(R.string.guard_notice_manual));
        }
    }

    private void paintGuard() {
        boolean enabled = GuardService.enabled(this);
        Button toggle = findViewById(R.id.guard);
        toggle.setText(enabled ? "Tắt" : "Bật");
        toggle.setContentDescription(enabled ? "Tắt giữ nền" : "Bật giữ nền");
        ((TextView) findViewById(R.id.guard_hint)).setText(
                enabled ? R.string.guard_enabled : R.string.guard_hint);
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel channel = getSystemService(NotificationManager.class)
                    .getNotificationChannel(GuardService.CHANNEL);
            boolean hidden = channel != null && channel.getImportance() == NotificationManager.IMPORTANCE_NONE;
            Button notice = findViewById(R.id.guard_notice);
            notice.setText(hidden ? R.string.guard_notice_show : R.string.guard_notice_hide);
            notice.setContentDescription(notice.getText() + " " + getString(R.string.guard_notice));
        }
    }

    private void setGuard(boolean enabled) {
        boolean started = GuardService.setEnabled(this, enabled);
        paintGuard();
        if (!started) showResult(getString(R.string.guard_failed));
        else if (enabled) showResult("Đã bật giữ nền. Đang kiểm tra thông báo.");
        else showResult("Đã tắt kiểm tra thông báo định kỳ.");
    }

    private void addPackage(String pkg) {
        if (!requireTools()) return;
        selected.clear();
        selected.add(pkg);
        addSelectedApps();
    }

    private void toggleSelect(String pkg) {
        if (!selected.add(pkg)) selected.remove(pkg);
        renderAvailable(loadedApps);
        updateAddSelected();
    }

    private void updateAddSelected() {
        int n = selected.size();
        addSelected.setVisibility(n == 0 ? View.GONE : View.VISIBLE);
        addSelected.setText(n == 0 ? getString(R.string.add_selected) : getString(R.string.choose_count, n));
    }

    private void addSelectedApps() {
        if (!requireTools()) return;
        if (selected.isEmpty()) {
            Toast.makeText(this, "Hãy chọn app trước", Toast.LENGTH_SHORT).show();
            return;
        }
        List<String> pkgs = new ArrayList<>(selected);
        selected.clear();
        updateAddSelected();
        runWork("Đang thêm " + pkgs.size() + " app…", () -> {
            for (String pkg : pkgs) Repair.addTarget(this, pkg);
            if (!GuardService.setEnabled(getApplicationContext(), true)) return getString(R.string.guard_failed);
            return "Đã thêm " + pkgs.size() + " ứng dụng và bật giữ nền.";
        });
    }

    private void loadApps() {
        loadApps(true);
    }

    private void loadApps(boolean showProgress) {
        if (!requireTools()) return;
        if (showProgress) showResult("Đang tải danh sách ứng dụng…");
        new Thread(() -> {
            try {
                List<String> apps = Repair.userPackages();
                runOnUiThread(() -> {
                    appsLoaded = true;
                    loadedApps.clear();
                    loadedApps.addAll(apps);
                    renderAvailable(loadedApps);
                    if (showProgress) showResult(apps.isEmpty()
                            ? "Không đọc được danh sách ứng dụng." : "Đã cập nhật danh sách ứng dụng.");
                });
            } catch (Throwable t) {
                String text = t.getMessage() == null ? t.toString() : t.getMessage();
                runOnUiThread(() -> showResult(text));
            }
        }).start();
    }

    private void renderTargets() {
        List<String> pkgs = new ArrayList<>();
        List<Runnable> clicks = new ArrayList<>();
        for (String pkg : Repair.userTargets(this)) {
            pkgs.add(pkg);
            clicks.add(() -> {
                if (!requireTools()) return;
                Repair.removeTarget(this, pkg);
                renderTargets();
                if (appsLoaded) renderAvailable(loadedApps);
                showResult("Đã bỏ " + AppIcons.label(this, pkg));
            });
        }
        ((TextView) findViewById(R.id.target_count)).setText(getString(R.string.selected_apps, pkgs.size()));
        ((TextView) findViewById(R.id.target_help)).setText(pkgs.isEmpty()
                ? "Bạn chưa chọn ứng dụng nào." : getString(R.string.remove_help));
        targets.setVisibility(pkgs.isEmpty() ? View.GONE : View.VISIBLE);
        fillGrid(targets, pkgs, true, clicks);
    }

    private void renderAvailable(List<String> apps) {
        Set<String> kept = new HashSet<>(Repair.userTargets(this));
        List<String> pkgs = new ArrayList<>();
        List<Runnable> clicks = new ArrayList<>();
        for (String pkg : apps) {
            if (pkg.equals(getPackageName()) || kept.contains(pkg)) continue;
            pkgs.add(pkg);
            clicks.add(() -> toggleSelect(pkg));
            if (pkgs.size() >= 80) break;
        }
        fillGrid(available, pkgs, false, clicks);
    }

    private void fillGrid(LinearLayout host, List<String> pkgs, boolean kept, List<Runnable> clicks) {
        host.removeAllViews();
        int columns = getResources().getConfiguration().screenWidthDp < 360 ? 3 : 4;
        LinearLayout row = null;
        for (int i = 0; i < pkgs.size(); i++) {
            if (i % columns == 0) {
                row = new LinearLayout(this);
                row.setBaselineAligned(false);
                host.addView(row, new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
            }
            String pkg = pkgs.get(i);
            row.addView(iconCell(pkg, !kept && selected.contains(pkg), clicks.get(i)));
        }
        if (row != null) {
            while (row.getChildCount() < columns) {
                row.addView(new View(this), new LinearLayout.LayoutParams(0, 0, 1));
            }
        }
    }

    private View iconCell(String pkg, boolean picked, Runnable onClick) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(dp(2), dp(8), dp(2), dp(8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1);
        lp.setMargins(dp(2), dp(2), dp(2), dp(2));
        box.setLayoutParams(lp);
        box.setBackgroundResource(picked ? R.drawable.icon_cell_on : R.drawable.icon_cell);
        String label = AppIcons.label(this, pkg);
        box.setSelected(picked);
        box.setContentDescription(label);
        box.setOnClickListener(v -> onClick.run());

        android.graphics.drawable.Drawable icon = AppIcons.icon(this, pkg);
        View image;
        if (icon != null) {
            ImageView logo = new ImageView(this);
            logo.setImageDrawable(icon);
            image = logo;
        } else {
            TextView initial = new TextView(this);
            initial.setText(label.substring(0, 1).toUpperCase(Locale.ROOT));
            initial.setTextColor(getColor(R.color.accent));
            initial.setTextSize(19);
            initial.setTypeface(Typeface.DEFAULT_BOLD);
            initial.setGravity(Gravity.CENTER);
            initial.setBackgroundResource(R.drawable.bubble_blue);
            image = initial;
        }
        box.addView(image, new LinearLayout.LayoutParams(dp(40), dp(40)));
        TextView caption = new TextView(this);
        caption.setPadding(0, dp(5), 0, 0);
        caption.setSingleLine(true);
        caption.setEllipsize(TextUtils.TruncateAt.END);
        caption.setTextSize(11);
        caption.setTextColor(getColor(picked ? R.color.accent : R.color.ink));
        caption.setGravity(Gravity.CENTER);
        caption.setText(label);
        box.addView(caption);
        return box;
    }

    private void runWork(String pending, Work work) {
        if (!requireTools()) return;
        banner.removeCallbacks(hideBanner);
        banner.setText(pending);
        banner.setVisibility(View.VISIBLE);
        new Thread(() -> {
            String text;
            try {
                int problem = ToolAccess.problemOnWorker(this);
                if (problem != 0) {
                    runOnUiThread(this::refresh);
                    throw new IllegalStateException(getString(problem));
                }
                text = work.run();
            } catch (Throwable t) {
                text = t.getMessage() == null ? t.toString() : t.getMessage();
            }
            String shown = text;
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                showResult(shown);
                paintGuard();
                renderTargets();
                if (appsLoaded) renderAvailable(loadedApps);
            });
        }).start();
    }

    private void showResult(String text) {
        banner.removeCallbacks(hideBanner);
        banner.setText(text);
        banner.setVisibility(View.VISIBLE);
        banner.postDelayed(hideBanner, 4500);
    }

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics()));
    }

    private void runProgress(String title, ProgressWork work) {
        if (!requireTools()) return;
        Dialog dialog = DetailDialog.create(this, title, "0% · Đang chuẩn bị…");
        dialog.setCancelable(false);
        dialog.findViewById(R.id.close).setVisibility(View.GONE);
        TextView label = dialog.findViewById(R.id.dialog_text);
        ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        bar.setProgress(0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(10);
        ((LinearLayout) dialog.findViewById(R.id.details)).addView(bar, lp);
        dialog.show();

        java.util.function.BiConsumer<Integer, String> update = (pct, step) -> runOnUiThread(() -> {
            if (isDestroyed() || !dialog.isShowing()) return;
            int clamped = Math.max(0, Math.min(100, pct));
            bar.setProgress(clamped);
            label.setText(clamped + "% · " + step);
        });

        new Thread(() -> {
            String text;
            try {
                int problem = ToolAccess.problemOnWorker(this);
                if (problem != 0) {
                    runOnUiThread(this::refresh);
                    throw new IllegalStateException(getString(problem));
                }
                text = work.run(update);
            } catch (Throwable t) {
                text = t.getMessage() == null ? t.toString() : t.getMessage();
                // The Xiaomi picker can still be covering the in-app error banner.
                String error = text;
                runOnUiThread(() -> {
                    if (dialog.isShowing() && !dialog.getWindow().getDecorView().hasWindowFocus()) {
                        Toast.makeText(this, error, Toast.LENGTH_LONG).show();
                    }
                });
            }
            String shown = text;
            runOnUiThread(() -> {
                if (dialog.isShowing()) dialog.dismiss();
                if (isDestroyed()) return;
                if (!shown.isEmpty()) showResult(shown);
                paintGuard();
                renderTargets();
                if (appsLoaded) renderAvailable(loadedApps);
            });
        }).start();
    }

    private interface Work {
        String run() throws Exception;
    }

    private interface ProgressWork {
        String run(java.util.function.BiConsumer<Integer, String> progress) throws Exception;
    }
}
