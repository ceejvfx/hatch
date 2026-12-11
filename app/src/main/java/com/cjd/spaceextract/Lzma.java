package com.cjd.spaceextract;

import java.io.IOException;
import java.io.InputStream;

/**
 * Pure-Java LZMA and LZMA2 decoders, written from the public
 * LZMA specification (the format description in the LZMA SDK by
 * Igor Pavlov). No library code: a range decoder, the
 * probability model, the literal / match / rep-match state
 * machine, and the LZMA2 chunk layer on top.
 *
 * A decoder here is an {@link InputStream} of the decoded bytes.
 * The caller says how many bytes the stream must produce (the
 * folder's unpack size from the 7z header); decoding stops
 * there, or at the LZMA end marker, whichever comes first. Any
 * inconsistency in the data (a match reaching before the start
 * of the stream, a chunk overrunning its stated size, the data
 * ending early) raises {@link IOException} instead of producing
 * wrong bytes — the per-file CRC32 checks in the 7z reader are
 * the second line of defence.
 */
final class Lzma {

    private Lzma() {
    }

    // ------------------------------------------------------------ props

    /**
     * Parses the 5 property bytes of an LZMA coder.
     * Returns {lc, lp, pb, dictionarySize}, or null when the
     * bytes cannot be LZMA properties.
     */
    static long[] lzma1Props(byte[] props) {
        if (props == null || props.length != 5) return null;
        int b = props[0] & 0xFF;
        int lc = b % 9;
        int rest = b / 9;
        int lp = rest % 5;
        int pb = rest / 5;
        if (pb > 4 || lc + lp > 4) return null;
        long dict = (props[1] & 0xFFL)
                | ((props[2] & 0xFFL) << 8)
                | ((props[3] & 0xFFL) << 16)
                | ((props[4] & 0xFFL) << 24);
        if (dict == 0) dict = 1;
        return new long[]{lc, lp, pb, dict};
    }

    /**
     * Parses the 1 property byte of an LZMA2 coder into its
     * dictionary size, or -1 when the byte is not a valid
     * LZMA2 dictionary-size code.
     */
    static long lzma2DictSize(byte[] props) {
        if (props == null || props.length != 1) return -1;
        int b = props[0] & 0xFF;
        if (b > 40) return -1;
        if (b == 40) return 0xFFFFFFFFL;
        return (2L | (b & 1)) << ((b >> 1) + 11);
    }

    // ------------------------------------------------------------ streams

    /** Decodes one LZMA stream (a whole 7z folder). */
    static InputStream newLzmaStream(InputStream packed, int lc, int lp, int pb,
                                     long dictSize, long unpackSize)
            throws IOException {
        Core core = new Core(dictSize);
        core.initModel(lc, lp, pb);
        core.startChunk(packed, unpackSize);
        return new CoreStream(core);
    }

    /** Decodes one LZMA2 stream (a whole 7z folder). */
    static InputStream newLzma2Stream(InputStream packed, long dictSize,
                                      long unpackSize) {
        return new Lzma2Stream(packed, dictSize, unpackSize);
    }

    /** A buffered positional read over an ArchiveFile region. */
    static InputStream regionInput(final ArchiveFile file, final long offset,
                                   final long length) {
        return new InputStream() {
            private final byte[] buf = new byte[8192];
            private int bufAt;
            private int bufLen;
            private long fetched;

            @Override
            public int read(byte[] b, int off, int len) throws IOException {
                if (len == 0) return 0;
                if (bufLen == 0) {
                    if (fetched >= length) return -1;
                    int want = (int) Math.min(buf.length, length - fetched);
                    int n = file.read(offset + fetched, buf, 0, want);
                    if (n <= 0) return -1;
                    fetched += n;
                    bufAt = 0;
                    bufLen = n;
                }
                int take = Math.min(len, bufLen);
                System.arraycopy(buf, bufAt, b, off, take);
                bufAt += take;
                bufLen -= take;
                return take;
            }

            @Override
            public int read() throws IOException {
                byte[] one = new byte[1];
                int n = read(one, 0, 1);
                return n < 0 ? -1 : one[0] & 0xFF;
            }

            @Override
            public long skip(long n) {
                if (n <= 0) return 0;
                long skipped = 0;
                int fromBuf = (int) Math.min(n, bufLen);
                bufAt += fromBuf;
                bufLen -= fromBuf;
                skipped += fromBuf;
                n -= fromBuf;
                if (n > 0) {
                    long adv = Math.min(n, Math.max(0, length - fetched));
                    fetched += adv;
                    skipped += adv;
                }
                return skipped;
            }
        };
    }

