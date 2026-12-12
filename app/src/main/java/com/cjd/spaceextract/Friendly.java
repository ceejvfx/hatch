package com.cjd.spaceextract;

import java.util.Locale;

/** Small helpers for showing numbers the way people expect them,
 *  plus the plain-English guide text and its show-once rule.
 *  Pure Java, so the desktop proofs can test it. */
public final class Friendly {

    private Friendly() {
    }

    /** The one main action, named the same everywhere it appears. */
    public static final String CHOOSE_ZIP = "Choose a ZIP to open";

    public static final String GUIDE_TITLE = "How Hatch works";

    public static final String GUIDE_BODY =
            "Hatch opens a ZIP file even when your phone is almost full.\n\n"
            + "1. Choose a ZIP to open.\n"
            + "2. Check what is inside and where the files will go.\n"
            + "3. Tap Start and wait for it to finish.\n\n"
            + "Why it saves space: a normal app needs room for the ZIP and "
            + "all the files inside it at the same time. Hatch takes the "
            + "files out one by one and shrinks the ZIP as each file is "
            + "safely saved, so you mainly need room for the largest file "
            + "inside.\n\n"
            + "Please know: as it works, the ZIP shrinks and is gone when "
            + "it finishes, but all the files inside are complete. If you "
            + "still need the ZIP itself, make a copy first, or turn on "
            + "\"Keep the original ZIP after extracting\" before you "
            + "start.\n\n"
            + "Hatch works offline. You can read this guide again any time "
            + "in Settings, under Help.";

    /** The first-run guide shows once, and never interrupts a job
     *  or a file that was just shared/opened into Hatch. */
    public static boolean shouldShowGuide(boolean seen, boolean busy) {
        return !seen && !busy;
    }

    /** 1234567 -> "1.2 MB", 4600000000 -> "4.3 GB" */
    public static String formatBytes(long bytes) {
        if (bytes < 0) bytes = 0;
        final String[] units = {"B", "KB", "MB", "GB", "TB"};
        double value = bytes;
        int unit = 0;
        while (value >= 1024 && unit < units.length - 1) {
            value /= 1024;
            unit++;
        }
        if (unit == 0) {
            return bytes + " B";
        }
        String num = String.format(Locale.US, "%.1f", value);
        if (num.endsWith(".0")) num = num.substring(0, num.length() - 2);
        return num + " " + units[unit];
    }

    /** Display name for a picked file path/uri tail. */
    public static String shortName(String name) {
        if (name == null) return "ZIP file";
        int slash = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
        if (slash >= 0 && slash < name.length() - 1) {
            return name.substring(slash + 1);
        }
        return name;
    }
}
