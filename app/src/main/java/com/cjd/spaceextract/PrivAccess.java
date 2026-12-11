package com.cjd.spaceextract;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;

import java.io.File;

import rikka.shizuku.Shizuku;

/**
 * How Hatch by CJVFX reaches folders Android normally keeps shut —
 * Android/data and Android/obb on newer Android. The user picks
 * one way in on the game's-folder screen and it is remembered:
 *
 *   "root"    — a helper process started through `su`
 *               (see RootBackend / RootHelperMain).
 *   "shizuku" — the same helper hosted by the Shizuku app
 *               (see ShizukuBackend / PrivShizukuService).
 *
 * This class owns the mode choice, the root / Shizuku status
 * checks, and hands out a ready PrivBackend for the current
 * mode. Status results are cached: probing root spawns a `su`
 * process (seconds, with a Magisk prompt), and binding Shizuku
 * is not free either, so screens read the cache instantly and
 * refresh it in the background (see refreshRootAsync /
 * refreshShizukuAsync in MainActivity).
 */
public final class PrivAccess {

    public static final String MODE_ROOT = "root";
    public static final String MODE_SHIZUKU = "shizuku";

    public static final String SHIZUKU_PACKAGE = "moe.shizuku.privileged.api";

    private static final String PREF_ACCESS_MODE = "access_mode";

    /** Shizuku states, mirroring the checks Shizuku itself needs. */
    public enum ShizukuState {
        NOT_INSTALLED, NOT_RUNNING, NEEDS_PERMISSION, READY
    }

    private static volatile Boolean cachedRoot;
    private static volatile ShizukuState cachedShizuku;
    private static PrivBackend cachedBackend;
    private static String cachedBackendMode;

    private PrivAccess() {
    }

    // ------------------------------------------------------------ mode

    public static String mode(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(
                ExtractionService.PREFS, Context.MODE_PRIVATE);
        return prefs.getString(PREF_ACCESS_MODE, "");
    }

    public static void setMode(Context context, String mode) {
        context.getSharedPreferences(ExtractionService.PREFS, Context.MODE_PRIVATE)
                .edit().putString(PREF_ACCESS_MODE, mode).apply();
        synchronized (PrivAccess.class) {
            if (cachedBackend != null && !mode.equals(cachedBackendMode)) {
                try {
                    cachedBackend.close();
                } catch (Exception ignored) {
                }
                cachedBackend = null;
                cachedBackendMode = null;
            }
        }
    }

    // ------------------------------------------------------------ root

    /** Last known root answer, or null when never probed. Instant. */
    public static Boolean peekRoot() {
        return cachedRoot;
    }

    /** Blocking probe (spawns `su`); call off the UI thread. */
    public static boolean probeRoot() {
        boolean ok = RootBackend.detectRoot();
        cachedRoot = ok;
        return ok;
    }

    // ------------------------------------------------------------ shizuku

    /** Last known Shizuku state, or null when never checked. Instant. */
    public static ShizukuState peekShizuku() {
        return cachedShizuku;
    }

    public static boolean shizukuInstalled(Context context) {
        try {
            context.getPackageManager().getPackageInfo(SHIZUKU_PACKAGE, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    /** Live Shizuku check; cheap enough off the UI thread. */
    public static ShizukuState shizukuState(Context context) {
        ShizukuState state;
        if (!shizukuInstalled(context)) {
            state = ShizukuState.NOT_INSTALLED;
        } else {
            try {
                if (!Shizuku.pingBinder()) {
                    state = ShizukuState.NOT_RUNNING;
                } else if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                    state = ShizukuState.READY;
                } else {
                    state = ShizukuState.NEEDS_PERMISSION;
                }
            } catch (Throwable t) {
                state = ShizukuState.NOT_RUNNING;
            }
        }
        cachedShizuku = state;
        return state;
    }

    // ------------------------------------------------------------ backend

    /**
     * A backend for the given mode, or null when that way in is
     * not usable right now. "path" answers a plain FileBackend
     * (used when direct paths work, e.g. All Files Access on
     * older Android). Root / Shizuku backends are cached and
     * shared; the root one connects lazily on first use.
     */
    public static synchronized PrivBackend backendFor(Context context, String mode) {
        if (MODE_ROOT.equals(mode)) {
            if (cachedBackend == null || !MODE_ROOT.equals(cachedBackendMode)) {
                String apk = context.getApplicationInfo().sourceDir;
                cachedBackend = new RootBackend(apk);
                cachedBackendMode = MODE_ROOT;
            }
            return cachedBackend;
        }
        if (MODE_SHIZUKU.equals(mode)) {
            if (cachedBackend == null || !MODE_SHIZUKU.equals(cachedBackendMode)) {
                cachedBackend = new ShizukuBackend(context.getApplicationContext());
                cachedBackendMode = MODE_SHIZUKU;
            }
            return cachedBackend;
        }
        if ("path".equals(mode)) {
            return new FileBackend();
        }
        return null;
    }

    /** The storage root the game folders live under. */
    public static File storageRoot() {
        return android.os.Environment.getExternalStorageDirectory();
    }
}