    // ------------------------------------------------------------ range decoder + model

    private static final int PROB_INIT = 1024;
    private static final int PROB_TOTAL = 2048;
    private static final long RANGE_TOP = 1L << 24;
    private static final long MAX_WINDOW = 64L * 1024 * 1024;

    private static final class LenCoder {
        final int[] choice = new int[1];
        final int[] choice2 = new int[1];
        int[][] low;
        int[][] mid;
        final int[] high = new int[256];

        void init(int numPosStates) {
            low = new int[numPosStates][8];
            mid = new int[numPosStates][8];
            reset();
        }

        void reset() {
            java.util.Arrays.fill(choice, PROB_INIT);
            java.util.Arrays.fill(choice2, PROB_INIT);
            for (int[] row : low) java.util.Arrays.fill(row, PROB_INIT);
            for (int[] row : mid) java.util.Arrays.fill(row, PROB_INIT);
            java.util.Arrays.fill(high, PROB_INIT);
        }
    }

    /**
     * The LZMA decoding engine: range decoder, probability
     * model, and the dictionary window. Bytes are produced one
     * symbol at a time into the window and consumed in order;
     * production only happens on demand inside {@link #read},
     * so the window never holds more than one symbol's worth of
     * unread data.
     */
    private static final class Core {
        // model
        private int lc;
        private int lp;
        private int numPosStates;
        private int posMask;
        private int litPosMask;
        private boolean hasModel;
        private int[] isMatch;
        private int[] isRepLong;
        private int[] isRep;
        private int[] isRepG0;
        private int[] isRepG1;
        private int[] isRepG2;
        private int[] posSlot;
        private int[] posSpecial;
        private int[] alignProbs;
        private int[] litProbs;
        private final LenCoder matchLen = new LenCoder();
        private final LenCoder repLen = new LenCoder();
        private int state;
        private long rep0;
        private long rep1;
        private long rep2;
        private long rep3;

        // range decoder
        private InputStream src;
        private long range;
        private long code;

        // dictionary window (ring buffer)
        private final byte[] win;
        private long produced;
        private long consumed;

        // current chunk
        private long chunkTarget;
        private boolean endMarkerSeen;

        Core(long dictSize) {
            long want = Math.max(dictSize, 4096);
            if (want > MAX_WINDOW) want = MAX_WINDOW;
            win = new byte[(int) want];
            // No chunk is active until startChunk: the LZMA2
            // layer may feed raw chunks (or nothing) first, and
            // read() must not try to produce symbols then.
            chunkTarget = 0;
        }

        boolean hasModel() {
            return hasModel;
        }

        int windowSize() {
            return win.length;
        }

        void initModel(int lc, int lp, int pb) {
            this.lc = lc;
            this.lp = lp;
            numPosStates = 1 << pb;
            posMask = numPosStates - 1;
            litPosMask = (1 << lp) - 1;
            isMatch = new int[12 * numPosStates];
            isRepLong = new int[12 * numPosStates];
            isRep = new int[12];
            isRepG0 = new int[12];
            isRepG1 = new int[12];
            isRepG2 = new int[12];
            posSlot = new int[4 * 64];
            // 1 + (1 << 7) - 14: the specification's PosDecoders.
            posSpecial = new int[115];
            alignProbs = new int[16];
            litProbs = new int[0x300 << (lc + lp)];
            matchLen.init(numPosStates);
            repLen.init(numPosStates);
            hasModel = true;
            resetModel();
        }

        void resetModel() {
            java.util.Arrays.fill(isMatch, PROB_INIT);
            java.util.Arrays.fill(isRepLong, PROB_INIT);
            java.util.Arrays.fill(isRep, PROB_INIT);
            java.util.Arrays.fill(isRepG0, PROB_INIT);
            java.util.Arrays.fill(isRepG1, PROB_INIT);
            java.util.Arrays.fill(isRepG2, PROB_INIT);
            java.util.Arrays.fill(posSlot, PROB_INIT);
            java.util.Arrays.fill(posSpecial, PROB_INIT);
            java.util.Arrays.fill(alignProbs, PROB_INIT);
            java.util.Arrays.fill(litProbs, PROB_INIT);
            matchLen.reset();
            repLen.reset();
            state = 0;
            rep0 = 0;
            rep1 = 0;
            rep2 = 0;
            rep3 = 0;
        }

        void resetDict() {
            produced = 0;
            consumed = 0;
        }

        long available() {
            return produced - consumed;
        }

