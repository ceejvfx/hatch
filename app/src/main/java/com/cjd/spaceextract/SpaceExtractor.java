package com.cjd.spaceextract;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.zip.CRC32;
import java.util.zip.Inflater;

/**
 * Space-saving ZIP extractor.
 *
 * How it works:
 *  1. The ZIP central directory (at the end of the file) is parsed first,
 *     so every entry's position, size and check value are known before
 *     anything is written. This list is also what the app shows the user
 *     ("what is inside") before extraction starts.
 *  2. Entries are extracted in REVERSE order (the entry stored last in
 *     the file is extracted first).
 *  3. After an entry is fully extracted and its check value (CRC32)
 *     matches the one in the directory, the archive file is truncated
 *     to the start of that entry. The consumed tail of the archive is
 *     returned to the filesystem as free space while the remaining
 *     entries are still being extracted.
 *
 *  Peak extra space is therefore roughly the size of the largest single
 *  entry, instead of the size of the whole archive.
 *
 *  Safety rule: if a check fails, extraction STOPS immediately and the
 *  archive is NOT truncated any further, so the un-extracted part of the
 *  archive stays intact.
 *
 *  Supported: STORED and DEFLATED entries, classic ZIP (not ZIP64),
 *  no encryption, single-disk archives.
 *
 *  The core is format-facing only through the entry list: the UI asks
 *  readCentralDirectory() for the table of contents, so the same screens
 *  can list other archive formats later.
 */
public class SpaceExtractor {

    private static final long SIG_LOCAL_HEADER = 0x04034b50L;
    private static final long SIG_CENTRAL_HEADER = 0x02014b50L;
    private static final long SIG_EOCD = 0x06054b50L;

    private static final int METHOD_STORED = 0;
    private static final int METHOD_DEFLATED = 8;

    private static final int BUFFER_SIZE = 64 * 1024;
    private static final long PROGRESS_STEP = 256 * 1024;

    // ------------------------------------------------------------------
    // Public types
    // ------------------------------------------------------------------

    public static class EntryInfo {
        public String name;
        public int method;
        public long crc;
        public long compressedSize;
        public long uncompressedSize;
        public long localHeaderOffset;
        public long dataStart;
        public boolean directory;
    }

    public static class EntryResult {
        public String name;
        public boolean ok;
        public long bytesWritten;
    }

    public static class Result {
        public boolean success;
        public String error;               // null when success
        public List<EntryResult> entries = new ArrayList<>();
        public long totalFreed;            // bytes returned to the filesystem
        public long finalArchiveSize;      // archive size when finished/stopped
        public int totalEntries;
    }

    public interface ProgressListener {
        /** Called before an entry starts. index is 1-based, in extraction order. */
        void onEntryStart(String name, int index, int total);
        /** Called while an entry is being written (throttled). */
        void onEntryProgress(String name, long entryBytesWritten, long entryTotalBytes);
        /** Called after each successful truncation. */
        void onSpaceFreed(long totalFreed, long archiveSizeNow);
        /** Called after an entry has been verified (or failed). */
        void onEntryDone(String name, boolean ok);
    }

    // ------------------------------------------------------------------
    // Central directory parsing (the table of contents)
    // ------------------------------------------------------------------

