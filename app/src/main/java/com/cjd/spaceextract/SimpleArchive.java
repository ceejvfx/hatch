package com.cjd.spaceextract;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.CRC32;

/**
 * A plain reader for the archive formats Hatch by CJVFX does not
 * shrink: 7z and RAR. These are opened the normal way — the
 * archive file is never modified, every file is written out in
 * full, and each file that carries a CRC32 is checked against it
 * (a file that fails is removed and reported, the rest still
 * open). Only the subsets named in the README's support matrix
 * can be extracted; everything else is listed honestly with the
 * reason it cannot be opened yet.
 *
 * Pure Java (ArchiveFile in, OutputSink out), like SpaceExtractor.
 */
public final class SimpleArchive {

    public static final int FORMAT_ZIP = 3;
    public static final int FORMAT_7Z = 1;
    public static final int FORMAT_RAR = 2;

    public static final class SEntry {
        public String name;
        public long size;
        public boolean directory;
        public long crc;
        public boolean hasCrc;
        public boolean supported = true;
        public String unsupportedReason;
        // Where this entry's bytes sit in the archive. For the
        // stored subsets the stored bytes ARE the file bytes
        // (7z Copy coder, RAR store method), so one offset and
        // one length are all extraction needs.
        public long dataOffset;
        public long packedSize;
        // For entries inside a compressed 7z folder: the folder's
        // index in Listing.folderSources (or -1 when the entry's
        // bytes are stored plainly), and this file's offset
        // within the folder's decoded stream. The decoded stream
        // is the folder's files back to back, in listed order,
        // so a resumed pass can skip the files already done.
        public int folderKey = -1;
        public long offsetInFolder;
    }

    /**
     * A packed folder whose decoded bytes are the concatenation
     * of its files, in listed order. Implemented by the format
     * readers (today: 7z folders packed with LZMA or LZMA2).
     */
    public interface FolderSource {
        InputStream open(ArchiveFile file) throws IOException;
    }

    public static final class Listing {
        public int format;
        public final List<SEntry> entries = new ArrayList<>();
        /** Decoders for compressed folders, by folder index;
         *  null where a folder needs none. */
        public final List<FolderSource> folderSources = new ArrayList<>();
        /** Set when the archive cannot even be listed. */
        public String archiveProblem;

        public long totalSize() {
            long t = 0;
            for (SEntry e : entries) if (!e.directory) t += e.size;
            return t;
        }

        public int extractableFiles() {
            int n = 0;
            for (SEntry e : entries) if (!e.directory && e.supported) n++;
            return n;
        }
    }

    public static final class EntryResult {
        public final String name;
        public final boolean ok;
        public final long bytes;

        EntryResult(String name, boolean ok, long bytes) {
            this.name = name;
            this.ok = ok;
            this.bytes = bytes;
        }
    }

    public static final class Result {
        public boolean success;
        public final List<EntryResult> entries = new ArrayList<>();
        /** First file whose CRC check failed, or null. */
        public String failedEntry;
    }

    /** Thrown when the caller asks the pass to stop (pause). */
    public static class StoppedException extends Exception {
    }

    public interface Listener {
        void onEntryStart(SEntry e);

        void onEntryDone(SEntry e, boolean ok, long written);

        /** Checked before every file; true stops the pass. */
        boolean shouldStop();
    }

    private SimpleArchive() {
    }

    // ------------------------------------------------------------ detect

    public static final int FORMAT_UNKNOWN = 0;

    /** Format from the first bytes of the file (magic numbers). */
    public static int detectFormat(byte[] head) {
        if (head.length >= 4 && head[0] == 'P' && head[1] == 'K'
                && ((head[2] == 3 && head[3] == 4)
                || (head[2] == 5 && head[3] == 6)
                || (head[2] == 7 && head[3] == 8))) {
            return FORMAT_ZIP;
        }
        if (head.length >= 6 && head[0] == '7' && head[1] == 'z'
                && (head[2] & 0xFF) == 0xBC && (head[3] & 0xFF) == 0xAF
                && (head[4] & 0xFF) == 0x27 && (head[5] & 0xFF) == 0x1C) {
            return FORMAT_7Z;
        }
        if (head.length >= 7 && head[0] == 'R' && head[1] == 'a' && head[2] == 'r'
                && head[3] == '!' && (head[4] & 0xFF) == 0x1A && head[5] == 0x07) {
            return FORMAT_RAR;
        }
        return FORMAT_UNKNOWN;
    }

    /** Format from a file name's extension, when magic is unreadable. */
    public static int detectFormatByName(String name) {
        if (name == null) return FORMAT_UNKNOWN;
        String n = name.toLowerCase(java.util.Locale.US);
        if (n.endsWith(".zip")) return FORMAT_ZIP;
        if (n.endsWith(".7z")) return FORMAT_7Z;
        if (n.endsWith(".rar")) return FORMAT_RAR;
        return FORMAT_UNKNOWN;
    }

