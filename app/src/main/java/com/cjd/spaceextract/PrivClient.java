package com.cjd.spaceextract;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * The app side of {@link PrivProtocol}: one live conversation with
 * a {@link PrivServer} helper, over whatever stream pair the
 * transport provided (a root process's pipes, or Shizuku's pipes).
 *
 * Pure Java, so the desktop proof can drive a real helper process
 * end to end.
 *
 * If a stream breaks halfway, the conversation can no longer be
 * trusted to be in step, so the client poisons itself: every later
 * call fails fast, and the owner is expected to throw the whole
 * backend away and connect a fresh one (see PrivAccess).
 */
public final class PrivClient implements PrivBackend {

    private final DataInputStream in;
    private final DataOutputStream out;
    private boolean broken = false;
    private Runnable onBroken;

    public PrivClient(InputStream rawIn, OutputStream rawOut) throws IOException {
        this.in = new DataInputStream(new BufferedInputStream(rawIn, 64 * 1024));
        this.out = new DataOutputStream(new BufferedOutputStream(rawOut, 64 * 1024));
        PrivProtocol.readHandshake(in);
    }

    /** Called (once) when the conversation breaks. */
    public void setOnBroken(Runnable onBroken) {
        this.onBroken = onBroken;
    }

    private void checkUsable() throws IOException {
        if (broken) throw new IOException("The helper connection was lost. Please try again.");
    }

    private void breakNow() {
        if (!broken) {
            broken = true;
            if (onBroken != null) {
                try { onBroken.run(); } catch (Exception ignored) { }
            }
        }
    }

    public boolean isBroken() {
        return broken;
    }

    /** A cheap round trip proving the helper is alive. */
    public synchronized void ping() throws IOException {
        checkUsable();
        try {
            out.writeByte(PrivProtocol.CMD_PING);
            out.flush();
            PrivProtocol.readStatus(in);
        } catch (IOException e) {
            breakNow();
            throw e;
        }
    }

