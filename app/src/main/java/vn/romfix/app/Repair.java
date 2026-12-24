package vn.romfix.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.os.Build;
import android.os.LocaleList;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.BiConsumer;

final class Repair {
    static final String PREFS = "vn_rom_fix";
    static final String KEY_TARGETS = "targets";
    static final String KEY_GUARD = "guard";
    static final String KEY_ISLAND = "island";
    private static final String KEY_ISLAND_APPS = "island_apps";
    private static final String KEY_VI_LOCALE = "vi_locale";
    static final String GMS = "com.google.android.gms";
    static final String GSF = "com.google.android.gsf";
    static final String VENDING = "com.android.vending";
    static final String LOCALE = "vi-VN";

    private Repair() {}

    static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static List<String> targets(Context context) {
        LinkedHashSet<String> out = new LinkedHashSet<>();
        if (installed(GMS)) out.add(GMS);
        if (installed(GSF)) out.add(GSF);
        if (installed(VENDING)) out.add(VENDING);
        String raw = prefs(context).getString(KEY_TARGETS, defaultTargets());
        for (String pkg : raw.split("\n")) {
            pkg = pkg.trim();
            if (!GMS.equals(pkg) && FixRules.validPkg(pkg)) out.add(pkg);
        }
        return new ArrayList<>(out);
    }

    static void addTarget(Context context, String pkg) {
        if (!FixRules.validPkg(pkg) || !installed(pkg)) {
            throw new IllegalArgumentException("Package không hợp lệ hoặc chưa cài");
        }
        LinkedHashSet<String> set = new LinkedHashSet<>(userTargets(context));
        set.add(pkg);
        saveUserTargets(context, set);
    }

    static void removeTarget(Context context, String pkg) {
        if (!FixRules.validPkg(pkg)) return;
        LinkedHashSet<String> set = new LinkedHashSet<>(userTargets(context));
        set.remove(pkg);
        saveUserTargets(context, set);
    }

    static String googleSummary() {
        if (!installed(GMS)) return "Không tìm thấy Google Play services";
        String state = stopped(GMS) ? "Đã buộc dừng" : "Đang hoạt động";
        return state + (whitelisted(GMS) ? " · Không hạn chế pin" : " · Đang tối ưu pin");
    }

    static String status(Context context) {
        StringBuilder sb = new StringBuilder();
        String brand = prop("ro.product.brand");
        String model = prop("ro.product.model");
        sb.append(brand).append(' ').append(model)
                .append(" · Android ").append(prop("ro.build.version.release")).append('\n');
        String locales = setting("system", "system_locales");
        String persist = prop("persist.sys.locale");
        boolean vi = (locales + " " + persist).toLowerCase(Locale.US).contains("vi");
        sb.append(vi ? "Ngôn ngữ: tiếng Việt\n" : "Ngôn ngữ: chưa phải tiếng Việt\n");
        if (installed(GMS)) {
            sb.append(stopped(GMS) ? "Google Play services đang bị buộc dừng\n"
                    : "Google Play services đang chạy\n");
            sb.append(whitelisted(GMS) ? "Đã bỏ tối ưu pin cho Google\n"
                    : "Google vẫn bị tối ưu pin\n");
        } else {
            sb.append("Máy không có Google Play services\n");
        }
        sb.append("Đang bảo vệ ").append(targets(context).size()).append(" app");
        return sb.toString().trim();
    }

    static String applyLocale(Context context) {
        return applyLocale(context, null);
    }

