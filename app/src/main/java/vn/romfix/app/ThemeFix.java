package vn.romfix.app;

import android.content.Context;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

final class ThemeFix {
    private static final String[] ASSETS = {
            "viethoa.mtz", "hypervn.mtz", "lemon.mtz", "lemon_glass.mtz", "kinhlong.mtz"
    };
    private static final String META =
            "/sdcard/Android/data/com.android.thememanager/files/MIUI/theme/.data/meta/theme";
    private static final Pattern BOUNDS = Pattern.compile("\\[(\\d+),(\\d+)\\]\\[(\\d+),(\\d+)\\]");

    private ThemeFix() {}

    static final class Item {
        final String asset;
        final String title;
        final byte[] cover;

        Item(String asset, String title, byte[] cover) {
            this.asset = asset;
            this.title = title;
            this.cover = cover;
        }
    }

    static List<Item> list(Context context) throws Exception {
        List<Item> out = new ArrayList<>();
        for (String asset : ASSETS) {
            Item item = read(context, asset);
            if (item.cover != null) out.add(item);
        }
        return out;
    }

    static String install(Context context, String asset) throws Exception {
        Repair.applyLocale(context);
        String staged = stage(context, asset);
        String id = findImported(sizeOf(staged));
        if (!FixRules.validLocalId(id)) id = importMtz(staged);
        if (!FixRules.validLocalId(id)) throw new IllegalStateException("Chưa nhập được theme");
        apply(id);
        Repair.prefs(context).edit().putString(Repair.KEY_THEME, id).apply();
        ShizukuShell.runQuiet("rm -f " + staged);
        return "Đã cài theme và tiếng Việt.";
    }