    @Override
    public synchronized List<PrivProtocol.Node> list(String dirPath) throws IOException {
        checkUsable();
        try {
            out.writeByte(PrivProtocol.CMD_LIST);
            out.writeUTF(dirPath);
            out.flush();
            PrivProtocol.readStatus(in);
            int count = in.readInt();
            if (count < 0 || count > 1_000_000) {
                throw new IOException("The helper sent a strange folder listing.");
            }
            List<PrivProtocol.Node> nodes = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                String name = in.readUTF();
                boolean dir = in.readBoolean();
                long size = in.readLong();
                long mtime = in.readLong();
                nodes.add(new PrivProtocol.Node(name, dir, size, mtime));
            }
            return nodes;
        } catch (IOException e) {
            breakNow();
            throw e;
        }
    }

    @Override
    public synchronized InputStream openRead(String path) throws IOException {
        checkUsable();
        try {
            out.writeByte(PrivProtocol.CMD_READ);
            out.writeUTF(path);
            out.flush();
            PrivProtocol.readStatus(in);
        } catch (IOException e) {
            breakNow();
            throw e;
        }
        return new ChunkedReadStream();
    }

    /** Pulls chunk frames off the wire as the engine reads. */
    private final class ChunkedReadStream extends InputStream {
        private byte[] buf = new byte[0];
        private int pos = 0;
        private boolean ended = false;

        @Override
        public int read() throws IOException {
            byte[] one = new byte[1];
            int n = read(one, 0, 1);
            return n < 0 ? -1 : (one[0] & 0xFF);
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (len == 0) return 0;
            synchronized (PrivClient.this) {
                if (ended) return -1;
                if (pos >= buf.length) {
                    int frame = readFrameHeader();
                    if (frame < 0) {
                        ended = true;
                        return -1;
                    }
                    buf = new byte[frame];
                    pos = 0;
                    try {
                        in.readFully(buf, 0, frame);
                    } catch (IOException e) {
                        breakNow();
                        throw e;
                    }
                }
                int n = Math.min(len, buf.length - pos);
                System.arraycopy(buf, pos, b, off, n);
                pos += n;
                return n;
            }
        }

        /** Reads one frame length. At the terminator, also reads the
         *  final status and reports a late failure as an error. */
        private int readFrameHeader() throws IOException {
            final int frame;
            try {
                frame = in.readInt();
            } catch (IOException e) {
                breakNow();
                throw e;
            }
            if (frame > 0) {
                if (frame > PrivProtocol.CHUNK) {
                    breakNow();
                    throw new IOException("The helper sent a bad chunk.");
                }
                return frame;
            }
            if (frame < 0) {
                breakNow();
                throw new IOException("The helper sent a bad chunk.");
            }
            // Terminator: the helper's final word on this file.
            try {
                PrivProtocol.readStatus(in);
            } catch (IOException e) {
                breakNow();
                throw e;
            }
            return -1;
        }

        @Override
        public void close() throws IOException {
            synchronized (PrivClient.this) {
                if (ended) return;
                // The engine only closes early when a job is stopped
                // or a check already failed. The helper may still be
                // sending this file, so the conversation is over:
                // poison the client and let the owner reconnect.
                ended = true;
                breakNow();
            }
        }
    }

    @Override
    public synchronized OutputStream openWrite(String path) throws IOException {
        checkUsable();
        try {
            out.writeByte(PrivProtocol.CMD_WRITE);
            out.writeUTF(path);
            out.flush();
            PrivProtocol.readStatus(in);
        } catch (IOException e) {
            breakNow();
            throw e;
        }
        return new ChunkedWriteStream();
    }

    /** Pushes chunk frames onto the wire as the engine writes. */
    private final class ChunkedWriteStream extends OutputStream {
        private final byte[] buf = new byte[PrivProtocol.CHUNK];
        private int count = 0;
        private boolean closed = false;

        @Override
        public void write(int b) throws IOException {
            byte[] one = {(byte) b};
            write(one, 0, 1);
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            synchronized (PrivClient.this) {
                if (closed) throw new IOException("The file is already finished.");
                int p = off;
                int remaining = len;
                while (remaining > 0) {
                    int n = Math.min(remaining, buf.length - count);
                    System.arraycopy(b, p, buf, count, n);
                    count += n;
                    p += n;
                    remaining -= n;
                    if (count == buf.length) flushFrame();
                }
            }
        }

        private void flushFrame() throws IOException {
            if (count == 0) return;
            try {
                out.writeInt(count);
                out.write(buf, 0, count);
                out.flush();
            } catch (IOException e) {
                breakNow();
                throw e;
            }
            count = 0;
        }

        @Override
        public void flush() throws IOException {
            synchronized (PrivClient.this) {
                if (!closed) flushFrame();
            }
        }

        @Override
        public void close() throws IOException {
            synchronized (PrivClient.this) {
                if (closed) return;
                closed = true;
                flushFrame();
                try {
                    out.writeInt(0);
                    out.flush();
                    PrivProtocol.readStatus(in);
                } catch (IOException e) {
                    breakNow();
                    throw e;
                }
            }
        }
    }

    @Override
    public synchronized boolean exists(String path) throws IOException {
        return stat(path)[0] == 1;
    }

    @Override
    public synchronized long size(String path) throws IOException {
        long[] s = stat(path);
        return s[0] == 1 ? s[2] : 0;
    }

    /** {exists, isDir, size, lastModified} in one round trip. */
    public synchronized long[] stat(String path) throws IOException {
        checkUsable();
        try {
            out.writeByte(PrivProtocol.CMD_STAT);
            out.writeUTF(path);
            out.flush();
            PrivProtocol.readStatus(in);
            boolean exists = in.readBoolean();
            if (!exists) return new long[]{0, 0, 0, 0};
            boolean isDir = in.readBoolean();
            long size = in.readLong();
            long mtime = in.readLong();
            return new long[]{1, isDir ? 1 : 0, size, mtime};
        } catch (IOException e) {
            breakNow();
            throw e;
        }
    }

    @Override
    public synchronized void mkdirs(String path) throws IOException {
        simple(PrivProtocol.CMD_MKDIRS, path);
    }

    @Override
    public synchronized void delete(String path) throws IOException {
        simple(PrivProtocol.CMD_DELETE, path);
    }

    private void simple(byte cmd, String path) throws IOException {
        checkUsable();
        try {
            out.writeByte(cmd);
            out.writeUTF(path);
            out.flush();
            PrivProtocol.readStatus(in);
        } catch (IOException e) {
            breakNow();
            throw e;
        }
    }

    @Override
    public void close() {
        breakNow();
        try { out.close(); } catch (Exception ignored) { }
        try { in.close(); } catch (Exception ignored) { }
    }
}
