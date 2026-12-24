package vn.romfix.app;

public class FixRulesCheck {
    public static void main(String[] args) {
        check(FixRules.validPairCode("012345"), "keep leading zero in pairing code");
        check(!FixRules.validPairCode("12345") && !FixRules.validPairCode("12 3456"), "invalid pairing codes");
        check(FixRules.localPort("37159") == 37159, "manual local port");
        check(FixRules.localPort("0") < 0 && FixRules.localPort("65536") < 0, "port range");
        check(FixRules.localPort("10.0.0.2:37159") < 0, "no remote hosts");
        check(FixRules.validPkg("com.zing.zalo"), "zalo should be valid");
        check(FixRules.validPkg("org.telegram.messenger"), "telegram should be valid");
        check(!FixRules.validPkg("bad;rm"), "injected package must be rejected");
        check(!FixRules.validPkg("../x"), "path must be rejected");
        check(!FixRules.validPkg("nope"), "single segment must be rejected");

        eq(FixRules.appendUnique("", "com.google.android.gms", ","),
                "com.google.android.gms", "empty millet list");
        eq(FixRules.appendUnique("a.b,com.google.android.gms", "com.google.android.gms", ","),
                "a.b,com.google.android.gms", "duplicate millet entry");
        eq(FixRules.appendUnique("a.b", "com.google.android.gms", ","),
                "a.b,com.google.android.gms", "append millet entry");
        eq(FixRules.appendUnique("null", "com.google.android.gms", ","),
                "com.google.android.gms", "null millet list");

        eq(FixRules.oem("Xiaomi", "Xiaomi", "V816", "", ""), "xiaomi", "xiaomi brand");
        eq(FixRules.oem("Redmi", "Xiaomi", "OS2", "", ""), "xiaomi", "Redmi HyperOS");
        eq(FixRules.oem("POCO", "", "", "", ""), "xiaomi", "POCO family");
        eq(FixRules.oem("realme", "OPPO", "", "14", ""), "coloros", "realme OPlus");
        eq(FixRules.oem("OnePlus", "", "", "", ""), "coloros", "OnePlus");
        eq(FixRules.oem("iQOO", "vivo", "", "", "15"), "originos", "iQOO");
        eq(FixRules.oem("HONOR", "", "", "", ""), "huawei", "Honor");
        eq(FixRules.oem("Google", "Google", "", "", ""), "generic", "Pixel");
        eq(FixRules.oem("Samsung", "samsung", "", "", ""), "generic", "Samsung");
        eq(FixRules.oem("Xiaomi", "Xiaomi", "", "15", ""), "coloros", "ROM overrides brand");
        eq(FixRules.oem("generic", "unknown", "", "", ""), "generic", "generic brand");

        check(FixRules.validLocalId("dcb24ebe-e202-3a59-bc98-939232b90f04"), "theme id");
        check(!FixRules.validLocalId("theme;reboot"), "injected theme id");
        String theme = "dcb24ebe-e202-3a59-bc98-939232b90f04";
        eq(FixRules.themeDetailUri(theme), "ViewLocalResource://view.local.resource#" + theme, "open theme details");
        check(FixRules.themeDetailCmd(theme).contains("--es REQUEST_RESOURCE_CODE theme"), "theme detail passes resource code");
        check(FixRules.sameTheme(123, "abc", 123, "ABC"), "reuse an imported package");
        check(!FixRules.sameTheme(123, "abc", 123, "def"), "different theme with the same size");
        check(!FixRules.sameTheme(123, "abc", 456, ""), "old import size mismatch");
        check(FixRules.sameTheme(123, "abc", 123, ""), "older metadata without hash");
        check(FixRules.validMtzPath("/sdcard/Download/HyperVN_OS4_VietHoa.mtz"), "mtz path");
        check(!FixRules.validMtzPath("/sdcard/Download/../x.mtz"), "mtz traversal");
        check(!FixRules.validMtzPath("/data/local/tmp/x.mtz"), "mtz outside sdcard");
        check(FixRules.vietTheme("Việt Hóa Tiêu Chuẩn"), "vietnamese theme title");
        check(FixRules.vietTheme("HyperVN Viet Hoa OS4"), "hypervn title");
        check(FixRules.vietTheme("Vietnamese Lemon bluery"), "vietnamese description");
        check(!FixRules.vietTheme("Leica Vibrant"), "plain theme title");

        String xml = "<title>Lemon bluery</title>"
                + "<author locale=\"vi_VN\"><![CDATA[MISANS]]></author>"
                + "<description locale=\"vi_VN\"><![CDATA[Theme Lemon bluery đã Việt hóa]]></description>";
        eq(FixRules.themeTitle(xml), "Lemon bluery", "theme title");
        eq(FixRules.themeViDescription(xml), "Theme Lemon bluery đã Việt hóa", "vi description skips author");
        check(FixRules.themePlatform("<theme><uiVersion>15</uiVersion></theme>") == 15, "theme uiVersion");
        check(FixRules.themePlatform("<theme/>") == 17, "default theme platform");
        eq(FixRules.mtzResourceCode("com.android.systemui"), "statusbar", "map systemui to statusbar");
        eq(FixRules.mtzResourceCode("com.miui.home"), "launcher", "map home to launcher");
        eq(FixRules.mtzResourceCode("lockscreen"), "lockstyle", "map lockscreen to lockstyle");
        eq(FixRules.mtzResourceCode("wallpaper/default_wallpaper.jpg"), "wallpaper", "map wallpaper");
        eq(FixRules.mtzResourceCode("wallpaper/default_lock_wallpaper.jpg"), "lockscreen", "map lock wallpaper");
        eq(FixRules.mtzResourceCode("com.android.settings"), "com.android.settings", "keep settings module");
        eq(FixRules.mtzResourceCode("preview/cover.jpg"), "", "skip preview path");
        eq(FixRules.mtzResourceCode("../evil"), "", "reject traversal entry");
        eq(FixRules.themePart("wallpaper/default_wallpaper.jpg"), "Hình nền", "wallpaper part");
        eq(FixRules.themePart("com.android.settings"), "Cài đặt", "settings part");
        eq(FixRules.themePart("icons"), "Biểu tượng", "icons part");
        eq(FixRules.themePart("com.android.mms"), "Tin nhắn", "mms part");
        check(FixRules.percent(4300, 4610) == 93, "battery health percent");
        check(FixRules.percent(4300000, 4610000) == 93, "battery health micro units");
        check(FixRules.percent(-1, 4610) == -1, "missing battery capacity");
        check(FixRules.parseLong(" 128 ") == 128, "cycle count");
        check(FixRules.parseLong("nope") == -1, "bad cycle count");
        eq(FixRules.shortText("Đang giữ thông báo nền"), "Đang gi…", "island chip stays short");
        eq(FixRules.shortText("Alo  \n  bạn"), "Alo bạn", "collapse whitespace in island chip");
        eq(FixRules.islandChip("Lan", "Zalo"), "Zalo", "compact chip shows app name instead of sender");
        eq(FixRules.islandChip("Lan", "Messenger"), "Messeng…", "long app name trims cleanly");
        eq(FixRules.islandChip("Nguyễn Văn An", "Zalo"), "Zalo", "long title shows app name");
        eq(FixRules.islandChip("Biến động số dư", "MB Bank"), "MB Bank", "compact app name stays intact");
        eq(FixRules.islandChip("Thử đảo", ""), "Thử đảo", "empty app name falls back to title");
        String island = FixRules.islandParam("Thông báo thử", "Đang \"giữ\"", FixRules.ISLAND_MS);
        check(FixRules.islandRemaining(1000, 3000) == 3000, "only the remaining time after reconnect");
        check(FixRules.islandRemaining(1000, 6000) == 0, "expired notification");
        check(FixRules.islandRemaining(1000, 60000) == 0, "do not replay old notices");
        check(FixRules.islandRemaining(1001, 1000) == 0, "ignore invalid clock");
        check(FixRules.islandParam("Test", "Tin", 1100).contains("\"islandTimeout\":2"), "native timeout");
        check(island.contains("\"param_island\""), "island payload");
        check(!island.contains("\"aodTitle\""), "no mirrored message on always-on display");
        String compact = FixRules.islandParam("Nguyễn Văn An", "Alo bạn ơi", "Zalo", FixRules.ISLAND_MS);
        check(compact.contains("\"textInfo\":{\"title\":\"Zalo\",\"content\":\"\""), "compact single-line Spotify-style chip");
        check(compact.contains("\"iconTextInfo\":{\"title\":\"Nguyễn Văn An\",\"content\":\"Alo bạn ơi\""), "expanded card keeps full text");
        check(compact.endsWith("\"animIconInfo\":{\"type\":0,\"src\":\"miui.focus.pic_app\"}}}}"),
                "expanded card has one leading app icon and no trailing picture");
        check(island.contains("Đang \\\"giữ\\\""), "island text is escaped");
        check(island.contains("\"islandFirstFloat\":false"), "first show stays on the island");
        check(island.contains("\"enableFloat\":false"), "updates do not open the bubble");
        check(island.contains("\"filterWhenNoPermission\":true"), "avoid a duplicate ordinary notification");
        eq(FixRules.shortText("123456😀!"), "123456😀!", "keep short emoji intact");
        eq(FixRules.shortText("123456😀!!"), "123456😀…", "do not split emoji");
        eq(FixRules.json("a\tb\nc"), "a b c", "control characters cannot break island JSON");
        check(island.contains("\"islandTimeout\":5"), "island chip ends after five seconds");
        String self = "vn.romfix.app";
        check(FixRules.mirrorApp("org.telegram.messenger", self, 0x10, null), "chat notice");
        check(FixRules.mirrorApp("com.example.calendar", self, 0, null), "app outside guard list");
        var selected = java.util.Set.of("com.zing.zalo");
        check(FixRules.mirrorApp("com.zing.zalo", self, 0, selected), "selected app");
        check(!FixRules.mirrorApp("com.facebook.katana", self, 0, selected), "unselected app");
        check(!FixRules.mirrorApp("com.zing.zalo", self, 0, java.util.Set.of()), "empty selection");
        check(!FixRules.mirrorApp("com.zing.zalo", self, 0x200, selected), "selected app still skips summaries");
        check(!FixRules.mirrorApp("android", self, 0, null), "skip Android system notice");
        check(!FixRules.mirrorApp("com.android.systemui", self, 0, null), "skip SystemUI notice");
        check(!FixRules.mirrorApp("com.example.music", self, 0x40, null), "skip foreground service");
        check(!FixRules.mirrorApp("com.example.download", self, 2, null), "skip ongoing event");
        check(!FixRules.mirrorApp("com.milink.service", self, 0x20, null), "skip no-clear service");
        check(!FixRules.mirrorApp(self, self, 0, null), "never mirror the island itself");
        check(!FixRules.mirrorApp("android", self, 2, java.util.Set.of("android")), "avoid overlay feedback");
        check(!FixRules.mirrorApp("org.telegram.messenger", self, 0x200, null), "skip group duplicates");

        check(FixRules.isNewerVersion("1.1", "v1.2"), "newer minor version");
        check(FixRules.isNewerVersion("1.2", "v1.10"), "numeric segment comparison");
        check(FixRules.isNewerVersion("1.2", "1.2.1"), "newer patch version");
        check(!FixRules.isNewerVersion("1.2", "v1.2.0"), "trailing zero is same version");
        check(!FixRules.isNewerVersion("1.2", "v1.1"), "older version");
        check(!FixRules.isNewerVersion("1.2", "v1.3-beta"), "ignore non-release tag format");
        check(!FixRules.isNewerVersion(null, "v1.2") && !FixRules.isNewerVersion("1.1", ""), "missing versions");
        check(FixRules.validUpdateUrl("https://github.com/dinh0107/TienIchRoom/releases/download/v1.2/TienIchROM-1.2.apk"), "valid apk url");
        check(!FixRules.validUpdateUrl("https://evil.example/TienIchROM.apk"), "reject untrusted update host");
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static void eq(String got, String want, String message) {
        if (!want.equals(got)) throw new AssertionError(message + ": " + got);
    }
}
