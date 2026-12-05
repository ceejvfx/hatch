package com.cjd.spaceextract;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * The app's small self-update check.
 *
 * The list of ZiiJhay apps (the same catalogue the ZiiJhay Hub
 * uses) lives in one JSON file in a public repository. At most
 * once a day, and only when the phone is online, this class reads
 * that file and compares the version listed for this app against
 * the version installed. When the listed one is newer, the Home
 * screen shows an "Update found" card with the what's-new text
 * and Download / Skip choices.
 *
 * Everything here is silent on failure by design: offline, a
 * missing catalogue, or a broken one simply means no card. The
 * check never runs on the UI thread, and nothing is downloaded
 * until the user taps Download on the card.
 */
public final class UpdateCheck {

    /** The one place the shared catalogue is fetched from. */
    public static final String CATALOGUE_URL =
            "https://raw.githubusercontent.com/ZiiJhay/ziijhay-apps/main/catalogue.json";

    /** The Hub's package, offered when an entry has no direct link. */
    public static final String HUB_PACKAGE = "com.cjd.ziijhayhub";

    private static final long CHECK_EVERY_MS = 24L * 60L * 60L * 1000L;
    private static final int MAX_CATALOGUE_BYTES = 512 * 1024;

    private static final String PREF_LAST_CHECK = "update_last_check_ms";
    private static final String PREF_SKIPPED = "update_skipped_version";
    private static final String PREF_FOUND_CODE = "update_found_code";
    private static final String PREF_FOUND_NAME = "update_found_name";
    private static final String PREF_FOUND_NEWS = "update_found_news";
    private static final String PREF_FOUND_URL = "update_found_url";

    private UpdateCheck() {
    }

    /** One update the catalogue says is ready for this app. */
    public static final class Info {
        public final int versionCode;
        public final String versionName;
        public final String whatsNew;
        public final String downloadUrl;

        Info(int versionCode, String versionName, String whatsNew, String downloadUrl) {
            this.versionCode = versionCode;
            this.versionName = versionName;
            this.whatsNew = whatsNew;
            this.downloadUrl = downloadUrl;
        }
    }

