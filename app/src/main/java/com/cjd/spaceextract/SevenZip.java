package com.cjd.spaceextract;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * A reader for the 7z container format, following 7zFormat.txt
 * (LZMA SDK, format description 18.06). It parses the signature
 * header, the (possibly packed) header, the streams info
 * and the file list, and maps every file to the bytes that hold
 * it. Folders packed with the Copy coder (stored data) are read
 * back directly; folders packed with a single LZMA or LZMA2
 * coder are decoded by {@link Lzma}. Anything else is still
 * listed with names, sizes and CRCs, and each entry says why it
 * cannot be opened yet — see the README support matrix.
 */
final class SevenZip {

    // Property IDs (7zFormat.txt).
    private static final int K_END = 0x00;
    private static final int K_HEADER = 0x01;
    private static final int K_ARCHIVE_PROPERTIES = 0x02;
    private static final int K_ADDITIONAL_STREAMS_INFO = 0x03;
    private static final int K_MAIN_STREAMS_INFO = 0x04;
    private static final int K_FILES_INFO = 0x05;
    private static final int K_PACK_INFO = 0x06;
    private static final int K_UNPACK_INFO = 0x07;
    private static final int K_SUB_STREAMS_INFO = 0x08;
    private static final int K_SIZE = 0x09;
    private static final int K_CRC = 0x0A;
    private static final int K_FOLDER = 0x0B;
    private static final int K_CODERS_UNPACK_SIZE = 0x0C;
    private static final int K_NUM_UNPACK_STREAM = 0x0D;
    private static final int K_EMPTY_STREAM = 0x0E;
    private static final int K_EMPTY_FILE = 0x0F;
    private static final int K_ANTI = 0x10;
    private static final int K_NAME = 0x11;
    private static final int K_ENCODED_HEADER = 0x17;

    private static final long SIG_HEADER_SIZE = 32;
    private static final long MAX_HEADER_SIZE = 256L * 1024 * 1024;

    private SevenZip() {
    }

    // ------------------------------------------------------------ model

    private static final class Coder {
        byte[] id;
        long numIn = 1;
        long numOut = 1;
        byte[] props;
    }

    private static final class Folder {
        final List<Coder> coders = new ArrayList<>();
        long[] unpackSizes; // per output stream
        Long crc;
        long packedSize;
        int numPackedStreams = 1;

        long unpackSize() {
            if (unpackSizes == null || unpackSizes.length == 0) return 0;
            return unpackSizes[unpackSizes.length - 1];
        }

        boolean isCopy() {
            return coders.size() == 1 && coders.get(0).id.length == 1
                    && coders.get(0).id[0] == 0 && numPackedStreams == 1;
        }

        boolean isLzma() {
            return coders.size() == 1
                    && Arrays.equals(coders.get(0).id, new byte[]{0x03, 0x01, 0x01});
        }

        boolean isLzma2() {
            return coders.size() == 1
                    && Arrays.equals(coders.get(0).id, new byte[]{0x21});
        }

        /** True when this folder's bytes can be produced:
         *  stored, or a single LZMA / LZMA2 coder whose
         *  properties parse. */
        boolean decodable() {
            if (isCopy()) return true;
            if (isLzma()) return Lzma.lzma1Props(coders.get(0).props) != null;
            if (isLzma2()) return Lzma.lzma2DictSize(coders.get(0).props) >= 0;
            return false;
        }

        boolean isAes() {
            for (Coder c : coders) {
                if (Arrays.equals(c.id, new byte[]{0x06, (byte) 0xF1, 0x07, 0x01})) {
                    return true;
                }
            }
            return false;
        }

        String codecName() {
            if (coders.isEmpty()) return "an unknown method";
            if (coders.size() == 1) return codecName(coders.get(0).id);
            StringBuilder sb = new StringBuilder();
            for (Coder coder : coders) {
                if (sb.length() > 0) sb.append(" + ");
                sb.append(codecName(coder.id));
            }
            return sb.toString();
        }

