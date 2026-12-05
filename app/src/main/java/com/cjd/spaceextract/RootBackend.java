package com.cjd.spaceextract;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * The ROOT backend: a {@link PrivServer} helper started through
 * `su`, running this app's own code as root, speaking
 * {@link PrivProtocol} over the process pipes. File contents stream
 * straight through the pipes — no temp copies, however big the
 * game files are.
 *
 * Plain Java (the process plumbing is the same on Android and on a
 * desktop JVM, which the proof uses with a stand-in launcher).
 */
public final class RootBackend implements PrivBackend {

    private final String apkPath;
    private final String[] launcher; // how to run a root shell command
    private Process process;
    private PrivClient client;

    /** @param apkPath path of this app's APK (ApplicationInfo.sourceDir) */
    public RootBackend(String apkPath) {
        this(apkPath, new String[]{"su", "-c"});
    }

    RootBackend(String apkPath, String[] launcher) {
        this.apkPath = apkPath;
        this.launcher = launcher;
    }

    // ------------------------------------------------------------------
    // Detection
    // ------------------------------------------------------------------

    /**
     * Asks `su` who it runs as. Returns true only when the answer is
     * uid=0. The first call on a rooted phone makes the root app
     * (Magisk and friends) show its Allow prompt, so this can take a
     * few seconds; call it off the main thread. Times out instead of
     * hanging forever if nobody answers the prompt.
     */
    public static boolean detectRoot() {
        return detectRoot(new String[]{"su", "-c"}, 30);
    }

    static boolean detectRoot(String[] launcher, int timeoutSeconds) {
        Process p = null;
        try {
            String[] cmd = new String[launcher.length + 1];
            System.arraycopy(launcher, 0, cmd, 0, launcher.length);
            cmd[launcher.length] = "id";
            p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            // Drain output while waiting so a chatty su cannot block.
            final Process proc = p;
            final StringBuilder sb = new StringBuilder();
            Thread drain = new Thread(() -> {
                try (InputStream in = proc.getInputStream()) {
                    byte[] buf = new byte[256];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        synchronized (sb) {
                            sb.append(new String(buf, 0, n, StandardCharsets.UTF_8));
                        }
                    }
                } catch (IOException ignored) {
                }
            });
            drain.setDaemon(true);
            drain.start();
            if (!p.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                return false;
            }
            drain.join(1000);
            String out;
            synchronized (sb) {
                out = sb.toString();
            }
            return p.exitValue() == 0 && out.contains("uid=0");
        } catch (Exception e) {
            return false;
        } finally {
            if (p != null && p.isAlive()) p.destroyForcibly();
        }
    }

    // ------------------------------------------------------------------
    // Connection
    // ------------------------------------------------------------------

    private synchronized PrivClient client() throws IOException {
        if (client != null && !client.isBroken() && process != null && process.isAlive()) {
            return client;
        }
        closeQuietly();
        String command = "exec /system/bin/app_process -Djava.class.path="
                + shellQuote(apkPath)
                + " /system/bin com.cjd.spaceextract.RootHelperMain";
        String[] cmd = new String[launcher.length + 1];
        System.arraycopy(launcher, 0, cmd, 0, launcher.length);
        cmd[launcher.length] = command;
        try {
            process = new ProcessBuilder(cmd).start();
        } catch (IOException e) {
            throw new IOException("Root could not be started on this phone.", e);
        }
        try {
            client = new PrivClient(process.getInputStream(), process.getOutputStream());
            client.ping();
        } catch (IOException e) {
            closeQuietly();
            throw new IOException(
                    "Root did not answer. If a root prompt appears, tap Allow and try again.", e);
        }
        return client;
    }

    private static String shellQuote(String s) {
        return "'" + s.replace("'", "") + "'";
    }

    private synchronized void closeQuietly() {
        if (client != null) {
            try { client.close(); } catch (Exception ignored) { }
            client = null;
        }
        if (process != null) {
            try { process.destroy(); } catch (Exception ignored) { }
            process = null;
        }
    }

    // ------------------------------------------------------------------
    // PrivBackend — everything delegates to the live conversation.
    // ------------------------------------------------------------------

    @Override
    public List<PrivProtocol.Node> list(String dirPath) throws IOException {
        return client().list(dirPath);
    }

    @Override
    public InputStream openRead(String path) throws IOException {
        return client().openRead(path);
    }

    @Override
    public OutputStream openWrite(String path) throws IOException {
        return client().openWrite(path);
    }

    @Override
    public boolean exists(String path) throws IOException {
        return client().exists(path);
    }

    @Override
    public long size(String path) throws IOException {
        return client().size(path);
    }

    @Override
    public void mkdirs(String path) throws IOException {
        client().mkdirs(path);
    }

    @Override
    public void delete(String path) throws IOException {
        client().delete(path);
    }

    @Override
    public void close() {
        closeQuietly();
    }
}
