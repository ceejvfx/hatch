package com.cjd.spaceextract;

import android.content.Context;
import android.os.Build;

import java.io.File;
import java.io.FileOutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * Keeps the last crash as a plain-text report the user can copy
 * from Settings and send wherever they like. Nothing is uploaded:
 * Hatch works offline, and a report only leaves the phone when
 * the user pastes it somewhere themselves. The report contains
 * the app version, phone model, Android version and the stack
 * trace — never file contents, file names from jobs, or passwords.
 */
final class CrashReport {
    private static final String FILE_NAME = "last_crash.txt";
    private static boolean installed;

    private CrashReport() { }

    static synchronized void install(final Context ctx) {
        if (installed) return;
        installed = true;
        final Context app = ctx.getApplicationContext();
        final Thread.UncaughtExceptionHandler previous =
                Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, error) -> {
            try {
                StringWriter sw = new StringWriter();
                error.printStackTrace(new PrintWriter(sw));
                String version = "?";
                try {
                    version = app.getPackageManager()
                            .getPackageInfo(app.getPackageName(), 0).versionName;
                } catch (Exception ignored) { }
                String text = "Hatch by CJVFX crash report\n"
                        + "Version: " + version + "\n"
                        + "Phone: " + Build.MANUFACTURER + " " + Build.MODEL + "\n"
                        + "Android: " + Build.VERSION.RELEASE
                        + " (API " + Build.VERSION.SDK_INT + ")\n"
                        + "Thread: " + thread.getName() + "\n\n"
                        + sw;
                try (FileOutputStream out = new FileOutputStream(
                        new File(app.getFilesDir(), FILE_NAME))) {
                    out.write(text.getBytes(StandardCharsets.UTF_8));
                }
            } catch (Exception ignored) {
            }
            if (previous != null) previous.uncaughtException(thread, error);
        });
    }

    static String read(Context ctx) {
        try {
            File f = new File(ctx.getFilesDir(), FILE_NAME);
            if (!f.exists()) return null;
            return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return null;
        }
    }

    static boolean has(Context ctx) {
        return new File(ctx.getFilesDir(), FILE_NAME).exists();
    }

    static void clear(Context ctx) {
        File f = new File(ctx.getFilesDir(), FILE_NAME);
        if (f.exists()) f.delete();
    }
}