        static String codecName(byte[] id) {
            if (Arrays.equals(id, new byte[]{0x00})) return "Copy (stored)";
            if (Arrays.equals(id, new byte[]{0x03, 0x01, 0x01})) return "LZMA";
            if (Arrays.equals(id, new byte[]{0x21})) return "LZMA2";
            if (Arrays.equals(id, new byte[]{0x03, 0x03, 0x01, 0x03})) return "BCJ";
            if (Arrays.equals(id, new byte[]{0x03, 0x03, 0x01, 0x1B})) return "BCJ2";
            if (Arrays.equals(id, new byte[]{0x04, 0x02, 0x02})) return "BZip2";
            if (Arrays.equals(id, new byte[]{0x03, 0x04, 0x01})) return "PPMd";
            if (Arrays.equals(id, new byte[]{0x03})) return "Delta";
            if (Arrays.equals(id, new byte[]{0x06, (byte) 0xF1, 0x07, 0x01})) {
                return "a password (7zAES)";
            }
            return "a compression method";
        }
    }

    private static final class StreamsInfo {
        long packPos;
        long[] packSizes;
        final List<Folder> folders = new ArrayList<>();
        long[] numUnpackStreams;      // per folder, default 1
        List<long[]> subSizes;        // per folder: sizes of all but the last substream
        List<Long[]> subCrcs;         // per folder: CRCs when >1 substream, else null
    }

    private static final class FilesInfo {
        int numFiles;
        String[] names;
        boolean[] hasStream;
        boolean[] isEmptyFile;
        boolean[] isAnti;
    }

    // ------------------------------------------------------------ cursor

    private static final class Cursor {
        final byte[] b;
        int pos;

        Cursor(byte[] b) {
            this.b = b;
        }

        int remaining() {
            return b.length - pos;
        }

        int readByte() throws IOException {
            if (pos >= b.length) throw new IOException("7z header ends early");
            return b[pos++] & 0xFF;
        }

        byte[] readBytes(int n) throws IOException {
            if (n < 0 || pos + n > b.length) throw new IOException("7z header ends early");
            byte[] out = Arrays.copyOfRange(b, pos, pos + n);
            pos += n;
            return out;
        }

        void skip(long n) throws IOException {
            if (n < 0 || pos + n > b.length) throw new IOException("7z header ends early");
            pos += (int) n;
        }

        /** The 7z variable-length UINT64: leading 1-bits of the
         *  first byte count the extra bytes; the first byte's
         *  remaining bits are the high part, the extra bytes are
         *  little-endian low parts. */
        long readU64() throws IOException {
            int first = readByte();
            int mask = 0x80;
            int extra = 0;
            while (extra < 8 && (first & mask) != 0) {
                mask >>= 1;
                extra++;
            }
            if (extra == 0) return first;
            // Bits of the first byte below the marker run are the
            // high part (none of them when extra == 8).
            long value = (long) (first & (0xFF >> (extra + 1))) << (8 * extra);
            for (int i = 0; i < extra; i++) {
                value |= (long) readByte() << (8 * i);
            }
            return value;
        }

        boolean[] readBoolVector(int n) throws IOException {
            boolean[] out = new boolean[n];
            int bytePos = 0;
            int cur = 0;
            for (int i = 0; i < n; i++) {
                if (i % 8 == 0) {
                    cur = readByte();
                    bytePos = 0;
                }
                out[i] = (cur & (0x80 >> bytePos)) != 0;
                bytePos++;
            }
            return out;
        }