    public static List<EntryInfo> readCentralDirectory(ArchiveFile file) throws IOException {
        long length = file.length();
        if (length < 22) {
            throw new IOException("File is too small to be a ZIP file.");
        }

        // Find the End Of Central Directory record by scanning the tail.
        int tailSize = (int) Math.min(length, 22 + 65536);
        byte[] tail = new byte[tailSize];
        readFully(file, length - tailSize, tail, 0, tailSize);

        int eocdPos = -1;
        for (int i = tailSize - 22; i >= 0; i--) {
            if (u32(tail, i) == SIG_EOCD) {
                int commentLen = u16(tail, i + 20);
                if (i + 22 + commentLen == tailSize) {
                    eocdPos = i;
                    break;
                }
            }
        }
        if (eocdPos < 0) {
            throw new IOException("This does not look like a ZIP file.");
        }

        int diskNumber = u16(tail, eocdPos + 4);
        int cdDisk = u16(tail, eocdPos + 6);
        int totalEntries = u16(tail, eocdPos + 10);
        long cdSize = u32(tail, eocdPos + 12);
        long cdOffset = u32(tail, eocdPos + 16);

        if (diskNumber != 0 || cdDisk != 0) {
            throw new IOException("Multi-disk ZIP files are not supported.");
        }
        if (totalEntries == 0xFFFF || cdSize == 0xFFFFFFFFL || cdOffset == 0xFFFFFFFFL) {
            throw new IOException("ZIP64 files are not supported by this prototype.");
        }
        if (cdSize > Integer.MAX_VALUE - 8) {
            throw new IOException("ZIP directory is too large.");
        }
        long eocdOffset = length - tailSize + eocdPos;
        if (cdOffset > eocdOffset || cdSize > eocdOffset - cdOffset) {
            throw new IOException("ZIP directory is damaged.");
        }

        byte[] cd = new byte[(int) cdSize];
        readFully(file, cdOffset, cd, 0, cd.length);

        List<EntryInfo> entries = new ArrayList<>();
        int pos = 0;
        for (int n = 0; n < totalEntries; n++) {
            if (pos + 46 > cd.length || u32(cd, pos) != SIG_CENTRAL_HEADER) {
                throw new IOException("ZIP directory is damaged.");
            }
            int flags = u16(cd, pos + 8);
            EntryInfo e = new EntryInfo();
            e.method = u16(cd, pos + 10);
            e.crc = u32(cd, pos + 16);
            e.compressedSize = u32(cd, pos + 20);
            e.uncompressedSize = u32(cd, pos + 24);
            int nameLen = u16(cd, pos + 28);
            int extraLen = u16(cd, pos + 30);
            int commentLen = u16(cd, pos + 32);
            int entryDisk = u16(cd, pos + 34);
            e.localHeaderOffset = u32(cd, pos + 42);

            if ((flags & 0x1) != 0) {
                throw new IOException("Password-protected ZIP files are not supported.");
            }
            if (entryDisk != 0) {
                throw new IOException("Multi-disk ZIP files are not supported.");
            }
            if (e.compressedSize == 0xFFFFFFFFL || e.uncompressedSize == 0xFFFFFFFFL
                    || e.localHeaderOffset == 0xFFFFFFFFL) {
                throw new IOException("ZIP64 files are not supported by this prototype.");
            }

            if (nameLen > cd.length - (pos + 46)
                    || extraLen > cd.length - (pos + 46 + nameLen)
                    || commentLen > cd.length - (pos + 46 + nameLen + extraLen)) {
                throw new IOException("ZIP directory is damaged.");
            }
            e.name = new String(cd, pos + 46, nameLen, StandardCharsets.UTF_8);
            e.directory = e.name.endsWith("/");
            entries.add(e);

            pos += 46 + nameLen + extraLen + commentLen;
        }

        // Resolve each entry's data start by parsing its local header.
        byte[] lh = new byte[30];
        for (EntryInfo e : entries) {
            if (e.localHeaderOffset > cdOffset - 30) {
                throw new IOException("ZIP file is damaged (bad position for " + e.name + ").");
            }
            readFully(file, e.localHeaderOffset, lh, 0, 30);
            if (u32(lh, 0) != SIG_LOCAL_HEADER) {
                throw new IOException("ZIP file is damaged (bad local header for " + e.name + ").");
            }
            int nameLen = u16(lh, 26);
            int extraLen = u16(lh, 28);
            e.dataStart = e.localHeaderOffset + 30L + nameLen + extraLen;
            if (e.dataStart > cdOffset || e.compressedSize > cdOffset - e.dataStart) {
                throw new IOException("ZIP file is damaged (bad size for " + e.name + ").");
            }
        }
        validateLayout(entries, cdOffset);
        return entries;
    }

    /** Totals the app needs for its friendly space check. */
    public static long totalUncompressed(List<EntryInfo> entries) {
        long total = 0;
        for (EntryInfo e : entries) if (!e.directory) total += e.uncompressedSize;
        return total;
    }

    public static long largestUncompressed(List<EntryInfo> entries) {
        long max = 0;
        for (EntryInfo e : entries) if (!e.directory) max = Math.max(max, e.uncompressedSize);
        return max;
    }

    // ------------------------------------------------------------------
    // Extraction
    // ------------------------------------------------------------------

