package com.cjd.spaceextract;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;

/**
 * ArchiveFile backed by a plain {@link RandomAccessFile}.
 * Used by the desktop test harness and usable anywhere a real
 * file path is available.
 */
public class RafArchiveFile implements ArchiveFile {

    private final RandomAccessFile raf;

    public RafArchiveFile(File file) throws IOException {
        this.raf = new RandomAccessFile(file, "rw");
    }

    @Override
    public synchronized int read(long position, byte[] buffer, int offset, int len) throws IOException {
        raf.seek(position);
        return raf.read(buffer, offset, len);
    }

    @Override
    public long length() throws IOException {
        return raf.length();
    }

    @Override
    public void truncate(long newLength) throws IOException {
        raf.setLength(newLength);
    }

    @Override
    public void close() throws IOException {
        raf.close();
    }
}
