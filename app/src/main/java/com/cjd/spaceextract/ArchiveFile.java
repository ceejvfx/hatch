package com.cjd.spaceextract;

import java.io.IOException;

/**
 * Minimal random-access abstraction over the archive file.
 * The extractor only needs positional reads, the current length,
 * and the ability to shrink the file (truncate) so consumed bytes
 * are returned to the filesystem as free space.
 */
public interface ArchiveFile {

    /** Reads up to {@code len} bytes starting at {@code position} into {@code buffer} at {@code offset}.
     *  Returns the number of bytes read, or -1 at end of file. */
    int read(long position, byte[] buffer, int offset, int len) throws IOException;

    /** Current length of the archive in bytes. */
    long length() throws IOException;

    /** Shrinks the file to {@code newLength} bytes, freeing the tail. */
    void truncate(long newLength) throws IOException;

    /** Closes the underlying file. */
    void close() throws IOException;
}