    static String applyLocale(Context context, BiConsumer<Integer, String> progress) {
        StringBuilder log = new StringBuilder();
        if (progress != null) progress.accept(5, "Đang đổi ngôn ngữ hệ thống…");
        String putOut = ShizukuShell.runQuiet("settings put system system_locales " + LOCALE + ",en-US 2>&1");

        String pkg = context.getPackageName();
        String grantOut = ShizukuShell.runQuiet("pm grant " + pkg + " android.permission.CHANGE_CONFIGURATION 2>&1");
        ShizukuShell.runQuiet("cmd appops set " + pkg + " WRITE_SETTINGS allow");
        int sdk = parseInt(prop("ro.build.version.sdk"));
        if (sdk >= 36) {
            ShizukuShell.runQuiet("cmd locale set-device-locale " + LOCALE + " 2>&1");
        }
        boolean sysOk = false;
        try {
            applyPersistentLocale();
            sysOk = true;
            prefs(context).edit().putBoolean(KEY_VI_LOCALE, true).apply();
            log.append("Đã đổi ngôn ngữ máy sang tiếng Việt.\n");
        } catch (Throwable t) {
            String err = putOut + " " + grantOut + " " + t.getMessage();
            if ("xiaomi".equals(oem()) && (err.contains("SecurityException")
                    || err.contains("WRITE_SETTINGS") || err.contains("CHANGE_CONFIGURATION"))) {
                log.append("Chưa đổi được ngôn ngữ toàn hệ thống: hãy bật \"Gỡ lỗi USB (Cài đặt bảo mật)\" trong Tùy chọn nhà phát triển rồi bấm lại.\n");
            } else {
                log.append("Không đổi được ngôn ngữ máy: ").append(t.getMessage()).append('\n');
            }
        }

        if (sdk >= 33) {
            List<String> apps = localePackages();
            int total = Math.max(1, apps.size());
            int ok = 0;
            for (int i = 0; i < apps.size(); i++) {
                String app = apps.get(i);
                if (app.equals(pkg)) continue;
                String result = ShizukuShell.runQuiet(
                        "cmd locale set-app-locales " + app + " --user 0 --locales " + LOCALE);
                if (result.isEmpty() || !result.toLowerCase(Locale.US).contains("error")) ok++;
                if (progress != null && (i % 5 == 0 || i == apps.size() - 1)) {
                    int pct = 10 + (int) ((i + 1) * 85L / total);
                    progress.accept(pct, "Đang Việt hóa ứng dụng (" + (i + 1) + "/" + total + ")…");
                }
            }
            log.append("Đã đặt tiếng Việt cho ").append(ok).append(" app.\n");
        }
        if (progress != null) progress.accept(100, "Hoàn tất.");
        log.append(sysOk
                ? "Xong. Khởi động lại máy nếu giao diện chưa đổi."
                : "Ứng dụng đã đặt tiếng Việt; bật \"Gỡ lỗi USB (Cài đặt bảo mật)\" rồi bấm lại để đổi nốt ngôn ngữ toàn hệ thống.");
        return log.toString().trim();
    }

    static void restoreLocale(Context context) {
        if (!prefs(context).getBoolean(KEY_VI_LOCALE, false)) return;
        if (context.checkSelfPermission("android.permission.CHANGE_CONFIGURATION")
                != PackageManager.PERMISSION_GRANTED) return;
        if ("vi".equalsIgnoreCase(Locale.getDefault().getLanguage())) return;
        try {
            applyPersistentLocale();
        } catch (Throwable ignored) {
        }
    }

    static String repairNotify(Context context) {
        return repairNotify(context, null);
    }

    static String repairNotify(Context context, BiConsumer<Integer, String> progress) {
        StringBuilder log = new StringBuilder();
        String oem = oem();
        log.append("Sửa thông báo trên ROM ").append(oem).append('\n');
        if (progress != null) progress.accept(10, "Đang tối ưu cài đặt ROM " + oem + "…");
        List<String> list = targets(context);
        if ("xiaomi".equals(oem)) log.append(fixXiaomi(context, list));
        if ("coloros".equals(oem) && list.contains(GMS)) log.append(fixColoros());

        String self = context.getPackageName();
        ShizukuShell.runQuiet("dumpsys deviceidle whitelist +" + self);
        ShizukuShell.runQuiet("cmd deviceidle whitelist +" + self);
        if (Build.VERSION.SDK_INT >= 33) {
            ShizukuShell.runQuiet("pm grant " + self + " android.permission.POST_NOTIFICATIONS");
        }
        if (IslandNotify.supported(context)) {
            ShizukuShell.runQuiet("pm grant " + self + " android.permission.POST_PROMOTED_NOTIFICATIONS");
            ShizukuShell.runQuiet("cmd appops set " + self + " POST_PROMOTED_NOTIFICATIONS allow");
        }
        // Listener access belongs to the island setup. Repair must respect a revoked grant.
        int total = Math.max(1, list.size());
        for (int i = 0; i < list.size(); i++) {
            String pkg = list.get(i);
            if (progress != null) {
                int pct = 20 + (int) ((i + 1) * 70L / total);
                progress.accept(pct, "Đang sửa " + AppIcons.label(context, pkg) + " (" + (i + 1) + "/" + total + ")…");
            }
            log.append(fixOne(pkg));
        }
        if (list.contains(GMS)) {
            if (progress != null) progress.accept(95, "Đang đánh thức kênh đẩy Google…");
            ShizukuShell.runQuiet("am broadcast -a com.google.android.intent.action.GCM_RECONNECT");
            ShizukuShell.runQuiet("am broadcast -a com.google.android.intent.action.MCS_HEARTBEAT");
            ShizukuShell.runQuiet("am broadcast -a com.google.android.intent.action.GTALK_HEARTBEAT");
            log.append("[o] đã gửi tín hiệu đánh thức kênh đẩy Google\n");
        }
        if (progress != null) progress.accept(100, "Hoàn tất.");
        log.append(status(context));
        return log.toString().trim();
    }