        /** Starts a range-coded chunk over {@code in}. Model and
         *  dictionary resets are the caller's job, done first. */
        void startChunk(InputStream in, long unpackSize) throws IOException {
            src = in;
            range = 0xFFFFFFFFL;
            code = 0;
            for (int i = 0; i < 5; i++) {
                code = (code << 8) | readSrcByte();
            }
            chunkTarget = unpackSize < 0 ? Long.MAX_VALUE : produced + unpackSize;
            endMarkerSeen = false;
        }

        boolean chunkDone() {
            return endMarkerSeen || produced >= chunkTarget;
        }

        int read(byte[] b, int off, int len) throws IOException {
            if (len == 0) return 0;
            int n = 0;
            while (n < len) {
                long avail = produced - consumed;
                if (avail > 0) {
                    int take = (int) Math.min(avail, len - n);
                    int idx = (int) (consumed % win.length);
                    int first = Math.min(take, win.length - idx);
                    System.arraycopy(win, idx, b, off + n, first);
                    if (take > first) {
                        System.arraycopy(win, 0, b, off + n + first, take - first);
                    }
                    consumed += take;
                    n += take;
                } else if (!chunkDone()) {
                    produceSymbol();
                    if (produced > chunkTarget) {
                        throw new IOException(
                                "LZMA data is damaged (a chunk overruns its size)");
                    }
                } else {
                    break;
                }
            }
            return n == 0 ? -1 : n;
        }

        /** Appends already-decoded bytes (an LZMA2 uncompressed
         *  chunk). Only called when nothing is unread, in slices
         *  no bigger than the window, so nothing is overwritten
         *  before it is read. The chunk target follows the raw
         *  bytes, so read() never tries to produce range-coded
         *  symbols while a raw chunk is being fed. */
        void appendRaw(byte[] b, int off, int len) {
            for (int i = 0; i < len; i++) putByte(b[off + i]);
            chunkTarget = produced;
        }

        private void putByte(byte value) {
            win[(int) (produced % win.length)] = value;
            produced++;
        }

        private int readSrcByte() throws IOException {
            int v = src.read();
            if (v < 0) throw new IOException("LZMA data ends early");
            return v;
        }

        private void normalize() throws IOException {
            if (range < RANGE_TOP) {
                range <<= 8;
                code = ((code << 8) | readSrcByte()) & 0xFFFFFFFFL;
            }
        }

        private int decodeBit(int[] probs, int idx) throws IOException {
            normalize();
            long bound = (range >> 11) * probs[idx];
            if (code < bound) {
                range = bound;
                probs[idx] += (PROB_TOTAL - probs[idx]) >> 5;
                return 0;
            }
            code -= bound;
            range -= bound;
            probs[idx] -= probs[idx] >> 5;
            return 1;
        }

        private int decodeDirectBits(int count) throws IOException {
            long result = 0;
            do {
                normalize();
                range >>= 1;
                result <<= 1;
                if (code >= range) {
                    code -= range;
                    result |= 1;
                }
            } while (--count > 0);
            return (int) result;
        }

        private int decodeTree(int[] probs, int base, int levels)
                throws IOException {
            int m = 1;
            for (int i = 0; i < levels; i++) {
                m = (m << 1) + decodeBit(probs, base + m);
            }
            return m - (1 << levels);
        }

        /** The reverse bit tree: the first bit decoded is the
         *  value's lowest bit, while the tree index still walks
         *  down in the usual way. Used for the low bits of match
         *  distances (the specification's BitTreeReverseDecode). */
        private int decodeReverseTree(int[] probs, int base, int levels)
                throws IOException {
            int m = 1;
            int symbol = 0;
            for (int i = 0; i < levels; i++) {
                int bit = decodeBit(probs, base + m);
                m = (m << 1) + bit;
                symbol |= bit << i;
            }
            return symbol;
        }

        private int decodeLen(LenCoder coder, int posState) throws IOException {
            if (decodeBit(coder.choice, 0) == 0) {
                return decodeTree(coder.low[posState], 0, 3);
            }
            if (decodeBit(coder.choice2, 0) == 0) {
                return 8 + decodeTree(coder.mid[posState], 0, 3);
            }
            return 16 + decodeTree(coder.high, 0, 8);
        }

        private int decodeMatchedLiteral(int base, int matchByte)
                throws IOException {
            int m = 1;
            while (true) {
                int matchBit = (matchByte >> 7) & 1;
                matchByte = (matchByte << 1) & 0xFF;
                int bit = decodeBit(litProbs, base + 0x100 + (matchBit << 8) + m);
                m = (m << 1) | bit;
                if (matchBit != bit) {
                    while (m < 0x100) {
                        m = (m << 1) | decodeBit(litProbs, base + m);
                    }
                    break;
                }
                if (m >= 0x100) break;
            }
            return m & 0xFF;
        }

