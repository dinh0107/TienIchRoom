package vn.romfix.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

final class AppUpdate {
    private static final String LATEST_RELEASE_API =
            "https://api.github.com/repos/dinh0107/TienIchRoom/releases/latest";
    private static final int TIMEOUT_MS = 5000;
    private static final int MAX_BODY_BYTES = 256 * 1024;

    private static volatile boolean checked;

    private AppUpdate() {}

    static void check(Activity activity) {
        if (checked) return;
        checked = true;
        String current = currentVersion(activity);
        if (current.isEmpty()) return;
        // shortcut: uses unauthenticated GitHub Releases API (60 req/hr/IP); switch to a static manifest if traffic grows.
        new Thread(() -> {
            Release release = fetchLatest(current);
            if (release == null) return;
            activity.runOnUiThread(() -> showPrompt(activity, current, release));
        }, "app-update").start();
    }

    private static String currentVersion(Activity activity) {
        try {
            String name = activity.getPackageManager().getPackageInfo(activity.getPackageName(), 0).versionName;
            return name == null ? "" : name.trim();
        } catch (Exception e) {
            return "";
        }
    }

    private static Release fetchLatest(String current) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(LATEST_RELEASE_API).openConnection();
            conn.setConnectTimeout(TIMEOUT_MS);
            conn.setReadTimeout(TIMEOUT_MS);
            conn.setRequestProperty("Accept", "application/vnd.github+json");
            conn.setRequestProperty("User-Agent", "TienIchROM/" + current);
            if (conn.getResponseCode() != HttpURLConnection.HTTP_OK) return null;
            String body = readLimited(conn.getInputStream());
            JSONObject json = new JSONObject(body);
            String tag = json.optString("tag_name", "").trim();
            if (!FixRules.isNewerVersion(current, tag)) return null;
            String url = pickDownloadUrl(json);
            if (!FixRules.validUpdateUrl(url)) return null;
            String notes = json.optString("body", "").trim();
            return new Release(tag, url, notes);
        } catch (Exception e) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static String pickDownloadUrl(JSONObject json) {
        JSONArray assets = json.optJSONArray("assets");
        if (assets != null) {
            for (int i = 0; i < assets.length(); i++) {
                JSONObject asset = assets.optJSONObject(i);
                if (asset == null) continue;
                String name = asset.optString("name", "").toLowerCase(Locale.ROOT);
                String url = asset.optString("browser_download_url", "").trim();
                if (name.endsWith(".apk") && FixRules.validUpdateUrl(url)) return url;
            }
        }
        return json.optString("html_url", "").trim();
    }

    private static String readLimited(InputStream in) throws Exception {
        try (InputStream stream = in; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[4096];
            int total = 0;
            int n;
            while ((n = stream.read(buf)) > 0) {
                total += n;
                if (total > MAX_BODY_BYTES) throw new IllegalStateException("Response too large");
                out.write(buf, 0, n);
            }
            return out.toString(StandardCharsets.UTF_8.name());
        }
    }

    private static void showPrompt(Activity activity, String current, Release release) {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        StringBuilder message = new StringBuilder(
                activity.getString(R.string.update_message, current, release.version));
        if (!release.notes.isEmpty()) {
            message.append("\n\n").append(release.notes);
        }
        new AlertDialog.Builder(activity)
                .setTitle(activity.getString(R.string.update_title, release.version))
                .setMessage(message.toString())
                .setNegativeButton(R.string.update_later, null)
                .setPositiveButton(R.string.update_now, (dialog, which) -> openDownload(activity, release.url))
                .show();
    }

    private static void openDownload(Activity activity, String url) {
        try {
            activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (ActivityNotFoundException e) {
            Toast.makeText(activity, R.string.update_no_browser, Toast.LENGTH_SHORT).show();
        }
    }

    private static final class Release {
        final String version;
        final String url;
        final String notes;

        Release(String version, String url, String notes) {
            this.version = version;
            this.url = url;
            this.notes = notes;
        }
    }
}
