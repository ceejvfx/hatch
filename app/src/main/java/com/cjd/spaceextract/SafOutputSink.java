package com.cjd.spaceextract;

import android.content.ContentResolver;

import java.io.IOException;
import java.io.OutputStream;
import java.util.HashMap;
import java.util.Map;

/**
 * OutputSink that writes into the folder the user picked.
 * The sink is rooted at a folder inside the picked tree
 * (for example Downloads/Hatch by CJVFX/<zip name>).
 *
 * Android-only.
 */
public class SafOutputSink implements OutputSink {

    private final ContentResolver resolver;
    private final SafTree tree;
    private final String rootDocId;
    private final Map<String, String> dirCache = new HashMap<>();

    public SafOutputSink(ContentResolver resolver, SafTree tree, String rootDocId) {
        this.resolver = resolver;
        this.tree = tree;
        this.rootDocId = rootDocId;
    }

    /** The document id of the folder everything is written into. */
    public String rootDocId() {
        return rootDocId;
    }

    private String ensureDirFor(String[] segments, int count) throws IOException {
        String key = String.join("/", java.util.Arrays.copyOf(segments, count));
        String cached = dirCache.get(key);
        if (cached != null) return cached;
        String current = rootDocId;
        StringBuilder path = new StringBuilder();
        for (int i = 0; i < count; i++) {
            if (path.length() > 0) path.append('/');
            path.append(segments[i]);
            String k = path.toString();
            String id = dirCache.get(k);
            if (id == null) {
                id = tree.ensureDir(current, segments[i]);
                dirCache.put(k, id);
            }
            current = id;
        }
        return current;
    }

    @Override
    public OutputStream open(String relativePath) throws IOException {
        String[] parts = relativePath.split("/");
        String parentId = ensureDirFor(parts, parts.length - 1);
        android.net.Uri fileUri = tree.createFile(parentId, parts[parts.length - 1]);
        OutputStream out = resolver.openOutputStream(fileUri, "w");
        if (out == null) throw new IOException("Could not open output for: " + relativePath);
        return out;
    }

    @Override
    public void makeDirs(String relativePath) throws IOException {
        String[] parts = relativePath.split("/");
        ensureDirFor(parts, parts.length);
    }

    @Override
    public void delete(String relativePath) throws IOException {
        String[] parts = relativePath.split("/");
        String parentId = ensureDirFor(parts, parts.length - 1);
        tree.deleteChild(parentId, parts[parts.length - 1]);
    }
}
