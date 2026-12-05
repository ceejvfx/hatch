package com.cjd.spaceextract;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * A reader for RAR archives — both the RAR 1.5–4.x block format
 * and the RAR 5.0 format — following RARLAB's technical notes.
 * RAR has no central directory, so listing walks the header
 * chain from the front, skipping each file's data. Only files
 * packed with the store method (no compression) can be
 * extracted; compressed files are listed with their sizes and
 * the reason they cannot be opened yet. RAR's compression is
 * proprietary (LZSS + PPMd in RAR4, LZSS + filters in RAR5) and
 * is NOT implemented; see the README support matrix.
 */
final class RarArchive {

    private static final byte[] SIG_RAR4 = {'R', 'a', 'r', '!', 0x1A, 0x07, 0x00};
    private static final byte[] SIG_RAR5 = {'R', 'a', 'r', '!', 0x1A, 0x07, 0x01, 0x00};
    private static final long MAX_SCAN = 1024 * 1024;
    private static final long MAX_HEADER = 16L * 1024 * 1024;

    private RarArchive() {
    }

    static SimpleArchive.Listing list(ArchiveFile file) throws IOException {
        long scanLen = Math.min(file.length(), MAX_SCAN);
        byte[] head = new byte[(int) Math.min(scanLen, 8192)];
        readFully(file, 0, head);
        int at5 = indexOf(head, SIG_RAR5);
        int at4 = indexOf(head, SIG_RAR4);
        SimpleArchive.Listing listing = new SimpleArchive.Listing();
        listing.format = SimpleArchive.FORMAT_RAR;
        if (at5 >= 0 && (at4 < 0 || at5 <= at4)) {
            listRar5(file, at5 + SIG_RAR5.length, listing);
        } else if (at4 >= 0) {
            listRar4(file, at4 + SIG_RAR4.length, listing);
        } else {
            throw new IOException("Not a RAR file");
        }
        return listing;
    }

    // ------------------------------------------------------------ RAR 4

    private static void listRar4(ArchiveFile file, long pos,
                                 SimpleArchive.Listing listing) throws IOException {
        byte[] common = new byte[11];
        int guard = 0;
        while (pos + 7 <= file.length() && guard++ < 2_000_000) {
            Arrays.fill(common, (byte) 0);
            int canRead = (int) Math.min(common.length, file.length() - pos);
            byte[] probe = Arrays.copyOf(common, canRead);
            readFully(file, pos, probe);
            System.arraycopy(probe, 0, common, 0, canRead);
            int type = common[2] & 0xFF;
            int flags = u16(common, 3);
            int headSize = u16(common, 5);
            if (headSize < 7) {
                break;
            }
            long addSize = 0;
            if ((flags & 0x8000) != 0) {
                if (headSize < 11) break;
                addSize = u32(common, 7);
            }
            if (type == 0x73) { // main header
                if ((flags & 0x0080) != 0) {
                    listing.archiveProblem = "This RAR file's list is protected "
                            + "with a password, which is not supported yet.";
                    return;
                }
                pos += headSize + addSize;
                continue;
            }
            if (type == 0x7B) break; // end of archive
            if (type == 0x74) { // file header
                if (headSize < 32) break;
                byte[] fh = new byte[Math.min(headSize, 64)];
                readFully(file, pos, fh);
                long packLow = u32(fh, 7);
                long unpLow = u32(fh, 11);
                long fileCrc = u32(fh, 16);
                int method = fh[25] & 0xFF;
                int nameSize = u16(fh, 26);
                int at = 32;
                long packHigh = 0;
                long unpHigh = 0;
                if ((flags & 0x0100) != 0 && headSize < 40) break;
                if ((flags & 0x0100) != 0) {
                    packHigh = u32(fh, 32);
                    unpHigh = u32(fh, 36);
                    at = 40;
                }
                long packSize = packLow | (packHigh << 32);
                long unpSize = unpLow | (unpHigh << 32);
                if (at + nameSize > headSize) break;
                byte[] nameBytes = new byte[nameSize];
                readFully(file, pos + at, nameBytes);
                if ((flags & 0x0200) != 0) {
                    // Unicode name field: the plain (code page) form
                    // runs up to a zero byte, the packed Unicode
                    // form follows. The plain form is exact for
                    // the names this reader can show anyway.
                    int zero = 0;
                    while (zero < nameBytes.length && nameBytes[zero] != 0) zero++;
                    nameBytes = Arrays.copyOf(nameBytes, zero);
                }
                String name = new String(nameBytes, StandardCharsets.UTF_8)
                        .replace('\\', '/');
                SimpleArchive.SEntry e = new SimpleArchive.SEntry();
                e.name = name;
                e.directory = (flags & 0x00E0) == 0x00E0;
                e.size = unpSize;
                e.packedSize = packSize;
                e.dataOffset = pos + headSize;
                e.hasCrc = !e.directory;
                e.crc = fileCrc;
                if (!e.directory) {
                    if ((flags & 0x0004) != 0) {
                        e.supported = false;
                        e.unsupportedReason = "This file is protected with a "
                                + "password, which is not supported yet.";
                    } else if ((flags & 0x0001) != 0 || (flags & 0x0002) != 0) {
                        e.supported = false;
                        e.unsupportedReason = "This file is split across several "
                                + "RAR volumes, which is not supported yet.";
                    } else if (method != 0x30) {
                        e.supported = false;
                        e.unsupportedReason = "This file is packed with RAR "
                                + "compression (method 0x"
                                + Integer.toHexString(method)
                                + "), which is not supported yet.";
                    }
                }
                listing.entries.add(e);
                pos += headSize + packSize;
                continue;
            }
            pos += headSize + addSize;
        }
    }

