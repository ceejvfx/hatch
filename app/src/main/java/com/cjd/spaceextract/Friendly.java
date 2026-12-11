package com.cjd.spaceextract;

import java.util.Locale;

/** Small helpers for showing numbers the way people expect them. */
public final class Friendly {

    private Friendly() {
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
