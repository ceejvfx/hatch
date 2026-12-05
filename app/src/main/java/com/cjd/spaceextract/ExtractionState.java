package com.cjd.spaceextract;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Shared, observable state of the current extraction job.
 * The foreground service writes here; the activity reads and listens.
 * Because the state lives outside both, leaving and returning to the
 * app never loses or restarts the job.
 */
public class ExtractionState {

    public enum Status { IDLE, RUNNING, PAUSED, DONE, FAILED }

    public interface Listener {
        void onStateChanged();
    }

    /** One file inside the ZIP, as shown in the file lists. */
    public static class FileItem {
        public final String name;
        public final long size;

        public FileItem(String name, long size) {
            this.name = name;
            this.size = size;
        }
    }

    private static final ExtractionState INSTANCE = new ExtractionState();

    public static ExtractionState get() {
        return INSTANCE;
    }

    private final List<Listener> listeners = new CopyOnWriteArrayList<>();

    public volatile Status status = Status.IDLE;
    public volatile String zipName = "";
    public volatile String currentFile = "";
    public volatile int currentIndex = 0;      // 1-based, in extraction order
    public volatile int totalFiles = 0;
    public volatile long currentFileBytes = 0; // progress inside the current file
    public volatile long currentFileTotal = 0;
    public volatile long extractedBytes = 0;   // total content written so far
    public volatile long totalContentBytes = 0; // total content when done
    public volatile boolean keepZip = false;
    /** Set by the job bar's Pause button; the service checks it at
     *  the next file boundary and stops there, job saved. */
    public volatile boolean pauseRequested = false;
    public volatile long originalSize = 0;
    public volatile long archiveSizeNow = 0;
    public volatile long freedBytes = 0;
    public volatile List<FileItem> files = new ArrayList<>();
    public volatile String destDisplay = "";   // friendly "Saved to" text
    public volatile String destFolderUri = ""; // document Uri of the output folder
    public volatile String destFolderPath = ""; // real path of the output folder (browser jobs)
    public volatile SpaceExtractor.Result result = null;
    public volatile String errorMessage = null;
    /** Queue position while a multi-archive queue runs (0 = not a queue). */
    public volatile int queueIndex = 0;
    public volatile int queueTotal = 0;
    /** Per-archive outcome lines after a queue finishes. */
    public volatile String queueSummary = null;
    /** Why the job paused: "" for a tap on Pause, "battery" for the
     *  low-battery guard. batteryLevel is the percent that tripped it. */
    public volatile String pauseReason = "";
    public volatile int batteryLevel = 0;
    /** True while a Rescue pass runs (and on its result screen). */
    public volatile boolean rescueMode = false;
    /** Result of a 7z / RAR job (their entries are not ZIP entries). */
    public volatile SimpleArchive.Result simpleResult = null;

    private ExtractionState() {
    }

    public void addListener(Listener l) {
        listeners.add(l);
    }

    public void removeListener(Listener l) {
        listeners.remove(l);
    }

    public void resetForNewJob(String name, long size, List<FileItem> fileList,
                               String destDisplay, boolean keepZipMode,
                               long alreadyExtracted, long totalContent) {
        status = Status.RUNNING;
        zipName = name;
        currentFile = "";
        currentIndex = 0;
        totalFiles = fileList.size();
        currentFileBytes = 0;
        currentFileTotal = 0;
        extractedBytes = alreadyExtracted;
        totalContentBytes = totalContent;
        keepZip = keepZipMode;
        pauseRequested = false;
        originalSize = size;
        archiveSizeNow = size;
        freedBytes = 0;
        files = fileList;
        this.destDisplay = destDisplay;
        destFolderUri = "";
        destFolderPath = "";
        result = null;
        errorMessage = null;
        pauseReason = "";
        simpleResult = null;
        fire();
    }

    public void updateProgress(String file, int index, int total,
                               long fileBytes, long fileTotal,
                               long freed, long archiveNow) {
        currentFile = file;
        currentIndex = index;
        totalFiles = total;
        currentFileBytes = fileBytes;
        currentFileTotal = fileTotal;
        freedBytes = freed;
        archiveSizeNow = archiveNow;
        fire();
    }

    public void setDestFolderUri(String uri) {
        destFolderUri = uri != null ? uri : "";
        fire();
    }

    public void setDestFolderPath(String path) {
        destFolderPath = path != null ? path : "";
        fire();
    }

    /** The user asked to pause: the job stops at a file boundary
     *  with its saved state intact, ready to continue. */
    public void finishPaused() {
        status = Status.PAUSED;
        pauseRequested = false;
        fire();
    }

    public void finishOk(SpaceExtractor.Result r) {
        result = r;
        freedBytes = r.totalFreed;
        archiveSizeNow = r.finalArchiveSize;
        status = Status.DONE;
        fire();
    }

    public void finishFailed(SpaceExtractor.Result r, String message) {
        result = r;
        if (r != null) {
            freedBytes = r.totalFreed;
            archiveSizeNow = r.finalArchiveSize;
        }
        errorMessage = message;
        status = Status.FAILED;
        fire();
    }

    public void backToIdle() {
        status = Status.IDLE;
        pauseRequested = false;
        currentFile = "";
        currentIndex = 0;
        currentFileBytes = 0;
        currentFileTotal = 0;
        result = null;
        errorMessage = null;
        queueIndex = 0;
        queueTotal = 0;
        queueSummary = null;
        pauseReason = "";
        rescueMode = false;
        simpleResult = null;
        fire();
    }

    public void setExtracted(long extracted, long totalContent) {
        extractedBytes = extracted;
        if (totalContent > 0) totalContentBytes = totalContent;
        fire();
    }

    /** 0-100 progress based on how much content has been written. */
    public int percent() {
        if (totalContentBytes > 0) {
            long done = Math.min(extractedBytes, totalContentBytes);
            return (int) (done * 100 / totalContentBytes);
        }
        if (originalSize <= 0) return 0;
        long done = originalSize - archiveSizeNow;
        if (done < 0) done = 0;
        if (done > originalSize) done = originalSize;
        return (int) (done * 100 / originalSize);
    }

    /** 0-100 progress inside the file currently being extracted. */
    public int currentFilePercent() {
        if (currentFileTotal <= 0) return 0;
        long done = Math.min(currentFileBytes, currentFileTotal);
        return (int) (done * 100 / currentFileTotal);
    }

    private void fire() {
        for (Listener l : listeners) {
            l.onStateChanged();
        }
    }
}