    public Result extract(ArchiveFile file, OutputSink sink, ProgressListener listener)
            throws IOException {
        return extract(file, readCentralDirectory(file), sink, listener, false);
    }

    /**
     * @param keepArchive when true, the archive is left completely
     *                    untouched (plain extraction, no shrinking) —
     *                    the "Keep my ZIP" option for users with space
     *                    to spare.
     */
    public Result extract(ArchiveFile file, List<EntryInfo> entries,
                          OutputSink sink, ProgressListener listener,
                          boolean keepArchive) throws IOException {
        // Preflight BEFORE anything is written or truncated: an
        // unsupported method, an unsafe/duplicate path, or entries
        // whose bytes overlap must never be discovered halfway,
        // after earlier files have already consumed part of the ZIP.
        validateLayout(entries, file.length());
        for (EntryInfo e : entries) {
            if (!e.directory && e.method != METHOD_STORED && e.method != METHOD_DEFLATED) {
                throw new IOException("Unsupported ZIP compression method "
                        + e.method + " at " + e.name
                        + ". Nothing was extracted and the ZIP was not changed.");
            }
            if (e.method == METHOD_STORED && e.compressedSize != e.uncompressedSize) {
                throw new IOException("ZIP file is damaged (bad size for " + e.name + ").");
            }
        }
        Result result = new Result();
        result.totalEntries = entries.size();
        long originalSize = file.length();

        if (entries.isEmpty()) {
            if (!keepArchive) {
                file.truncate(0);
                result.totalFreed = originalSize;
            }
            result.success = true;
            result.finalArchiveSize = file.length();
            return result;
        }

        // Reverse order: the entry stored last in the file goes first.
        List<EntryInfo> order = new ArrayList<>(entries);
        order.sort(Comparator.comparingLong((EntryInfo e) -> e.localHeaderOffset).reversed());

        long freed = 0;
        int index = 0;
        for (EntryInfo e : order) {
            index++;
            if (listener != null) listener.onEntryStart(e.name, index, order.size());

            EntryResult er = new EntryResult();
            er.name = e.name;

            boolean ok;
            try {
                er.bytesWritten = extractEntry(file, e, sink, listener);
                ok = true;
            } catch (CrcMismatchException bad) {
                ok = false;
            }

            er.ok = ok;
            result.entries.add(er);
            if (listener != null) listener.onEntryDone(e.name, ok);

            if (!ok) {
                // SAFETY RULE: stop here. Do NOT truncate any further;
                // the rest of the archive stays exactly as it is.
                result.success = false;
                result.error = "A file inside the ZIP is damaged (" + e.name
                        + "). Stopped to keep the rest of the ZIP safe.";
                result.totalFreed = freed;
                result.finalArchiveSize = file.length();
                return result;
            }

            // Entry verified: shrink the archive to the start of this
            // entry, freeing everything that belonged to it.
            // (Skipped entirely in "Keep my ZIP" mode.)
            if (!keepArchive) {
                long before = file.length();
                file.truncate(e.localHeaderOffset);
                freed += before - e.localHeaderOffset;
            }
            if (listener != null) listener.onSpaceFreed(freed, file.length());
        }

        result.success = true;
        result.totalFreed = freed;
        result.finalArchiveSize = file.length();
        return result;
    }

    /**
     * Rescue pass, used on a COPY of an archive after a normal
     * extraction stopped on a damaged file. Walks the entries in
     * the order given and saves every file that still passes its
     * CRC check; a damaged file is skipped (its partial output is
     * removed by extractEntry) and the pass moves on to the next
     * one. The archive is only ever read — never truncated, never
     * modified. The returned Result lists every entry with its
     * own ok flag; success is true when the pass ran to the end,
     * even if some files were too damaged to save.
     */
    public Result extractRescue(ArchiveFile file, List<EntryInfo> entries,
                                OutputSink sink, ProgressListener listener)
            throws IOException {
        Result result = new Result();
        result.totalEntries = entries.size();
        int index = 0;
        for (EntryInfo e : entries) {
            index++;
            if (listener != null) listener.onEntryStart(e.name, index, entries.size());
            EntryResult er = new EntryResult();
            er.name = e.name;
            boolean ok;
            try {
                er.bytesWritten = extractEntry(file, e, sink, listener);
                ok = true;
            } catch (CrcMismatchException bad) {
                ok = false;
                er.bytesWritten = 0;
            }
            er.ok = ok;
            result.entries.add(er);
            if (listener != null) listener.onEntryDone(e.name, ok);
        }
        result.success = true;
        result.finalArchiveSize = file.length();
        return result;
    }

