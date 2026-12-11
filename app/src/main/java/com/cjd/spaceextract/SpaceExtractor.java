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

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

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
 *  single-disk archives, and password-protected entries using either
 *  traditional ZipCrypto or WinZip AES (AES-128/192/256, AE-1/AE-2).
 *  The password is only ever held in memory by the caller and is
 *  never written to disk by this class.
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
    private static final int METHOD_AES = 99;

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
        // Password protection (never the password itself).
        public boolean encrypted;
        public int flags;
        public int dosTime;
        public int aesStrength;       // 0 = not AES, 1/2/3 = 128/192/256
        public int aesVersion;        // 1 = AE-1 (CRC kept), 2 = AE-2
        public int actualMethod = -1; // method under AES; -1 = use method

        public int effectiveMethod() {
            return actualMethod >= 0 ? actualMethod : method;
        }

        /** Encryption overhead inside compressedSize. */
        public long cryptoOverhead() {
            if (!encrypted) return 0;
            if (aesStrength > 0) {
                int salt = aesStrength == 1 ? 8 : aesStrength == 2 ? 12 : 16;
                return salt + 2 + 10; // salt + password check + auth code
            }
            return 12; // ZipCrypto header
        }

        public long payloadSize() {
            return compressedSize - cryptoOverhead();
        }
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
            e.flags = flags;
            e.encrypted = (flags & 0x1) != 0;
            e.dosTime = u16(cd, pos + 12);
            e.method = u16(cd, pos + 10);
            e.crc = u32(cd, pos + 16);
            e.compressedSize = u32(cd, pos + 20);
            e.uncompressedSize = u32(cd, pos + 24);
            int nameLen = u16(cd, pos + 28);
            int extraLen = u16(cd, pos + 30);
            int commentLen = u16(cd, pos + 32);
            int entryDisk = u16(cd, pos + 34);
            e.localHeaderOffset = u32(cd, pos + 42);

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
            // WinZip AES extra field (0x9901) in the central directory.
            int extraPos = pos + 46 + nameLen;
            int extraEnd = extraPos + extraLen;
            while (extraPos + 4 <= extraEnd) {
                int tag = u16(cd, extraPos);
                int size = u16(cd, extraPos + 2);
                if (size > extraEnd - (extraPos + 4)) break;
                if (tag == 0x9901 && size >= 7) {
                    e.aesVersion = u16(cd, extraPos + 4);
                    e.aesStrength = cd[extraPos + 8] & 0xFF;
                    e.actualMethod = u16(cd, extraPos + 9);
                }
                extraPos += 4 + size;
            }
            if (e.method == METHOD_AES && !e.encrypted) {
                throw new IOException("ZIP file is damaged (AES entry without "
                        + "password protection at " + e.name + ").");
            }
            if (e.method == METHOD_AES
                    && (e.aesStrength < 1 || e.aesStrength > 3
                    || (e.actualMethod != METHOD_STORED
                    && e.actualMethod != METHOD_DEFLATED))) {
                throw new IOException("This ZIP uses a kind of AES protection "
                        + "Hatch cannot open yet (" + e.name + "). Nothing was "
                        + "extracted and the ZIP was not changed.");
            }
            if (e.encrypted && e.method != METHOD_AES
                    && e.method != METHOD_STORED && e.method != METHOD_DEFLATED) {
                throw new IOException("Unsupported ZIP compression method "
                        + e.method + " at " + e.name
                        + ". Nothing was extracted and the ZIP was not changed.");
            }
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

    public static boolean anyEncrypted(List<EntryInfo> entries) {
        if (entries == null) return false;
        for (EntryInfo e : entries) if (e.encrypted && !e.directory) return true;
        return false;
    }

    /**
     * Checks the password against the header of EVERY encrypted entry
     * before anything is written or truncated. Returns true when there
     * is nothing encrypted. A wrong password is caught here in all but
     * a tiny fraction of cases, and any entry that still fails its CRC
     * or AES auth code during extraction stops the job before that
     * entry is truncated, exactly like a damaged file.
     */
    public static boolean verifyPassword(ArchiveFile file, List<EntryInfo> entries,
                                         char[] password) throws IOException {
        if (!anyEncrypted(entries)) return true;
        if (password == null || password.length == 0) return false;
        byte[] pw = new String(password).getBytes(StandardCharsets.UTF_8);
        try {
            for (EntryInfo e : entries) {
                if (!e.encrypted || e.directory) continue;
                if (e.payloadSize() < 0) return false;
                if (e.aesStrength > 0) {
                    int saltLen = e.aesStrength == 1 ? 8 : e.aesStrength == 2 ? 12 : 16;
                    byte[] head = new byte[saltLen + 2];
                    readFully(file, e.dataStart, head, 0, head.length);
                    byte[] salt = new byte[saltLen];
                    System.arraycopy(head, 0, salt, 0, saltLen);
                    AesKeys keys = deriveAesKeys(pw, salt, e.aesStrength);
                    if (keys.verify[0] != head[saltLen]
                            || keys.verify[1] != head[saltLen + 1]) return false;
                } else {
                    byte[] head = new byte[12];
                    readFully(file, e.dataStart, head, 0, 12);
                    ZipCrypto zc = new ZipCrypto(pw);
                    int last = 0;
                    for (int i = 0; i < 12; i++) last = zc.decrypt(head[i] & 0xFF);
                    int check = (e.flags & 0x8) != 0
                            ? (e.dosTime >> 8) & 0xFF
                            : (int) ((e.crc >> 24) & 0xFF);
                    if (last != check) return false;
                }
            }
            return true;
        } finally {
            java.util.Arrays.fill(pw, (byte) 0);
        }
    }

    // ------------------------------------------------------------------
    // Extraction
    // ------------------------------------------------------------------

    public Result extract(ArchiveFile file, OutputSink sink, ProgressListener listener)
            throws IOException {
        return extract(file, readCentralDirectory(file), sink, listener, false);
    }

    private char[] password;

    /** Sets the in-memory password for the next extract/rescue call.
     *  The caller owns the array and clears it; it is never stored. */
    public void setPassword(char[] password) {
        this.password = password;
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
            if (!e.directory && e.effectiveMethod() != METHOD_STORED
                    && e.effectiveMethod() != METHOD_DEFLATED) {
                throw new IOException("Unsupported ZIP compression method "
                        + e.method + " at " + e.name
                        + ". Nothing was extracted and the ZIP was not changed.");
            }
            if (e.payloadSize() < 0) {
                throw new IOException("ZIP file is damaged (bad size for " + e.name + ").");
            }
            if (e.effectiveMethod() == METHOD_STORED
                    && e.payloadSize() != e.uncompressedSize) {
                throw new IOException("ZIP file is damaged (bad size for " + e.name + ").");
            }
        }
        // Password preflight BEFORE any write or truncation.
        if (anyEncrypted(entries) && !verifyPassword(file, entries, password)) {
            throw new IOException(password == null || password.length == 0
                    ? "This ZIP needs a password. Nothing was extracted and "
                    + "the ZIP was not changed."
                    : "That password does not open this ZIP. Nothing was "
                    + "extracted and the ZIP was not changed.");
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
        if (anyEncrypted(entries) && !verifyPassword(file, entries, password)) {
            throw new IOException("That password does not open this ZIP. "
                    + "Rescue did not start and the ZIP was not changed.");
        }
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

    /** Decrypts one entry's payload on the fly. Plain entries pass
     *  through unchanged. For AES the HMAC auth code is checked by
     *  finishAuth() after the payload, before the caller truncates. */
    private static class Decryptor {
        private ZipCrypto zipCrypto;
        private Cipher aes;
        private byte[] counter = new byte[16];
        private byte[] keystream = new byte[16];
        private int ksPos = 16;
        private Mac mac;
        private long payloadLeft;
        private long authPos;

        Decryptor(ArchiveFile file, EntryInfo e, char[] password) throws IOException {
            payloadLeft = e.payloadSize();
            if (!e.encrypted) {
                authPos = e.dataStart;
                return;
            }
            if (password == null || password.length == 0) {
                throw new IOException("This ZIP needs a password.");
            }
            byte[] pw = new String(password).getBytes(StandardCharsets.UTF_8);
            try {
                if (e.aesStrength > 0) {
                    int saltLen = e.aesStrength == 1 ? 8 : e.aesStrength == 2 ? 12 : 16;
                    byte[] head = new byte[saltLen + 2];
                    readFully(file, e.dataStart, head, 0, head.length);
                    byte[] salt = new byte[saltLen];
                    System.arraycopy(head, 0, salt, 0, saltLen);
                    AesKeys keys = deriveAesKeys(pw, salt, e.aesStrength);
                    if (keys.verify[0] != head[saltLen]
                            || keys.verify[1] != head[saltLen + 1]) {
                        throw new IOException("That password does not open this ZIP.");
                    }
                    try {
                        aes = Cipher.getInstance("AES/ECB/NoPadding");
                        aes.init(Cipher.ENCRYPT_MODE,
                                new SecretKeySpec(keys.encKey, "AES"));
                        mac = Mac.getInstance("HmacSHA1");
                        mac.init(new SecretKeySpec(keys.macKey, "HmacSHA1"));
                    } catch (Exception ex) {
                        throw new IOException("AES is not available on this phone.");
                    } finally {
                        java.util.Arrays.fill(keys.encKey, (byte) 0);
                        java.util.Arrays.fill(keys.macKey, (byte) 0);
                    }
                    authPos = e.dataStart + saltLen + 2 + payloadLeft;
                } else {
                    byte[] head = new byte[12];
                    readFully(file, e.dataStart, head, 0, 12);
                    zipCrypto = new ZipCrypto(pw);
                    for (int i = 0; i < 12; i++) zipCrypto.decrypt(head[i] & 0xFF);
                    authPos = e.dataStart + 12 + payloadLeft;
                }
            } finally {
                java.util.Arrays.fill(pw, (byte) 0);
            }
        }

        long payloadStart(EntryInfo e) {
            if (!e.encrypted) return e.dataStart;
            if (e.aesStrength > 0) {
                int saltLen = e.aesStrength == 1 ? 8 : e.aesStrength == 2 ? 12 : 16;
                return e.dataStart + saltLen + 2;
            }
            return e.dataStart + 12;
        }

        /** Decrypts buf[off..off+len) in place. */
        void decrypt(byte[] buf, int off, int len) {
            if (mac != null) mac.update(buf, off, len);
            if (zipCrypto != null) {
                for (int i = 0; i < len; i++) {
                    buf[off + i] = (byte) zipCrypto.decrypt(buf[off + i] & 0xFF);
                }
            } else if (aes != null) {
                for (int i = 0; i < len; i++) {
                    if (ksPos >= 16) {
                        // WinZip AES-CTR: 128-bit little-endian counter,
                        // starting at 1, encrypted with the key.
                        int carry = 1;
                        for (int k = 0; k < 16 && carry != 0; k++) {
                            int v = (counter[k] & 0xFF) + carry;
                            counter[k] = (byte) v;
                            carry = v >> 8;
                        }
                        try {
                            keystream = aes.doFinal(counter);
                        } catch (Exception ex) {
                            throw new IllegalStateException(ex);
                        }
                        ksPos = 0;
                    }
                    buf[off + i] ^= keystream[ksPos++];
                }
            }
        }

        /** AES auth-code check; true for plain/ZipCrypto entries. */
        boolean finishAuth(ArchiveFile file) throws IOException {
            if (mac == null) return true;
            byte[] expected = new byte[10];
            readFully(file, authPos, expected, 0, 10);
            byte[] actual = mac.doFinal();
            int diff = 0;
            for (int i = 0; i < 10; i++) diff |= actual[i] ^ expected[i];
            return diff == 0;
        }
    }

    private static class AesKeys {
        byte[] encKey;
        byte[] macKey;
        byte[] verify;
    }

    /** WinZip AES key derivation: PBKDF2-HMAC-SHA1, 1000 rounds. */
    private static AesKeys deriveAesKeys(byte[] password, byte[] salt, int strength)
            throws IOException {
        int keyLen = strength == 1 ? 16 : strength == 2 ? 24 : 32;
        byte[] dk = pbkdf2HmacSha1(password, salt, 1000, keyLen * 2 + 2);
        AesKeys k = new AesKeys();
        k.encKey = new byte[keyLen];
        k.macKey = new byte[keyLen];
        k.verify = new byte[2];
        System.arraycopy(dk, 0, k.encKey, 0, keyLen);
        System.arraycopy(dk, keyLen, k.macKey, 0, keyLen);
        System.arraycopy(dk, keyLen * 2, k.verify, 0, 2);
        java.util.Arrays.fill(dk, (byte) 0);
        return k;
    }

    private static byte[] pbkdf2HmacSha1(byte[] password, byte[] salt,
                                         int iterations, int dkLen) throws IOException {
        try {
            Mac mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(password.length == 0
                    ? new byte[1] : password, "HmacSHA1"));
            byte[] out = new byte[dkLen];
            int done = 0;
            int block = 1;
            while (done < dkLen) {
                mac.update(salt);
                mac.update((byte) (block >>> 24));
                mac.update((byte) (block >>> 16));
                mac.update((byte) (block >>> 8));
                mac.update((byte) block);
                byte[] u = mac.doFinal();
                byte[] t = u.clone();
                for (int i = 1; i < iterations; i++) {
                    u = mac.doFinal(u);
                    for (int k = 0; k < t.length; k++) t[k] ^= u[k];
                }
                int take = Math.min(t.length, dkLen - done);
                System.arraycopy(t, 0, out, done, take);
                done += take;
                block++;
            }
            return out;
        } catch (Exception e) {
            throw new IOException("Password checking is not available here.");
        }
    }

    /** Traditional PKWARE stream cipher (ZipCrypto). */
    static class ZipCrypto {
        private static final int[] CRC_TABLE = buildTable();
        private int key0 = 0x12345678;
        private int key1 = 0x23456789;
        private int key2 = 0x34567890;

        private static int[] buildTable() {
            int[] table = new int[256];
            for (int i = 0; i < 256; i++) {
                int c = i;
                for (int k = 0; k < 8; k++) {
                    c = (c & 1) != 0 ? 0xEDB88320 ^ (c >>> 1) : c >>> 1;
                }
                table[i] = c;
            }
            return table;
        }

        private static int crc32(int crc, int b) {
            return CRC_TABLE[(crc ^ b) & 0xFF] ^ (crc >>> 8);
        }

        ZipCrypto(byte[] password) {
            for (byte b : password) update(b & 0xFF);
        }

        private void update(int plain) {
            key0 = crc32(key0, plain);
            key1 = key1 + (key0 & 0xFF);
            key1 = key1 * 134775813 + 1;
            key2 = crc32(key2, (key1 >>> 24) & 0xFF);
        }

        int decrypt(int cipher) {
            int temp = key2 | 2;
            int plain = cipher ^ (((temp * (temp ^ 1)) >>> 8) & 0xFF);
            update(plain);
            return plain;
        }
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

        int method = e.effectiveMethod();
        if (method != METHOD_STORED && method != METHOD_DEFLATED) {
            throw new IOException("Unsupported ZIP compression method " + e.method + " at " + e.name);
        }
        if (e.payloadSize() < 0) {
            throw new IOException("ZIP file is damaged (bad size for " + e.name + ").");
        }
        Decryptor decryptor = new Decryptor(file, e, password);
        CRC32 crc = new CRC32();
        long written = 0;
        long lastReport = 0;
        byte[] inBuf = new byte[BUFFER_SIZE];
        byte[] outBuf = new byte[BUFFER_SIZE];

        try (OutputStream out = sink.open(rel)) {
            if (method == METHOD_STORED) {
                long remaining = e.payloadSize();
                long pos = decryptor.payloadStart(e);
                while (remaining > 0) {
                    int want = (int) Math.min(inBuf.length, remaining);
                    int n = file.read(pos, inBuf, 0, want);
                    if (n < 0) throw new IOException("ZIP file ended unexpectedly at " + e.name);
                    pos += n;
                    remaining -= n;
                    decryptor.decrypt(inBuf, 0, n);
                    out.write(inBuf, 0, n);
                    crc.update(inBuf, 0, n);
                    written += n;
                    if (written > e.uncompressedSize) {
                        throw new CrcMismatchException(e.name);
                    }
                    if (listener != null && written - lastReport >= PROGRESS_STEP) {
                        lastReport = written;
                        listener.onEntryProgress(e.name, written, e.uncompressedSize);
                    }
                }
            } else {
                Inflater inflater = new Inflater(true);
                long pos = decryptor.payloadStart(e);
                long remaining = e.payloadSize();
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
                            decryptor.decrypt(inBuf, 0, n);
                            inflater.setInput(inBuf, 0, n);
                        }
                        int n;
                        try {
                            n = inflater.inflate(outBuf, 0, outBuf.length);
                        } catch (java.util.zip.DataFormatException bad) {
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
                    // Feed any payload the inflater did not consume so
                    // the AES auth code covers the whole ciphertext.
                    // (Inflater may stop early on a finished stream
                    // with bytes still buffered; those were already
                    // decrypted/MACed when read. Only unread payload
                    // remains here.)
                    while (remaining > 0) {
                        int want = (int) Math.min(inBuf.length, remaining);
                        int n = file.read(pos, inBuf, 0, want);
                        if (n < 0) throw new IOException("ZIP file ended unexpectedly at " + e.name);
                        pos += n;
                        remaining -= n;
                        decryptor.decrypt(inBuf, 0, n);
                    }
                } finally {
                    inflater.end();
                }
            }
        } catch (CrcMismatchException bad) {
            try { sink.delete(rel); } catch (IOException ignored) { }
            throw bad;
        } catch (IOException bad) {
            try { sink.delete(rel); } catch (IOException ignored) { }
            throw bad;
        }

        if (listener != null) {
            listener.onEntryProgress(e.name, written, e.uncompressedSize);
        }

        boolean crcOk = (e.aesStrength > 0 && e.aesVersion == 2)
                || crc.getValue() == e.crc;
        if (written != e.uncompressedSize || !crcOk
                || !decryptor.finishAuth(file)) {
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
