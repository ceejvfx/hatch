import com.cjd.spaceextract.FileOutputSink;
import com.cjd.spaceextract.RafArchiveFile;
import com.cjd.spaceextract.SimpleArchive;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.Map;

/**
 * Desktop proof for the 7z / RAR support:
 *
 *   - the hand-built stored (Copy) 7z lists and extracts, every
 *     file SHA-256 identical to the payload it was made from;
 *   - the three py7zr archives (Copy, LZMA2, LZMA1 — all with
 *     py7zr's LZMA2-packed encoded header) list and extract,
 *     every file SHA-256 identical, including a ~3 MB
 *     compressible file (with a repeat ~2.9 MB back, exercising
 *     the distance decoder's align path) and a 512 KB
 *     incompressible one in the same solid folders;
 *   - the hand-built real-LZMA fixtures (one solid LZMA2 folder
 *     behind a plain header, and non-solid LZMA1 / LZMA2
 *     archives with one folder per file) extract identically;
 *   - the hand-built RAR 4 and RAR 5 archives list; their stored
 *     files extract SHA-256 identical, and the compressed entries
 *     are marked not supported.
 *
 * Usage: SimpleTestMain <fixturesDir> <workDir>
 */
public class SimpleTestMain {

    private static int failures = 0;

    private static void check(boolean cond, String label) {
        System.out.println((cond ? "  OK   " : "  FAIL ") + label);
        if (!cond) failures++;
    }

    private static String sha256(File f) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        byte[] buf = new byte[65536];
        try (InputStream in = new FileInputStream(f)) {
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
        }
        StringBuilder sb = new StringBuilder();
        for (byte b : md.digest()) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    private static SimpleArchive.SEntry find(SimpleArchive.Listing l, String name) {
        for (SimpleArchive.SEntry e : l.entries) {
            if (e.name.equals(name)) return e;
        }
        return null;
    }

    private static final SimpleArchive.Listener NOOP = new SimpleArchive.Listener() {
        @Override public void onEntryStart(SimpleArchive.SEntry e) { }
        @Override public void onEntryDone(SimpleArchive.SEntry e, boolean ok, long w) { }
        @Override public boolean shouldStop() { return false; }
    };

