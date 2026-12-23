package vn.romfix.app;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

final class ThemeFix {
    private static final String[] ASSETS = {
            "viethoa.mtz", "hypervn.mtz", "lemon.mtz", "lemon_glass.mtz", "kinhlong.mtz"
    };
    private static final String DATA =
            "/sdcard/Android/data/com.android.thememanager/files/MIUI/theme/.data";
    private static final String META = DATA + "/meta/theme";
    private static final String[] LOCALES = {"fallback", "zh_CN", "en_US", "vi_VN"};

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
        if (progress != null) progress.accept(10, "Đang chuẩn bị chủ đề…");
        File dir = cacheDir(context);
        File tmp = File.createTempFile("theme-", ".mtz", dir);
        try {
            try (InputStream in = context.getAssets().open(asset);
                 FileOutputStream out = new FileOutputStream(tmp)) {
                copy(in, out);
            }
            String titleOverride = "lemon_glass.mtz".equals(asset) ? "Lemon bluery kính" : null;
            return importAndOpen(dir, tmp, asset, titleOverride, progress);
        } finally {
            tmp.delete();
        }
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

    static String openFile(Context context, String path,
                           BiConsumer<Integer, String> progress) throws Exception {
        if (!FixRules.validMtzPath(path)) throw new IllegalArgumentException("Đường dẫn chủ đề không hợp lệ.");
        if (progress != null) progress.accept(10, "Đang đọc tệp chủ đề…");
        File dir = cacheDir(context);
        File tmp = File.createTempFile("pick-", ".mtz", dir);
        try {
            ShizukuShell.run("cp '" + path + "' '" + tmp.getAbsolutePath() + "'");
            if (tmp.length() <= 0) throw new IOException("Không đọc được tệp .mtz.");
            return importAndOpen(dir, tmp, path, null, progress);
        } finally {
            tmp.delete();
        }
    }

