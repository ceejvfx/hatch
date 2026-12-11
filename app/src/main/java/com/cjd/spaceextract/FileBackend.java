package com.cjd.spaceextract;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * The plain backend: direct java.io.File access, no helper. Used
 * for ordinary folders, and for game folders wherever direct paths
 * happen to work (older Android, or where the user has allowed
 * All Files Access and the folder is not one of the guarded ones).
 */
public final class FileBackend implements PrivBackend {

    @Override
    public List<PrivProtocol.Node> list(String dirPath) throws IOException {
        File dir = new File(dirPath);
        File[] children = dir.isDirectory() ? dir.listFiles() : null;
        if (children == null) {
            throw new IOException("The folder could not be read: " + dirPath);
        }
        List<PrivProtocol.Node> out = new ArrayList<>(children.length);
        for (File child : children) {
            boolean isDir = child.isDirectory();
            out.add(new PrivProtocol.Node(child.getName(), isDir,
                    isDir ? 0 : child.length(), child.lastModified()));
        }
        return out;
    }

    @Override
    public InputStream openRead(String path) throws IOException {
        return new FileInputStream(new File(path));
    }

    @Override
    public OutputStream openWrite(String path) throws IOException {
        File file = new File(path);
        File parent = file.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw new IOException("A folder could not be made for: " + path);
        }
        return new FileOutputStream(file);
    }

    @Override
    public boolean exists(String path) {
        return new File(path).exists();
    }

    @Override
    public long size(String path) {
        File f = new File(path);
        return f.isFile() ? f.length() : 0;
    }

    @Override
    public void mkdirs(String path) throws IOException {
        File dir = new File(path);
        if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) {
            throw new IOException("The folder could not be made: " + path);
        }
    }

    @Override
    public void delete(String path) throws IOException {
        File file = new File(path);
        if (file.exists() && !deleteRecursively(file)) {
            throw new IOException("It could not be removed: " + path);
        }
    }

    private static boolean deleteRecursively(File file) {
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) deleteRecursively(child);
            }
        }
        return file.delete();
    }

    @Override
    public void close() {
        // Nothing to release.
    }
}