    public static void main(String[] args) throws Exception {
        File fix = new File(args[0]);
        File work = new File(args[1]);
        Map<String, String> expected = new HashMap<>();
        for (String line : Files.readAllLines(new File(fix, "expected.txt").toPath())) {
            int eq = line.indexOf('=');
            if (eq > 0) expected.put(line.substring(0, eq), line.substring(eq + 1));
        }
        Map<String, String> expectedAll = new HashMap<>();
        for (String line : Files.readAllLines(new File(fix, "expected_all.txt").toPath())) {
            int eq = line.indexOf('=');
            if (eq > 0) expectedAll.put(line.substring(0, eq), line.substring(eq + 1));
        }

        System.out.println("### 7z stored (Copy), plain header, hand-built");
        File f7 = new File(fix, "test_plain.7z");
        SimpleArchive.Listing l7;
        l7 = SimpleArchive.list(new RafArchiveFile(f7), SimpleArchive.FORMAT_7Z);
        check(l7.archiveProblem == null, "stored 7z lists (" + l7.archiveProblem + ")");
        check(l7.entries.size() == 5,
                "5 entries listed incl. the folder (got " + l7.entries.size() + ")");
        check(find(l7, "data") != null && find(l7, "data").directory,
                "folder entry listed as a folder");
        check(find(l7, "empty.txt") != null && find(l7, "empty.txt").size == 0,
                "empty file listed");
        boolean allSupported = true;
        for (SimpleArchive.SEntry e : l7.entries) {
            if (!e.supported) allSupported = false;
        }
        check(allSupported, "every stored entry is supported");
        File out7 = new File(work, "out7z");
        SimpleArchive.Result r7;
        r7 = SimpleArchive.extract(new RafArchiveFile(f7), l7,
                new FileOutputSink(out7), NOOP);
        check(r7.success, "stored 7z extraction succeeds");
        for (Map.Entry<String, String> want : expected.entrySet()) {
            File got = new File(out7, want.getKey());
            check(got.isFile() && sha256(got).equals(want.getValue()),
                    "7z file identical: " + want.getKey());
        }

        // The py7zr archives: encoded (LZMA2-packed) headers, one
        // solid folder each, all six payloads including the big
        // ones. Each must list, mark everything supported, and
        // extract byte-for-byte.
        String[][] py7zrCases = {
                {"test_stored.7z", "Copy"},
                {"test_lzma2.7z", "LZMA2"},
                {"test_lzma1.7z", "LZMA1"},
        };
        for (String[] kase : py7zrCases) {
            System.out.println("### 7z from py7zr (" + kase[1]
                    + ", encoded header)");
            File fa = new File(fix, kase[0]);
            SimpleArchive.Listing la;
            la = SimpleArchive.list(new RafArchiveFile(fa),
                    SimpleArchive.FORMAT_7Z);
            check(la.archiveProblem == null,
                    kase[1] + ": lists through its encoded header ("
                            + la.archiveProblem + ")");
            boolean allSup = true;
            for (SimpleArchive.SEntry e : la.entries) {
                if (!e.directory && !e.supported) allSup = false;
            }
            check(allSup, kase[1] + ": every file supported");
            File outA = new File(work, "out_" + kase[0]);
            SimpleArchive.Result ra;
            ra = SimpleArchive.extract(new RafArchiveFile(fa), la,
                    new FileOutputSink(outA), NOOP);
            check(ra.success && ra.failedEntry == null,
                    kase[1] + ": extraction succeeds, no CRC failure ("
                            + ra.failedEntry + ")");
            for (Map.Entry<String, String> want : expectedAll.entrySet()) {
                File got = new File(outA, want.getKey());
                check(got.isFile() && sha256(got).equals(want.getValue()),
                        kase[1] + ": file identical: " + want.getKey());
            }
        }

        // A resumed pass over the py7zr LZMA2 archive: only the
        // last three files are still to do. The pump must decode
        // the solid folder from its start and skip the files
        // already done (their offsetInFolder bytes), then land
        // exactly on the remaining files.
        System.out.println("### 7z LZMA2 resume pass (skip done files in the folder)");
        File fres = new File(fix, "test_lzma2.7z");
        SimpleArchive.Listing lres;
        lres = SimpleArchive.list(new RafArchiveFile(fres),
                SimpleArchive.FORMAT_7Z);
        SimpleArchive.Listing pass = new SimpleArchive.Listing();
        pass.format = lres.format;
        pass.folderSources.addAll(lres.folderSources);
        int total = lres.entries.size();
        for (int i = total - 3; i < total; i++) {
            pass.entries.add(lres.entries.get(i));
        }
        File outR = new File(work, "outResume");
        SimpleArchive.Result rres;
        rres = SimpleArchive.extract(new RafArchiveFile(fres), pass,
                new FileOutputSink(outR), NOOP);
        check(rres.success && rres.failedEntry == null,
                "resume pass succeeds (" + rres.failedEntry + ")");
        for (int i = total - 3; i < total; i++) {
            String name = lres.entries.get(i).name;
            File got = new File(outR, name);
            check(got.isFile() && sha256(got).equals(expectedAll.get(name)),
                    "resume pass file identical: " + name);
        }
        check(!new File(outR, "hello.txt").exists(),
                "resume pass did not rewrite done files");

        System.out.println("### 7z from py7zr (default filters: LZMA2 + BCJ chain)");
        File fbcj = new File(fix, "test_bcj_chain.7z");
        SimpleArchive.Listing lbcj;
        lbcj = SimpleArchive.list(new RafArchiveFile(fbcj),
                SimpleArchive.FORMAT_7Z);
        check(lbcj.archiveProblem == null,
                "BCJ chain lists (" + lbcj.archiveProblem + ")");
        boolean noneSupportedB = true;
        boolean reasonNamesBcj = true;
        for (SimpleArchive.SEntry e : lbcj.entries) {
            if (!e.directory && e.supported) noneSupportedB = false;
            if (!e.directory && (e.unsupportedReason == null
                    || !e.unsupportedReason.contains("BCJ"))) {
                reasonNamesBcj = false;
            }
        }
        check(noneSupportedB, "no BCJ-chain entry claims support");
        check(reasonNamesBcj, "reasons name the BCJ link of the chain");
        File outB = new File(work, "outBcj");
        SimpleArchive.Result rB;
        rB = SimpleArchive.extract(new RafArchiveFile(fbcj), lbcj,
                new FileOutputSink(outB), NOOP);
        check(rB.success, "BCJ chain pass completes (all skipped)");
        check(!new File(outB, "hello.txt").exists(), "nothing was written");

        System.out.println("### 7z LZMA2 folder, plain header, hand-built");
        File f7z = new File(fix, "test_plain_lzma.7z");
        SimpleArchive.Listing l7z;
        l7z = SimpleArchive.list(new RafArchiveFile(f7z), SimpleArchive.FORMAT_7Z);
        check(l7z.archiveProblem == null, "LZMA2 7z lists (" + l7z.archiveProblem + ")");
        check(l7z.entries.size() == 3, "3 entries listed (got " + l7z.entries.size() + ")");
        boolean allSupported2 = true;
        for (SimpleArchive.SEntry e : l7z.entries) {
            if (!e.supported) allSupported2 = false;
        }
        check(allSupported2, "every LZMA2 entry is supported");
        File outL = new File(work, "outLzma");
        SimpleArchive.Result rL;
        rL = SimpleArchive.extract(new RafArchiveFile(f7z), l7z,
                new FileOutputSink(outL), NOOP);
        check(rL.success && rL.failedEntry == null,
                "LZMA2 extraction succeeds, no CRC failure (" + rL.failedEntry + ")");
        for (String name : new String[]{"data/blob.bin", "hello.txt",
                "notes/readme.md"}) {
            File got = new File(outL, name);
            check(got.isFile() && sha256(got).equals(expected.get(name)),
                    "LZMA2 file identical: " + name);
        }

        System.out.println("### 7z non-solid (one folder per file), hand-built");
        String[][] nonsolidCases = {
                {"test_lzma1_nonsolid.7z", "LZMA1", "hello.txt", "notes/readme.md"},
                {"test_lzma2_nonsolid.7z", "LZMA2", "hello.txt", "data/blob.bin"},
        };
        for (String[] kase : nonsolidCases) {
            File fa = new File(fix, kase[0]);
            SimpleArchive.Listing la;
            la = SimpleArchive.list(new RafArchiveFile(fa),
                    SimpleArchive.FORMAT_7Z);
            check(la.archiveProblem == null,
                    kase[1] + " non-solid lists (" + la.archiveProblem + ")");
            File outA = new File(work, "out_" + kase[0]);
            SimpleArchive.Result ra;
            ra = SimpleArchive.extract(new RafArchiveFile(fa), la,
                    new FileOutputSink(outA), NOOP);
            check(ra.success && ra.failedEntry == null,
                    kase[1] + " non-solid extraction succeeds ("
                            + ra.failedEntry + ")");
            for (int i = 2; i < kase.length; i++) {
                File got = new File(outA, kase[i]);
                check(got.isFile() && sha256(got).equals(expected.get(kase[i])),
                        kase[1] + " non-solid file identical: " + kase[i]);
            }
        }

        System.out.println("### RAR 4 (hand-built)");
        File f4 = new File(fix, "test4.rar");
        SimpleArchive.Listing l4;
        l4 = SimpleArchive.list(new RafArchiveFile(f4), SimpleArchive.FORMAT_RAR);
        check(l4.archiveProblem == null, "RAR4 lists (" + l4.archiveProblem + ")");
        SimpleArchive.SEntry hello4 = find(l4, "hello.txt");
        check(hello4 != null && hello4.supported, "RAR4 stored file supported");
        SimpleArchive.SEntry packed4 = find(l4, "data/packed.bin");
        check(packed4 != null && !packed4.supported
                        && packed4.unsupportedReason != null
                        && packed4.unsupportedReason.contains("0x33"),
                "RAR4 method 0x33 entry not supported, reason names it");
        check(find(l4, "data") != null && find(l4, "data").directory,
                "RAR4 folder entry listed");
        File out4 = new File(work, "outRar4");
        SimpleArchive.extract(new RafArchiveFile(f4), l4,
                new FileOutputSink(out4), NOOP);
        check(sha256(new File(out4, "hello.txt")).equals(expected.get("hello.txt")),
                "RAR4 stored file identical");

        System.out.println("### RAR 5 (hand-built)");
        File f5 = new File(fix, "test5.rar");
        SimpleArchive.Listing l5;
        l5 = SimpleArchive.list(new RafArchiveFile(f5), SimpleArchive.FORMAT_RAR);
        check(l5.archiveProblem == null, "RAR5 lists (" + l5.archiveProblem + ")");
        SimpleArchive.SEntry hello5 = find(l5, "hello.txt");
        check(hello5 != null && hello5.supported, "RAR5 stored file supported");
        SimpleArchive.SEntry song = find(l5, "song.mp3");
        check(song != null && !song.supported, "RAR5 compressed entry not supported");
        File out5 = new File(work, "outRar5");
        SimpleArchive.extract(new RafArchiveFile(f5), l5,
                new FileOutputSink(out5), NOOP);
        check(sha256(new File(out5, "hello.txt")).equals(expected.get("hello.txt")),
                "RAR5 stored file identical");

        System.out.println();
        System.out.println(failures == 0 ? "SIMPLE TEST RESULT: PASS"
                : "SIMPLE TEST RESULT: FAIL (" + failures + ")");
        System.exit(failures == 0 ? 0 : 1);
    }
}