        private void copyMatch(long dist0, int len) throws IOException {
            if (dist0 >= produced || dist0 >= win.length) {
                throw new IOException(
                        "LZMA data is damaged (a match reaches before the start)");
            }
            for (int i = 0; i < len; i++) {
                putByte(win[(int) ((produced - dist0 - 1) % win.length)]);
            }
        }

        private void produceSymbol() throws IOException {
            int posState = (int) (produced & posMask);
            if (decodeBit(isMatch, state * numPosStates + posState) == 0) {
                int prev = produced == 0 ? 0
                        : win[(int) ((produced - 1) % win.length)] & 0xFF;
                int litState = (int) (((produced & litPosMask) << lc)
                        + (prev >>> (8 - lc)));
                int base = litState * 0x300;
                int sym;
                if (state >= 7) {
                    if (rep0 >= produced) {
                        throw new IOException(
                                "LZMA data is damaged (a match reaches before the start)");
                    }
                    int matchByte = win[(int) ((produced - rep0 - 1) % win.length)]
                            & 0xFF;
                    sym = decodeMatchedLiteral(base, matchByte);
                } else {
                    sym = decodeTree(litProbs, base, 8);
                }
                putByte((byte) sym);
                state = state < 4 ? 0 : state < 10 ? state - 3 : state - 6;
                return;
            }
            if (decodeBit(isRep, state) == 1) {
                int len;
                if (decodeBit(isRepG0, state) == 0) {
                    if (decodeBit(isRepLong, state * numPosStates + posState) == 0) {
                        // Short rep: a single byte at rep0, no
                        // length coded (LZMA specification: "the
                        // match of single byte length").
                        state = state < 7 ? 9 : 11;
                        copyMatch(rep0, 1);
                        return;
                    }
                    len = decodeLen(repLen, posState);
                    state = state < 7 ? 8 : 11;
                } else {
                    long dist;
                    if (decodeBit(isRepG1, state) == 0) {
                        dist = rep1;
                    } else {
                        if (decodeBit(isRepG2, state) == 0) {
                            dist = rep2;
                        } else {
                            dist = rep3;
                            rep3 = rep2;
                        }
                        rep2 = rep1;
                    }
                    rep1 = rep0;
                    rep0 = dist;
                    len = decodeLen(repLen, posState);
                    state = state < 7 ? 8 : 11;
                }
                copyMatch(rep0, len + 2);
                return;
            }
            // A new match: the length, then the distance, in the
            // three ranges of the specification's distance table.
            int len = decodeLen(matchLen, posState);
            state = state < 7 ? 7 : 10;
            int slotState = len < 3 ? len : 3;
            int slot = decodeTree(posSlot, slotState * 64, 6);
            long dist;
            if (slot < 4) {
                dist = slot;
            } else {
                int numBits = (slot >> 1) - 1;
                dist = (2 + (slot & 1)) << numBits;
                if (slot < 14) {
                    // The low bits use a per-slot reverse bit
                    // tree over the shared special probs.
                    dist += decodeReverseTree(posSpecial,
                            (int) (dist - slot), numBits);
                } else {
                    // Middle bits are direct bits; the low four
                    // use the shared align reverse tree.
                    dist += (long) decodeDirectBits(numBits - 4) << 4;
                    dist += decodeReverseTree(alignProbs, 0, 4);
                }
            }
            rep3 = rep2;
            rep2 = rep1;
            rep1 = rep0;
            if (dist == 0xFFFFFFFFL) {
                endMarkerSeen = true;
                return;
            }
            rep0 = dist;
            copyMatch(rep0, len + 2);
        }
    }

    /** An InputStream that simply drains a Core. */
    private static final class CoreStream extends InputStream {
        private final Core core;
        private final byte[] one = new byte[1];

        CoreStream(Core core) {
            this.core = core;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            return core.read(b, off, len);
        }

        @Override
        public int read() throws IOException {
            int n = core.read(one, 0, 1);
            return n < 0 ? -1 : one[0] & 0xFF;
        }
    }

    /** Bounds a stream to a fixed number of bytes (one LZMA2 chunk). */
    private static final class LimitedInputStream extends InputStream {
        private final InputStream in;
        private long left;

        LimitedInputStream(InputStream in, long left) {
            this.in = in;
            this.left = left;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (left <= 0) return -1;
            int n = in.read(b, off, (int) Math.min(len, left));
            if (n > 0) left -= n;
            return n;
        }

        @Override
        public int read() throws IOException {
            if (left <= 0) return -1;
            int v = in.read();
            if (v >= 0) left--;
            return v;
        }