        /** Digests block: AllAreDefined byte, optional defined
         *  bit vector, then one little-endian CRC32 per defined
         *  item. Returns an array with nulls for undefined items. */
        Long[] readDigests(int n) throws IOException {
            Long[] out = new Long[n];
            int all = readByte();
            boolean[] defined;
            if (all != 0) {
                defined = new boolean[n];
                Arrays.fill(defined, true);
            } else {
                defined = readBoolVector(n);
            }
            for (int i = 0; i < n; i++) {
                if (defined[i]) {
                    byte[] raw = readBytes(4);
                    out[i] = (raw[0] & 0xFFL) | ((raw[1] & 0xFFL) << 8)
                            | ((raw[2] & 0xFFL) << 16) | ((raw[3] & 0xFFL) << 24);
                }
            }
            return out;
        }
    }

    // ------------------------------------------------------------ entry

    static SimpleArchive.Listing list(ArchiveFile file) throws IOException {
        byte[] sig = new byte[(int) SIG_HEADER_SIZE];
        readFully(file, 0, sig);
        if (sig[0] != '7' || sig[1] != 'z' || (sig[2] & 0xFF) != 0xBC
                || (sig[3] & 0xFF) != 0xAF || (sig[4] & 0xFF) != 0x27
                || (sig[5] & 0xFF) != 0x1C) {
            throw new IOException("Not a 7z file");
        }
        long nextOffset = u64le(sig, 12);
        long nextSize = u64le(sig, 20);
        if (nextSize < 1 || nextSize > MAX_HEADER_SIZE
                || SIG_HEADER_SIZE + nextOffset + nextSize > file.length()) {
            throw new IOException("This 7z file's header looks damaged");
        }
        byte[] header = new byte[(int) nextSize];
        readFully(file, SIG_HEADER_SIZE + nextOffset, header);
        Cursor c = new Cursor(header);
        int first = c.readByte();
        SimpleArchive.Listing listing = new SimpleArchive.Listing();
        listing.format = SimpleArchive.FORMAT_7Z;
        if (first == K_HEADER) {
            parseHeader(file, c, listing);
        } else if (first == K_ENCODED_HEADER) {
            StreamsInfo si = parseStreamsInfo(c);
            byte[] realHeader = decodeEncodedHeader(file, si);
            if (realHeader == null) {
                String codec = si != null && !si.folders.isEmpty()
                        ? si.folders.get(0).codecName() : "LZMA";
                listing.archiveProblem = "The list inside this 7z file is itself "
                        + "packed with " + codec + ", which is not supported yet.";
                return listing;
            }
            Cursor hc = new Cursor(realHeader);
            if (hc.readByte() != K_HEADER) {
                throw new IOException("This 7z file's header looks damaged");
            }
            parseHeader(file, hc, listing);
        } else {
            throw new IOException("This 7z file's header looks damaged");
        }
        return listing;
    }

