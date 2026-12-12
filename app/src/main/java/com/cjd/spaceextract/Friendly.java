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

    public static final String GUIDE_TITLE = "Help";

    public static final String GUIDE_BODY =
            "Hatch opens a ZIP file even when your phone is almost full.\n\n"
            + "Open a file in 3 steps\n"
            + "1. Choose a ZIP to open.\n"
            + "2. Check what is inside and where the files will go.\n"
            + "3. Tap Start and wait for it to finish.\n\n"
            + "How Hatch saves space\n"
            + "A normal app needs room for the ZIP and all the files "
            + "inside it at the same time. Hatch takes the files out "
            + "one by one and shrinks the ZIP as each file is safely "
            + "saved, so you mainly need room for the largest file "
            + "inside.\n\n"
            + "What happens to the original ZIP?\n"
            + "As Hatch works, the ZIP shrinks and is gone when it "
            + "finishes, but all the files inside are complete. If you "
            + "still need the ZIP itself, make a copy first, or turn on "
            + "\"Keep the original ZIP after extracting\" on the check "
            + "screen before you start. Keeping the ZIP needs room for "
            + "all the files inside. A ZIP shared read-only from "
            + "another app is always kept, and the check screen says "
            + "so.\n\n"
            + "Files Hatch can open\n"
            + "ZIP files, including password ZIPs (traditional and "
            + "AES). You are asked for the password when you start, and "
            + "it is never stored. 7z files open the normal way and are "
            + "kept. RAR files also open the normal way and are kept, "
            + "but only files stored without compression can be taken "
            + "out yet. Password-protected 7z and RAR files cannot be "
            + "opened yet, and very large ZIP64 or multi-part ZIPs get "
            + "a clear message instead. If some files inside cannot be "
            + "opened yet, Hatch tells you before you start.\n\n"
            + "If a file is damaged\n"
            + "Hatch checks every file as it comes out. If a file is "
            + "damaged, Hatch stops at once and does not shrink the ZIP "
            + "any further, so nothing else is lost. Files already "
            + "saved stay saved.\n\n"
            + "Saving into a game folder\n"
            + "Newer Android keeps apps out of Android/data and "
            + "Android/obb. Pick one way in (Root, Shizuku, or Folders "
            + "on this phone) and Hatch remembers it. The Shizuku and "
            + "root setup guides are on that screen.\n\n"
            + "Works offline\n"
            + "Works offline \u2014 online just makes it better. "
            + "Extracting, password ZIPs, the file browser, history "
            + "and every setting work with no internet at all. Being "
            + "online only helps with one optional extra: checking for "
            + "a newer version of Hatch. That check never uploads your "
            + "files.\n\n"
            + "You can read this help again any time from the Help "
            + "button on Home or in Settings.";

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