    static List<String> localePackages() {
        LinkedHashSet<String> out = new LinkedHashSet<>(userPackages());
        String raw = ShizukuShell.runQuiet("pm list packages -s");
        for (String line : raw.split("\n")) {
            String pkg = line.startsWith("package:") ? line.substring(8).trim() : line.trim();
            if (FixRules.validPkg(pkg)) out.add(pkg);
        }
        return new ArrayList<>(out);
    }

    static List<String> userPackages() {
        List<String> out = new ArrayList<>();
        String raw = ShizukuShell.runQuiet("pm list packages -3");
        for (String line : raw.split("\n")) {
            String pkg = line.startsWith("package:") ? line.substring(8).trim() : line.trim();
            if (FixRules.validPkg(pkg)) out.add(pkg);
        }
        return out;
    }

    private static String fixXiaomi(Context context, List<String> list) {
        StringBuilder log = new StringBuilder();
        String millet = sanitizePkgList(setting("system", "MILLET_NO_RESTRICT_APP"), ",");
        String next = FixRules.appendUnique(millet, context.getPackageName(), ",");
        for (String pkg : list) next = FixRules.appendUnique(next, pkg, ",");
        if (!next.equals(millet)) {
            String put = ShizukuShell.runQuiet("settings put system MILLET_NO_RESTRICT_APP '" + next + "' 2>&1");
            if (put.contains("SecurityException") || !setting("system", "MILLET_NO_RESTRICT_APP").contains(context.getPackageName())) {
                log.append("[!] chưa ghi được MILLET (hãy bật Gỡ lỗi USB - Cài đặt bảo mật)\n");
            } else {
                log.append("[o] đã đưa app bảo vệ vào danh sách không hạn chế của HyperOS\n");
            }
        } else {
            log.append("[o] danh sách không hạn chế đã đủ\n");
        }

        if (list.contains(GMS)) {
            String night = setting("system", "com.miui.game.allowlist");
            String nightNext = FixRules.appendUnique(night, GMS, "_");
            if (!nightNext.equals(night) && nightNext.indexOf('\'') < 0) {
                ShizukuShell.runQuiet("settings put system com.miui.game.allowlist '" + nightNext + "'");
                log.append("[o] đã thêm GMS vào danh sách bảo vệ ban đêm\n");
            }
            ShizukuShell.runQuiet("dumpsys greezer IM GMS disable");
            ShizukuShell.runQuiet("dumpsys greezer LM add " + GMS);
        }

        String self = context.getPackageName();
        ShizukuShell.runQuiet("dumpsys greezer LM add " + self);
        ShizukuShell.runQuiet("cmd appops set " + self + " 10008 allow");
        ShizukuShell.runQuiet("cmd appops set " + self + " 10053 allow");
        for (String pkg : list) {
            ShizukuShell.runQuiet("cmd appops set " + pkg + " 10008 allow");
            ShizukuShell.runQuiet("cmd appops set " + pkg + " 10053 allow");
        }
        if (installed("com.android.deskclock")) {
            String clock = "com.android.deskclock";
            String milletClock = FixRules.appendUnique(next, clock, ",");
            if (!milletClock.equals(next)) {
                ShizukuShell.runQuiet("settings put system MILLET_NO_RESTRICT_APP '" + milletClock + "'");
            }
            ShizukuShell.runQuiet("dumpsys greezer LM add " + clock);
            ShizukuShell.runQuiet("dumpsys deviceidle whitelist +" + clock);
            ShizukuShell.runQuiet("cmd deviceidle whitelist +" + clock);
            for (String op : new String[]{"10008", "10021", "10022", "10053",
                    "SCHEDULE_EXACT_ALARM", "USE_FULL_SCREEN_INTENT", "SYSTEM_ALERT_WINDOW",
                    "RUN_IN_BACKGROUND", "RUN_ANY_IN_BACKGROUND"}) {
                ShizukuShell.runQuiet("cmd appops set " + clock + " " + op + " allow");
            }
            log.append("[o] đã gỡ hạn chế màn hình khóa và nền cho Đồng hồ (báo thức)\n");
        }
        return log.toString();
    }