    static String openLocal(String id, BiConsumer<Integer, String> progress) throws Exception {
        if (progress != null) progress.accept(90, "Đang mở Chủ đề Xiaomi…");
        String cmd = FixRules.themeDetailCmd(id);
        if (!launchDetail(cmd)) {
            // A stale ThemeManager cache (or old null-context instance) can hide newly imported themes.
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
        sleep(350);
        String focus = ShizukuShell.runQuiet("dumpsys window displays | grep -E 'mCurrentFocus|mFocusedApp'");
        return focus.contains("ThemeDetailActivity");
    }

    private static String importAndOpen(File cacheDir, File mtz, String sourceName, String titleOverride,
                                        BiConsumer<Integer, String> progress) throws Exception {
        long size = mtz.length();
        if (size <= 0) throw new IllegalArgumentException("Không đọc được tệp .mtz.");
        String hash = sha1(mtz);
        if (progress != null) progress.accept(30, "Đang kiểm tra chủ đề trên máy…");
        String existing = findImported(size, hash);
        if (existing != null) return openLocal(existing, progress);

        if (progress != null) progress.accept(50, "Đang nhập chủ đề…");
        String id = directImport(cacheDir, mtz, sourceName, size, hash, titleOverride);
        return openLocal(id, progress);
    }

    // Unpack .mtz straight into ThemeManager's .data store via shell ext_data_rw so import works without INJECT_EVENTS.
    private static String directImport(File cacheDir, File mtz, String sourceName, long size, String hash,
                                       String titleOverride) throws Exception {
        String themeId = UUID.randomUUID().toString();
        File stage = new File(cacheDir, "stage-" + themeId);
        File contentRoot = new File(stage, "content");
        File subMetaRoot = new File(stage, "submeta");
        File previewDir = new File(stage, "preview/theme/" + themeId);
        try {
            if (!new File(contentRoot, "theme").mkdirs() || !subMetaRoot.mkdirs() || !previewDir.mkdirs()) {
                throw new IOException("Không tạo được thư mục tạm để nhập chủ đề.");
            }
            new File(contentRoot, "theme/" + themeId + ".mrc").createNewFile();

            String xml = "";
            List<String> previewNames = new ArrayList<>();
            Map<String, SubEntry> subs = new LinkedHashMap<>();

            try (ZipInputStream zip = new ZipInputStream(new FileInputStream(mtz))) {
                ZipEntry entry;
                while ((entry = zip.getNextEntry()) != null) {
                    if (entry.isDirectory()) continue;
                    String name = entry.getName();
                    if ("description.xml".equals(name)) {
                        xml = readAll(zip);
                        continue;
                    }
                    if (previewName(name)) {
                        String base = name.substring(name.lastIndexOf('/') + 1);
                        if (base.matches("^[A-Za-z0-9._-]+$")) {
                            writeStream(zip, new File(previewDir, base));
                            previewNames.add(base);
                        }
                        continue;
                    }
                    String code = FixRules.mtzResourceCode(name);
                    if (code.isEmpty()) continue;
                    String subId = UUID.randomUUID().toString();
                    File modDir = new File(contentRoot, code);
                    modDir.mkdirs();
                    File mrc = new File(modDir, subId + ".mrc");
                    String modHash = writeStreamAndSha1(zip, mrc);
                    subs.put(code, new SubEntry(code, subId, mrc.length(), modHash));
                }
            }

            if (subs.isEmpty()) throw new IllegalStateException("Gói chủ đề không có nội dung hợp lệ.");

            String title = titleOverride != null ? titleOverride : FixRules.themeTitle(xml);
            if (title.isEmpty()) title = "Chủ đề Việt hóa";
            String author = FixRules.themeAuthor(xml);
            if (author.isEmpty()) author = "Tiện ích ROM";
            String designer = FixRules.themeDesigner(xml);
            if (designer.isEmpty()) designer = author;
            String desc = FixRules.themeViDescription(xml);
            String version = FixRules.themeVersion(xml);
            int platform = FixRules.themePlatform(xml);
            String adapter = FixRules.themeAdapter(xml);

            previewNames.sort((a, b) -> Integer.compare(previewRank(sourceName, a), previewRank(sourceName, b)));
            JSONArray parentRef = new JSONArray().put(relatedJson(themeId, "theme"));
            JSONArray subRefs = new JSONArray();

            for (SubEntry sub : subs.values()) {
                subRefs.put(relatedJson(sub.id, sub.code));
                File dir = new File(subMetaRoot, sub.code);
                dir.mkdirs();
                JSONObject subMeta = baseMeta(sub.id, sub.hash, sub.size, platform, version,
                        title, author, designer, desc, adapter);
                subMeta.put("builtInThumbnails", new JSONObject().put("fallback", new JSONArray()));
                subMeta.put("builtInPreviews", new JSONObject().put("fallback", new JSONArray()));
                subMeta.put("parentResources", parentRef);
                subMeta.put("subResources", new JSONArray());
                writeText(new File(dir, sub.id + ".mrm"), subMeta.toString(2));
            }

            JSONObject themeMeta = baseMeta(themeId, hash, size, platform, version,
                    title, author, designer, desc, adapter);
            JSONArray thumbs = new JSONArray();
            if (!previewNames.isEmpty()) thumbs.put(previewNames.get(0));
            JSONArray prevs = new JSONArray(previewNames);
            themeMeta.put("builtInThumbnails", localeMap(thumbs));
            themeMeta.put("builtInPreviews", localeMap(prevs));
            themeMeta.put("parentResources", new JSONArray());
            themeMeta.put("subResources", subRefs);
            File themeMrm = new File(stage, themeId + ".mrm");
            writeText(themeMrm, themeMeta.toString(2));

            String s = "'" + stage.getAbsolutePath() + "'";
            String cmd = "mkdir -p '" + DATA + "/meta/theme' '" + DATA + "/content/theme' '" + DATA + "/preview/theme'"
                    + " && cp -r " + s + "/content/. '" + DATA + "/content/'"
                    + " && cp -r " + s + "/preview/. '" + DATA + "/preview/'"
                    + " && cp -r " + s + "/submeta/. '" + DATA + "/meta/'"
                    + " && cp " + s + "/" + themeId + ".mrm '" + META + "/" + themeId + ".mrm'";
            ShizukuShell.run(cmd);
            if (!"ok".equals(ShizukuShell.runQuiet("test -s '" + META + "/" + themeId + ".mrm' && echo ok"))) {
                throw new IOException("Không ghi được chủ đề vào thư mục Chủ đề Xiaomi.");
            }
            return themeId;
        } finally {
            deleteTree(stage);
        }
    }

    private static final class SubEntry {
        final String code;
        final String id;
        final long size;
        final String hash;

        SubEntry(String code, String id, long size, String hash) {
            this.code = code;
            this.id = id;
            this.size = size;
            this.hash = hash;
        }
    }

    private static JSONObject baseMeta(String id, String hash, long size, int platform, String version,
                                       String title, String author, String designer, String desc,
                                       String adapter) throws Exception {
        JSONObject o = new JSONObject();
        o.put("localId", id);
        o.put("onlineId", JSONObject.NULL);
        o.put("assemblyId", JSONObject.NULL);
        o.put("productId", JSONObject.NULL);
        o.put("hash", hash);
        o.put("platform", platform);
        o.put("size", size);
        o.put("updatedTime", 0);
        o.put("version", version);
        o.put("authors", localeMap(author));
        o.put("designers", localeMap(designer));
        o.put("titles", localeMap(title));
        o.put("descriptions", localeMap(desc));
        o.put("thumbnails", new JSONArray());
        o.put("previews", new JSONArray());
        o.put("extraMeta", new JSONObject());
        o.put("metaPath", JSONObject.NULL);
        o.put("contentPath", JSONObject.NULL);
        o.put("rightsPath", JSONObject.NULL);
        o.put("price", -1);
        o.put("themeType", 0);
        if (adapter != null && !adapter.isEmpty()) o.put("miuiAdapterVersion", adapter);
        return o;
    }

    private static JSONObject relatedJson(String id, String code) throws Exception {
        return new JSONObject()
                .put("localId", id)
                .put("resourceCode", code)
                .put("extraMeta", new JSONObject())
                .put("metaPath", JSONObject.NULL)
                .put("contentPath", JSONObject.NULL);
    }

    private static JSONObject localeMap(Object value) throws Exception {
        JSONObject m = new JSONObject();
        for (String loc : LOCALES) m.put(loc, value);
        return m;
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

    private static List<JSONObject> localThemes() {
        List<JSONObject> themes = new ArrayList<>();
        for (String file : ShizukuShell.runQuiet("ls " + META + " 2>/dev/null").split("\n")) {
            String name = file.trim();
            if (!name.endsWith(".mrm")) continue;
            String id = name.substring(0, name.length() - 4);
            if (!FixRules.validLocalId(id)) continue;
            try {
                JSONObject meta = new JSONObject(ShizukuShell.runQuiet("cat " + META + "/" + name));
                if (id.equals(meta.optString("localId"))) themes.add(meta);
            } catch (org.json.JSONException ignored) {
                // Skip partially written entries.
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

    private static File cacheDir(Context context) throws IOException {
        File dir = context.getExternalCacheDir();
        if (dir == null) throw new IOException("Không có bộ nhớ tạm để chuẩn bị chủ đề.");
        return dir;
    }

    private static String sha1(File file) throws Exception {
        try (InputStream in = new FileInputStream(file)) {
            MessageDigest md = MessageDigest.getInstance("SHA-1");
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
            return hex(md.digest());
        }
    }

    private static String writeStreamAndSha1(InputStream in, File dest) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-1");
        try (FileOutputStream out = new FileOutputStream(dest)) {
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) {
                md.update(buf, 0, n);
                out.write(buf, 0, n);
            }
        }
        return hex(md.digest());
    }

    private static void writeStream(InputStream in, File dest) throws IOException {
        try (FileOutputStream out = new FileOutputStream(dest)) {
            copy(in, out);
        }
    }

    private static void writeText(File dest, String text) throws IOException {
        try (FileOutputStream out = new FileOutputStream(dest)) {
            out.write(text.getBytes(StandardCharsets.UTF_8));
        }
    }

    private static void copy(InputStream in, FileOutputStream out) throws IOException {
        byte[] buf = new byte[64 * 1024];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
    }

    private static String hex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) sb.append(String.format(Locale.ROOT, "%02x", b & 0xff));
        return sb.toString();
    }

    private static void deleteTree(File file) {
        if (file == null || !file.exists()) return;
        File[] kids = file.listFiles();
        if (kids != null) {
            for (File kid : kids) deleteTree(kid);
        }
        file.delete();
    }

    private static String readAll(InputStream in) throws Exception {
        return new String(readBytes(in), StandardCharsets.UTF_8);
    }

    private static byte[] readBytes(InputStream in) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        return out.toByteArray();
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