    /** Entries must occupy separate, in-bounds stretches of the
     *  archive and map to separate output paths. Reverse-order
     *  truncation is only safe when no remaining entry's bytes lie
     *  inside a stretch that an earlier truncation removes. */
    static void validateLayout(List<EntryInfo> entries, long limit) throws IOException {
        List<EntryInfo> sorted = new ArrayList<>(entries);
        sorted.sort(Comparator.comparingLong(e -> e.localHeaderOffset));
        long prevEnd = 0;
        Set<String> paths = new HashSet<>();
        Set<String> filePaths = new HashSet<>();
        Set<String> dirPaths = new HashSet<>();
        for (EntryInfo e : sorted) {
            if (e.name == null || e.localHeaderOffset < 0 || e.dataStart < e.localHeaderOffset + 30
                    || e.compressedSize < 0 || e.uncompressedSize < 0
                    || e.dataStart > limit || e.compressedSize > limit - e.dataStart) {
                throw new IOException("ZIP file is damaged (bad position for " + e.name + ").");
            }
            if (e.localHeaderOffset < prevEnd) {
                throw new IOException("ZIP file is damaged (files overlap inside it). "
                        + "Nothing was extracted and the ZIP was not changed.");
            }
            prevEnd = e.dataStart + e.compressedSize;
            String rel = cleanRelativePath(e.name);
            if (rel == null) {
                if (!e.directory) {
                    throw new IOException("Unsafe file name inside ZIP: " + e.name);
                }
                continue;
            }
            if (!e.directory) {
                if (!paths.add(rel)) {
                    throw new IOException("This ZIP contains two files with the same name ("
                            + rel + "). Opening it would lose one of them, so nothing "
                            + "was extracted and the ZIP was not changed.");
                }
                filePaths.add(rel);
            } else {
                dirPaths.add(rel);
            }
        }
        for (String rel : dirPaths) {
            if (filePaths.contains(rel)) {
                throw new IOException("ZIP file is damaged (a file and a folder "
                        + "share the name " + rel + ").");
            }
        }
        for (String rel : paths) {
            int slash = rel.indexOf('/');
            while (slash > 0) {
                if (filePaths.contains(rel.substring(0, slash))) {
                    throw new IOException("ZIP file is damaged (a file and a folder "
                            + "share the name " + rel.substring(0, slash) + ").");
                }
                slash = rel.indexOf('/', slash + 1);
            }
        }
    }

    // ------------------------------------------------------------------
    // Single entry
    // ------------------------------------------------------------------

    private static class CrcMismatchException extends Exception {
        CrcMismatchException(String name) { super(name); }
    }

