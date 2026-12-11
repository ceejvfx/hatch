package com.cjd.spaceextract;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Build;
import android.os.IBinder;
import android.os.ParcelFileDescriptor;
import android.os.StatFs;
import android.provider.DocumentsContract;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Foreground service that owns the extraction jobs.
 *
 * A job keeps running while the user uses other apps. A persistent
 * notification shows the progress; a separate notification announces
 * the result. Jobs are saved to disk as they go (see JobState), so
 * an interrupted job can be continued later instead of restarted.
 * Several archives can be queued (see QueueState) and are opened
 * one after another; a damaged archive offers a Rescue pass (see
 * SpaceExtractor.extractRescue) that saves the files still intact.
 *
 * All user-facing text is plain, simple English.
 */
public class ExtractionService extends Service {

    public static final String EXTRA_URI = "extra_uri";
    public static final String EXTRA_ZIP_NAME = "extra_zip_name";
    public static final String EXTRA_ZIP_PATH = "extra_zip_path";
    public static final String EXTRA_DEST_PATH = "extra_dest_path";
    public static final String EXTRA_DEST_TREE_URI = "extra_dest_tree_uri";
    public static final String EXTRA_DEST_SEGMENTS = "extra_dest_segments";
    public static final String EXTRA_DEST_DISPLAY = "extra_dest_display";
    public static final String EXTRA_KEEP_ZIP = "extra_keep_zip";
    public static final String EXTRA_RESUME = "extra_resume";
    public static final String EXTRA_QUEUE = "extra_queue";
    public static final String EXTRA_RESCUE = "extra_rescue";
    public static final String EXTRA_FORMAT = "extra_format"; // "zip" | "7z" | "rar"
    public static final String EXTRA_DEST_KIND = "extra_dest_kind"; // "folder" | "game"
    public static final String EXTRA_GAME_ACCESS = "extra_game_access";
    public static final String EXTRA_GAME_ROOT = "extra_game_root";
    public static final String EXTRA_GAME_LABEL = "extra_game_label";

    public static final String PREFS = "spaceextract";
    public static final String PREF_LIFETIME_SAVED = "lifetime_saved_bytes";
    public static final String PREF_APPEARANCE = "appearance"; // 0 phone, 1 light, 2 dark
    public static final String PREF_HISTORY = "job_history"; // JSON array, newest first
    public static final String PREF_BATTERY_GUARD = "battery_guard"; // auto-pause at 15%

    private static final String CHANNEL_RUNNING = "extracting";
    private static final String CHANNEL_RESULT = "result";
    private static final int NOTIF_RUNNING = 1001;
    private static final int NOTIF_RESULT = 1002;

    private volatile boolean working = false;

    /** Thrown by the progress bridges when the user asked to pause;
     *  caught by the job runners, which stop with the job saved. */
    private static class PausedException extends RuntimeException {
    }

    /** Thrown when the low-battery guard stops a job at a file
     *  boundary. The job stays saved; Resume stays manual. */
    private static class BatteryPausedException extends RuntimeException {
        final int level;

        BatteryPausedException(int level) {
            this.level = level;
        }
    }

    private enum OutcomeKind {
        SUCCESS, DAMAGED, PAUSED, BATTERY_PAUSED, INTERRUPTED, SETUP_FAILED, PASSWORD_NEEDED
    }

    private static class JobOutcome {
        OutcomeKind kind;
        SpaceExtractor.Result zipResult;
        SimpleArchive.Result simpleResult;
        String error;
        boolean setupDone;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        createChannels();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || working) {
            return START_NOT_STICKY;
        }
        working = true;

        // Show the notification right away so the job is never invisible.
        startForeground(NOTIF_RUNNING, buildProgressNotification(
                "Getting ready…", "", 0, 0, true));

