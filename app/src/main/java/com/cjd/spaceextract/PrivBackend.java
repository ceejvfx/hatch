package com.cjd.spaceextract;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.List;

/**
 * One way of reaching folders and files. Three implementations:
 *
 *   - normal files (java.io.File) — ordinary folders, and game
 *     folders on the rare setups where direct paths work;
 *   - ROOT — a helper process running as root (RootBackend);
 *   - SHIZUKU — a helper service in Shizuku's shell process
 *     (ShizukuBackend).
 *
 * Root and Shizuku both talk to a {@link PrivServer} through
 * {@link PrivClient}; the pack and restore flows cannot tell the
 * difference, which is the point. All paths here are absolute.
 *
 * Implementations are used from one job thread at a time.
 */
public interface PrivBackend {

    /** Lists one folder (not recursive). */
    List<PrivProtocol.Node> list(String dirPath) throws IOException;

    /** Streams a file's contents out. Never loads it into memory. */
    InputStream openRead(String path) throws IOException;

    /** Streams contents into a file, making it (and its folders)
     *  as needed. Closing the stream finishes the file; a problem
     *  is reported by close() throwing. */
    OutputStream openWrite(String path) throws IOException;

    boolean exists(String path) throws IOException;

    /** File size in bytes (0 for folders and missing files). */
    long size(String path) throws IOException;

    void mkdirs(String path) throws IOException;

    void delete(String path) throws IOException;

    /** Releases the helper (process / service binding), if any. */
    void close();
}
