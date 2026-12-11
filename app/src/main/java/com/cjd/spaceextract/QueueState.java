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
 * The extraction queue: several archives chosen at once, opened
 * one after another by ExtractionService. The confirm screen
 * applies ONE destination and ONE Keep-my-ZIP choice to all of
 * them; each spec here is just a source plus the shared choices.
 * A spec stays at the head of the file while its job runs and is
 * removed only when that job finishes or stops for good, so a
 * killed app can pick the queue back up. Android-only (org.json).
 */
public class QueueState {

    private static final String FILE_NAME = "queue_state.json";

    public static class Spec {
        public String format = "zip";
        public String zipUri;
        public String zipPath;
        public String zipName;
        public long originalSize;
        // Shared destination (same for every spec in one queue).
        public String destTreeUri;
        public String destPath;
        public List<String> destSegments = new ArrayList<>();
        public String destDisplay;
        public String destKind = "folder";
        public String gameAccess;
        public String gameRoot;
        public String gameLabel;
        public boolean keepZip;

        JobState toJobState() {
            JobState j = new JobState();
            j.format = format;
            j.zipUri = zipUri == null ? "" : zipUri;
            j.zipPath = zipPath;
            j.zipName = zipName;
            j.destTreeUri = destTreeUri == null ? "" : destTreeUri;
            j.destPath = destPath;
            j.destSegments = new ArrayList<>(destSegments);
            j.destDisplay = destDisplay;
            j.destKind = destKind;
            j.gameAccess = gameAccess;
            j.gameRoot = gameRoot;
            j.gameLabel = gameLabel;
            j.keepZip = keepZip;
            j.originalSize = originalSize;
            j.currentLength = originalSize;
            return j;
        }
    }

    public final List<Spec> specs = new ArrayList<>();
    /** How many archives the queue started with (for "2 of 4"). */
    public int total;

    private static File file(Context ctx) {
        return new File(ctx.getFilesDir(), FILE_NAME);
    }

    public static boolean exists(Context ctx) {
        return file(ctx).exists();
    }

    public static void clear(Context ctx) {
        File f = file(ctx);
        if (f.exists()) f.delete();
    }

    public Spec peek() {
        return specs.isEmpty() ? null : specs.get(0);
    }

    /** 1-based position of the head spec within the whole queue. */
    public int headPosition() {
        return total - specs.size() + 1;
    }

    public void popHead(Context ctx) {
        if (!specs.isEmpty()) specs.remove(0);
        if (specs.isEmpty()) {
            clear(ctx);
        } else {
            save(ctx);
        }
    }

    public void save(Context ctx) {
        try {
            JSONObject o = new JSONObject();
            o.put("total", total);
            JSONArray arr = new JSONArray();
            for (Spec s : specs) {
                JSONObject js = new JSONObject();
                js.put("format", s.format);
                js.put("zipUri", s.zipUri);
                js.put("zipPath", s.zipPath);
                js.put("zipName", s.zipName);
                js.put("originalSize", s.originalSize);
                js.put("destTreeUri", s.destTreeUri);
                js.put("destPath", s.destPath);
                JSONArray segs = new JSONArray();
                for (String g : s.destSegments) segs.put(g);
                js.put("destSegments", segs);
                js.put("destDisplay", s.destDisplay);
                js.put("destKind", s.destKind);
                js.put("gameAccess", s.gameAccess);
                js.put("gameRoot", s.gameRoot);
                js.put("gameLabel", s.gameLabel);
                js.put("keepZip", s.keepZip);
                arr.put(js);
            }
            o.put("specs", arr);
            byte[] bytes = o.toString().getBytes(StandardCharsets.UTF_8);
            File target = file(ctx);
            File tmp = new File(target.getParentFile(), target.getName() + ".tmp");
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(bytes);
                out.getFD().sync();
            }
            if (!tmp.renameTo(target)) tmp.delete();
        } catch (Exception ignored) {
        }
    }

    public static QueueState load(Context ctx) {
        try {
            File f = file(ctx);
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
            QueueState q = new QueueState();
            q.total = o.optInt("total", 0);
            JSONArray arr = o.optJSONArray("specs");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject js = arr.getJSONObject(i);
                    Spec s = new Spec();
                    s.format = js.optString("format", "zip");
                    s.zipUri = js.optString("zipUri", "");
                    if (s.zipUri.isEmpty()) s.zipUri = null;
                    s.zipPath = js.optString("zipPath", "");
                    if (s.zipPath.isEmpty()) s.zipPath = null;
                    s.zipName = js.optString("zipName", "Archive");
                    s.originalSize = js.optLong("originalSize", 0);
                    s.destTreeUri = js.optString("destTreeUri", "");
                    if (s.destTreeUri.isEmpty()) s.destTreeUri = null;
                    s.destPath = js.optString("destPath", "");
                    if (s.destPath.isEmpty()) s.destPath = null;
                    JSONArray segs = js.optJSONArray("destSegments");
                    if (segs != null) {
                        for (int k = 0; k < segs.length(); k++) {
                            s.destSegments.add(segs.optString(k, ""));
                        }
                    }
                    s.destDisplay = js.optString("destDisplay", "");
                    s.destKind = js.optString("destKind", "folder");
                    s.gameAccess = js.optString("gameAccess", "");
                    if (s.gameAccess.isEmpty()) s.gameAccess = null;
                    s.gameRoot = js.optString("gameRoot", "");
                    if (s.gameRoot.isEmpty()) s.gameRoot = null;
                    s.gameLabel = js.optString("gameLabel", "");
                    if (s.gameLabel.isEmpty()) s.gameLabel = null;
                    s.keepZip = js.optBoolean("keepZip", false);
                    q.specs.add(s);
                }
            }
            if (q.specs.isEmpty()) return null;
            if (q.total < q.specs.size()) q.total = q.specs.size();
            return q;
        } catch (Exception e) {
            return null;
        }
    }
}
