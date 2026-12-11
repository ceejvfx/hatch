import com.cjd.spaceextract.FileOutputSink;
import com.cjd.spaceextract.RafArchiveFile;
import com.cjd.spaceextract.SpaceExtractor;

import java.io.File;
import java.util.List;

/**
 * Desktop proof for the Hatch by CJVFX extractor core.
 *
 * Usage: TestMain <mode> <zipCopy> <destDir>
 *   mode = shrink   normal space-saving extraction; the archive copy
 *                   must end at 0 bytes and freed must equal its size.
 *   mode = keep     "Keep my ZIP" mode; the archive must be untouched.
 *   mode = corrupt  the ZIP contains one damaged file; extraction must
 *                   STOP at it and the archive must NOT be truncated
 *                   past it (its remaining size must equal the damaged
 *                   file's position in the archive).
 *
 * Exit code 0 only when the mode's expectations are met.
 */
public class TestMain {

    public static void main(String[] args) throws Exception {
        String mode = args[0];
        if (mode.equals("queue")) {
            runQueue(args[1], args[2]);
            return;
        }
        File zip = new File(args[1]);
        File dest = new File(args[2]);
        boolean keep = mode.equals("keep");
        long startSize = zip.length();
        long freeBefore = zip.getFreeSpace();

        System.out.println("Mode         : " + mode);
        System.out.println("Archive copy : " + zip.getAbsolutePath());
        System.out.println("Start size   : " + startSize + " bytes");
        System.out.println("Free space before: " + freeBefore + " bytes");

        // For the corrupt test, learn where the damaged file sits
        // before extraction starts (its table of contents is intact).
        // The job must stop AT the damaged file: the archive keeps
        // everything from the start up to the damaged file, i.e. its
        // final size equals the position of the file stored right
        // after the damaged one (the last successful shrink point).
        long expectedCorruptStop = -1;
        if (mode.equals("corrupt")) {
            RafArchiveFile peek = new RafArchiveFile(zip);
            try {
                List<SpaceExtractor.EntryInfo> entries =
                        SpaceExtractor.readCentralDirectory(peek);
                long damagedOffset = -1;
                for (SpaceExtractor.EntryInfo e : entries) {
                    if (e.name.equals("data/stored_blob.bin")) {
                        damagedOffset = e.localHeaderOffset;
                    }
                }
                long best = Long.MAX_VALUE;
                for (SpaceExtractor.EntryInfo e : entries) {
                    if (e.localHeaderOffset > damagedOffset) {
                        best = Math.min(best, e.localHeaderOffset);
                    }
                }
                expectedCorruptStop = best == Long.MAX_VALUE ? -1 : best;
                System.out.println("Damaged file position: " + damagedOffset
                        + ", expected archive size after safe stop: " + expectedCorruptStop);
            } finally {
                peek.close();
            }
        }
        System.out.println("--------------------------------------------------");

        RafArchiveFile raf = new RafArchiveFile(zip);
        SpaceExtractor.Result result;
        try {
            List<SpaceExtractor.EntryInfo> entries = SpaceExtractor.readCentralDirectory(raf);
            result = new SpaceExtractor().extract(raf, entries,
                    new FileOutputSink(dest),
                    new SpaceExtractor.ProgressListener() {
                        @Override
                        public void onEntryStart(String name, int index, int total) {
                            System.out.println("[" + index + "/" + total + "] Extracting " + name);
                        }

                        @Override
                        public void onEntryProgress(String name, long written, long totalBytes) {
                        }

                        @Override
                        public void onSpaceFreed(long totalFreed, long archiveSizeNow) {
                            System.out.println("      verified OK -> archive now "
                                    + archiveSizeNow + " bytes (freed so far: " + totalFreed + ")");
                        }

                        @Override
                        public void onEntryDone(String name, boolean ok) {
                            if (!ok) System.out.println("      FAILED: " + name);
                        }
                    }, keep);
        } finally {
            raf.close();
        }

        long endSize = zip.length();
        long freeAfter = zip.getFreeSpace();

        System.out.println("--------------------------------------------------");
        System.out.println("Success          : " + result.success);
        if (result.error != null) System.out.println("Error            : " + result.error);
        System.out.println("Files processed  : " + result.entries.size() + " of " + result.totalEntries);
        for (SpaceExtractor.EntryResult er : result.entries) {
            System.out.println("   " + (er.ok ? "OK     " : "DAMAGED") + "  " + er.name
                    + " (" + er.bytesWritten + " bytes)");
        }
        System.out.println("Total freed      : " + result.totalFreed + " bytes");
        System.out.println("Archive end size : " + endSize + " bytes");
        System.out.println("Free space after : " + freeAfter + " bytes");

        boolean pass;
        switch (mode) {
            case "shrink":
                pass = result.success && endSize == 0 && result.totalFreed == startSize;
                break;
            case "keep":
                pass = result.success && endSize == startSize && result.totalFreed == 0;
                break;
            case "corrupt":
                pass = !result.success && expectedCorruptStop > 0 && endSize == expectedCorruptStop;
                break;
            default:
                pass = false;
        }
        System.out.println(pass ? "TEST RESULT: PASS" : "TEST RESULT: FAIL");
        System.exit(pass ? 0 : 1);
    }

    /**
     * Queue proof (item 4) at engine level: three archives run one
     * after another with fresh extractors, the way the service's
     * queue loop drives them — the first succeeds, the second is
     * the damaged ZIP and fails, and the third still succeeds,
     * because a failed archive never poisons the next one.
     *
     * Args: fixturesDir, workDir. The damaged ZIP is the sibling
     * test_corrupt.zip of the fixtures folder.
     */
    private static void runQueue(String fixturesDir, String workDir) throws Exception {
        File fix = new File(fixturesDir);
        File work = new File(workDir);
        File[] zips = {
                new File(fix, "queue_a.zip"),
                new File(fix.getParentFile(), "test_corrupt.zip"),
                new File(fix, "queue_b.zip"),
        };
        boolean[] wantOk = {true, false, true};
        int failures = 0;
        for (int i = 0; i < zips.length; i++) {
            File copy = new File(work, "q" + i + ".zip");
            java.nio.file.Files.copy(zips[i].toPath(), copy.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            SpaceExtractor.Result r;
            RafArchiveFile raf = new RafArchiveFile(copy);
            java.util.List<SpaceExtractor.EntryInfo> entries =
                    SpaceExtractor.readCentralDirectory(raf);
            r = new SpaceExtractor().extract(raf, entries,
                    new FileOutputSink(new File(work, "qout" + i)), null, false);
            boolean ok = r.success == wantOk[i];
            System.out.println("  " + (ok ? "OK   " : "FAIL ")
                    + "queue item " + (i + 1) + " (" + zips[i].getName()
                    + ") success=" + r.success + " as expected");
            if (!ok) failures++;
            if (i == 0) {
                boolean landed = new File(work, "qout0/queue_a/one.bin").isFile()
                        && new File(work, "qout0/queue_a/two.txt").isFile();
                System.out.println("  " + (landed ? "OK   " : "FAIL ")
                        + "first archive's files landed");
                if (!landed) failures++;
            }
            if (i == 2) {
                boolean landed = new File(work, "qout2/queue_b/one.bin").isFile();
                System.out.println("  " + (landed ? "OK   " : "FAIL ")
                        + "third archive still extracted after the failure");
                if (!landed) failures++;
            }
        }
        System.out.println(failures == 0 ? "QUEUE TEST RESULT: PASS"
                : "QUEUE TEST RESULT: FAIL (" + failures + ")");
        System.exit(failures == 0 ? 0 : 1);
    }
}