        final Intent job = intent;
        Thread t = new Thread(() -> {
            try {
                runJob(job);
            } finally {
                working = false;
                stopForeground(true);
                stopSelf();
            }
        });
        t.setName("spaceextract-job");
        t.start();
        return START_NOT_STICKY;
    }

    // ------------------------------------------------------------------
    // Dispatch
    // ------------------------------------------------------------------

    private void runJob(Intent intent) {
        ExtractionState state = ExtractionState.get();
        if (intent.getBooleanExtra(EXTRA_RESCUE, false)) {
            runRescue();
            return;
        }
        if (intent.getBooleanExtra(EXTRA_QUEUE, false)) {
            runQueueLoop();
            return;
        }
        state.rescueMode = false;
        state.queueTotal = 0;
        state.queueIndex = 0;
        state.queueSummary = null;

        JobState job;
        boolean freshStart;
        if (intent.getBooleanExtra(EXTRA_RESUME, false)) {
            job = JobState.load(this);
            if (job == null) {
                // Nothing saved to resume — maybe a queue is waiting.
                if (QueueState.exists(this)) {
                    runQueueLoop();
                } else {
                    state.backToIdle();
                }
                return;
            }
            freshStart = false;
        } else {
            job = jobFromIntent(intent);
            if (job == null) {
                state.finishFailed(null, "Something was missing, so nothing was started.");
                return;
            }
            freshStart = true;
        }

        JobOutcome out = executeJob(job, freshStart);
        finishSingle(job, out, freshStart);
    }

    /** Endings for a job that was started on its own (not a queue). */
    private void finishSingle(JobState job, JobOutcome out, boolean wasResume) {
        ExtractionState state = ExtractionState.get();
        switch (out.kind) {
            case SUCCESS: {
                JobState.clear(this);
                JobState.clearFailed(this);
                long freed = job.zipFormat() ? job.freedTotal : 0;
                if (job.zipFormat()) addToLifetime(job.freedTotal);
                boolean ok = out.simpleResult == null
                        || out.simpleResult.failedEntry == null;
                recordHistory(job.zipName, job.totalFiles(), freed, ok);
                if (out.simpleResult != null) state.simpleResult = out.simpleResult;
                state.finishOk(out.zipResult != null ? out.zipResult : emptyOkResult(job));
                // If this job was the head of a queue, keep going.
                if (QueueState.exists(this)) {
                    QueueState q = QueueState.load(this);
                    if (q != null) {
                        q.popHead(this);
                        if (!q.specs.isEmpty()) {
                            runQueueLoop();
                            return;
                        }
                    }
                }
                showResultNotification(true, "Done!", "All your files are ready.");
                break;
            }
            case DAMAGED: {
                // A damaged file is a final stop for the shrink job:
                // the same file would fail again. The job is kept as
                // a "failed job" instead, so the result screen can
                // offer Rescue mode for the files still intact.
                job.saveFailed(this);
                JobState.clear(this);
                recordHistory(job.zipName, job.totalFiles(), job.freedTotal, false);
                state.finishFailed(out.zipResult, out.error);
                showResultNotification(false, "Stopped — a file is damaged",
                        "One file could not be opened. Open the app to see what happened.");
                break;
            }
            case PAUSED:
                state.pauseReason = "";
                state.finishPaused();
                showPausedNotification(-1);
                break;
            case BATTERY_PAUSED:
                state.pauseReason = "battery";
                state.finishPaused();
                showPausedNotification(state.batteryLevel);
                break;
            case INTERRUPTED:
                state.finishFailed(out.zipResult,
                        "Something stopped the job. You can continue it from the app — "
                                + "nothing that was finished will be done again.");
                showResultNotification(false, "Stopped",
                        "Open the app to continue where it stopped.");
                break;
            case PASSWORD_NEEDED:
                // Wrong/missing password: the saved job and the ZIP
                // are both kept exactly as they are. The user is
                // asked again on Continue (passwords are not stored).
                PasswordVault.clear();
                state.pauseReason = "";
                state.finishPaused();
                showPausedNotification(-1);
                break;
            case SETUP_FAILED:
            default:
                JobState.clear(this);
                state.finishFailed(null, out.error != null ? out.error
                        : "This file could not be opened.");
                showResultNotification(false, "Not finished",
                        "Open the app to see what happened.");
                break;
        }
    }

    private SpaceExtractor.Result emptyOkResult(JobState job) {
        SpaceExtractor.Result r = new SpaceExtractor.Result();
        r.success = true;
        r.totalFreed = job.freedTotal;
        r.finalArchiveSize = job.currentLength;
        return r;
    }

    private JobState jobFromIntent(Intent intent) {
        JobState job = new JobState();
        job.zipName = intent.getStringExtra(EXTRA_ZIP_NAME);
        if (job.zipName == null) job.zipName = "ZIP file";
        job.destDisplay = intent.getStringExtra(EXTRA_DEST_DISPLAY);
        if (job.destDisplay == null) job.destDisplay = "";
        job.keepZip = intent.getBooleanExtra(EXTRA_KEEP_ZIP, false);
        String format = intent.getStringExtra(EXTRA_FORMAT);
        job.format = format != null ? format : "zip";
        job.destKind = intent.getStringExtra(EXTRA_DEST_KIND);
        if (job.destKind == null) job.destKind = "folder";
        job.gameAccess = intent.getStringExtra(EXTRA_GAME_ACCESS);
        job.gameRoot = intent.getStringExtra(EXTRA_GAME_ROOT);
        job.gameLabel = intent.getStringExtra(EXTRA_GAME_LABEL);

        String pathString = intent.getStringExtra(EXTRA_ZIP_PATH);
        if (pathString != null) {
            // Archive chosen in the built-in file browser: real paths.
            job.zipPath = pathString;
            if ("game".equals(job.destKind)) {
                return job.gameRoot != null ? job : null;
            }
            String destPathString = intent.getStringExtra(EXTRA_DEST_PATH);
            if (destPathString == null) return null;
            job.destPath = destPathString;
            return job;
        }
        String uriString = intent.getStringExtra(EXTRA_URI);
        if (uriString == null) return null;
        job.zipUri = uriString;
        if ("game".equals(job.destKind)) {
            return job.gameRoot != null ? job : null;
        }
        String treeString = intent.getStringExtra(EXTRA_DEST_TREE_URI);
        if (treeString == null) return null;
        job.destTreeUri = treeString;
        String[] segs = intent.getStringArrayExtra(EXTRA_DEST_SEGMENTS);
        if (segs != null) {
            for (String s : segs) job.destSegments.add(s);
        }
        return job;
    }

    // ------------------------------------------------------------------
    // Queue
    // ------------------------------------------------------------------

    /**
     * Opens the queued archives one after another. A finished or
     * damaged archive never stops the queue; a pause or an
     * interruption does (the current job and the rest of the queue
     * stay saved, ready to continue).
     */
    private void runQueueLoop() {
        ExtractionState state = ExtractionState.get();
        state.rescueMode = false;
        QueueState queue = QueueState.load(this);
        if (queue == null || queue.specs.isEmpty()) {
            state.backToIdle();
            return;
        }
        StringBuilder summary = new StringBuilder();
        long freedSum = 0;
        SpaceExtractor.Result lastZipResult = null;
        SimpleArchive.Result lastSimpleResult = null;
        JobState lastJob = null;
        int doneCount = 0;
        while (true) {
            QueueState.Spec spec = queue.peek();
            if (spec == null) break;
            state.queueTotal = queue.total;
            state.queueIndex = queue.headPosition();
            JobState job = spec.toJobState();
            lastJob = job;
            JobOutcome out = executeJob(job, true);
            doneCount++;
            switch (out.kind) {
                case SUCCESS: {
                    long freed = job.zipFormat() ? job.freedTotal : 0;
                    freedSum += freed;
                    if (job.zipFormat()) addToLifetime(job.freedTotal);
                    boolean ok = out.simpleResult == null
                            || out.simpleResult.failedEntry == null;
                    recordHistory(job.zipName, job.totalFiles(), freed, ok);
                    summary.append(ok ? "Opened: " : "Opened with problems: ")
                            .append(job.zipName).append('\n');
                    if (out.zipResult != null) lastZipResult = out.zipResult;
                    if (out.simpleResult != null) lastSimpleResult = out.simpleResult;
                    JobState.clear(this);
                    queue.popHead(this);
                    break;
                }
                case DAMAGED: {
                    job.saveFailed(this);
                    JobState.clear(this);
                    recordHistory(job.zipName, job.totalFiles(), job.freedTotal, false);
                    summary.append("Stopped (a file is damaged): ")
                            .append(job.zipName).append('\n');
                    queue.popHead(this);
                    break;
                }
                case PASSWORD_NEEDED: {
                    PasswordVault.clear();
                    state.pauseReason = "";
                    state.queueSummary = summary.toString();
                    state.finishPaused();
                    showPausedNotification(-1);
                    return;
                }
                case SETUP_FAILED: {
                    recordHistory(job.zipName, 0, 0, false);
                    summary.append("Could not be opened: ")
                            .append(job.zipName).append('\n');
                    JobState.clear(this);
                    queue.popHead(this);
                    break;
                }
                case PAUSED:
                    state.pauseReason = "";
                    state.queueSummary = summary.toString();
                    state.finishPaused();
                    showPausedNotification(-1);
                    return;
                case BATTERY_PAUSED:
                    state.queueSummary = summary.toString();
                    state.pauseReason = "battery";
                    state.finishPaused();
                    showPausedNotification(state.batteryLevel);
                    return;
                case INTERRUPTED:
                default:
                    state.queueSummary = summary.toString();
                    state.finishFailed(out.zipResult,
                            "Something stopped the job. You can continue it from the app — "
                                    + "nothing that was finished will be done again.");
                    showResultNotification(false, "Stopped",
                            "Open the app to continue where it stopped.");
                    return;
            }
        }
        state.queueSummary = summary.toString();
        if (lastSimpleResult != null) state.simpleResult = lastSimpleResult;
        SpaceExtractor.Result finalResult = lastZipResult != null
                ? lastZipResult : emptyOkResult(lastJob != null ? lastJob : new JobState());
        finalResult.totalFreed = freedSum;
        state.finishOk(finalResult);
        showResultNotification(true, "Done!",
                "All " + doneCount + " files in the queue are finished.");
    }

    // ------------------------------------------------------------------
    // Rescue
    // ------------------------------------------------------------------

    /**
     * Rescue mode: works on a COPY of the archive that stopped on
     * a damaged file, so the original is never touched. Saves every
     * remaining file that still passes its check and reports the
     * ones that were too damaged.
     */
    private void runRescue() {
        ExtractionState state = ExtractionState.get();
        state.rescueMode = true;
        state.queueTotal = 0;
        state.queueIndex = 0;
        JobState job = JobState.loadFailed(this);
        if (job == null) {
            state.rescueMode = false;
            state.backToIdle();
            return;
        }
        boolean pathMode = job.zipPath != null && !job.zipPath.isEmpty();
        File copyFile = new File(getCacheDir(), "rescue_copy.bin");
        boolean setupDone = false;
        try {
            // --- Make the safe copy (with a plain space check first).
            long sourceLength = job.currentLength > 0 ? job.currentLength : job.originalSize;
            long free = new StatFs(getCacheDir().getAbsolutePath()).getAvailableBytes();
            if (sourceLength > 0 && free < sourceLength) {
                state.finishFailed(null,
                        "There is not enough free space to make a safe copy of the ZIP, "
                                + "so Rescue did not start. The ZIP was not changed.");
                showResultNotification(false, "Rescue did not start",
                        "Not enough free space for a safe copy.");
                return;
            }
            List<ExtractionState.FileItem> fileItems = new ArrayList<>();
            for (SpaceExtractor.EntryInfo e : job.entries) {
                if (!e.directory) {
                    fileItems.add(new ExtractionState.FileItem(e.name, e.uncompressedSize));
                }
            }
            state.resetForNewJob(job.zipName, job.originalSize, fileItems,
                    job.destDisplay, true, job.doneContentBytes(), job.totalContentBytes());
            state.rescueMode = true;
            updateProgressNotificationText("Making a safe copy of the ZIP…");
            try (InputStream in = pathMode
                    ? new FileInputStream(new File(job.zipPath))
                    : getContentResolver().openInputStream(Uri.parse(job.zipUri));
                 OutputStream out = new FileOutputStream(copyFile)) {
                if (in == null) throw new IOException("The ZIP file could not be opened.");
                byte[] buf = new byte[1024 * 1024];
                int n;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                }
            }

            // --- Extract the remaining files from the copy.
            OutputSink sink = buildSink(job);
            List<SpaceExtractor.EntryInfo> remaining = job.remainingEntries();
            int doneBefore = job.doneCount();
            long completedBytes = job.doneContentBytes();
            RescueRunner runner = new RescueRunner(job, remaining, doneBefore, completedBytes);
            SpaceExtractor.Result result;
            RafArchiveFile copy = new RafArchiveFile(copyFile);
            try {
                setupDone = true;
                SpaceExtractor rescueExtractor = new SpaceExtractor();
                rescueExtractor.setPassword(PasswordVault.get());
                result = rescueExtractor.extractRescue(copy, remaining, sink, runner);
            } finally {
                try { copy.close(); } catch (Exception ignored) { }
            }
            JobState.clearFailed(this);
            JobState.clear(this);
            recordHistory(job.zipName, job.totalFiles(), 0, true);
            state.rescueMode = true;
            state.finishOk(result);
            showResultNotification(true, "Rescue done",
                    "The files that were still good are saved.");
        } catch (PausedException paused) {
            state.pauseReason = "";
            state.finishPaused();
            showPausedNotification(-1);
        } catch (BatteryPausedException battery) {
            state.pauseReason = "battery";
            state.batteryLevel = battery.level;
            state.finishPaused();
            showPausedNotification(battery.level);
        } catch (Exception e) {
            if (setupDone) {
                state.finishFailed(null,
                        "Rescue stopped. You can try it again from the app — "
                                + "files already saved will not be done again.");
                showResultNotification(false, "Rescue stopped",
                        "Open the app to try Rescue again.");
            } else {
                state.finishFailed(null, e.getMessage() != null ? e.getMessage()
                        : "Rescue could not be started.");
                showResultNotification(false, "Rescue did not start",
                        "Open the app to see what happened.");
            }
        } finally {
            if (copyFile.exists()) copyFile.delete();
        }
    }

    /** Bridges the rescue pass into the shared state and the saved
     *  failed job (finished files are marked done there, so a
     *  stopped rescue continues where it left off). */
    private class RescueRunner implements SpaceExtractor.ProgressListener {
        private final JobState job;
        private final List<SpaceExtractor.EntryInfo> ordered;
        private final int doneBefore;
        private long completedBytes;
        private SpaceExtractor.EntryInfo current;
        private int currentGlobalIndex;

        RescueRunner(JobState job, List<SpaceExtractor.EntryInfo> ordered,
                     int doneBefore, long completedBytes) {
            this.job = job;
            this.ordered = ordered;
            this.doneBefore = doneBefore;
            this.completedBytes = completedBytes;
        }

        @Override
        public void onEntryStart(String name, int index, int total) {
            if (ExtractionState.get().pauseRequested) throw new PausedException();
            checkBattery();
            current = ordered.get(index - 1);
            currentGlobalIndex = doneBefore + index;
            ExtractionState state = ExtractionState.get();
            state.updateProgress(name, currentGlobalIndex, job.totalFiles(),
                    0, current.uncompressedSize, state.freedBytes, state.archiveSizeNow);
            updateProgressNotification(state, true);
        }

        @Override
        public void onEntryProgress(String name, long entryBytesWritten, long entryTotalBytes) {
            ExtractionState state = ExtractionState.get();
            state.setExtracted(completedBytes + entryBytesWritten, job.totalContentBytes());
            state.updateProgress(name, currentGlobalIndex, job.totalFiles(),
                    entryBytesWritten, entryTotalBytes, state.freedBytes, state.archiveSizeNow);
            updateProgressNotification(state, false);
        }

        @Override
        public void onSpaceFreed(long totalFreed, long archiveSizeNow) {
            // Rescue never frees space; nothing to do.
        }

        @Override
        public void onEntryDone(String name, boolean ok) {
            if (current == null) return;
            if (ok) completedBytes += current.uncompressedSize;
            ExtractionState state = ExtractionState.get();
            state.setExtracted(completedBytes, job.totalContentBytes());
            int fullIdx = job.fullIndexOf(current);
            if (fullIdx >= 0) job.done.set(fullIdx, true);
            job.saveFailed(ExtractionService.this);
        }
    }

    // ------------------------------------------------------------------
    // One job
    // ------------------------------------------------------------------

    /**
     * Sets up and runs a single job (ZIP shrink engine, or the
     * plain 7z / RAR reader). Progress is saved into the job as it
     * goes; what happens at the end (history, notifications, queue
     * bookkeeping) is the caller's business.
     */
    private JobOutcome executeJob(JobState job, boolean freshStart) {
        ExtractionState state = ExtractionState.get();
        JobOutcome out = new JobOutcome();
        boolean pathMode = job.zipPath != null && !job.zipPath.isEmpty();
        ArchiveFile archive = null;
        SimpleArchive.Listing listing = null;
        try {
            archive = openArchive(job, pathMode);
            if (freshStart) {
                // Read the archive's own file list, then save the job
                // BEFORE anything is extracted — from here on, a ZIP's
                // list inside the file will be consumed as we go.
                if (job.zipFormat()) {
                    job.entries = SpaceExtractor.readCentralDirectory(archive);
                } else {
                    listing = SimpleArchive.list(archive, formatCode(job.format));
                    if (listing.archiveProblem != null) {
                        out.kind = OutcomeKind.SETUP_FAILED;
                        out.error = listing.archiveProblem;
                        return out;
                    }
                    job.entries = toEntryInfos(listing);
                }
                for (int i = 0; i < job.entries.size(); i++) job.done.add(false);
                job.originalSize = archive.length();
                job.currentLength = job.originalSize;
                job.freedTotal = 0;
                job.save(this);
            } else if (!job.zipFormat()) {
                listing = SimpleArchive.list(archive, formatCode(job.format));
                if (listing.archiveProblem != null
                        || listing.entries.size() != job.entries.size()) {
                    out.kind = OutcomeKind.SETUP_FAILED;
                    out.error = "The file changed since this job started, "
                            + "so it cannot be continued safely.";
                    return out;
                }
            }

            // Password preflight: a wrong/missing password must
            // never clear the saved job or touch the ZIP.
            if (job.zipFormat() && SpaceExtractor.anyEncrypted(job.entries)
                    && !SpaceExtractor.verifyPassword(archive, job.entries,
                            PasswordVault.get())) {
                out.kind = OutcomeKind.PASSWORD_NEEDED;
                out.error = "That password does not open this ZIP.";
                return out;
            }

            OutputSink sink = buildSink(job);

            List<ExtractionState.FileItem> fileItems = new ArrayList<>();
            for (SpaceExtractor.EntryInfo e : job.entries) {
                if (!e.directory) {
                    fileItems.add(new ExtractionState.FileItem(e.name, e.uncompressedSize));
                }
            }
            long totalContent = job.totalContentBytes();
            long completedBytes = job.doneContentBytes();
            long previousFreed = job.freedTotal;
            state.resetForNewJob(job.zipName, job.originalSize, fileItems,
                    job.destDisplay, job.keepZip || !job.zipFormat(),
                    completedBytes, totalContent);
            if (!"game".equals(job.destKind)) {
                if (pathMode) {
                    state.setDestFolderPath(job.destPath != null ? job.destPath : "");
                } else if (job.destTreeUri != null && !job.destTreeUri.isEmpty()) {
                    SafTree tree = new SafTree(getContentResolver(), Uri.parse(job.destTreeUri));
                    String rootDocId = tree.ensurePath(job.destSegments.toArray(new String[0]));
                    state.setDestFolderUri(DocumentsContract
                            .buildDocumentUriUsingTree(tree.treeUri(), rootDocId).toString());
                }
            }
            state.updateProgress("", 0, job.totalFiles(), 0, 0,
                    previousFreed, archive.length());
            out.setupDone = true;

            if (job.zipFormat()) {
                List<SpaceExtractor.EntryInfo> remaining = job.remainingEntries();
                // The extractor walks the remaining files in this
                // order; mirror it here so progress maps back to the
                // saved job.
                List<SpaceExtractor.EntryInfo> ordered = new ArrayList<>(remaining);
                ordered.sort(Comparator.comparingLong(
                        (SpaceExtractor.EntryInfo e) -> e.localHeaderOffset).reversed());
                JobRunner runner = new JobRunner(job, ordered, job.doneCount(),
                        completedBytes, totalContent, previousFreed);
                SpaceExtractor extractor = new SpaceExtractor();
                extractor.setPassword(PasswordVault.get());
                out.zipResult = extractor.extract(archive, remaining, sink,
                        runner, job.keepZip);
                if (out.zipResult.success) {
                    out.zipResult.totalFreed = job.freedTotal;
                    out.kind = OutcomeKind.SUCCESS;
                } else {
                    out.kind = OutcomeKind.DAMAGED;
                    out.error = out.zipResult.error;
                }
            } else {
                // Plain reader: build the pass from the entries not
                // yet done, keeping a map back to the saved job.
                SimpleArchive.Listing pass = new SimpleArchive.Listing();
                pass.format = listing.format;
                pass.folderSources.addAll(listing.folderSources);
                List<Integer> passIndex = new ArrayList<>();
                for (int i = 0; i < job.entries.size(); i++) {
                    if (!job.done.get(i)) {
                        pass.entries.add(listing.entries.get(i));
                        passIndex.add(i);
                    }
                }
                SimpleRunner runner = new SimpleRunner(job, passIndex,
                        job.doneCount(), completedBytes, totalContent);
                try {
                    out.simpleResult = SimpleArchive.extract(archive, pass, sink, runner);
                    out.kind = OutcomeKind.SUCCESS;
                } catch (SimpleArchive.StoppedException stopped) {
                    if (runner.batteryStop) {
                        state.batteryLevel = runner.batteryPct;
                        out.kind = OutcomeKind.BATTERY_PAUSED;
                    } else {
                        out.kind = OutcomeKind.PAUSED;
                    }
                }
            }
        } catch (PausedException paused) {
            out.kind = OutcomeKind.PAUSED;
        } catch (BatteryPausedException battery) {
            state.batteryLevel = battery.level;
            out.kind = OutcomeKind.BATTERY_PAUSED;
        } catch (Exception e) {
            if (out.setupDone) {
                out.kind = OutcomeKind.INTERRUPTED;
            } else {
                out.kind = OutcomeKind.SETUP_FAILED;
                out.error = e.getMessage() != null ? e.getMessage()
                        : "This file could not be opened.";
            }
        } finally {
            if (archive != null) {
                try { archive.close(); } catch (IOException ignored) { }
            }
        }
        return out;
    }

    private int formatCode(String format) {
        if ("7z".equals(format)) return SimpleArchive.FORMAT_7Z;
        if ("rar".equals(format)) return SimpleArchive.FORMAT_RAR;
        return SimpleArchive.FORMAT_ZIP;
    }

    private List<SpaceExtractor.EntryInfo> toEntryInfos(SimpleArchive.Listing listing) {
        List<SpaceExtractor.EntryInfo> out = new ArrayList<>();
        for (SimpleArchive.SEntry e : listing.entries) {
            SpaceExtractor.EntryInfo info = new SpaceExtractor.EntryInfo();
            info.name = e.name;
            info.uncompressedSize = e.size;
            info.directory = e.directory;
            info.crc = e.crc;
            out.add(info);
        }
        return out;
    }

    private ArchiveFile openArchive(JobState job, boolean pathMode) throws IOException {
        if (pathMode) {
            return new RafArchiveFile(new File(job.zipPath));
        }
        Uri zipUri = Uri.parse(job.zipUri);
        // ZIP jobs shrink the file, so they need read-write; the
        // plain reader only ever reads.
        ParcelFileDescriptor pfd = getContentResolver()
                .openFileDescriptor(zipUri,
                        job.zipFormat() && !job.keepZip ? "rw" : "r");
        if (pfd == null) throw new IOException("The file could not be opened.");
        return new SafArchiveFile(pfd);
    }

    /** The destination for a job: a normal folder (path or SAF
     *  tree), or a game's folder through the privileged backend. */
    private OutputSink buildSink(JobState job) throws IOException {
        if ("game".equals(job.destKind)) {
            PrivBackend backend = PrivAccess.backendFor(this, job.gameAccess);
            if (backend == null || job.gameRoot == null) {
                throw new IOException("The way into the game folder is not set up. "
                        + "Open the app and pick the game again.");
            }
            return new PrivOutputSink(backend, job.gameRoot);
        }
        if (job.zipPath != null && !job.zipPath.isEmpty()) {
            File destDir = new File(job.destPath);
            if (!destDir.exists() && !destDir.mkdirs()) {
                throw new IOException("The folder to save files could not be made.");
            }
            return new FileOutputSink(destDir);
        }
        SafTree tree = new SafTree(getContentResolver(), Uri.parse(job.destTreeUri));
        String rootDocId = tree.ensurePath(job.destSegments.toArray(new String[0]));
        return new SafOutputSink(getContentResolver(), tree, rootDocId);
    }

    // ------------------------------------------------------------------
    // Low-battery guard
    // ------------------------------------------------------------------

    /** Throws BatteryPausedException when the guard is on, the
     *  battery is at 15% or lower, and the phone is not charging. */
    private void checkBattery() {
        SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
        if (!p.getBoolean(PREF_BATTERY_GUARD, true)) return;
        Intent bat = registerReceiver(null,
                new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (bat == null) return;
        int level = bat.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = bat.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
        int status = bat.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
        boolean charging = status == BatteryManager.BATTERY_STATUS_CHARGING
                || status == BatteryManager.BATTERY_STATUS_FULL;
        if (level < 0 || scale <= 0 || charging) return;
        int pct = level * 100 / scale;
        if (pct <= 15) throw new BatteryPausedException(pct);
    }

    /** Bridges extractor callbacks into the shared state, the saved
     *  job, and the progress notification. */
    private class JobRunner implements SpaceExtractor.ProgressListener {
        private final JobState job;
        private final List<SpaceExtractor.EntryInfo> ordered;
        private final int doneBefore;
        private final long totalContent;
        private final long previousFreed;
        long completedBytes;
        private SpaceExtractor.EntryInfo current;
        private int currentGlobalIndex;

        JobRunner(JobState job, List<SpaceExtractor.EntryInfo> ordered, int doneBefore,
                  long completedBytes, long totalContent, long previousFreed) {
            this.job = job;
            this.ordered = ordered;
            this.doneBefore = doneBefore;
            this.completedBytes = completedBytes;
            this.totalContent = totalContent;
            this.previousFreed = previousFreed;
        }

        @Override
        public void onEntryStart(String name, int index, int total) {
            // Pause checkpoints: files are only ever stopped BETWEEN
            // files, never mid-file, so the saved job is always exact.
            if (ExtractionState.get().pauseRequested) {
                throw new PausedException();
            }
            checkBattery();
            current = ordered.get(index - 1);
            currentGlobalIndex = doneBefore + index;
            ExtractionState state = ExtractionState.get();
            state.updateProgress(name, currentGlobalIndex, job.totalFiles(),
                    0, current.uncompressedSize, state.freedBytes, state.archiveSizeNow);
            updateProgressNotification(state, true);
        }

        @Override
        public void onEntryProgress(String name, long entryBytesWritten, long entryTotalBytes) {
            ExtractionState state = ExtractionState.get();
            state.setExtracted(completedBytes + entryBytesWritten, totalContent);
            state.updateProgress(name, currentGlobalIndex, job.totalFiles(),
                    entryBytesWritten, entryTotalBytes, state.freedBytes, state.archiveSizeNow);
            updateProgressNotification(state, false);
        }

        @Override
        public void onSpaceFreed(long totalFreed, long archiveSizeNow) {
            ExtractionState state = ExtractionState.get();
            long freedDisplay = previousFreed + totalFreed;
            state.updateProgress(state.currentFile, currentGlobalIndex, job.totalFiles(),
                    state.currentFileBytes, state.currentFileTotal, freedDisplay, archiveSizeNow);
            if (!job.keepZip && current != null) {
                // The file is verified AND its space is freed: this is
                // the safe moment to mark it done in the saved job.
                int fullIdx = job.fullIndexOf(current);
                if (fullIdx >= 0) job.done.set(fullIdx, true);
                job.currentLength = archiveSizeNow;
                job.freedTotal = freedDisplay;
                job.save(ExtractionService.this);
            }
            updateProgressNotification(state, true);
        }

        @Override
        public void onEntryDone(String name, boolean ok) {
            if (!ok || current == null) return;
            completedBytes += current.uncompressedSize;
            ExtractionState state = ExtractionState.get();
            state.setExtracted(completedBytes, totalContent);
            if (job.keepZip) {
                int fullIdx = job.fullIndexOf(current);
                if (fullIdx >= 0) job.done.set(fullIdx, true);
                job.save(ExtractionService.this);
            }
        }
    }

    /** Bridges the plain reader (7z / RAR) into the shared state
     *  and the saved job. Nothing is ever freed by these jobs. */
    private class SimpleRunner implements SimpleArchive.Listener {
        private final JobState job;
        private final List<Integer> passIndex;
        private final int doneBefore;
        private final long totalContent;
        long completedBytes;
        boolean batteryStop;
        int batteryPct;
        private int position;
        private SimpleArchive.SEntry current;

        SimpleRunner(JobState job, List<Integer> passIndex, int doneBefore,
                     long completedBytes, long totalContent) {
            this.job = job;
            this.passIndex = passIndex;
            this.doneBefore = doneBefore;
            this.completedBytes = completedBytes;
            this.totalContent = totalContent;
        }

        @Override
        public boolean shouldStop() {
            if (ExtractionState.get().pauseRequested) return true;
            try {
                checkBattery();
            } catch (BatteryPausedException battery) {
                batteryStop = true;
                batteryPct = battery.level;
                return true;
            }
            return false;
        }

        @Override
        public void onEntryStart(SimpleArchive.SEntry e) {
            current = e;
            position++;
            ExtractionState state = ExtractionState.get();
            state.updateProgress(e.name, doneBefore + position, job.totalFiles(),
                    0, e.size, state.freedBytes, state.archiveSizeNow);
            updateProgressNotification(state, true);
        }

        @Override
        public void onEntryDone(SimpleArchive.SEntry e, boolean ok, long written) {
            if (ok) completedBytes += e.size;
            ExtractionState state = ExtractionState.get();
            state.setExtracted(completedBytes, totalContent);
            int at = position - 1;
            if (at >= 0 && at < passIndex.size()) {
                job.done.set(passIndex.get(at), true);
                job.save(ExtractionService.this);
            }
        }
    }

    private void addToLifetime(long bytes) {
        if (bytes <= 0) return;
        SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
        long total = p.getLong(PREF_LIFETIME_SAVED, 0) + bytes;
        p.edit().putLong(PREF_LIFETIME_SAVED, total).apply();
    }

    /** Adds a finished job to the History tab's list (newest first,
     *  at most 50 kept). Interrupted/paused jobs are not recorded —
     *  they are still the same job, not a finished one. */
    private void recordHistory(String name, int files, long saved, boolean ok) {
        try {
            SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
            JSONArray old = new JSONArray(p.getString(PREF_HISTORY, "[]"));
            JSONObject entry = new JSONObject();
            entry.put("name", name != null ? name : "ZIP file");
            entry.put("when", System.currentTimeMillis());
            entry.put("files", files);
            entry.put("saved", saved);
            entry.put("ok", ok);
            JSONArray next = new JSONArray();
            next.put(entry);
            for (int i = 0; i < old.length() && i < 49; i++) {
                next.put(old.get(i));
            }
            p.edit().putString(PREF_HISTORY, next.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    // ------------------------------------------------------------------
    // Notifications
    // ------------------------------------------------------------------

    private void createChannels() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm == null) return;
        NotificationChannel running = new NotificationChannel(
                CHANNEL_RUNNING, "Extracting progress", NotificationManager.IMPORTANCE_LOW);
        running.setDescription("Shows progress while your file is being opened.");
        nm.createNotificationChannel(running);
        NotificationChannel result = new NotificationChannel(
                CHANNEL_RESULT, "Extracting result", NotificationManager.IMPORTANCE_DEFAULT);
        result.setDescription("Tells you when extracting is done or has stopped.");
        nm.createNotificationChannel(result);
    }

    private PendingIntent openAppIntent() {
        Intent i = new Intent(this, MainActivity.class);
        i.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        return PendingIntent.getActivity(this, 0, i, flags);
    }

    /** Accent color that matches the appearance the user picked. */
    private int accentColor() {
        int pref = getSharedPreferences(PREFS, MODE_PRIVATE).getInt(PREF_APPEARANCE, 0);
        boolean dark;
        if (pref == 2) dark = true;
        else if (pref == 1) dark = false;
        else {
            int night = getResources().getConfiguration().uiMode
                    & Configuration.UI_MODE_NIGHT_MASK;
            dark = night == Configuration.UI_MODE_NIGHT_YES;
        }
        int accent = Accents.clamp(getSharedPreferences(PREFS, MODE_PRIVATE)
                .getInt("accent", 0));
        return dark ? Accents.DARK[accent] : Accents.LIGHT[accent];
    }

    private Notification buildProgressNotification(String title, String text,
                                                   int percent, long freed, boolean indeterminate) {
        Notification.Builder b = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(this, CHANNEL_RUNNING)
                : new Notification.Builder(this);
        b.setSmallIcon(R.drawable.ic_stat_extract)
                .setColor(accentColor())
                .setContentTitle(title)
                .setContentText(text)
                .setContentIntent(openAppIntent())
                .setOngoing(true)
                .setOnlyAlertOnce(true);
        if (indeterminate) {
            b.setProgress(100, 0, true);
        } else {
            b.setProgress(100, percent, false);
        }
        ExtractionState state = ExtractionState.get();
        if (!state.keepZip && freed > 0) {
            b.setSubText("Space saved: " + Friendly.formatBytes(freed));
        }
        return b.build();
    }

    private void updateProgressNotification(ExtractionState state, boolean force) {
        long now = System.currentTimeMillis();
        if (!force && now - lastNotifMs < 700) return;
        lastNotifMs = now;
        String title = state.rescueMode ? "Saving the files that are still good…"
                : "Opening your file…";
        String text;
        if (state.totalFiles > 0 && state.currentFile != null && !state.currentFile.isEmpty()) {
            text = "Extracting: " + Friendly.shortName(state.currentFile)
                    + " — file " + state.currentIndex + " of " + state.totalFiles;
        } else {
            text = "Getting ready…";
        }
        if (state.queueTotal > 1) {
            text = "File " + state.queueIndex + " of " + state.queueTotal
                    + " — " + Friendly.shortName(state.zipName) + " · " + text;
        }
        Notification n = buildProgressNotification(title, text,
                state.percent(), state.freedBytes, state.totalFiles == 0);
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm != null) nm.notify(NOTIF_RUNNING, n);
    }

    /** One-off progress notification with a fixed line (used while
     *  Rescue makes its safe copy). */
    private void updateProgressNotificationText(String text) {
        Notification n = buildProgressNotification("Rescue", text, 0, 0, true);
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm != null) nm.notify(NOTIF_RUNNING, n);
    }

    private volatile long lastNotifMs = 0;

    /** @param batteryLevel >= 0 when the low-battery guard paused
     *  the job (the plain wording the user sees), -1 for a manual pause. */
    private void showPausedNotification(int batteryLevel) {
        Notification.Builder b = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(this, CHANNEL_RESULT)
                : new Notification.Builder(this);
        String text = batteryLevel >= 0
                ? "Paused — battery is low (" + batteryLevel + "%). Plug in or tap Resume."
                : "Your job is saved. Open the app to continue it.";
        b.setSmallIcon(R.drawable.ic_stat_extract)
                .setColor(accentColor())
                .setContentTitle("Paused")
                .setContentText(text)
                .setContentIntent(openAppIntent())
                .setAutoCancel(true);
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm != null) nm.notify(NOTIF_RESULT, b.build());
    }

    private void showResultNotification(boolean success, String title, String text) {
        Notification.Builder b = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(this, CHANNEL_RESULT)
                : new Notification.Builder(this);
        b.setSmallIcon(success ? R.drawable.ic_stat_done : R.drawable.ic_stat_error)
                .setColor(accentColor())
                .setContentTitle(title)
                .setContentText(text)
                .setContentIntent(openAppIntent())
                .setAutoCancel(true);
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm != null) nm.notify(NOTIF_RESULT, b.build());
    }
}