    // ------------------------------------------------------------ RAR 5

    /** A cursor over one header body, with RAR5 vint reads. */
    private static final class VCursor {
        final byte[] b;
        int pos;

        VCursor(byte[] b) {
            this.b = b;
        }

        long vint() throws IOException {
            long value = 0;
            int shift = 0;
            while (true) {
                if (pos >= b.length) throw new IOException("RAR header ends early");
                int cur = b[pos++] & 0xFF;
                value |= (long) (cur & 0x7F) << shift;
                if ((cur & 0x80) == 0) return value;
                shift += 7;
                if (shift > 63) throw new IOException("RAR header looks damaged");
            }
        }

        long u32le() throws IOException {
            if (pos + 4 > b.length) throw new IOException("RAR header ends early");
            long v = (b[pos] & 0xFFL) | ((b[pos + 1] & 0xFFL) << 8)
                    | ((b[pos + 2] & 0xFFL) << 16) | ((b[pos + 3] & 0xFFL) << 24);
            pos += 4;
            return v;
        }

        byte[] bytes(int n) throws IOException {
            if (n < 0 || pos + n > b.length) {
                throw new IOException("RAR header ends early");
            }
            byte[] out = Arrays.copyOfRange(b, pos, pos + n);
            pos += n;
            return out;
        }
    }

