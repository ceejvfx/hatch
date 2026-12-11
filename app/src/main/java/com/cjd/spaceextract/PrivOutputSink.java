package com.cjd.spaceextract;

import java.io.IOException;
import java.io.OutputStream;

/**
 * An OutputSink that writes through a PrivBackend into a folder
 * the app cannot touch directly — a game's Android/data or
 * Android/obb folder reached with root or Shizuku. Paths handed
 * to the extractor are relative ("files/save.dat"); they are
 * joined under the chosen game folder. Writes stream chunk by
 * chunk through the backend, so multi-GB files are fine.
 */
public class PrivOutputSink implements OutputSink {

    private final PrivBackend backend;
    private final String root; // absolute path of the game folder

    public PrivOutputSink(PrivBackend backend, String rootPath) {
        this.backend = backend;
        String r = rootPath;
        while (r.length() > 1 && r.endsWith("/")) r = r.substring(0, r.length() - 1);
        this.root = r;
    }

    static String join(String root, String rel) {
        for (String seg : rel.replace('\\', '/').split("/")) {
            if (seg.equals("..")) throw new IllegalArgumentException("Unsafe path: " + rel);
        }
        String r = rel;
        while (r.startsWith("/")) r = r.substring(1);
        if (r.isEmpty()) return root;
        return root + "/" + r;
    }

    @Override
    public OutputStream open(String relativePath) throws IOException {
        String full = join(root, relativePath);
        int slash = full.lastIndexOf('/');
        if (slash > 0) backend.mkdirs(full.substring(0, slash));
        return backend.openWrite(full);
    }

    @Override
    public void makeDirs(String relativePath) throws IOException {
        backend.mkdirs(join(root, relativePath));
    }

    @Override
    public void delete(String relativePath) throws IOException {
        backend.delete(join(root, relativePath));
    }
}
