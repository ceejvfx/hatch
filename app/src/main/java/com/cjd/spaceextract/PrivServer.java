package com.cjd.spaceextract;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * The helper side of {@link PrivProtocol}: serves folder listings
 * and file streams with plain java.io.File, which works because
 * the process this runs in (root, or Shizuku's shell) is allowed
 * into Android/data and Android/obb.
 *
 * Pure Java — it runs inside the root helper process, inside the
 * Shizuku service process, and on a desktop JVM in the proof.
 *
 * Safety: this server only ever receives paths from Hatch by CJVFX
 * itself (fixed game-folder roots plus engine-checked relative
 * paths). As a second line of defence, writes and deletes refuse
 * any path containing a ".." step.
 */
public final class PrivServer {

    /** Serves until the app side closes the streams. Always writes
     *  the handshake first. */
    public void serve(InputStream rawIn, OutputStream rawOut) throws IOException {
        DataInputStream in = new DataInputStream(new BufferedInputStream(rawIn, 64 * 1024));
        DataOutputStream out = new DataOutputStream(new BufferedOutputStream(rawOut, 64 * 1024));
        out.writeInt(PrivProtocol.MAGIC);
        out.writeInt(PrivProtocol.VERSION);
        out.flush();
        try {
            while (true) {
                byte cmd = in.readByte();
                switch (cmd) {
                    case PrivProtocol.CMD_LIST: doList(in, out); break;
                    case PrivProtocol.CMD_READ: doRead(in, out); break;
                    case PrivProtocol.CMD_WRITE: doWrite(in, out); break;
                    case PrivProtocol.CMD_STAT: doStat(in, out); break;
                    case PrivProtocol.CMD_MKDIRS: doMakeDirs(in, out); break;
                    case PrivProtocol.CMD_DELETE: doDelete(in, out); break;
                    case PrivProtocol.CMD_PING:
                        PrivProtocol.writeStatus(out, null);
                        break;
                    default:
                        PrivProtocol.writeStatus(out, "Unknown command.");
                        break;
                }
            }
        } catch (IOException closed) {
            // The app went away (or was killed). Nothing to clean up:
            // every command above is self-contained.
        }
    }

    private void doList(DataInputStream in, DataOutputStream out) throws IOException {
        String path = in.readUTF();
        File dir = new File(path);
        File[] children = dir.isDirectory() ? dir.listFiles() : null;
        if (children == null) {
            PrivProtocol.writeStatus(out, "The folder could not be read: " + path);
            return;
        }
        PrivProtocol.writeStatus(out, null);
        out.writeInt(children.length);
        for (File child : children) {
            boolean isDir = child.isDirectory();
            out.writeUTF(child.getName());
            out.writeBoolean(isDir);
            out.writeLong(isDir ? 0 : child.length());
            out.writeLong(child.lastModified());
        }
        out.flush();
    }

    private void doRead(DataInputStream in, DataOutputStream out) throws IOException {
        String path = in.readUTF();
        File file = new File(path);
        FileInputStream fis;
        try {
            fis = new FileInputStream(file);
        } catch (IOException e) {
            PrivProtocol.writeStatus(out, "The file could not be opened: " + path);
            return;
        }
        PrivProtocol.writeStatus(out, null);
        String error = null;
        try (InputStream src = fis) {
            byte[] buf = new byte[PrivProtocol.CHUNK];
            int n;
            while ((n = src.read(buf)) > 0) {
                out.writeInt(n);
                out.write(buf, 0, n);
                out.flush();
            }
        } catch (IOException e) {
            error = "The file stopped reading halfway: " + path;
        }
        out.writeInt(0);
        PrivProtocol.writeStatus(out, error);
    }

    private void doWrite(DataInputStream in, DataOutputStream out) throws IOException {
        String path = in.readUTF();
        if (!isSafeAbsolute(path)) {
            // Still drain nothing — the client waits for the status
            // before sending chunks, so it is safe to answer at once.
            PrivProtocol.writeStatus(out, "That place cannot be written to.");
            return;
        }
        File file = new File(path);
        File parent = file.getParentFile();
        OutputStream dst;
        try {
            if (parent != null && !parent.exists()) parent.mkdirs();
            dst = new FileOutputStream(file);
        } catch (IOException e) {
            PrivProtocol.writeStatus(out, "The file could not be made: " + path);
            return;
        }
        PrivProtocol.writeStatus(out, null);
        String error = null;
        try (OutputStream sink = dst) {
            byte[] buf = new byte[PrivProtocol.CHUNK];
            while (true) {
                int len = in.readInt();
                if (len == 0) break;
                if (len < 0 || len > PrivProtocol.CHUNK) {
                    throw new IOException("Bad chunk size.");
                }
                in.readFully(buf, 0, len);
                sink.write(buf, 0, len);
            }
        } catch (IOException e) {
            error = "The file stopped writing halfway: " + path;
            try { file.delete(); } catch (Exception ignored) { }
        }
        PrivProtocol.writeStatus(out, error);
    }

    private void doStat(DataInputStream in, DataOutputStream out) throws IOException {
        String path = in.readUTF();
        File file = new File(path);
        PrivProtocol.writeStatus(out, null);
        boolean exists = file.exists();
        out.writeBoolean(exists);
        if (exists) {
            boolean isDir = file.isDirectory();
            out.writeBoolean(isDir);
            out.writeLong(isDir ? 0 : file.length());
            out.writeLong(file.lastModified());
        }
        out.flush();
    }

    private void doMakeDirs(DataInputStream in, DataOutputStream out) throws IOException {
        String path = in.readUTF();
        if (!isSafeAbsolute(path)) {
            PrivProtocol.writeStatus(out, "That folder cannot be made.");
            return;
        }
        File dir = new File(path);
        boolean ok = dir.isDirectory() || dir.mkdirs();
        PrivProtocol.writeStatus(out, ok ? null : "The folder could not be made: " + path);
    }

    private void doDelete(DataInputStream in, DataOutputStream out) throws IOException {
        String path = in.readUTF();
        if (!isSafeAbsolute(path)) {
            PrivProtocol.writeStatus(out, "That cannot be removed.");
            return;
        }
        File file = new File(path);
        boolean ok = !file.exists() || deleteRecursively(file);
        PrivProtocol.writeStatus(out, ok ? null : "It could not be removed: " + path);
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

    /** Writes stay inside real storage paths: no parent steps. */
    private static boolean isSafeAbsolute(String path) {
        if (path == null || !path.startsWith("/")) return false;
        for (String seg : path.split("/")) {
            if (seg.equals("..")) return false;
        }
        return true;
    }
}
