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
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;

/**
 * The app's small self-update check.
 *
 * The list of CJVFX apps (the same catalogue the CJ Hub
 * uses) lives in one JSON file in a public repository. At most
 * once a day, and only when the phone is online, this class reads
 * that file and compares the version listed for this app against
 * the version installed. When the listed one is newer, the Home
 * screen shows an "Update found" card with the what's-new text
 * and Download / Skip choices, and the same news also pops up
 * once per version inside the app (see UpdatePopupPolicy for
 * when exactly). Settings → "Check for updates" runs the same
 * check on demand and always reports its answer.
 *
 * The automatic check is silent on failure by design: offline, a
 * missing catalogue, or a broken one simply means no card. The
 * check never runs on the UI thread, and nothing is downloaded
 * until the user taps Download on the card. When the catalogue
 * carries a sha256 for an update, the downloaded file must match
 * it before the installer ever sees it.
 */
public final class UpdateCheck {

    /** The one place the shared catalogue is fetched from. */
    /** Primary catalogue home (the CJVFX account). */
    public static final String CATALOGUE_URL =
            "https://raw.githubusercontent.com/ceejvfx/ceejvfx-apps/main/catalogue.json";

    /** Fallback catalogue home (the pre-rebrand account), tried
     *  whenever the primary cannot be read. */
    public static final String CATALOGUE_URL_FALLBACK =
            "https://raw.githubusercontent.com/ziijhayvfx/ziijhay-apps/main/catalogue.json";

    /** The Hub's package, offered when an entry has no direct link. */
    public static final String HUB_PACKAGE = "com.cjd.ziijhayhub";

    private static final long CHECK_EVERY_MS = 24L * 60L * 60L * 1000L;
    private static final int MAX_CATALOGUE_BYTES = 512 * 1024;
    private static final long MAX_DOWNLOAD_BYTES = 200L * 1024L * 1024L;
    private static volatile long lastAutoAttemptMs = 0;

    private static final String PREF_LAST_CHECK = "update_last_check_ms";
    private static final String PREF_SKIPPED = "update_skipped_version";
    private static final String PREF_FOUND_CODE = "update_found_code";
    private static final String PREF_FOUND_NAME = "update_found_name";
    private static final String PREF_FOUND_NEWS = "update_found_news";
    private static final String PREF_FOUND_URL = "update_found_url";
    private static final String PREF_FOUND_SHA256 = "update_found_sha256";
    private static final String PREF_POPUP_SHOWN = "update_popup_shown_code";

    private UpdateCheck() {
    }

    /** One update the catalogue says is ready for this app. */
    public static final class Info {
        public final int versionCode;
        public final String versionName;
        public final String whatsNew;
        public final String downloadUrl;
        /** The catalogue's SHA-256 of the update file, or "" when
         *  the catalogue does not give one (then no check runs). */
        public final String sha256;

        Info(int versionCode, String versionName, String whatsNew,
             String downloadUrl, String sha256) {
            this.versionCode = versionCode;
            this.versionName = versionName;
            this.whatsNew = whatsNew;
            this.downloadUrl = downloadUrl;
            this.sha256 = sha256 == null ? "" : sha256;
        }
    }

    /** How a download ended: the finished file, or why not. */
    public static final class DownloadResult {
        /** The downloaded file, ready to install; null on failure. */
        public final File file;
        /** True when the file arrived whole but did not match the
         *  catalogue's SHA-256, so it was deleted, not installed. */
        public final boolean checksumFailed;

        DownloadResult(File file, boolean checksumFailed) {
            this.file = file;
            this.checksumFailed = checksumFailed;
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
                // A failed read must not suppress checks for a day;
                // only a successful one starts the 24-hour clock.
                // Within one app run, do not retry in a tight loop.
                if (System.currentTimeMillis() - lastAutoAttemptMs < 60L * 60L * 1000L) return;
                if (!isOnline(ctx)) return; // offline: no attempt, no UI
                lastAutoAttemptMs = System.currentTimeMillis();
                Info found = fetchEntry(ctx);
                if (found != null) {
                    p.edit().putLong(PREF_LAST_CHECK, System.currentTimeMillis()).apply();
                    storeFound(ctx, found);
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
                    p.getString(PREF_FOUND_URL, ""),
                    p.getString(PREF_FOUND_SHA256, ""));
        } catch (Exception e) {
            return null;
        }
    }

    /** "Skip for now": this version never prompts again; a higher one will. */
    public static void skip(Context ctx, int versionCode) {
        prefs(ctx).edit().putInt(PREF_SKIPPED, versionCode).apply();
    }

    /**
     * Remembers what a successful catalogue read means: a newer
     * entry becomes the pending update; anything else clears an
     * older find, so a version the catalogue no longer offers
     * stops prompting.
     */
    private static void storeFound(Context ctx, Info found) {
        SharedPreferences p = prefs(ctx);
        if (found.versionCode > installedVersionCode(ctx)) {
            p.edit()
                    .putInt(PREF_FOUND_CODE, found.versionCode)
                    .putString(PREF_FOUND_NAME, found.versionName)
                    .putString(PREF_FOUND_NEWS, found.whatsNew)
                    .putString(PREF_FOUND_URL, found.downloadUrl)
                    .putString(PREF_FOUND_SHA256, found.sha256)
                    .apply();
        } else {
            p.edit().remove(PREF_FOUND_CODE).apply();
        }
    }

