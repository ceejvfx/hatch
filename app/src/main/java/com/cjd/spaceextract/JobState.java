package com.cjd.spaceextract;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * A saved, unfinished extraction job.
 *
 * Why this exists: once extraction starts, the end of the ZIP (where
 * its table of contents lives) is gradually consumed, so the job can
 * NOT be rebuilt from the ZIP alone. Everything needed to continue —
 * the file list, which files are done, and how far the ZIP has
 * shrunk — is saved here after every finished file.
 *
 * If the app is closed, killed, or the phone restarts, opening the
 * app again finds this record and offers to continue the same job.
 *
 * Android-only (uses org.json from the framework).
 */
public class JobState {

    private static final String FILE_NAME = "job_state.json";
    private static final String FAILED_FILE_NAME = "failed_job_state.json";

    public String zipUri;
    public String zipName;
    public String destTreeUri;
    // Destination kind: "folder" (destPath / destTreeUri, the
    // original behaviour) or "game" (a game's Android/data or
    // Android/obb folder, reached through gameAccess + gameRoot).
    public String destKind = "folder";
    public String gameAccess;  // "root" | "shizuku" | "path"
    public String gameRoot;    // absolute path of the game folder
    public String gameLabel;   // shown to the user, e.g. "Game — OBB folder"
    // Archive format: "zip" (the shrink engine) or "7z" / "rar"
    // (the plain reader in SimpleArchive; no shrinking there).
    public String format = "zip";
    // Real file paths, used when the ZIP came from the built-in file
    // browser instead of the system picker. Exactly one style is set:
    // zipUri/destTreeUri (picker) or zipPath/destPath (browser).
    public String zipPath;
    public String destPath;
    public List<String> destSegments = new ArrayList<>();
    public String destDisplay;
    public long originalSize;
    public long currentLength;     // how long the ZIP is right now
    public boolean keepZip;
    public long freedTotal;        // space saved by this job so far
    public List<SpaceExtractor.EntryInfo> entries = new ArrayList<>();
    public List<Boolean> done = new ArrayList<>();

    // ------------------------------------------------------------------

    public boolean zipFormat() {
        return format == null || "zip".equals(format);
    }

    public int totalFiles() {
        return entries.size();
    }

    public int doneCount() {
        int n = 0;
        for (Boolean b : done) if (b) n++;
        return n;
    }

    public long totalContentBytes() {
        long t = 0;
        for (SpaceExtractor.EntryInfo e : entries) if (!e.directory) t += e.uncompressedSize;
        return t;
    }

    public long doneContentBytes() {
        long t = 0;
        for (int i = 0; i < entries.size(); i++) {
            if (done.get(i) && !entries.get(i).directory) t += entries.get(i).uncompressedSize;
        }
        return t;
    }

    public int percentDone() {
        long total = totalContentBytes();
        if (total <= 0) return entries.isEmpty() ? 100 : 0;
        return (int) (doneContentBytes() * 100 / total);
    }

    /** Entries not yet extracted, in the order they were listed. */
    public List<SpaceExtractor.EntryInfo> remainingEntries() {
        List<SpaceExtractor.EntryInfo> out = new ArrayList<>();
        for (int i = 0; i < entries.size(); i++) {
            if (!done.get(i)) out.add(entries.get(i));
        }
        return out;
    }

    /** Full-list index of an entry object from remainingEntries(). */
    public int fullIndexOf(SpaceExtractor.EntryInfo e) {
        for (int i = 0; i < entries.size(); i++) {
            if (entries.get(i) == e) return i;
        }
        return -1;
    }

    // ------------------------------------------------------------------
    // Persistence
    // ------------------------------------------------------------------

    private static File file(Context ctx) {
        return new File(ctx.getFilesDir(), FILE_NAME);
    }

    private static File failedFile(Context ctx) {
        return new File(ctx.getFilesDir(), FAILED_FILE_NAME);
    }

    /** A job that stopped on a damaged file is kept separately so
     *  the result screen can offer Rescue mode for it. */
    public void saveFailed(Context ctx) {
        saveTo(failedFile(ctx));
    }

    public static JobState loadFailed(Context ctx) {
        return loadFrom(failedFile(ctx));
    }

    public static boolean failedExists(Context ctx) {
        return failedFile(ctx).exists();
    }

    public static void clearFailed(Context ctx) {
        File f = failedFile(ctx);
        if (f.exists()) f.delete();
    }

    public static boolean exists(Context ctx) {
        return file(ctx).exists();
    }

    /** Cheap change stamp (existence + last-modified + length), so
     *  a caller can tell whether the saved job changed WITHOUT
     *  reading and parsing the whole file. -1 when there is none. */
    public static long stamp(Context ctx) {
        File f = file(ctx);
        if (!f.exists()) return -1L;
        return f.lastModified() * 31L + f.length();
    }

    public static void clear(Context ctx) {
        File f = file(ctx);
        if (f.exists()) f.delete();
    }

    public void save(Context ctx) {
        saveTo(file(ctx));
    }