    private long extractEntry(ArchiveFile file, EntryInfo e, OutputSink sink,
                              ProgressListener listener)
            throws IOException, CrcMismatchException {

        String rel = cleanRelativePath(e.name);
        if (e.directory) {
            if (rel != null) sink.makeDirs(rel);
            return 0;
        }
        if (rel == null) {
            throw new IOException("Unsafe file name inside ZIP: " + e.name);
        }

        if (e.method != METHOD_STORED && e.method != METHOD_DEFLATED) {
            throw new IOException("Unsupported ZIP compression method " + e.method + " at " + e.name);
        }
        CRC32 crc = new CRC32();
        long written = 0;
        long lastReport = 0;
        byte[] inBuf = new byte[BUFFER_SIZE];
        byte[] outBuf = new byte[BUFFER_SIZE];

        try (OutputStream out = sink.open(rel)) {
            if (e.method == METHOD_STORED) {
                long remaining = e.compressedSize;
                long pos = e.dataStart;
                while (remaining > 0) {
                    int want = (int) Math.min(inBuf.length, remaining);
                    int n = file.read(pos, inBuf, 0, want);
                    if (n < 0) throw new IOException("ZIP file ended unexpectedly at " + e.name);
                    pos += n;
                    remaining -= n;
                    out.write(inBuf, 0, n);
                    crc.update(inBuf, 0, n);
                    written += n;
                    if (listener != null && written - lastReport >= PROGRESS_STEP) {
                        lastReport = written;
                        listener.onEntryProgress(e.name, written, e.uncompressedSize);
                    }
                }
            } else if (e.method == METHOD_DEFLATED) {
                Inflater inflater = new Inflater(true); // raw deflate, no wrapper
                long pos = e.dataStart;
                long remaining = e.compressedSize;
                try {
                    while (!inflater.finished()) {
                        if (inflater.needsInput()) {
                            if (remaining <= 0) {
                                throw new IOException("ZIP file ended unexpectedly at " + e.name);
                            }
                            int want = (int) Math.min(inBuf.length, remaining);
                            int n = file.read(pos, inBuf, 0, want);
                            if (n < 0) throw new IOException("ZIP file ended unexpectedly at " + e.name);
                            pos += n;
                            remaining -= n;
                            inflater.setInput(inBuf, 0, n);
                        }
                        int n;
                        try {
                            n = inflater.inflate(outBuf, 0, outBuf.length);
                        } catch (java.util.zip.DataFormatException bad) {
                            // Damaged compressed data: treat it exactly
                            // like a failed check — stop, do not shrink.
                            throw new CrcMismatchException(e.name);
                        }
                        if (n > 0) {
                            if (n > e.uncompressedSize - written) {
                                throw new CrcMismatchException(e.name);
                            }
                            out.write(outBuf, 0, n);
                            crc.update(outBuf, 0, n);
                            written += n;
                            if (listener != null && written - lastReport >= PROGRESS_STEP) {
                                lastReport = written;
                                listener.onEntryProgress(e.name, written, e.uncompressedSize);
                            }
                        } else if (inflater.needsDictionary()) {
                            throw new IOException("Unsupported ZIP compression settings at " + e.name);
                        } else if (!inflater.needsInput() && !inflater.finished()) {
                            throw new CrcMismatchException(e.name);
                        }
                    }
                } finally {
                    inflater.end();
                }
            }
        } catch (CrcMismatchException bad) {
            try { sink.delete(rel); } catch (IOException ignored) { }
            throw bad;
        } catch (IOException bad) {
            // A half-written file must not look like a finished one.
            try { sink.delete(rel); } catch (IOException ignored) { }
            throw bad;
        }

        if (listener != null) {
            listener.onEntryProgress(e.name, written, e.uncompressedSize);
        }

        if (written != e.uncompressedSize || crc.getValue() != e.crc) {
            // Damaged: remove the bad output so the user is not left
            // with a file that looks fine but is not.
            try { sink.delete(rel); } catch (IOException ignored) { }
            throw new CrcMismatchException(e.name);
        }
        return written;
    }

    /**
     * Cleans an entry name into a safe relative path ("a/b/c.txt"),
     * dropping empty, "." and ".." segments. Returns null when nothing
     * usable remains.
     */
    static String cleanRelativePath(String entryName) {
        String clean = entryName.replace('\\', '/');
        StringBuilder sb = new StringBuilder();
        for (String part : clean.split("/")) {
            if (part.isEmpty() || part.equals(".") || part.equals("..")) continue;
            if (sb.length() > 0) sb.append('/');
            sb.append(part);
        }
        return sb.length() == 0 ? null : sb.toString();
    }

    // ------------------------------------------------------------------
    // Byte helpers (little-endian)
    // ------------------------------------------------------------------

    private static void readFully(ArchiveFile file, long pos, byte[] buf, int off, int len)
            throws IOException {
        int done = 0;
        while (done < len) {
            int n = file.read(pos + done, buf, off + done, len - done);
            if (n < 0) throw new IOException("ZIP file ended unexpectedly.");
            done += n;
        }
    }

    private static int u16(byte[] b, int off) {
        return (b[off] & 0xFF) | ((b[off + 1] & 0xFF) << 8);
    }

    private static long u32(byte[] b, int off) {
        return (b[off] & 0xFFL)
                | ((b[off + 1] & 0xFFL) << 8)
                | ((b[off + 2] & 0xFFL) << 16)
                | ((b[off + 3] & 0xFFL) << 24);
    }
}
