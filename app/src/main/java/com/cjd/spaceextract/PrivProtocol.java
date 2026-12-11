package com.cjd.spaceextract;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;

/**
 * The wire protocol between Hatch by CJVFX and its privileged helper.
 *
 * Game folders (Android/data, Android/obb) cannot be opened by a
 * normal app on newer Android. Two helpers can open them:
 *
 *   - ROOT: a tiny helper process started through `su`, running
 *     this app's own code as root (see RootHelperMain).
 *   - SHIZUKU: a small service inside the Shizuku shell process
 *     (see PrivShizukuService), reached through two pipes.
 *
 * Both helpers run {@link PrivServer}, which speaks this protocol
 * over a pair of byte streams. The app side speaks it through
 * {@link PrivClient}. The protocol is plain Java on purpose: the
 * exact same classes run in the app, in the helper processes, and
 * in the desktop proof.
 *
 * Shape of the conversation (strictly request / response):
 *
 *   helper -> app : int MAGIC, int VERSION          (once, at start)
 *   app -> helper : byte command, then its arguments
 *   helper -> app : byte status (0 = fine, 1 = error + UTF message)
 *                   then the command's answer
 *
 * File contents travel in chunk frames — an int length followed by
 * that many bytes, ended by a zero length — so files of any size
 * stream through without ever being copied to a temp file or held
 * in memory.
 */
public final class PrivProtocol {

    public static final int MAGIC = 0x5A4A5052; // "ZJPR"
    public static final int VERSION = 1;

    public static final byte CMD_LIST = 1;
    public static final byte CMD_READ = 2;
    public static final byte CMD_WRITE = 3;
    public static final byte CMD_STAT = 4;
    public static final byte CMD_MKDIRS = 5;
    public static final byte CMD_DELETE = 6;
    public static final byte CMD_PING = 7;

    public static final byte STATUS_OK = 0;
    public static final byte STATUS_ERROR = 1;

    /** Chunk frames never carry more than this many bytes at once. */
    public static final int CHUNK = 32 * 1024;

    private PrivProtocol() {
    }

    /** One entry of a folder listing. */
    public static final class Node {
        public final String name;
        public final boolean directory;
        public final long size;
        public final long lastModified;

        public Node(String name, boolean directory, long size, long lastModified) {
            this.name = name;
            this.directory = directory;
            this.size = size;
            this.lastModified = lastModified;
        }
    }

    /** Reads the helper's handshake, skipping any noise bytes that a
     *  process launcher may have printed before the helper started. */
    public static void readHandshake(DataInputStream in) throws IOException {
        int matched = 0;
        byte[] magicBytes = {
                (byte) (MAGIC >>> 24), (byte) (MAGIC >>> 16),
                (byte) (MAGIC >>> 8), (byte) MAGIC};
        int scanned = 0;
        while (matched < 4) {
            int b = in.read();
            if (b < 0) throw new IOException("The helper closed before it started.");
            scanned++;
            if (scanned > 8192) {
                throw new IOException("The helper did not answer in the expected way.");
            }
            if (b == (magicBytes[matched] & 0xFF)) {
                matched++;
            } else {
                matched = (b == (magicBytes[0] & 0xFF)) ? 1 : 0;
            }
        }
        int version = in.readInt();
        if (version != VERSION) {
            throw new IOException("The helper speaks a different protocol version.");
        }
    }

    /** Writes a status byte; on error, follows it with the message. */
    public static void writeStatus(DataOutputStream out, String error) throws IOException {
        if (error == null) {
            out.writeByte(STATUS_OK);
        } else {
            out.writeByte(STATUS_ERROR);
            out.writeUTF(error != null ? error : "Something went wrong.");
        }
        out.flush();
    }

    /** Reads a status byte; throws with the helper's message on error. */
    public static void readStatus(DataInputStream in) throws IOException {
        byte status = in.readByte();
        if (status == STATUS_ERROR) {
            String message = in.readUTF();
            throw new IOException(message);
        }
        if (status != STATUS_OK) {
            throw new IOException("The helper answered in an unexpected way.");
        }
    }
}
