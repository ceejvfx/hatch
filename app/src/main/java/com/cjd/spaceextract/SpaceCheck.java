package com.cjd.spaceextract;

import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.StatFs;
import android.os.storage.StorageManager;
import android.os.storage.StorageVolume;
import android.provider.DocumentsContract;

import java.io.File;

/**
 * Friendly space math for the "Ready to extract" screen.
 *
 * Works out which storage volume (internal storage, SD card, …) the
 * ZIP and the chosen folder live on, and how much free space that
 * volume has. Returns -1 when a value cannot be determined.
 *
 * Android-only.
 */
public final class SpaceCheck {

    private SpaceCheck() {
    }

    /** Volume id of a document Uri ("primary", an SD card id, …), or null. */
    public static String volumeIdOfDocument(Uri uri) {
        try {
            if (uri == null) return null;
            String id;
            if (DocumentsContract.isTreeUri(uri)) {
                id = DocumentsContract.getTreeDocumentId(uri);
            } else if (DocumentsContract.isDocumentUri(null, uri)) {
                id = DocumentsContract.getDocumentId(uri);
            } else {
                return null;
            }
            return volumeIdOfDocId(id);
        } catch (Exception e) {
            return null;
        }
    }

    static String volumeIdOfDocId(String docId) {
        if (docId == null) return null;
        if (docId.startsWith("raw:")) {
            String path = docId.substring(4);
            if (path.startsWith("/storage/emulated/")) return "primary";
            if (path.startsWith("/storage/")) {
                String rest = path.substring("/storage/".length());
                int slash = rest.indexOf('/');
                String vol = slash >= 0 ? rest.substring(0, slash) : rest;
                return vol.isEmpty() ? null : vol;
            }
            return "primary";
        }
        int colon = docId.indexOf(':');
        if (colon > 0) {
            String vol = docId.substring(0, colon);
            // The Downloads provider uses ids like "msf:123" — those
            // files live on the main storage.
            if (vol.equals("msf") || vol.equals("downloads")) return "primary";
            return vol;
        }
        return null;
    }

    /** Free bytes on the given volume, or -1 when unknown. */
    public static long freeBytesOnVolume(Context ctx, String volumeId) {
        if (volumeId == null) return -1;
        try {
            StorageManager sm = (StorageManager) ctx.getSystemService(Context.STORAGE_SERVICE);
            if (sm == null) return -1;
            for (StorageVolume v : sm.getStorageVolumes()) {
                boolean primary = v.isPrimary();
                String uuid = v.getUuid();
                boolean match = primary ? volumeId.equals("primary")
                        : volumeId.equals(uuid);
                if (!match) continue;
                File dir = null;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    dir = v.getDirectory();
                }
                if (dir == null) {
                    dir = fallbackDir(ctx, primary, uuid);
                }
                if (dir != null) {
                    return new StatFs(dir.getAbsolutePath()).getAvailableBytes();
                }
            }
        } catch (Exception ignored) {
        }
        return -1;
    }

    private static File fallbackDir(Context ctx, boolean primary, String uuid) {
        if (primary) return Environment.getExternalStorageDirectory();
        if (uuid == null) return null;
        File[] dirs = ctx.getExternalFilesDirs(null);
        if (dirs != null) {
            for (File d : dirs) {
                if (d == null) continue;
                String p = d.getAbsolutePath();
                String marker = "/storage/" + uuid + "/";
                if (p.contains(marker)) {
                    return new File("/storage/" + uuid);
                }
            }
        }
        return null;
    }

    // ------------------------------------------------------------------
    // Real file paths (used by the built-in file browser)
    // ------------------------------------------------------------------

    /** Free bytes on the volume that holds this path, or -1. */
    public static long freeBytesForPath(File f) {
        try {
            File p = f;
            while (p != null && !p.exists()) p = p.getParentFile();
            if (p == null) return -1;
            return new StatFs(p.getAbsolutePath()).getAvailableBytes();
        } catch (Exception e) {
            return -1;
        }
    }

    /** True when both paths live on the same storage volume. */
    public static boolean sameVolume(File a, File b) {
        try {
            long fa = android.system.Os.statvfs(a.getAbsolutePath()).f_fsid;
            long fb = android.system.Os.statvfs(b.getAbsolutePath()).f_fsid;
            return fa == fb;
        } catch (Exception e) {
            // If we cannot tell, the safe assumption for the space
            // check is that they are different (needs the full room).
            return false;
        }
    }

    /** True when both Uris live on the same storage volume. */
    public static boolean sameVolume(Uri a, Uri b) {
        String va = volumeIdOfDocument(a);
        String vb = volumeIdOfDocument(b);
        if (va == null || vb == null) {
            // If we cannot tell, the safe assumption for the space
            // check is that they are different (needs the full room).
            return false;
        }
        return va.equals(vb);
    }
}