        void skipRest() throws IOException {
            byte[] tmp = new byte[8192];
            while (left > 0) {
                if (read(tmp, 0, (int) Math.min(tmp.length, left)) < 0) break;
            }
        }
    }

    /**
     * The LZMA2 chunk layer: a sequence of chunks over one shared
     * dictionary. Chunks either carry raw bytes (with an optional
     * dictionary reset) or a range-coded LZMA chunk (with the
     * reset flags its control byte declares). The stream ends at
     * a zero control byte, or once the folder's stated unpack
     * size has been produced.
     */
    private static final class Lzma2Stream extends InputStream {
        private final InputStream packed;
        private final Core core;
        private final long totalSize;
        private long totalProduced;
        private final byte[] one = new byte[1];
        private boolean started;
        private boolean eof;
        private int mode; // 0 = need a chunk header, 1 = LZMA chunk, 2 = raw chunk
        private long rawLeft;
        private LimitedInputStream chunkIn;

        Lzma2Stream(InputStream packed, long dictSize, long unpackSize) {
            this.packed = packed;
            this.core = new Core(dictSize);
            this.totalSize = unpackSize;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (len == 0) return 0;
            while (true) {
                if (totalSize >= 0 && totalProduced >= totalSize) return -1;
                if (core.available() > 0) {
                    int want = len;
                    if (totalSize >= 0) {
                        want = (int) Math.min(want, totalSize - totalProduced);
                    }
                    int n = core.read(b, off, want);
                    if (n > 0) totalProduced += n;
                    return n;
                }
                if (eof) return -1;
                if (mode == 1) {
                    int want = len;
                    if (totalSize >= 0) {
                        want = (int) Math.min(want, totalSize - totalProduced);
                    }
                    int n = want > 0 ? core.read(b, off, want) : -1;
                    if (n > 0) {
                        totalProduced += n;
                        return n;
                    }
                    // The chunk is finished; drop its unread packed bytes.
                    chunkIn.skipRest();
                    chunkIn = null;
                    mode = 0;
                } else if (mode == 2 && rawLeft > 0) {
                    int slice = (int) Math.min(rawLeft,
                            Math.min(8192, core.windowSize()));
                    byte[] tmp = new byte[slice];
                    int n = packed.read(tmp, 0, slice);
                    if (n < 0) throw new IOException("LZMA2 data ends early");
                    core.appendRaw(tmp, 0, n);
                    rawLeft -= n;
                    if (rawLeft == 0) mode = 0;
                } else {
                    mode = 0;
                    parseChunkHeader();
                }
            }
        }

        @Override
        public int read() throws IOException {
            int n = read(one, 0, 1);
            return n < 0 ? -1 : one[0] & 0xFF;
        }

        private int readU16Be() throws IOException {
            int hi = packed.read();
            int lo = packed.read();
            if (hi < 0 || lo < 0) throw new IOException("LZMA2 data ends early");
            return (hi << 8) | lo;
        }

        private void parseChunkHeader() throws IOException {
            int control = packed.read();
            if (control <= 0) {
                // 0x00 ends the stream; a bare end of data is
                // accepted the same way.
                eof = true;
                return;
            }
            if (control <= 2) {
                if (control == 1) core.resetDict();
                rawLeft = readU16Be() + 1L;
                mode = 2;
                started = true;
                return;
            }
            long unpackSize = ((long) (control & 0x1F) << 16) + readU16Be() + 1;
            long packedSize = readU16Be() + 1L;
            int propReset = (control >> 5) & 3;
            boolean dictReset = propReset == 3;
            if (!started && !dictReset) {
                throw new IOException("LZMA2 data is damaged "
                        + "(the first chunk does not reset the dictionary)");
            }
            if (dictReset) core.resetDict();
            if (propReset >= 2) {
                int props = packed.read();
                if (props < 0) throw new IOException("LZMA2 data ends early");
                if (props >= 225) {
                    throw new IOException("LZMA2 data is damaged (bad properties)");
                }
                int lc = props % 9;
                int rest = props / 9;
                int lp = rest % 5;
                int pb = rest / 5;
                if (lc + lp > 4) {
                    throw new IOException("LZMA2 data is damaged (bad properties)");
                }
                core.initModel(lc, lp, pb);
            } else if (propReset == 1) {
                core.resetModel();
            }
            if (!core.hasModel()) {
                throw new IOException("LZMA2 data is damaged (no properties)");
            }
            chunkIn = new LimitedInputStream(packed, packedSize);
            core.startChunk(chunkIn, unpackSize);
            mode = 1;
            started = true;
        }
    }
}