    static List<byte[]> previews(Context context, String asset) throws Exception {
        List<String> names = new ArrayList<>();
        List<byte[]> images = new ArrayList<>();
        try (ZipInputStream zip = new ZipInputStream(context.getAssets().open(asset))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                String name = entry.getName();
                if (!entry.isDirectory() && previewName(name)) {
                    names.add(name);
                    images.add(readBytes(zip));
                }
            }
        }
        return uniqueSorted(asset, names, images);
    }

    private static Item read(Context context, String asset) throws Exception {
        String xml = "";
        try (ZipInputStream zip = new ZipInputStream(context.getAssets().open(asset))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if ("description.xml".equals(entry.getName())) xml = readAll(zip);
            }
        }
        String title = FixRules.themeTitle(xml);
        // shortcut: two Lemon mtz share the same title, glass needs a distinct list label
        if (asset.equals("lemon_glass.mtz")) title = "Lemon bluery kính";
        if (title.isEmpty()) title = asset;
        List<byte[]> shots = previews(context, asset);
        return new Item(asset, title, shots.isEmpty() ? null : shots.get(0));
    }

    private static boolean previewName(String name) {
        String lower = name.toLowerCase();
        return name.startsWith("preview/")
                && (lower.endsWith(".jpg") || lower.endsWith(".png") || lower.endsWith(".webp"))
                && !lower.contains("2x3") && !lower.contains("4x3");
    }

    private static List<byte[]> uniqueSorted(String asset, List<String> names, List<byte[]> images) {
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < names.size(); i++) order.add(i);
        order.sort((a, b) -> Integer.compare(previewRank(asset, names.get(a)), previewRank(asset, names.get(b))));
        List<byte[]> out = new ArrayList<>();
        List<Integer> seen = new ArrayList<>();
        for (int i : order) {
            int hash = java.util.Arrays.hashCode(images.get(i));
            if (seen.contains(hash)) continue;
            seen.add(hash);
            out.add(images.get(i));
        }
        return out;
    }

    private static int previewRank(String asset, String name) {
        String lower = name.toLowerCase();
        // The two Lemon themes use the same lock screen.
        if ("lemon_glass.mtz".equals(asset) && lower.contains("launcher_0")) return 0;
        if (lower.contains("cover") || lower.endsWith("preview_0.jpg")) return 1;
        if (lower.contains("lock")) return 2;
        if (lower.contains("launcher")) return 3;
        if (lower.contains("icon")) return 4;
        if (lower.contains("statusbar")) return 5;
        return 6;
    }

    private static String stage(Context context, String asset) throws Exception {
        File dir = context.getExternalFilesDir(null);
        if (dir == null) throw new IllegalStateException("Không ghi được theme trong app");
        File out = new File(dir, asset);
        try (InputStream in = context.getAssets().open(asset);
             FileOutputStream fos = new FileOutputStream(out)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) fos.write(buf, 0, n);
        }
        String staged = "/sdcard/Download/" + UUID.randomUUID().toString().substring(0, 8) + "-" + asset;
        String copied = ShizukuShell.run("cp '" + out.getAbsolutePath() + "' " + staged);
        if (sizeOf(staged) <= 0) {
            throw new IllegalStateException(copied.isEmpty() ? "Không đưa được theme ra để cài" : copied);
        }
        return staged;
    }

    private static String importMtz(String path) {
        long size = sizeOf(path);
        String file = path.substring(path.lastIndexOf('/') + 1);
        ShizukuShell.runQuiet("am start -n com.android.thememanager/.activity.ThemeTabActivity");
        sleep(1500);
        if (!tapText("Nhập") && !tapText("Import")) {
            throw new IllegalStateException("Không mở được nút nhập theme");
        }
        sleep(2000);
        if (!tapWhenVisible("Download")) {
            throw new IllegalStateException("Không mở được thư mục Download");
        }
        sleep(800);
        if (!tapWhenVisible(file)) throw new IllegalStateException("Không thấy file theme trong app");
        for (int i = 0; i < 20; i++) {
            sleep(1000);
            String id = findImported(size);
            if (FixRules.validLocalId(id)) return id;
        }
        throw new IllegalStateException("Nhập theme quá lâu");
    }

    private static void apply(String id) {
        ShizukuShell.runQuiet("am start -a android.intent.action.VIEW -d ViewLocalResource://view.local.resource#" + id);
        for (int i = 0; i < 12; i++) {
            sleep(700);
            if (tapId("operation_btn_2") || tapText("Apply") || tapText("Áp dụng")) {
                sleep(2500);
                return;
            }
        }
        throw new IllegalStateException("Không thấy nút áp dụng theme");
    }

    private static String findImported(long size) {
        String names = ShizukuShell.runQuiet("ls " + META);
        for (String name : names.split("\n")) {
            name = name.trim();
            if (!name.endsWith(".mrm")) continue;
            String id = name.substring(0, name.length() - 4);
            if (!FixRules.validLocalId(id)) continue;
            String raw = ShizukuShell.runQuiet("cat " + META + "/" + name);
            try {
                JSONObject meta = new JSONObject(raw);
                // Size must match. A same-title import can be an older file without the Vietnamese overlay.
                if (size > 0 && meta.optLong("size") == size) return id;
            } catch (Exception ignored) {
            }
        }
        return "";
    }

    private static boolean tapText(String text) {
        return tapNode("text=\"" + text + "\"") || tapNode("content-desc=\"" + text + "\"");
    }

    private static boolean tapWhenVisible(String text) {
        // Download is already on the first picker screen. Swiping first can push it away.
        for (int i = 0; i < 10; i++) {
            if (tapText(text)) return true;
            sleep(600);
        }
        for (int i = 0; i < 8; i++) {
            ShizukuShell.runQuiet("input swipe 600 1900 600 700 250");
            sleep(500);
            if (tapText(text)) return true;
        }
        return false;
    }

    private static boolean tapId(String id) {
        return tapNode("resource-id=\"com.android.thememanager:id/" + id + "\"");
    }

    private static boolean tapNode(String needle) {
        ShizukuShell.runQuiet("uiautomator dump /data/local/tmp/vnromfix-ui.xml");
        // Full picker dumps exceed the shell pipe; keep only the matching node.
        String node = ShizukuShell.runQuiet(
                "tr '>' '\\n' < /data/local/tmp/vnromfix-ui.xml | grep -F '"
                        + needle.replace("'", "") + "'");
        return tap(node, needle);
    }

    private static boolean tap(String xml, String needle) {
        int at = xml.indexOf(needle);
        if (at < 0) return false;
        int start = xml.lastIndexOf("<node", at);
        int end = xml.indexOf(">", at);
        if (end < 0) end = xml.length();
        if (start < 0) return false;
        Matcher m = BOUNDS.matcher(xml.substring(start, end));
        if (!m.find()) return false;
        int x = (Integer.parseInt(m.group(1)) + Integer.parseInt(m.group(3))) / 2;
        int y = (Integer.parseInt(m.group(2)) + Integer.parseInt(m.group(4))) / 2;
        ShizukuShell.runQuiet("input tap " + x + " " + y);
        return true;
    }

    private static String readAll(InputStream in) throws Exception {
        return new String(readBytes(in), "UTF-8");
    }

    private static byte[] readBytes(InputStream in) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        return out.toByteArray();
    }

    private static long sizeOf(String path) {
        String out = ShizukuShell.runQuiet("stat -c %s '" + path + "'");
        try {
            return Long.parseLong(out.trim());
        } catch (Exception e) {
            return -1;
        }
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