    private void saveTo(File target) {
        try {
            JSONObject o = new JSONObject();
            o.put("zipUri", zipUri);
            o.put("zipName", zipName);
            o.put("destTreeUri", destTreeUri);
            o.put("destKind", destKind);
            o.put("gameAccess", gameAccess);
            o.put("gameRoot", gameRoot);
            o.put("gameLabel", gameLabel);
            o.put("format", format);
            o.put("zipPath", zipPath);
            o.put("destPath", destPath);
            JSONArray segs = new JSONArray();
            for (String s : destSegments) segs.put(s);
            o.put("destSegments", segs);
            o.put("destDisplay", destDisplay);
            o.put("originalSize", originalSize);
            o.put("currentLength", currentLength);
            o.put("keepZip", keepZip);
            o.put("freedTotal", freedTotal);
            JSONArray arr = new JSONArray();
            for (int i = 0; i < entries.size(); i++) {
                SpaceExtractor.EntryInfo e = entries.get(i);
                JSONObject je = new JSONObject();
                je.put("name", e.name);
                je.put("method", e.method);
                je.put("crc", e.crc);
                je.put("comp", e.compressedSize);
                je.put("uncomp", e.uncompressedSize);
                je.put("lho", e.localHeaderOffset);
                je.put("dataStart", e.dataStart);
                je.put("dir", e.directory);
                je.put("enc", e.encrypted);
                je.put("flags", e.flags);
                je.put("dosTime", e.dosTime);
                je.put("aesStrength", e.aesStrength);
                je.put("aesVersion", e.aesVersion);
                je.put("actualMethod", e.actualMethod);
                je.put("done", done.get(i));
                arr.put(je);
            }
            o.put("entries", arr);
            byte[] bytes = o.toString().getBytes(StandardCharsets.UTF_8);
            // Atomic replace: a kill mid-save must never leave a
            // torn job file, because the ZIP may already have
            // shrunk and this record is the only way to resume.
            File tmp = new File(target.getParentFile(), target.getName() + ".tmp");
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(bytes);
                out.getFD().sync();
            }
            if (!tmp.renameTo(target)) {
                tmp.delete();
                throw new java.io.IOException("Could not save the job.");
            }
        } catch (Exception ignored) {
            // If saving fails, the worst case is that this one job
            // cannot be resumed; extraction itself is unaffected.
        }
    }

    public static JobState load(Context ctx) {
        return loadFrom(file(ctx));
    }

    private static JobState loadFrom(File f) {
        try {
            if (!f.exists()) return null;
            byte[] bytes;
            try (InputStream in = new FileInputStream(f)) {
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
                bytes = bos.toByteArray();
            }
            JSONObject o = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
            JobState j = new JobState();
            j.zipUri = o.optString("zipUri", "");
            j.zipName = o.optString("zipName", "ZIP file");
            j.destTreeUri = o.optString("destTreeUri", "");
            j.destKind = o.optString("destKind", "folder");
            j.gameAccess = o.optString("gameAccess", "");
            if (j.gameAccess.isEmpty()) j.gameAccess = null;
            j.gameRoot = o.optString("gameRoot", "");
            if (j.gameRoot.isEmpty()) j.gameRoot = null;
            j.gameLabel = o.optString("gameLabel", "");
            if (j.gameLabel.isEmpty()) j.gameLabel = null;
            j.format = o.optString("format", "zip");
            j.zipPath = o.optString("zipPath", "");
            if (j.zipPath.isEmpty()) j.zipPath = null;
            j.destPath = o.optString("destPath", "");
            if (j.destPath.isEmpty()) j.destPath = null;
            JSONArray segs = o.optJSONArray("destSegments");
            if (segs != null) {
                for (int i = 0; i < segs.length(); i++) j.destSegments.add(segs.optString(i, ""));
            }
            j.destDisplay = o.optString("destDisplay", "");
            j.originalSize = o.optLong("originalSize", 0);
            j.currentLength = o.optLong("currentLength", 0);
            j.keepZip = o.optBoolean("keepZip", false);
            j.freedTotal = o.optLong("freedTotal", 0);
            JSONArray arr = o.optJSONArray("entries");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject je = arr.getJSONObject(i);
                    SpaceExtractor.EntryInfo e = new SpaceExtractor.EntryInfo();
                    e.name = je.optString("name", "");
                    e.method = je.optInt("method", 0);
                    e.crc = je.optLong("crc", 0);
                    e.compressedSize = je.optLong("comp", 0);
                    e.uncompressedSize = je.optLong("uncomp", 0);
                    e.localHeaderOffset = je.optLong("lho", 0);
                    e.dataStart = je.optLong("dataStart", 0);
                    e.directory = je.optBoolean("dir", false);
                    e.encrypted = je.optBoolean("enc", false);
                    e.flags = je.optInt("flags", 0);
                    e.dosTime = je.optInt("dosTime", 0);
                    e.aesStrength = je.optInt("aesStrength", 0);
                    e.aesVersion = je.optInt("aesVersion", 0);
                    e.actualMethod = je.optInt("actualMethod", -1);
                    j.entries.add(e);
                    j.done.add(je.optBoolean("done", false));
                }
            }
            // A job without its file list cannot be resumed safely:
            // the ZIP's own list is consumed as the job runs.
            boolean hasSource = !j.zipUri.isEmpty() || j.zipPath != null;
            if (!hasSource || j.entries.isEmpty()) return null;
            return j;
        } catch (Exception e) {
            return null;
        }
    }
}