    private static void listRar5(ArchiveFile file, long pos,
                                 SimpleArchive.Listing listing) throws IOException {
        int guard = 0;
        while (pos + 5 <= file.length() && guard++ < 2_000_000) {
            // Header: CRC32(4), then a vint header size, then the
            // header body (type, flags, [extra size], [data size],
            // type-specific fields, extra area).
            int probeLen = (int) Math.min(10, file.length() - pos - 4);
            if (probeLen <= 0) break;
            byte[] sizeProbe = new byte[probeLen];
            readFully(file, pos + 4, sizeProbe);
            long headerSize;
            int sizeLen;
            {
                long value = 0;
                int shift = 0;
                int i = 0;
                while (true) {
                    if (i >= probeLen) throw new IOException("RAR header looks damaged");
                    int cur = sizeProbe[i++] & 0xFF;
                    value |= (long) (cur & 0x7F) << shift;
                    if ((cur & 0x80) == 0) break;
                    shift += 7;
                    if (shift > 63) throw new IOException("RAR header looks damaged");
                }
                headerSize = value;
                sizeLen = i;
            }
            if (headerSize < 2 || headerSize > MAX_HEADER) break;
            long bodyAt = pos + 4 + sizeLen;
            if (bodyAt + headerSize > file.length()) break;
            byte[] body = new byte[(int) headerSize];
            readFully(file, bodyAt, body);
            VCursor c = new VCursor(body);
            long type = c.vint();
            long headFlags = c.vint();
            long extraSize = (headFlags & 0x01) != 0 ? c.vint() : 0;
            long dataSize = (headFlags & 0x02) != 0 ? c.vint() : 0;
            long dataAt = bodyAt + headerSize;
            if (type == 5) break; // end of archive
            if (type == 4) { // archive encryption header
                listing.archiveProblem = "This RAR file's list is protected "
                        + "with a password, which is not supported yet.";
                return;
            }
            if (type == 1) { // main header
                long archiveFlags = c.vint();
                if ((archiveFlags & 0x02) != 0) c.vint(); // volume number
                pos = dataAt + dataSize;
                continue;
            }
            if (type == 2) { // file header
                long fileFlags = c.vint();
                long unpSize = c.vint();
                c.vint(); // attributes, not restored
                if ((fileFlags & 0x02) != 0) c.u32le(); // modification time
                long dataCrc = 0;
                boolean hasDataCrc = (fileFlags & 0x04) != 0;
                if (hasDataCrc) dataCrc = c.u32le();
                long compInfo = c.vint();
                c.vint(); // host OS
                long nameSize = c.vint();
                String name = new String(c.bytes((int) nameSize),
                        StandardCharsets.UTF_8).replace('\\', '/');
                boolean encrypted = false;
                if ((headFlags & 0x01) != 0 && extraSize > 0) {
                    int extraEnd = body.length;
                    int extraAt = (int) (extraEnd - extraSize);
                    if (extraAt >= c.pos && extraAt < extraEnd) {
                        VCursor ec = new VCursor(
                                Arrays.copyOfRange(body, extraAt, extraEnd));
                        while (ec.pos < ec.b.length) {
                            int recStart = ec.pos;
                            long recSize = ec.vint();
                            if (recSize <= 0) break;
                            long recType = ec.vint();
                            if (recType == 1) encrypted = true;
                            ec.pos = recStart + (int) recSize;
                        }
                    }
                }
                long method = (compInfo >> 7) & 0x7;
                SimpleArchive.SEntry e = new SimpleArchive.SEntry();
                e.name = name;
                e.directory = (fileFlags & 0x01) != 0;
                e.size = unpSize;
                e.packedSize = dataSize;
                e.dataOffset = dataAt;
                e.hasCrc = hasDataCrc && !e.directory;
                e.crc = dataCrc;
                if (!e.directory) {
                    if (encrypted) {
                        e.supported = false;
                        e.unsupportedReason = "This file is protected with a "
                                + "password, which is not supported yet.";
                    } else if ((headFlags & 0x08) != 0 || (headFlags & 0x10) != 0) {
                        e.supported = false;
                        e.unsupportedReason = "This file is split across several "
                                + "RAR volumes, which is not supported yet.";
                    } else if ((fileFlags & 0x08) != 0) {
                        e.supported = false;
                        e.unsupportedReason = "This file's size is not recorded, "
                                + "so it cannot be opened yet.";
                    } else if (method != 0) {
                        e.supported = false;
                        e.unsupportedReason = "This file is packed with RAR "
                                + "compression (method " + method
                                + "), which is not supported yet.";
                    }
                }
                listing.entries.add(e);
                pos = dataAt + dataSize;
                continue;
            }
            pos = dataAt + dataSize; // service and other headers: skip
        }
    }

    // ------------------------------------------------------------ helpers

    private static int indexOf(byte[] hay, byte[] needle) {
        outer:
        for (int i = 0; i + needle.length <= hay.length; i++) {
            for (int k = 0; k < needle.length; k++) {
                if (hay[i + k] != needle[k]) continue outer;
            }
            return i;
        }
        return -1;
    }

    private static void readFully(ArchiveFile file, long pos, byte[] buf)
            throws IOException {
        int off = 0;
        while (off < buf.length) {
            int n = file.read(pos + off, buf, off, buf.length - off);
            if (n <= 0) throw new IOException("RAR file ends early");
            off += n;
        }
    }

    private static int u16(byte[] b, int off) {
        return (b[off] & 0xFF) | ((b[off + 1] & 0xFF) << 8);
    }

    private static long u32(byte[] b, int off) {
        return (b[off] & 0xFFL) | ((b[off + 1] & 0xFFL) << 8)
                | ((b[off + 2] & 0xFFL) << 16) | ((b[off + 3] & 0xFFL) << 24);
    }
}
