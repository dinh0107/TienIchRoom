package vn.romfix.app;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.BiConsumer;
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
    private static final String FOLDER = "00-TienIchROM";
    private static final String DOWNLOAD = "/sdcard/Download/" + FOLDER + "/";
    private static final Pattern BOUNDS = Pattern.compile("\\[(\\d+),(\\d+)\\]\\[(\\d+),(\\d+)\\]");

    private ThemeFix() {}

    static boolean supported(Context context) {
        try {
            ComponentName importer = ComponentName.createRelative("com.android.thememanager", ".activity.ThemeTabActivity");
            ActivityInfo info = context.getPackageManager().getActivityInfo(importer, 0);
            return info.enabled && info.applicationInfo.enabled;
        } catch (PackageManager.NameNotFoundException | SecurityException e) {
            return false;
        }
    }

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

    static String openTheme(Context context, String asset,
                            BiConsumer<Integer, String> progress) throws Exception {
        if (progress != null) progress.accept(1, "Đang chuẩn bị chủ đề…");
        return openFile(stage(context, asset), progress);
    }

    static List<String> listDownloads() {
        List<String> out = new ArrayList<>();
        String raw = ShizukuShell.runQuiet("ls -1 /sdcard/Download/*.mtz 2>/dev/null");
        for (String line : raw.split("\n")) {
            String path = line.trim();
            if (FixRules.validMtzPath(path)) out.add(path);
        }
        return out;
    }

    static String openFile(String path, BiConsumer<Integer, String> progress) throws Exception {
        if (!FixRules.validMtzPath(path)) throw new IllegalArgumentException("Đường dẫn chủ đề không hợp lệ.");
        if (progress != null) progress.accept(35, "Đang tìm chủ đề trên máy…");
        return openLocal(importMtz(path), progress);
    }

    static String openLocal(String id, BiConsumer<Integer, String> progress) throws Exception {
        if (progress != null) progress.accept(90, "Đang mở Chủ đề Xiaomi…");
        String cmd = FixRules.themeDetailCmd(id);
        if (!launchDetail(cmd)) {
            // A stale ThemeManager cache (e.g. from an earlier null-context launch) hides imported themes.
            ShizukuShell.runQuiet("am force-stop com.android.thememanager");
            if (!launchDetail(cmd)) {
                throw new IllegalStateException("Không mở được trang chủ đề trên máy này.");
            }
        }
        if (progress != null) progress.accept(100, "Đã mở chủ đề.");
        return "Đã mở trang chủ đề trong Chủ đề Xiaomi.";
    }

    private static boolean launchDetail(String cmd) throws Exception {
        String result = ShizukuShell.run(cmd);
        if (!result.contains("Status: ok") || result.contains("Error:")) return false;
        sleep(300);
        String top = ShizukuShell.runQuiet("dumpsys activity activities | grep -E 'topResumedActivity|mResumedActivity' | head -1");
        return top.contains("ThemeDetailActivity");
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
        if (title.isEmpty()) title = asset;
        if (asset.equals("lemon_glass.mtz")) title = "Lemon bluery kính";
        List<byte[]> shots = previews(context, asset);
        return new Item(asset, title, shots.isEmpty() ? null : shots.get(0));
    }

    private static boolean previewName(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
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
        String lower = name.toLowerCase(Locale.ROOT);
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
        File dir = context.getExternalCacheDir();
        if (dir == null) throw new IOException("Không có bộ nhớ tạm để chuẩn bị chủ đề.");
        File out = File.createTempFile("theme-", ".mtz", dir);
        String staged = DOWNLOAD + asset;
        try {
            try (InputStream theme = context.getAssets().open(asset);
                 FileOutputStream fos = new FileOutputStream(out)) {
                byte[] buf = new byte[64 * 1024];
                int n;
                while ((n = theme.read(buf)) > 0) fos.write(buf, 0, n);
            }
            String source = "'" + out.getAbsolutePath() + "'";
            ShizukuShell.run("mkdir -p " + DOWNLOAD);
            // Preserve existing files and reuse the same copy on the next tap.
            if (sizeOf(staged) >= 0) {
                if (identical(source, staged)) return staged;
                String suffix = archiveHash(out.getAbsolutePath()).substring(0, 12);
                staged = DOWNLOAD + asset.replace(".mtz", "-" + suffix + ".mtz");
            }
            ShizukuShell.run("cp -n " + source + " " + staged);
            if (out.length() == 0 || !identical(source, staged)) throw new IOException("Không chép đủ gói chủ đề vào Download.");
            return staged;
        } finally {
            out.delete();
        }
    }

    private static boolean identical(String source, String staged) {
        return "same".equals(ShizukuShell.runQuiet("cmp -s " + source + " " + staged + " && echo same"));
    }

    private static String archiveHash(String path) {
        String hash = ShizukuShell.runQuiet("sha1sum '" + path + "' | cut -d' ' -f1");
        if (!hash.matches("[a-fA-F0-9]{40}")) throw new IllegalStateException("Không xác định được gói chủ đề.");
        return hash;
    }

    private static String importMtz(String path) {
        long size = sizeOf(path);
        if (size <= 0) throw new IllegalArgumentException("Không đọc được tệp .mtz.");
        String hash = archiveHash(path);
        String existing = findImported(size, hash);
        if (existing != null) return existing;
        String file = path.substring(path.lastIndexOf('/') + 1);
        // An existing theme detail page can otherwise stay on top of the library.
        ShizukuShell.runQuiet("am start -W --activity-clear-top -n com.android.thememanager/.activity.ThemeTabActivity"
                + " --es REQUEST_RESOURCE_CODE theme");
        if (!tapImport()) {
            swipeDown();
            sleep(400);
            if (!tapImport()) throw new IllegalStateException("Không mở được nút nhập chủ đề.");
        }
        sleep(500);
        if (!selectFile(file, path.startsWith(DOWNLOAD))) {
            throw new IllegalStateException("Không tự chọn được gói chủ đề. Hãy giữ màn hình bật và thử lại.");
        }
        for (int i = 0; i < 20; i++) {
            sleep(1000);
            String id = findImported(size, hash);
            if (id != null) return id;
        }
        throw new IllegalStateException("Chủ đề Xiaomi chưa xác nhận gói đã nhập. Hãy thử lại.");
    }

    private static List<JSONObject> localThemes() {
        List<JSONObject> themes = new ArrayList<>();
        for (String file : ShizukuShell.runQuiet("ls " + META).split("\n")) {
            String name = file.trim();
            if (!name.endsWith(".mrm")) continue;
            String id = name.substring(0, name.length() - 4);
            if (!FixRules.validLocalId(id)) continue;
            try {
                JSONObject meta = new JSONObject(ShizukuShell.runQuiet("cat " + META + "/" + name));
                if (id.equals(meta.optString("localId"))) themes.add(meta);
            } catch (org.json.JSONException ignored) {
                // Xiaomi may still be writing this entry during import.
            }
        }
        return themes;
    }

    private static String findImported(long size, String hash) {
        for (JSONObject meta : localThemes()) {
            if (FixRules.sameTheme(size, hash, meta.optLong("size"), meta.optString("hash"))) {
                return meta.optString("localId");
            }
        }
        return null;
    }

    private static boolean tapImport() {
        String id = "resource-id=\"com.android.thememanager:id/import_btn\"";
        String nodes = matchingNodes("grep -F 'package=\"com.android.thememanager\"'"
                + " | grep -F -e '" + id + "' -e '\"Nhập\"' -e '\"Import\"' -e '\"导入\"'");
        return tap(nodes, id) || tapLabel(nodes, "Nhập") || tapLabel(nodes, "Import") || tapLabel(nodes, "导入");
    }

    private static boolean selectFile(String file, boolean inFolder) {
        // The picker can reopen at storage root, Download or the last folder.
        boolean openedDownloads = false;
        boolean openedFolder = false;
        for (int i = 0; i < 9; i++) {
            String nodes = matchingNodes("grep -E 'package=\"(com.android.fileexplorer|com.android.documentsui|com.google.android.documentsui)\"'"
                    + " | grep -F -e '\"" + file + "\"' -e '\"" + FOLDER + "\"' -e '\"Download\"'"
                    + " -e '\"Downloads\"' -e '\"Tải xuống\"' -e '\"下载\"'");
            if (tapLabel(nodes, file)) return true;
            if (inFolder && !openedFolder && tapLabel(nodes, FOLDER)) {
                openedFolder = true;
            } else if (!openedFolder && !openedDownloads && (tapLabel(nodes, "Download")
                    || tapLabel(nodes, "Downloads") || tapLabel(nodes, "Tải xuống") || tapLabel(nodes, "下载"))) {
                openedDownloads = true;
            } else if (i > 0 && i < 8) {
                String current = ShizukuShell.runQuiet("dumpsys activity activities | grep -E 'topResumedActivity|mResumedActivity' | head -1");
                if (!current.contains("com.android.fileexplorer/") && !current.contains(".documentsui/")) return false;
                if (!swipeDown()) return false;
            }
            sleep(400);
        }
        return false;
    }

    private static boolean swipeDown() {
        String size = ShizukuShell.runQuiet("wm size | tail -1 | awk '{print $NF}'");
        if (!size.matches("[0-9]{2,5}x[0-9]{2,5}")) return false;
        int x = Integer.parseInt(size.split("x")[0]) / 2;
        int h = Integer.parseInt(size.split("x")[1]);
        ShizukuShell.runQuiet("input swipe " + x + " " + h * 3 / 4 + " " + x + " " + h / 4 + " 300");
        return true;
    }

    private static boolean tapLabel(String nodes, String text) {
        return tap(nodes, "text=\"" + text + "\"") || tap(nodes, "content-desc=\"" + text + "\"");
    }

    private static String matchingNodes(String filter) {
        // ADB and Shizuku may lack a terminal. Never reuse an earlier screen dump.
        return ShizukuShell.runQuiet("ui=$(mktemp /data/local/tmp/romfix.XXXXXX) && { "
                + "uiautomator dump \"$ui\" >/dev/null && tr '>' '\\n' < \"$ui\" | " + filter
                + "; rm \"$ui\"; }");
    }

    private static boolean tap(String xml, String needle) {
        int at = xml.indexOf(needle);
        if (at < 0) return false;
        int start = xml.lastIndexOf("<node", at);
        int end = xml.indexOf('\n', at);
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