    // ------------------------------------------------------------ listing

    public static Listing list(ArchiveFile file, int format) throws IOException {
        switch (format) {
            case FORMAT_7Z:
                return SevenZip.list(file);
            case FORMAT_RAR:
                return RarArchive.list(file);
            default:
                throw new IOException("Unknown archive format");
        }
    }

    // ------------------------------------------------------------ extract

    /**
     * Writes out every supported entry, in listed order. Entries
     * that are not supported are reported as not-ok results, not
     * extracted. A file whose CRC check fails is deleted and
     * reported; the pass continues with the next file. The
     * archive is only read, never written.
     */
    public static Result extract(ArchiveFile file, Listing listing,
                                   OutputSink sink, Listener listener)
            throws IOException, StoppedException {
        Result result = new Result();
        byte[] buf = new byte[64 * 1024];
        int activeFolder = -1;
        InputStream folderIn = null;
        long folderPos = 0;
        try {
            for (SEntry e : listing.entries) {
                if (listener != null && listener.shouldStop()) {
                    throw new StoppedException();
                }
                String rel = SpaceExtractor.cleanRelativePath(e.name);
                if (e.directory) {
                    if (rel != null) sink.makeDirs(rel);
                    result.entries.add(new EntryResult(e.name, true, 0));
                    if (listener != null) listener.onEntryDone(e, true, 0);
                    continue;
                }
                if (!e.supported || rel == null
                        || (e.folderKey < 0 && e.packedSize != e.size)) {
                    if (rel == null || (e.folderKey < 0 && e.packedSize != e.size)) {
                        if (result.failedEntry == null) result.failedEntry = e.name;
                    }
                    result.entries.add(new EntryResult(e.name, false, 0));
                    if (listener != null) listener.onEntryDone(e, true, 0);
                    continue;
                }
                if (listener != null) listener.onEntryStart(e);
                long written = 0;
                CRC32 crc = new CRC32();
                try (OutputStream out = sink.open(rel)) {
                    if (e.folderKey >= 0) {
                        if (e.folderKey != activeFolder) {
                            if (folderIn != null) folderIn.close();
                            FolderSource source = e.folderKey < listing.folderSources.size()
                                    ? listing.folderSources.get(e.folderKey) : null;
                            if (source == null) {
                                throw new IOException(
                                        "This archive's layout is not supported yet.");
                            }
                            folderIn = source.open(file);
                            activeFolder = e.folderKey;
                            folderPos = 0;
                        }
                        // A resumed pass starts partway into the
                        // folder: decode and drop the files that
                        // are already done.
                        while (folderPos < e.offsetInFolder) {
                            int want = (int) Math.min(buf.length,
                                    e.offsetInFolder - folderPos);
                            int n = folderIn.read(buf, 0, want);
                            if (n <= 0) {
                                throw new IOException(
                                        "Archive ends early in " + e.name);
                            }
                            folderPos += n;
                        }
                        long left = e.size;
                        while (left > 0) {
                            int want = (int) Math.min(buf.length, left);
                            int n = folderIn.read(buf, 0, want);
                            if (n <= 0) {
                                throw new IOException(
                                        "Archive ends early in " + e.name);
                            }
                            out.write(buf, 0, n);
                            crc.update(buf, 0, n);
                            left -= n;
                            written += n;
                            folderPos += n;
                        }
                    } else {
                        long pos = e.dataOffset;
                        long left = e.packedSize;
                        while (left > 0) {
                            int want = (int) Math.min(buf.length, left);
                            int n = file.read(pos, buf, 0, want);
                            if (n <= 0) {
                                throw new IOException(
                                        "Archive ends early in " + e.name);
                            }
                            out.write(buf, 0, n);
                            crc.update(buf, 0, n);
                            pos += n;
                            left -= n;
                            written += n;
                        }
                    }
                } catch (IOException bad) {
                    try { sink.delete(rel); } catch (IOException ignored) { }
                    throw bad;
                }
                boolean ok = written == e.size
                        && (!e.hasCrc || crc.getValue() == e.crc);
                if (!ok) {
                    try {
                        sink.delete(rel);
                    } catch (IOException ignored) {
                    }
                    if (result.failedEntry == null) result.failedEntry = e.name;
                }
                result.entries.add(new EntryResult(e.name, ok, ok ? written : 0));
                if (listener != null) listener.onEntryDone(e, ok, ok ? written : 0);
            }
        } finally {
            if (folderIn != null) {
                try {
                    folderIn.close();
                } catch (IOException ignored) {
                }
            }
        }
        result.success = true;
        return result;
    }
}
