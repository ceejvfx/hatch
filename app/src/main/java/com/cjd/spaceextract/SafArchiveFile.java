package com.cjd.spaceextract;

import android.os.ParcelFileDescriptor;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;

import java.io.FileInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;

/**
 * ArchiveFile backed by a ParcelFileDescriptor obtained from the
 * Android document picker (ACTION_OPEN_DOCUMENT with read+write grant).
 *
 * Reads go through a FileChannel (positional reads), the length comes
 * from the channel, and shrinking is done with ftruncate on the raw
 * file descriptor, which returns the consumed blocks to the filesystem.
 *
 * Android-only: uses android.system.Os, so it is not part of the
 * desktop test build.
 */
public class SafArchiveFile implements ArchiveFile {

    private final ParcelFileDescriptor pfd;
    private final FileChannel readChannel;

    public SafArchiveFile(ParcelFileDescriptor pfd) {
        this.pfd = pfd;
        this.readChannel = new FileInputStream(pfd.getFileDescriptor()).getChannel();
    }

    @Override
    public int read(long position, byte[] buffer, int offset, int len) throws IOException {
        ByteBuffer bb = ByteBuffer.wrap(buffer, offset, len);
        int n = readChannel.read(bb, position);
        return n;
    }

    @Override
    public long length() throws IOException {
        return readChannel.size();
    }

    @Override
    public void truncate(long newLength) throws IOException {
        try {
            Os.ftruncate(pfd.getFileDescriptor(), newLength);
        } catch (ErrnoException e) {
            throw new IOException("Could not shrink the file: " + e.getMessage(), e);
        }
    }

    /** True when this descriptor points at a regular seekable file. */
    public boolean isSeekable() {
        try {
            return OsConstants.S_ISREG(Os.fstat(pfd.getFileDescriptor()).st_mode);
        } catch (ErrnoException e) {
            return false;
        }
    }

    @Override
    public void close() throws IOException {
        try {
            readChannel.close();
        } finally {
            pfd.close();
        }
    }
}
