package vn.romfix.app;

import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class FixRules {
    private FixRules() {}

    static int localPort(String raw) {
        if (raw == null || !raw.matches("[0-9]{1,5}")) return -1;
        int value = Integer.parseInt(raw);
        return value > 0 && value <= 65535 ? value : -1;
    }

    static boolean validPairCode(String code) {
        return code != null && code.matches("[0-9]{6}");
    }

    static boolean validPkg(String pkg) {
        return pkg != null && pkg.matches("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+$");
    }

    static boolean validLocalId(String id) {
        return id != null && id.matches("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$");
    }

    static String themeDetailUri(String id) {
        if (!validLocalId(id)) throw new IllegalArgumentException("Mã chủ đề không hợp lệ.");
        return "ViewLocalResource://view.local.resource#" + id;
    }

    static String themeDetailCmd(String id) {
        return "am start -W -a android.intent.action.VIEW -p com.android.thememanager"
                + " -d '" + themeDetailUri(id) + "' --es REQUEST_RESOURCE_CODE theme";
    }

    static boolean sameTheme(long size, String hash, long importedSize, String importedHash) {
        if (size <= 0 || size != importedSize) return false;
        // Older Themes versions may omit the archive checksum.
        return importedHash.isEmpty() || hash.equalsIgnoreCase(importedHash);
    }

    static boolean validMtzPath(String path) {
        return path != null
                && path.startsWith("/sdcard/")
                && path.endsWith(".mtz")
                && !path.contains("..")
                && path.matches("^/sdcard/[A-Za-z0-9_./ -]+\\.mtz$");
    }

    static String themeTitle(String xml) {
        return xmlTag(xml, "title");
    }

    static String themeAuthor(String xml) {
        return xmlTag(xml, "author");
    }

    static String themeDesigner(String xml) {
        return xmlTag(xml, "designer");
    }

    static String themeVersion(String xml) {
        String v = xmlTag(xml, "version");
        return v.isEmpty() ? "1" : v;
    }

    static int themePlatform(String xml) {
        String raw = xmlTag(xml, "platform");
        if (raw.isEmpty()) raw = xmlTag(xml, "uiVersion");
        long n = parseLong(raw);
        return n > 0 && n < 100 ? (int) n : 17;
    }

    static String themeAdapter(String xml) {
        return xmlTag(xml, "miuiAdapterVersion");
    }

    static String mtzResourceCode(String entryName) {
        if (entryName == null || entryName.isEmpty() || entryName.contains("..")) return "";
        if (entryName.equals("com.android.contacts")) return "contact";
        if (entryName.equals("com.android.mms")) return "mms";
        if (entryName.equals("com.android.systemui")) return "statusbar";
        if (entryName.equals("com.miui.home")) return "launcher";
        if (entryName.equals("framework-res")) return "framework";
        if (entryName.equals("lockscreen")) return "lockstyle";
        if (entryName.equals("boots/bootanimation.zip")) return "bootanimation";
        if (entryName.equals("boots/bootaudio.mp3")) return "bootaudio";
        if (entryName.equals("fonts/Roboto-Regular.ttf")) return "fonts";
        if (entryName.equals("fonts/DroidSansFallback.ttf")) return "fonts_fallback";
        if (entryName.startsWith("wallpaper/default_wallpaper.")) return "wallpaper";
        if (entryName.startsWith("wallpaper/default_lock_wallpaper.")) return "lockscreen";
        if (entryName.contains("/")) return "";
        if (entryName.equals("description.xml") || entryName.equals("plugin-config.xml")
                || entryName.equals("compatibility.xml")) {
            return "";
        }
        return entryName.matches("^[A-Za-z0-9][A-Za-z0-9._-]*$") ? entryName : "";
    }

    static String themeViDescription(String xml) {
        if (xml == null) return "";
        Matcher m = Pattern.compile("<description locale=\"vi_VN\"><!\\[CDATA\\[(.*?)\\]\\]>").matcher(xml);
        if (m.find()) return m.group(1).trim();
        return xmlTag(xml, "description");
    }

    static String themePart(String name) {
        if (name == null || name.isEmpty()) return "";
        if (name.startsWith("wallpaper/")) return "Hình nền";
        if (name.equals("icons")) return "Biểu tượng";
        if (name.equals("lockscreen")) return "Màn hình khóa";
        if (name.equals("statusbar") || name.equals("com.android.systemui")
                || name.equals("miui.systemui.plugin")) {
            return "Thanh trạng thái";
        }
        if (name.equals("com.android.settings")) return "Cài đặt";
        if (name.equals("com.miui.home")) return "Màn hình chính";
        if (name.equals("com.android.thememanager")) return "Chủ đề";
        if (name.equals("clock_2x4")) return "Đồng hồ";
        if (name.equals("com.android.calendar")) return "Lịch";
        if (name.equals("com.android.mms")) return "Tin nhắn";
        if (name.equals("com.android.permissioncontroller")) return "Quyền";
        if (name.equals("com.android.phone")) return "Điện thoại";
        if (name.equals("com.android.quicksearchbox")) return "Tìm kiếm";
        if (name.equals("com.miui.gallery")) return "Thư viện";
        if (name.equals("com.miui.securitycenter") || name.equals("com.lbe.security.miui")) return "Bảo mật";
        if (name.equals("com.miui.packageinstaller")) return "Trình cài đặt";
        if (name.equals("com.miui.weather2")) return "Thời tiết";
        if (name.equals("com.miui.screenrecorder")) return "Ghi màn hình";
        if (name.equals("com.android.deskclock")) return "Đồng hồ";
        if (name.equals("com.android.contacts")) return "Danh bạ";
        if (name.equals("com.miui.notes")) return "Ghi chú";
        if (name.equals("com.miui.calculator")) return "Máy tính";
        return name;
    }

    private static String xmlTag(String xml, String name) {
        if (xml == null) return "";
        Matcher m = Pattern.compile("<" + name + ">(.*?)</" + name + ">", Pattern.DOTALL).matcher(xml);
        if (!m.find()) return "";
        return m.group(1).replace("<![CDATA[", "").replace("]]>", "").replace("&amp;", "&").trim();
    }

    static boolean vietTheme(String text) {
        if (text == null) return false;
        String hay = text.toLowerCase();
        return hay.contains("việt") || hay.contains("viet") || hay.contains("vietnamese")
                || hay.contains("vn fixer") || hay.contains("hypervn") || hay.contains("tiếng việt");
    }

    static int percent(long part, long whole) {
        if (part <= 0 || whole <= 0) return -1;
        if (part > 10000 && whole < 10000) part /= 1000;
        if (whole > 10000 && part < 10000) whole /= 1000;
        long value = Math.round(part * 100.0 / whole);
        if (value > 100) value = 100;
        return (int) value;
    }

    static boolean mirrorApp(String pkg, String self, int flags, Set<String> selected) {
        if (pkg == null || pkg.isEmpty() || pkg.equals(self)) return false;
        if ("android".equals(pkg) || "com.android.systemui".equals(pkg)) return false;
        if (selected != null && !selected.contains(pkg)) return false;
        // Skip ongoing/foreground/no-clear system services and group summaries.
        return (flags & (0x2 | 0x20 | 0x40 | 0x200)) == 0;
    }

    static final long ISLAND_MS = 5000;

    static long islandRemaining(long postedAt, long now) {
        if (postedAt <= 0 || postedAt > now) return 0;
        return Math.max(0, ISLAND_MS - (now - postedAt));
    }

    static String islandParam(String title, String text, long durationMs) {
        return islandParam(title, text, shortText(text == null || text.isEmpty() ? title : text), durationMs);
    }

    static String islandParam(String title, String text, String chipText, long durationMs) {
        String safeTitle = json(title);
        String safeText = json(text);
        String chip = json(shortText(chipText == null || chipText.isEmpty() ? title : chipText));
        // The native timeout uses minutes. Only islandTimeout uses seconds.
        return "{\"param_v2\":{\"protocol\":1,\"business\":\"vn_rom_fix\",\"islandFirstFloat\":false,"
                + "\"enableFloat\":false,\"updatable\":false,\"filterWhenNoPermission\":true"
                + ",\"ticker\":\"" + chip + "\","
                + "\"param_island\":{\"islandProperty\":1,\"islandTimeout\":" + (durationMs + 999) / 1000
                + ",\"bigIslandArea\":{\"imageTextInfoLeft\":{\"type\":1,\"picInfo\":{\"type\":1,\"pic\":\"miui.focus.pic_app\"},"
                + "\"textInfo\":{\"title\":\"" + chip + "\",\"content\":\"\",\"useHighLight\":false}}},"
                + "\"smallIslandArea\":{\"picInfo\":{\"type\":1,\"pic\":\"miui.focus.pic_app\"}}},"
                + "\"iconTextInfo\":{\"title\":\"" + safeTitle + "\",\"content\":\"" + safeText + "\","
                + "\"animIconInfo\":{\"type\":0,\"src\":\"miui.focus.pic_app\"}}}}";
    }

    static String islandChip(String title, String appLabel) {
        String cleanTitle = shortText(title);
        if (!cleanTitle.isEmpty() && !cleanTitle.endsWith("…")) return cleanTitle;
        String cleanApp = shortText(appLabel);
        if (!cleanApp.isEmpty() && !cleanApp.endsWith("…")) return cleanApp;
        return cleanTitle.isEmpty() ? cleanApp : cleanTitle;
    }

    static String shortText(String text) {
        if (text == null) return "";
        String one = text.replaceAll("\\s+", " ").trim();
        if (one.codePointCount(0, one.length()) <= 8) return one;
        return one.substring(0, one.offsetByCodePoints(0, 7)).trim() + "…";
    }

    static String json(String text) {
        if (text == null) return "";
        StringBuilder out = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '"' || c == '\\') out.append('\\');
            out.append(c < 0x20 ? ' ' : c);
        }
        return out.toString();
    }

    static long parseLong(String value) {
        if (value == null) return -1;
        try {
            return Long.parseLong(value.trim());
        } catch (Exception e) {
            return -1;
        }
    }

    static String appendUnique(String list, String item, String sep) {
        if (item == null || item.isEmpty()) return list == null ? "" : list;
        if (list == null || list.isEmpty() || "null".equals(list)) return item;
        String wrapped = sep + list + sep;
        if (wrapped.contains(sep + item + sep)) return list;
        return list + sep + item;
    }

    static String oem(String brand, String maker, String miui, String oplus, String vivo) {
        // A custom ROM can run on another manufacturer's hardware.
        if (notEmpty(miui)) return "xiaomi";
        if (notEmpty(oplus)) return "coloros";
        if (notEmpty(vivo)) return "originos";
        String hay = ((brand == null ? "" : brand) + " " + (maker == null ? "" : maker))
                .toLowerCase(java.util.Locale.ROOT);
        if (containsAny(hay, "xiaomi", "redmi", "poco", "blackshark")) return "xiaomi";
        if (containsAny(hay, "oppo", "oneplus", "realme", "oplus")) return "coloros";
        if (containsAny(hay, "vivo", "iqoo")) return "originos";
        if (containsAny(hay, "huawei", "honor")) return "huawei";
        return "generic";
    }

    static boolean isNewerVersion(String current, String latest) {
        int[] cur = parseVersion(current);
        int[] nxt = parseVersion(latest);
        if (cur == null || nxt == null) return false;
        int len = Math.max(cur.length, nxt.length);
        for (int i = 0; i < len; i++) {
            int a = i < cur.length ? cur[i] : 0;
            int b = i < nxt.length ? nxt[i] : 0;
            if (b != a) return b > a;
        }
        return false;
    }

    private static int[] parseVersion(String raw) {
        if (raw == null) return null;
        String clean = raw.trim();
        if (clean.startsWith("v") || clean.startsWith("V")) clean = clean.substring(1);
        if (!clean.matches("[0-9]+(\\.[0-9]+)*")) return null;
        String[] parts = clean.split("\\.");
        int[] nums = new int[parts.length];
        try {
            for (int i = 0; i < parts.length; i++) nums[i] = Integer.parseInt(parts[i]);
        } catch (NumberFormatException e) {
            return null;
        }
        return nums;
    }

    static boolean validUpdateUrl(String url) {
        return url != null && url.startsWith("https://github.com/dinh0107/TienIchRoom/");
    }

    private static boolean containsAny(String hay, String... needles) {
        for (String n : needles) if (hay.contains(n)) return true;
        return false;
    }

    private static boolean notEmpty(String s) {
        return s != null && !s.isEmpty() && !"null".equals(s);
    }
}
