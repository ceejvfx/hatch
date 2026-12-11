package com.cjd.spaceextract;

import android.content.Context;
import android.os.ParcelFileDescriptor;

import java.io.FileInputStream;
import java.io.FileOutputStream;

/**
 * The Shizuku helper: a small service Shizuku starts inside its
 * shell process (uid 2000 — the same identity `adb shell` has,
 * which Android allows into Android/data and Android/obb).
 *
 * Its whole job is to open one {@link PrivProtocol} conversation:
 * it makes two pipes, runs a {@link PrivServer} on its ends in a
 * thread, and hands the app the other ends. From then on it is the
 * same conversation the root helper speaks — listing and streaming
 * game files with plain java.io.File, which works here because of
 * who this process is.
 *
 * Loaded by Shizuku from this app's own APK; keep it free of UI
 * classes. Android-only.
 */
public class PrivShizukuService extends IPrivPipe.Stub {

    private ParcelFileDescriptor serverRead;   // app writes -> we read
    private ParcelFileDescriptor serverWrite;  // we write -> app reads
    private Thread worker;

    public PrivShizukuService() {
    }

    /** Shizuku may pass a Context on newer versions; unused here. */
    public PrivShizukuService(Context context) {
    }

    @Override
    public PrivPipeEnds connect() {
        try {
            ParcelFileDescriptor[] toApp = ParcelFileDescriptor.createPipe();
            ParcelFileDescriptor[] fromApp = ParcelFileDescriptor.createPipe();
            serverWrite = toApp[1];
            serverRead = fromApp[0];
            final FileInputStream in = new FileInputStream(serverRead.getFileDescriptor());
            final FileOutputStream out = new FileOutputStream(serverWrite.getFileDescriptor());
            worker = new Thread(() -> {
                try {
                    new PrivServer().serve(in, out);
                } catch (Exception ignored) {
                    // The app closed the conversation.
                }
            }, "ziijhaypack-priv");
            worker.setDaemon(true);
            worker.start();
            return new PrivPipeEnds(toApp[0], fromApp[1]);
        } catch (Exception e) {
            throw new IllegalStateException("The helper could not start.", e);
        }
    }

    @Override
    public void destroy() {
        closeQuietly();
    }

    private void closeQuietly() {
        try { if (serverRead != null) serverRead.close(); } catch (Exception ignored) { }
        try { if (serverWrite != null) serverWrite.close(); } catch (Exception ignored) { }
        serverRead = null;
        serverWrite = null;
    }
}
