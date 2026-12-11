package com.cjd.spaceextract;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;

/**
 * OutputSink that writes plain files under a root folder.
 * Used by the desktop proof; the paths it receives are already
 * cleaned by the extractor (no ".." segments).
 */
public class FileOutputSink implements OutputSink {

    private final File root;

    public FileOutputSink(File root) {
        this.root = root;
    }

    private File resolve(String relativePath) throws IOException {
        File f = new File(root, relativePath);
        String rootPath = root.getCanonicalPath();
        String path = f.getCanonicalPath();
        if (!path.startsWith(rootPath + File.separator) && !path.equals(rootPath)) {
            throw new IOException("Unsafe output path: " + relativePath);
        }
        return f;
    }

    @Override
    public OutputStream open(String relativePath) throws IOException {
        File f = resolve(relativePath);
        File parent = f.getParentFile();
        if (parent != null && !parent.exists()) parent.mkdirs();
        return new FileOutputStream(f);
    }

    @Override
    public void makeDirs(String relativePath) throws IOException {
        File f = resolve(relativePath);
        if (!f.exists()) f.mkdirs();
    }

    @Override
    public void delete(String relativePath) throws IOException {
        File f = resolve(relativePath);
        if (f.exists()) f.delete();
    }
}
