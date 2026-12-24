package vn.romfix.app;

import android.app.Activity;
import android.util.Xml;

import org.xmlpull.v1.XmlPullParser;

import java.io.StringReader;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class IslandPopups {
    private static final String KEY = "island_popups_disabled";
    private static final String FOCUS = "dumpsys window | grep 'mCurrentFocus='";
    private static final Pattern BOUNDS = Pattern.compile("\\[(\\d+),(\\d+)\\]\\[(\\d+),(\\d+)\\]");
    private static final Pattern SETTINGS = Pattern.compile(
            "mCurrentFocus=Window\\{([a-f0-9]+) u0 com\\.android\\.settings/[^ ]*AppNotificationSettingsActivity\\}");

    private IslandPopups() {}

    static Set<String> changed(Activity activity) {
        return Repair.prefs(activity).getStringSet(KEY, Collections.emptySet());
    }

    // Only run from the visible confirmation dialog. HyperOS CN has no public setFloat command.
    static synchronized String sync(Activity activity) {
        Set<String> disabled = new LinkedHashSet<>(changed(activity));
        Set<String> wanted = new LinkedHashSet<>();
        if (Repair.islandOn(activity)) {
            Set<String> apps = Repair.islandApps(activity);
            if (apps == null) {
                wanted.addAll(Repair.userPackages());
                if (wanted.isEmpty()) return "Không đọc được danh sách ứng dụng.";
                wanted.removeIf(pkg -> activity.getPackageManager().getLaunchIntentForPackage(pkg) == null);
            } else {
                wanted.addAll(apps);
            }
            wanted.remove(activity.getPackageName());
        }
        Set<String> work = new LinkedHashSet<>(disabled);
        work.addAll(wanted);
        int skipped = 0;
        for (String pkg : work) {
            boolean restore = !wanted.contains(pkg);
            if (!restore && disabled.contains(pkg)) continue;
            if (!FixRules.validPkg(pkg) || activity.isDestroyed()) return "Đã dừng đồng bộ.";
            try {
                String current = ShizukuShell.run(FOCUS);
                if (!current.contains(" " + activity.getPackageName() + "/")) {
                    return "Đã dừng đồng bộ vì bạn chuyển màn hình.";
                }
                ShizukuShell.run("am start -W -f 0x18000000 -a android.settings.APP_NOTIFICATION_SETTINGS"
                        + " --es android.provider.extra.APP_PACKAGE " + pkg);
                String window = ShizukuShell.run(FOCUS);
                Matcher match = SETTINGS.matcher(window);
                if (!match.matches()) return "Không mở được cài đặt thông báo của " + pkg;
                String guard = FOCUS + " | grep -Fq 'Window{" + match.group(1) + " u0 com.android.settings/' && ";
                try {
                    String xml = ShizukuShell.run("uiautomator dump /dev/stdout | cat");
                    String tap = popupTap(xml, AppIcons.label(activity, pkg), restore);
                    if (tap == null) {
                        skipped++;
                        continue;
                    }
                    if (!tap.isEmpty()) {
                        ShizukuShell.run(guard + tap);
                        String flag = ShizukuShell.run("sleep 0.4; dumpsys activity service com.android.systemui/.SystemUIService"
                                + " | grep -F ' " + pkg + "='");
                        if (!flag.trim().equals(pkg + (restore ? "=2" : "=1"))) {
                            return "Không xác nhận được cài đặt của " + pkg;
                        }
                    }
                    if (restore) disabled.remove(pkg);
                    else if (!tap.isEmpty()) disabled.add(pkg);
                    Repair.prefs(activity).edit().putStringSet(KEY, disabled).apply();
                } finally {
                    ShizukuShell.run(guard + "input keyevent BACK && sleep 0.6");
                }
            } catch (Exception e) {
                return "Đã dừng ở " + pkg + ". Kiểm tra kết nối và mục Thông báo nổi.";
            }
        }
        return skipped == 0 ? "Đã đồng bộ thông báo nổi." : "Không tìm thấy công tắc cho " + skipped + " ứng dụng.";
    }

    static String popupTap(String xml, String label, boolean enable) throws Exception {
        XmlPullParser parser = Xml.newPullParser();
        parser.setInput(new StringReader(xml));
        boolean app = false;
        String tap = null;
        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            if (parser.getEventType() == XmlPullParser.END_TAG && "hierarchy".equals(parser.getName())) break;
            if (parser.getEventType() != XmlPullParser.START_TAG || !"node".equals(parser.getName())) continue;
            if (!"com.android.settings".equals(parser.getAttributeValue(null, "package"))) return null;
            if ("com.android.settings:id/action_bar_title_expand".equals(parser.getAttributeValue(null, "resource-id"))) {
                app = label.equals(parser.getAttributeValue(null, "text"));
            }
            String desc = parser.getAttributeValue(null, "content-desc");
            if (desc == null || !(desc.startsWith("Thông báo nổi ") || desc.startsWith("Floating notifications ")
                    || desc.startsWith("悬浮通知 "))) continue;
            if (tap != null || !"android.widget.Switch".equals(parser.getAttributeValue(null, "class"))
                    || !"true".equals(parser.getAttributeValue(null, "enabled"))
                    || !"true".equals(parser.getAttributeValue(null, "clickable"))) return null;
            String checked = parser.getAttributeValue(null, "checked");
            if (!"true".equals(checked) && !"false".equals(checked)) return null;
            Matcher bounds = BOUNDS.matcher(parser.getAttributeValue(null, "bounds"));
            if (!bounds.matches()) return null;
            int x = (Integer.parseInt(bounds.group(1)) + Integer.parseInt(bounds.group(3))) / 2;
            int y = (Integer.parseInt(bounds.group(2)) + Integer.parseInt(bounds.group(4))) / 2;
            tap = Boolean.parseBoolean(checked) == enable ? "" : "input tap " + x + " " + y;
        }
        return app ? tap : null;
    }
}
