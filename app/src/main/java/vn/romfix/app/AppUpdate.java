package vn.romfix.app;

import android.app.Activity;
import android.app.Dialog;
import android.app.PendingIntent;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.util.TypedValue;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

final class AppUpdate {
    private static final String LATEST_RELEASE_API =
            "https://api.github.com/repos/dinh0107/TienIchRoom/releases/latest";
    private static final int API_TIMEOUT_MS = 5000;
    private static final int DOWNLOAD_TIMEOUT_MS = 30000;
    private static final int MAX_BODY_BYTES = 256 * 1024;
    private static final int REQ_INSTALL = 2001;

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
            conn.setConnectTimeout(API_TIMEOUT_MS);
            conn.setReadTimeout(API_TIMEOUT_MS);
            conn.setRequestProperty("Accept", "application/vnd.github+json");
            conn.setRequestProperty("User-Agent", "TienIchROM/" + current);
            if (conn.getResponseCode() != HttpURLConnection.HTTP_OK) return null;
            JSONObject json = new JSONObject(readLimited(conn.getInputStream()));
            String tag = json.optString("tag_name", "").trim();
            if (!FixRules.isNewerVersion(current, tag)) return null;
            String apkUrl = findApkUrl(json);
            if (apkUrl != null) {
                return new Release(tag, apkUrl, true, json.optString("body", "").trim());
            }
            String htmlUrl = json.optString("html_url", "").trim();
            if (!FixRules.validUpdateUrl(htmlUrl)) return null;
            return new Release(tag, htmlUrl, false, json.optString("body", "").trim());
        } catch (Exception e) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static String findApkUrl(JSONObject json) {
        JSONArray assets = json.optJSONArray("assets");
        if (assets == null) return null;
        for (int i = 0; i < assets.length(); i++) {
            JSONObject asset = assets.optJSONObject(i);
            if (asset == null) continue;
            String name = asset.optString("name", "").toLowerCase(Locale.ROOT);
            String url = asset.optString("browser_download_url", "").trim();
            if (name.endsWith(".apk") && FixRules.validUpdateUrl(url)) return url;
        }
        return null;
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
        if (!release.notes.isEmpty()) message.append("\n\n").append(release.notes);
        Dialog[] holder = new Dialog[1];
        holder[0] = DetailDialog.confirm(
                activity,
                activity.getString(R.string.update_title, release.version),
                message.toString(),
                activity.getString(R.string.update_later),
                activity.getString(R.string.update_now),
                v -> {
                    if (!release.isApk) {
                        holder[0].dismiss();
                        openInBrowser(activity, release.url);
                        return;
                    }
                    if (Build.VERSION.SDK_INT >= 26 && !activity.getPackageManager().canRequestPackageInstalls()) {
                        Toast.makeText(activity, R.string.update_permission, Toast.LENGTH_LONG).show();
                        try {
                            activity.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                    Uri.parse("package:" + activity.getPackageName())));
                        } catch (ActivityNotFoundException ignored) {
                        }
                        return;
                    }
                    holder[0].dismiss();
                    downloadAndInstall(activity, release.url);
                });
        holder[0].show();
    }

    private static void downloadAndInstall(Activity activity, String url) {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        Dialog progress = DetailDialog.create(activity, activity.getString(R.string.update_downloading), "");
        progress.setCancelable(false);
        TextView label = progress.findViewById(R.id.dialog_text);
        label.setText(R.string.update_downloading);
        ProgressBar bar = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
        bar.setIndeterminate(true);
        bar.setMax(100);
        int top = Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, 10, activity.getResources().getDisplayMetrics()));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = top;
        ((LinearLayout) progress.findViewById(R.id.details)).addView(bar, lp);

        AtomicBoolean cancelled = new AtomicBoolean();
        Button cancel = progress.findViewById(R.id.close);
        cancel.setText(R.string.update_cancel);
        cancel.setOnClickListener(v -> {
            cancelled.set(true);
            progress.dismiss();
        });
        progress.show();

        new Thread(() -> {
            HttpURLConnection conn = null;
            PackageInstaller installer = activity.getPackageManager().getPackageInstaller();
            PackageInstaller.Session session = null;
            int sessionId = -1;
            try {
                conn = (HttpURLConnection) new URL(url).openConnection();
                conn.setConnectTimeout(10000);
                conn.setReadTimeout(DOWNLOAD_TIMEOUT_MS);
                conn.setInstanceFollowRedirects(true);
                if (conn.getResponseCode() != HttpURLConnection.HTTP_OK) {
                    throw new IllegalStateException("HTTP " + conn.getResponseCode());
                }
                long total = conn.getContentLengthLong();
                PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(
                        PackageInstaller.SessionParams.MODE_FULL_INSTALL);
                if (total > 0) params.setSize(total);
                if (Build.VERSION.SDK_INT >= 31) {
                    params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED);
                }
                sessionId = installer.createSession(params);
                session = installer.openSession(sessionId);
                try (InputStream in = conn.getInputStream();
                     OutputStream out = session.openWrite("update.apk", 0, total > 0 ? total : -1)) {
                    byte[] buf = new byte[16384];
                    long read = 0;
                    int lastPct = -1;
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        if (cancelled.get()) {
                            session.abandon();
                            return;
                        }
                        out.write(buf, 0, n);
                        read += n;
                        if (total > 0) {
                            int pct = (int) Math.min(100, (read * 100) / total);
                            if (pct != lastPct) {
                                lastPct = pct;
                                int shown = pct;
                                activity.runOnUiThread(() -> {
                                    if (!progress.isShowing()) return;
                                    bar.setIndeterminate(false);
                                    bar.setProgress(shown);
                                    label.setText(activity.getString(R.string.update_downloading_pct, shown));
                                });
                            }
                        }
                    }
                    session.fsync(out);
                }
                if (cancelled.get()) {
                    session.abandon();
                    return;
                }
                int flags = PendingIntent.FLAG_UPDATE_CURRENT
                        | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
                PendingIntent pending = PendingIntent.getBroadcast(
                        activity.getApplicationContext(), REQ_INSTALL,
                        new Intent(activity.getApplicationContext(), UpdateReceiver.class), flags);
                session.commit(pending.getIntentSender());
                session.close();
                session = null;
                activity.runOnUiThread(() -> {
                    if (progress.isShowing()) progress.dismiss();
                });
            } catch (Exception e) {
                if (session != null) {
                    try {
                        session.abandon();
                    } catch (Exception ignored) {
                    }
                } else if (sessionId >= 0) {
                    try {
                        installer.abandonSession(sessionId);
                    } catch (Exception ignored) {
                    }
                }
                activity.runOnUiThread(() -> {
                    if (progress.isShowing()) progress.dismiss();
                    if (!cancelled.get() && !activity.isDestroyed()) {
                        Toast.makeText(activity, R.string.update_failed, Toast.LENGTH_LONG).show();
                    }
                });
            } finally {
                if (session != null) {
                    try {
                        session.close();
                    } catch (Exception ignored) {
                    }
                }
                if (conn != null) conn.disconnect();
            }
        }, "app-update-dl").start();
    }

    private static void openInBrowser(Activity activity, String url) {
        try {
            activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (ActivityNotFoundException e) {
            Toast.makeText(activity, R.string.update_no_browser, Toast.LENGTH_SHORT).show();
        }
    }

    private static final class Release {
        final String version;
        final String url;
        final boolean isApk;
        final String notes;

        Release(String version, String url, boolean isApk, String notes) {
            this.version = version;
            this.url = url;
            this.isApk = isApk;
            this.notes = notes;
        }
    }
}