    /** Progress while the update file downloads: bytes done of total (-1 = unknown). */
    public interface Progress {
        void onProgress(long done, long total);
    }

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(ExtractionService.PREFS, Context.MODE_PRIVATE);
    }

    /** The versionCode of the copy of this app that is installed. */
    public static int installedVersionCode(Context ctx) {
        try {
            PackageInfo pi = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0);
            return pi.versionCode;
        } catch (Exception e) {
            return 0;
        }
    }

    /**
     * Starts a background check if one is due (at most one attempt
     * per 24 hours) and the phone is online. onFound runs (on the
     * background thread) only when the check leaves a pending
     * update stored. Never blocks, never throws.
     */
    public static void maybeCheck(final Context ctx, final Runnable onFound) {
        new Thread(() -> {
            try {
                SharedPreferences p = prefs(ctx);
                long last = p.getLong(PREF_LAST_CHECK, 0);
                if (System.currentTimeMillis() - last < CHECK_EVERY_MS) return;
                if (!isOnline(ctx)) return; // offline: no attempt, no UI
                p.edit().putLong(PREF_LAST_CHECK, System.currentTimeMillis()).apply();
                Info found = fetchEntry(ctx);
                if (found != null && found.versionCode > installedVersionCode(ctx)) {
                    p.edit()
                            .putInt(PREF_FOUND_CODE, found.versionCode)
                            .putString(PREF_FOUND_NAME, found.versionName)
                            .putString(PREF_FOUND_NEWS, found.whatsNew)
                            .putString(PREF_FOUND_URL, found.downloadUrl)
                            .apply();
                } else {
                    // The catalogue no longer offers anything newer
                    // (or could not be read): forget any old find.
                    if (found != null) {
                        p.edit().remove(PREF_FOUND_CODE).apply();
                    }
                }
                if (onFound != null && pendingUpdate(ctx) != null) onFound.run();
            } catch (Exception ignored) {
                // An update check must never disturb the app.
            }
        }, "hatch-update-check").start();
    }

    /**
     * The update the Home card should show right now, or null:
     * a newer version was found, and the user has not skipped
     * exactly that version.
     */
    public static Info pendingUpdate(Context ctx) {
        try {
            SharedPreferences p = prefs(ctx);
            int code = p.getInt(PREF_FOUND_CODE, 0);
            if (code <= installedVersionCode(ctx)) return null;
            if (code == p.getInt(PREF_SKIPPED, 0)) return null;
            return new Info(code,
                    p.getString(PREF_FOUND_NAME, ""),
                    p.getString(PREF_FOUND_NEWS, ""),
                    p.getString(PREF_FOUND_URL, ""));
        } catch (Exception e) {
            return null;
        }
    }

    /** "Skip for now": this version never prompts again; a higher one will. */
    public static void skip(Context ctx, int versionCode) {
        prefs(ctx).edit().putInt(PREF_SKIPPED, versionCode).apply();
    }

    /**
     * Downloads the update file into the app's cache (the folder
     * ApkProvider serves to the installer). Runs on the caller's
     * (background) thread. Returns the finished file, or null when
     * the download did not complete.
     */
    public static File download(Context ctx, Info info, Progress progress) {
        File dir = ApkProvider.downloadDir(ctx);
        File target = new File(dir, "ziijhayhatch-update.apk");
        File part = new File(dir, "ziijhayhatch-update.apk.part");
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(info.downloadUrl).openConnection();
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(30000);
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) return null;
            long total = conn.getContentLengthLong();
            long done = 0;
            try (InputStream in = conn.getInputStream();
                 FileOutputStream out = new FileOutputStream(part)) {
                byte[] buf = new byte[32768];
                int n;
                while ((n = in.read(buf)) != -1) {
                    out.write(buf, 0, n);
                    done += n;
                    if (progress != null) progress.onProgress(done, total);
                }
            }
            if (!part.isFile() || part.length() == 0) return null;
            if (total > 0 && part.length() != total) {
                part.delete();
                return null;
            }
            if (target.exists()) target.delete();
            return part.renameTo(target) ? target : null;
        } catch (Exception e) {
            if (part.exists()) part.delete();
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static boolean isOnline(Context ctx) {
        try {
            ConnectivityManager cm = (ConnectivityManager)
                    ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return false;
            Network net = cm.getActiveNetwork();
            if (net == null) return false;
            NetworkCapabilities caps = cm.getNetworkCapabilities(net);
            return caps != null
                    && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
        } catch (Exception e) {
            return false;
        }
    }

    /** Fetches the catalogue and returns this app's entry, or null. */
    private static Info fetchEntry(Context ctx) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(CATALOGUE_URL).openConnection();
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(15000);
            if (conn.getResponseCode() != 200) return null;
            ByteArrayOutputStream body = new ByteArrayOutputStream();
            try (InputStream in = conn.getInputStream()) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) != -1) {
                    body.write(buf, 0, n);
                    if (body.size() > MAX_CATALOGUE_BYTES) return null;
                }
            }
            JSONObject root = new JSONObject(body.toString("UTF-8"));
            JSONArray apps = root.optJSONArray("apps");
            if (apps == null) return null;
            for (int i = 0; i < apps.length(); i++) {
                JSONObject app = apps.optJSONObject(i);
                if (app == null) continue;
                if (!ctx.getPackageName().equals(app.optString("package"))) continue;
                return new Info(
                        app.optInt("versionCode", 0),
                        app.optString("versionName", ""),
                        app.optString("whatsNew", ""),
                        app.optString("downloadUrl", ""));
            }
            return null;
        } catch (Exception e) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }
}