    /** The version whose popup has already been shown on this
     *  install (0 = none). The popup appears at most once per
     *  version; the Home card keeps offering the update after. */
    public static int popupShownVersion(Context ctx) {
        return prefs(ctx).getInt(PREF_POPUP_SHOWN, 0);
    }

    /** Remembers that this version's popup has been shown. */
    public static void markPopupShown(Context ctx, int versionCode) {
        prefs(ctx).edit().putInt(PREF_POPUP_SHOWN, versionCode).apply();
    }

    /** What a check the user asked for can report back. */
    public enum CheckResult {
        /** A newer, not-skipped version is ready. */
        FOUND,
        /** The catalogue was read and nothing newer is offered. */
        LATEST,
        /** The phone is offline, so no check could be made. */
        OFFLINE,
        /** The catalogue could not be read. */
        FAILED
    }

    /** The answer of a manual check, delivered on its own thread. */
    public interface CheckCallback {
        void onCheckResult(CheckResult result);
    }

    /**
     * A check the user asked for (Settings → Check for updates):
     * runs at once on its own thread, ignoring the once-a-day
     * limit the automatic check keeps (a manual check also
     * restarts that clock), and always reports back — unlike the
     * automatic check it is not silent, because the user is
     * waiting for an answer.
     */
    public static void checkNow(final Context ctx, final CheckCallback callback) {
        new Thread(() -> {
            CheckResult result;
            try {
                if (!isOnline(ctx)) {
                    result = CheckResult.OFFLINE;
                } else {
                    Info found = fetchEntry(ctx);
                    if (found == null) {
                        result = CheckResult.FAILED;
                    } else {
                        prefs(ctx).edit()
                                .putLong(PREF_LAST_CHECK, System.currentTimeMillis())
                                .apply();
                        storeFound(ctx, found);
                        result = pendingUpdate(ctx) != null
                                ? CheckResult.FOUND : CheckResult.LATEST;
                    }
                }
            } catch (Exception e) {
                result = CheckResult.FAILED;
            }
            if (callback != null) callback.onCheckResult(result);
        }, "hatch-update-check-now").start();
    }

    /**
     * Downloads the update file into the app's cache (the folder
     * ApkProvider serves to the installer). Runs on the caller's
     * (background) thread. When the catalogue gave a SHA-256 for
     * this update, the finished download is hashed and compared
     * before it is handed over: a mismatch deletes the file and
     * reports checksumFailed, so a damaged or swapped file is
     * never installed. With no checksum in the catalogue, the
     * download behaves exactly as it always has.
     */
    public static DownloadResult download(Context ctx, Info info, Progress progress) {
        File dir = ApkProvider.downloadDir(ctx);
        File target = new File(dir, "cjhatch-update.apk");
        File part = new File(dir, "cjhatch-update.apk.part");
        HttpURLConnection conn = null;
        try {
            URL url = new URL(info.downloadUrl);
            if (!"https".equalsIgnoreCase(url.getProtocol())) {
                return new DownloadResult(null, false);
            }
            conn = (HttpURLConnection) url.openConnection();
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(30000);
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) return new DownloadResult(null, false);
            long total = conn.getContentLengthLong();
            if (total > MAX_DOWNLOAD_BYTES) return new DownloadResult(null, false);
            long done = 0;
            try (InputStream in = conn.getInputStream();
                 FileOutputStream out = new FileOutputStream(part)) {
                byte[] buf = new byte[32768];
                int n;
                while ((n = in.read(buf)) != -1) {
                    done += n;
                    if (done > MAX_DOWNLOAD_BYTES) throw new java.io.IOException("Too large");
                    out.write(buf, 0, n);
                    if (progress != null) progress.onProgress(done, total);
                }
            }
            if (!part.isFile() || part.length() == 0) {
                part.delete();
                return new DownloadResult(null, false);
            }
            if (total > 0 && part.length() != total) {
                part.delete();
                return new DownloadResult(null, false);
            }
            String want = info.sha256 == null ? "" : info.sha256.trim().toLowerCase();
            if (!want.isEmpty() && !want.equals(sha256Hex(part))) {
                part.delete();
                return new DownloadResult(null, true);
            }
            if (target.exists()) target.delete();
            File doneFile = part.renameTo(target) ? target : null;
            return new DownloadResult(doneFile, false);
        } catch (Exception e) {
            if (part.exists()) part.delete();
            return new DownloadResult(null, false);
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /** The SHA-256 of a file as lowercase hex, or null on failure. */
    private static String sha256Hex(File file) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (InputStream in = new FileInputStream(file)) {
                byte[] buf = new byte[32768];
                int n;
                while ((n = in.read(buf)) != -1) digest.update(buf, 0, n);
            }
            StringBuilder sb = new StringBuilder();
            for (byte b : digest.digest()) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (Exception e) {
            return null;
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

    /** Fetches the catalogue (primary, then fallback) and
     *  returns this app's entry, or null. */
    private static Info fetchEntry(Context ctx) {
        Info info = fetchEntryFrom(ctx, CATALOGUE_URL);
        if (info == null) info = fetchEntryFrom(ctx, CATALOGUE_URL_FALLBACK);
        return info;
    }

    private static Info fetchEntryFrom(Context ctx, String url) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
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
                if (app.optInt("versionCode", 0) <= 0) return null;
                return new Info(
                        app.optInt("versionCode", 0),
                        app.optString("versionName", ""),
                        app.optString("whatsNew", ""),
                        app.optString("downloadUrl", ""),
                        app.optString("sha256", ""));
            }
            return null;
        } catch (Exception e) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }
}