    private static String fixColoros() {
        String info = setting("secure", "google_restric_info");
        if (info.isEmpty()) return "";
        if (!"0".equals(info)) {
            ShizukuShell.runQuiet("settings put secure google_restric_info 0");
            return "[o] đã tắt hạn chế wakelock GMS của ColorOS\n";
        }
        return "[o] ColorOS không còn hạn chế wakelock GMS\n";
    }

    private static String fixOne(String pkg) {
        if (!FixRules.validPkg(pkg) || !installed(pkg)) return "[!] " + pkg + " chưa cài\n";
        StringBuilder log = new StringBuilder();
        if (stopped(pkg)) {
            ShizukuShell.runQuiet("cmd package unstop --user 0 " + pkg);
            ShizukuShell.runQuiet("cmd package unstop " + pkg);
            log.append(stopped(pkg) ? "[x] " : "[o] ").append(pkg)
                    .append(stopped(pkg) ? ": không gỡ được trạng thái buộc dừng\n"
                            : ": đã gỡ trạng thái buộc dừng\n");
        }
        if (!whitelisted(pkg)) {
            ShizukuShell.runQuiet("dumpsys deviceidle whitelist +" + pkg);
            ShizukuShell.runQuiet("cmd deviceidle whitelist +" + pkg);
            log.append(whitelisted(pkg) ? "[o] " : "[x] ").append(pkg)
                    .append(whitelisted(pkg) ? ": đã bỏ tối ưu pin\n" : ": không bỏ được tối ưu pin\n");
        }
        String bucket = ShizukuShell.runQuiet("am get-standby-bucket " + pkg).trim();
        if (!bucket.equals("5") && !bucket.equals("10")
                && !bucket.equalsIgnoreCase("active")
                && !bucket.equalsIgnoreCase("exempted")) {
            ShizukuShell.runQuiet("am set-standby-bucket " + pkg + " active");
            log.append("[o] ").append(pkg).append(": giữ app ở nhóm active\n");
        }
        ShizukuShell.runQuiet("cmd appops set " + pkg + " RUN_IN_BACKGROUND allow");
        ShizukuShell.runQuiet("cmd appops set " + pkg + " RUN_ANY_IN_BACKGROUND allow");
        if (Build.VERSION.SDK_INT >= 33) {
            ShizukuShell.runQuiet("pm grant " + pkg + " android.permission.POST_NOTIFICATIONS");
        }
        ShizukuShell.runQuiet("cmd appops set " + pkg + " POST_NOTIFICATION allow");
        return log.toString();
    }

    private static void applyPersistentLocale() throws Exception {
        LocaleList locales = new LocaleList(Locale.forLanguageTag(LOCALE), Locale.US);
        Class<?> amClass = Class.forName("android.app.ActivityManager");
        Method getService = amClass.getDeclaredMethod("getService");
        getService.setAccessible(true);
        Object iam = getService.invoke(null);
        Class<?> iamClass = Class.forName("android.app.IActivityManager");
        Configuration config = (Configuration) iamClass.getMethod("getConfiguration").invoke(iam);
        config.setLocales(locales);
        try {
            Configuration.class.getField("userSetLocale").setBoolean(config, true);
        } catch (NoSuchFieldException ignored) {
        }
        try {
            iamClass.getMethod(
                    "updatePersistentConfigurationWithAttribution",
                    Configuration.class, String.class, String.class
            ).invoke(iam, config, "vn.romfix.app", null);
        } catch (NoSuchMethodException missing) {
            iamClass.getMethod("updatePersistentConfiguration", Configuration.class).invoke(iam, config);
        }
    }

    private static String oem() {
        String miui = prop("ro.miui.ui.version.name") + prop("ro.mi.os.version.name");
        String family = FixRules.oem(
                prop("ro.product.brand"),
                prop("ro.product.manufacturer"),
                miui,
                prop("ro.build.version.oplusrom") + prop("ro.build.version.opporom"),
                prop("ro.vivo.os.version"));
        if ("xiaomi".equals(family) && miui.isEmpty() && !installed("com.miui.securitycenter")) return "generic";
        return family;
    }

    private static boolean installed(String pkg) {
        return FixRules.validPkg(pkg) && ShizukuShell.runQuiet("pm path " + pkg).startsWith("package:");
    }