    /** The encoded header can be read back when its folder is
     *  decodable (Copy, LZMA or LZMA2). Returns its bytes, or
     *  null when the folder uses a method not supported yet. A
     *  decodable folder whose data turns out damaged raises
     *  IOException instead, like any other broken header. */
    private static byte[] decodeEncodedHeader(ArchiveFile file, StreamsInfo si)
            throws IOException {
        if (si == null || si.folders.size() != 1 || si.packSizes == null
                || si.packSizes.length != 1) {
            return null;
        }
        Folder f = si.folders.get(0);
        if (!f.decodable()) return null;
        long size = f.unpackSize();
        if (size < 1 || size > MAX_HEADER_SIZE) return null;
        long dataAt = SIG_HEADER_SIZE + si.packPos;
        if (f.isCopy()) {
            byte[] out = new byte[(int) size];
            readFully(file, dataAt, out);
            return out;
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        java.util.zip.CRC32 crc = new java.util.zip.CRC32();
        try (InputStream in = folderSource(f, dataAt).open(file)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf, 0, buf.length)) > 0) {
                out.write(buf, 0, n);
                crc.update(buf, 0, n);
                if (out.size() > size) return null;
            }
        }
        if (out.size() != size) return null;
        if (f.crc != null && crc.getValue() != f.crc) return null;
        return out.toByteArray();
    }

    /** Builds the decoder stream for one compressed folder.
     *  The caller has already checked {@link Folder#decodable}. */
    private static SimpleArchive.FolderSource folderSource(
            final Folder folder, final long dataOffset) {
        final Coder coder = folder.coders.get(0);
        final boolean lzma2 = folder.isLzma2();
        final byte[] props = coder.props;
        final long packedSize = folder.packedSize;
        final long unpackSize = folder.unpackSize();
        return new SimpleArchive.FolderSource() {
            @Override
            public InputStream open(ArchiveFile file) throws IOException {
                InputStream region = Lzma.regionInput(file, dataOffset, packedSize);
                if (lzma2) {
                    return Lzma.newLzma2Stream(region,
                            Lzma.lzma2DictSize(props), unpackSize);
                }
                long[] p = Lzma.lzma1Props(props);
                if (p == null) {
                    throw new IOException("This 7z file's LZMA settings look damaged");
                }
                return Lzma.newLzmaStream(region, (int) p[0], (int) p[1],
                        (int) p[2], p[3], unpackSize);
            }
        };
    }

    private static void parseHeader(ArchiveFile file, Cursor c,
                                    SimpleArchive.Listing listing) throws IOException {
        StreamsInfo streams = null;
        FilesInfo files = null;
        while (true) {
            int id = c.readByte();
            if (id == K_END) break;
            switch (id) {
                case K_ARCHIVE_PROPERTIES: {
                    while (true) {
                        int pid = c.readByte();
                        if (pid == K_END) break;
                        c.skip(c.readU64());
                    }
                    break;
                }
                case K_ADDITIONAL_STREAMS_INFO:
                    parseStreamsInfo(c); // described streams are not file data; discard
                    break;
                case K_MAIN_STREAMS_INFO:
                    streams = parseStreamsInfo(c);
                    break;
                case K_FILES_INFO:
                    files = parseFilesInfo(c);
                    break;
                default:
                    throw new IOException("This 7z file's header looks damaged");
            }
        }
        if (files == null || files.names == null) {
            throw new IOException("This 7z file has no file list");
        }
        buildEntries(file, streams, files, listing);
    }

    // ------------------------------------------------------------ streams info

    private static StreamsInfo parseStreamsInfo(Cursor c) throws IOException {
        StreamsInfo si = new StreamsInfo();
        int id = c.readByte();
        if (id == K_PACK_INFO) {
            si.packPos = c.readU64();
            long numPack = c.readU64();
            if (numPack < 0 || numPack > 1_000_000) {
                throw new IOException("This 7z file's header looks damaged");
            }
            si.packSizes = new long[(int) numPack];
            while (true) {
                int pid = c.readByte();
                if (pid == K_END) break;
                if (pid == K_SIZE) {
                    for (int i = 0; i < numPack; i++) si.packSizes[i] = c.readU64();
                } else if (pid == K_CRC) {
                    c.readDigests((int) numPack);
                } else {
                    throw new IOException("This 7z file's header looks damaged");
                }
            }
            id = c.readByte();
        }
        if (id == K_UNPACK_INFO) {
            if (c.readByte() != K_FOLDER) {
                throw new IOException("This 7z file's header looks damaged");
            }
            long numFolders = c.readU64();
            if (numFolders < 0 || numFolders > 1_000_000) {
                throw new IOException("This 7z file's header looks damaged");
            }
            int external = c.readByte();
            if (external != 0) {
                throw new IOException("This 7z file keeps its folder list outside "
                        + "the header, which is not supported yet");
            }
            for (int i = 0; i < numFolders; i++) {
                si.folders.add(parseFolder(c));
            }
            if (c.readByte() != K_CODERS_UNPACK_SIZE) {
                throw new IOException("This 7z file's header looks damaged");
            }
            for (Folder f : si.folders) {
                long totalOut = 0;
                for (Coder coder : f.coders) totalOut += coder.numOut;
                f.unpackSizes = new long[(int) totalOut];
                for (int i = 0; i < totalOut; i++) f.unpackSizes[i] = c.readU64();
            }
            int next = c.readByte();
            if (next == K_CRC) {
                Long[] digests = c.readDigests(si.folders.size());
                for (int i = 0; i < digests.length; i++) {
                    si.folders.get(i).crc = digests[i];
                }
                next = c.readByte();
            }
            if (next != K_END) {
                throw new IOException("This 7z file's header looks damaged");
            }
            id = c.readByte();
        }
        if (id == K_SUB_STREAMS_INFO) {
            int numFolders = si.folders.size();
            si.numUnpackStreams = new long[numFolders];
            Arrays.fill(si.numUnpackStreams, 1);
            while (true) {
                int pid = c.readByte();
                if (pid == K_END) break;
                if (pid == K_NUM_UNPACK_STREAM) {
                    for (int i = 0; i < numFolders; i++) {
                        si.numUnpackStreams[i] = c.readU64();
                    }
                } else if (pid == K_SIZE) {
                    si.subSizes = new ArrayList<>();
                    for (int i = 0; i < numFolders; i++) {
                        int count = (int) Math.max(0, si.numUnpackStreams[i] - 1);
                        long[] sizes = new long[count];
                        for (int k = 0; k < count; k++) sizes[k] = c.readU64();
                        si.subSizes.add(sizes);
                    }
                } else if (pid == K_CRC) {
                    int total = 0;
                    for (int i = 0; i < numFolders; i++) {
                        if (si.numUnpackStreams[i] > 1) total += si.numUnpackStreams[i];
                    }
                    Long[] digests = c.readDigests(total);
                    si.subCrcs = new ArrayList<>();
                    int at = 0;
                    for (int i = 0; i < numFolders; i++) {
                        if (si.numUnpackStreams[i] > 1) {
                            Long[] per = new Long[(int) si.numUnpackStreams[i]];
                            for (int k = 0; k < per.length; k++) per[k] = digests[at++];
                            si.subCrcs.add(per);
                        } else {
                            si.subCrcs.add(null);
                        }
                    }
                } else {
                    throw new IOException("This 7z file's header looks damaged");
                }
            }
            id = c.readByte();
        }
        if (id != K_END) {
            throw new IOException("This 7z file's header looks damaged");
        }
        // Assign packed sizes to folders, in order.
        if (si.packSizes != null) {
            int at = 0;
            for (Folder f : si.folders) {
                long totalIn = 0;
                for (Coder coder : f.coders) totalIn += coder.numIn;
                long bindPairs = Math.max(0, totalOutOf(f) - 1);
                f.numPackedStreams = (int) Math.max(1, totalIn - bindPairs);
                long sum = 0;
                for (int k = 0; k < f.numPackedStreams && at < si.packSizes.length; k++) {
                    sum += si.packSizes[at++];
                }
                f.packedSize = sum;
            }
        }
        return si;
    }

    private static long totalOutOf(Folder f) {
        long t = 0;
        for (Coder coder : f.coders) t += coder.numOut;
        return t;
    }

    private static Folder parseFolder(Cursor c) throws IOException {
        Folder f = new Folder();
        long numCoders = c.readU64();
        if (numCoders < 0 || numCoders > 64) {
            throw new IOException("This 7z file's header looks damaged");
        }
        long totalIn = 0;
        long totalOut = 0;
        for (int i = 0; i < numCoders; i++) {
            int flag = c.readByte();
            int idSize = flag & 0x0F;
            boolean complex = (flag & 0x10) != 0;
            boolean hasAttrs = (flag & 0x20) != 0;
            Coder coder = new Coder();
            coder.id = c.readBytes(idSize);
            if (complex) {
                coder.numIn = c.readU64();
                coder.numOut = c.readU64();
            }
            if (hasAttrs) {
                long attrSize = c.readU64();
                if (attrSize < 0 || attrSize > 1024) {
                    throw new IOException("This 7z file's header looks damaged");
                }
                coder.props = c.readBytes((int) attrSize);
            }
            totalIn += coder.numIn;
            totalOut += coder.numOut;
            f.coders.add(coder);
        }
        long bindPairs = Math.max(0, totalOut - 1);
        for (long i = 0; i < bindPairs; i++) {
            c.readU64();
            c.readU64();
        }
        long numPacked = totalIn - bindPairs;
        if (numPacked > 1) {
            for (long i = 0; i < numPacked; i++) c.readU64();
        }
        return f;
    }

    // ------------------------------------------------------------ files info

    private static FilesInfo parseFilesInfo(Cursor c) throws IOException {
        FilesInfo fi = new FilesInfo();
        // FilesInfo is NumFiles, then sized properties; there is
        // no total-size field (7zFormat.txt). Real-world writers
        // (7-Zip, py7zr) lay it out exactly this way.
        long num = c.readU64();
        if (num < 0 || num > 10_000_000) {
            throw new IOException("This 7z file's header looks damaged");
        }
        fi.numFiles = (int) num;
        fi.hasStream = new boolean[fi.numFiles];
        Arrays.fill(fi.hasStream, true);
        fi.isEmptyFile = new boolean[fi.numFiles];
        fi.isAnti = new boolean[fi.numFiles];
        while (true) {
            int pid = c.readByte();
            if (pid == K_END) break;
            long size = c.readU64();
            int end = c.pos + (int) size;
            if (end > c.b.length) throw new IOException("7z header ends early");
            switch (pid) {
                case K_EMPTY_STREAM: {
                    boolean[] empty = c.readBoolVector(fi.numFiles);
                    for (int i = 0; i < fi.numFiles; i++) fi.hasStream[i] = !empty[i];
                    break;
                }
                case K_EMPTY_FILE: {
                    int count = 0;
                    for (boolean b : fi.hasStream) if (!b) count++;
                    boolean[] emptyFile = c.readBoolVector(count);
                    int at = 0;
                    for (int i = 0; i < fi.numFiles; i++) {
                        if (!fi.hasStream[i]) fi.isEmptyFile[i] = emptyFile[at++];
                    }
                    break;
                }
                case K_ANTI: {
                    int count = 0;
                    for (boolean b : fi.hasStream) if (!b) count++;
                    boolean[] anti = c.readBoolVector(count);
                    int at = 0;
                    for (int i = 0; i < fi.numFiles; i++) {
                        if (!fi.hasStream[i]) fi.isAnti[i] = anti[at++];
                    }
                    break;
                }
                case K_NAME: {
                    int external = c.readByte();
                    if (external != 0) {
                        throw new IOException("This 7z file keeps its file names "
                                + "outside the header, which is not supported yet");
                    }
                    fi.names = new String[fi.numFiles];
                    for (int i = 0; i < fi.numFiles; i++) {
                        StringBuilder sb = new StringBuilder();
                        while (true) {
                            if (c.pos + 2 > end) {
                                throw new IOException("7z header ends early");
                            }
                            int ch = (c.b[c.pos] & 0xFF) | ((c.b[c.pos + 1] & 0xFF) << 8);
                            c.pos += 2;
                            if (ch == 0) break;
                            sb.append((char) ch);
                        }
                        fi.names[i] = sb.toString();
                    }
                    break;
                }
                default:
                    break; // times, attributes, dummy: skipped by size below
            }
            c.pos = end;
        }
        return fi;
    }

    // ------------------------------------------------------------ combine

    private static void buildEntries(ArchiveFile file, StreamsInfo si, FilesInfo fi,
                                     SimpleArchive.Listing listing) {
        int folderIdx = 0;
        long folderDataAt = si == null ? 0 : SIG_HEADER_SIZE + si.packPos;
        long offsetInFolder = 0;
        long[] folderSubSizes = null;
        int subAt = 0;
        for (int i = 0; i < fi.numFiles; i++) {
            if (fi.isAnti[i]) continue;
            String name = fi.names[i].replace('\\', '/');
            SimpleArchive.SEntry e = new SimpleArchive.SEntry();
            e.name = name;
            if (!fi.hasStream[i]) {
                e.directory = !fi.isEmptyFile[i]
                        || name.endsWith("/");
                e.size = 0;
                e.packedSize = 0;
                listing.entries.add(e);
                continue;
            }
            // A file with data: it belongs to the current folder.
            e.directory = false;
            if (si == null || folderIdx >= si.folders.size()) {
                e.supported = false;
                e.unsupportedReason = "This 7z file's data layout is not supported yet.";
                listing.entries.add(e);
                continue;
            }
            Folder folder = si.folders.get(folderIdx);
            if (subAt == 0) {
                offsetInFolder = 0;
                folderSubSizes = subSizesOf(si, folderIdx, folder);
            }
            long size = folderSubSizes[subAt];
            e.size = size;
            e.packedSize = size;
            Long crc = subCrcOf(si, folderIdx, folder, subAt);
            if (crc != null) {
                e.hasCrc = true;
                e.crc = crc;
            }
            if (folder.isAes()) {
                e.supported = false;
                e.unsupportedReason = "This 7z file is protected with a password, "
                        + "which is not supported yet.";
            } else if (folder.isCopy()) {
                e.dataOffset = folderDataAt + offsetInFolder;
            } else if (folder.decodable()) {
                e.folderKey = folderIdx;
                e.offsetInFolder = offsetInFolder;
                e.dataOffset = folderDataAt;
                while (listing.folderSources.size() <= folderIdx) {
                    listing.folderSources.add(null);
                }
                if (listing.folderSources.get(folderIdx) == null) {
                    listing.folderSources.set(folderIdx,
                            folderSource(folder, folderDataAt));
                }
            } else {
                e.supported = false;
                e.unsupportedReason = "This 7z file packs its files with "
                        + folder.codecName() + ", which is not supported yet.";
            }
            offsetInFolder += size;
            subAt++;
            long subsInFolder = si.numUnpackStreams == null
                    ? 1 : si.numUnpackStreams[folderIdx];
            if (subAt >= subsInFolder) {
                folderDataAt += folder.packedSize;
                folderIdx++;
                subAt = 0;
            }
            listing.entries.add(e);
        }
    }

    /** Sizes of every substream of a folder: the listed ones,
     *  plus the last one as whatever is left of the folder. */
    private static long[] subSizesOf(StreamsInfo si, int folderIdx, Folder folder) {
        long subs = si.numUnpackStreams == null ? 1 : si.numUnpackStreams[folderIdx];
        long[] out = new long[(int) subs];
        long used = 0;
        long[] listed = si.subSizes == null ? null : si.subSizes.get(folderIdx);
        for (int i = 0; i < subs - 1; i++) {
            out[i] = listed == null ? 0 : listed[i];
            used += out[i];
        }
        out[(int) subs - 1] = folder.unpackSize() - used;
        return out;
    }

    private static Long subCrcOf(StreamsInfo si, int folderIdx, Folder folder, int subAt) {
        long subs = si.numUnpackStreams == null ? 1 : si.numUnpackStreams[folderIdx];
        if (subs == 1) return folder.crc;
        if (si.subCrcs == null) return null;
        Long[] per = si.subCrcs.get(folderIdx);
        if (per == null || subAt >= per.length) return null;
        return per[subAt];
    }

    // ------------------------------------------------------------ helpers

    private static void readFully(ArchiveFile file, long pos, byte[] buf)
            throws IOException {
        int off = 0;
        while (off < buf.length) {
            int n = file.read(pos + off, buf, off, buf.length - off);
            if (n <= 0) throw new IOException("7z file ends early");
            off += n;
        }
    }

    private static long u64le(byte[] b, int off) {
        long v = 0;
        for (int i = 0; i < 8; i++) v |= (b[off + i] & 0xFFL) << (8 * i);
        return v;
    }
}