    private static boolean stopped(String pkg) {
        return ShizukuShell.runQuiet("dumpsys package " + pkg).contains("stopped=true");
    }

    private static boolean whitelisted(String pkg) {
        return ShizukuShell.runQuiet("dumpsys deviceidle whitelist").contains(pkg);
    }

    private static String prop(String key) {
        return ShizukuShell.runQuiet("getprop " + key).trim();
    }

    private static String setting(String table, String key) {
        String value = ShizukuShell.runQuiet("settings get " + table + " " + key).trim();
        return "null".equals(value) ? "" : value;
    }

    private static String sanitizePkgList(String list, String sep) {
        if (list == null || list.isEmpty() || "null".equals(list)) return "";
        StringBuilder sb = new StringBuilder();
        for (String part : list.split(java.util.regex.Pattern.quote(sep))) {
            String pkg = part.trim();
            if (!FixRules.validPkg(pkg)) continue;
            if (sb.length() > 0) sb.append(sep);
            sb.append(pkg);
        }
        return sb.toString();
    }

    static boolean islandOn(Context context) {
        return prefs(context).getBoolean(KEY_ISLAND, false);
    }

    // No saved filter keeps all apps enabled, including apps installed later.
    static Set<String> islandApps(Context context) {
        return prefs(context).getStringSet(KEY_ISLAND_APPS, null);
    }

    static void setIslandApps(Context context, Set<String> apps) {
        prefs(context).edit().putStringSet(KEY_ISLAND_APPS, apps).apply();
        NotifyListener.clearIsland(context);
    }

    static void setIsland(Context context, boolean on) {
        prefs(context).edit().putBoolean(KEY_ISLAND, on).apply();
        NotifyListener.clearIsland(context);
    }

    static void prepareIsland(Context context) {
        if (!islandOn(context) || !ShizukuShell.ready()) return;
        String self = context.getPackageName();
        ShizukuShell.runQuiet("dumpsys deviceidle whitelist +" + self);
        ShizukuShell.runQuiet("cmd deviceidle whitelist +" + self);
        ShizukuShell.runQuiet("am set-standby-bucket " + self + " active");
        ShizukuShell.runQuiet("cmd appops set " + self + " RUN_IN_BACKGROUND allow");
        ShizukuShell.runQuiet("cmd appops set " + self + " RUN_ANY_IN_BACKGROUND allow");
        if (IslandNotify.supported(context)) {
            ShizukuShell.runQuiet("cmd appops set " + self + " POST_PROMOTED_NOTIFICATIONS allow");
        }
        if ("xiaomi".equals(oem())) {
            String raw = ShizukuShell.runQuiet("settings get system MILLET_NO_RESTRICT_APP");
            String millet = sanitizePkgList(raw, ",");
            String next = FixRules.appendUnique(millet, self, ",");
            // A failed or partial read must never replace other apps' exemptions.
            if (("null".equals(raw) || (!raw.isEmpty() && raw.equals(millet))) && !next.equals(millet)) {
                ShizukuShell.runQuiet("settings put system MILLET_NO_RESTRICT_APP '" + next + "'");
            }
            ShizukuShell.runQuiet("dumpsys greezer LM add " + self);
            ShizukuShell.runQuiet("cmd appops set " + self + " 10008 allow");
            ShizukuShell.runQuiet("cmd appops set " + self + " 10053 allow");
        }
    }

    static List<String> userTargets(Context context) {
        List<String> out = new ArrayList<>();
        String raw = prefs(context).getString(KEY_TARGETS, defaultTargets());
        for (String pkg : raw.split("\n")) {
            pkg = pkg.trim();
            if (FixRules.validPkg(pkg)) out.add(pkg);
        }
        return out;
    }

    private static void saveUserTargets(Context context, Set<String> set) {
        StringBuilder sb = new StringBuilder();
        for (String pkg : set) {
            if (!FixRules.validPkg(pkg)) continue;
            if (sb.length() > 0) sb.append('\n');
            sb.append(pkg);
        }
        prefs(context).edit().putString(KEY_TARGETS, sb.toString()).apply();
    }

    private static String defaultTargets() {
        return "com.zing.zalo\ncom.facebook.orca\norg.telegram.messenger\n"
                + "com.google.android.gm\ncom.facebook.katana\ncom.instagram.android";
    }

    private static int parseInt(String value) {
        try {
            return Integer.parseInt(value.trim());
        } catch (Exception e) {
            return 0;
        }
    }
}
