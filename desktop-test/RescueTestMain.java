import com.cjd.spaceextract.FileOutputSink;
import com.cjd.spaceextract.RafArchiveFile;
import com.cjd.spaceextract.SpaceExtractor;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Desktop proof for Rescue mode (item 2), following the exact flow
 * the service runs:
 *
 *   1. a normal shrink extraction of the corrupt ZIP stops at the
 *      damaged file (the old behaviour);
 *   2. the remaining entries are collected the way the saved failed
 *      job holds them;
 *   3. the remaining (already shrunk) archive is COPIED, and
 *      extractRescue runs on the copy: every still-good file is
 *      saved, the damaged one is reported, and the copy's size does
 *      not change by a single byte (Rescue never shrinks).
 *
 * Usage: RescueTestMain <corruptZip> <workDir>
 */
public class RescueTestMain {

    private static int failures = 0;

    private static void check(boolean cond, String label) {
        System.out.println((cond ? "  OK   " : "  FAIL ") + label);
        if (!cond) failures++;
    }

    public static void main(String[] args) throws Exception {
        File srcZip = new File(args[0]);
        File work = new File(args[1]);
        work.mkdirs();

        // Step 1: the normal extraction stops at the damaged file.
        File zip = new File(work, "work.zip");
        Files.copy(srcZip.toPath(), zip.toPath(),
                StandardCopyOption.REPLACE_EXISTING);
        List<SpaceExtractor.EntryInfo> entries;
        entries = SpaceExtractor.readCentralDirectory(new RafArchiveFile(zip));
        final Set<String> done = new HashSet<>();
        final String[] failedName = {null};
        SpaceExtractor.Result first;
        first = new SpaceExtractor().extract(new RafArchiveFile(zip), entries,
                new FileOutputSink(new File(work, "out1")),
                new SpaceExtractor.ProgressListener() {
                    @Override public void onEntryStart(String n, int i, int t) { }
                    @Override public void onEntryProgress(String n, long w, long tot) { }
                    @Override public void onSpaceFreed(long f, long t) { }
                    @Override public void onEntryDone(String n, boolean ok) {
                        if (ok) done.add(n);
                        else failedName[0] = n;
                    }
                }, false);
        check(!first.success, "normal extraction stops on the damaged file");
        check("data/stored_blob.bin".equals(failedName[0]),
                "the damaged file is the one reported (" + failedName[0] + ")");
        check(done.contains("big_file.bin") && done.contains("readme_small.txt"),
                "files before it (in reverse order) were extracted");

        // Step 2: what is left, in archive order (what the failed
        // job saves and Rescue works through).
        List<SpaceExtractor.EntryInfo> remaining = new ArrayList<>();
        for (SpaceExtractor.EntryInfo e : entries) {
            if (!done.contains(e.name)) remaining.add(e);
        }
        check(remaining.size() == 3,
                "3 entries remain incl. the folder (got " + remaining.size() + ")");

        // Step 3: Rescue on a COPY of what is left of the archive.
        File copy = new File(work, "rescue_copy.bin");
        Files.copy(zip.toPath(), copy.toPath(),
                StandardCopyOption.REPLACE_EXISTING);
        long copySize = copy.length();
        SpaceExtractor.Result rescue;
        rescue = new SpaceExtractor().extractRescue(new RafArchiveFile(copy),
                remaining, new FileOutputSink(new File(work, "out2")), null);
        check(rescue.success, "rescue pass completes");
        check(copy.length() == copySize,
                "the copy was not shrunk or changed (still " + copySize + " bytes)");
        boolean notesOk = false;
        boolean blobBad = false;
        for (SpaceExtractor.EntryResult er : rescue.entries) {
            if (er.name.equals("notes.txt") && er.ok) notesOk = true;
            if (er.name.equals("data/stored_blob.bin") && !er.ok) blobBad = true;
        }
        check(notesOk, "the good file was saved by rescue");
        check(blobBad, "the damaged file was reported as too damaged");
        File notes = new File(work, "out2/notes.txt");
        long wantSize = -1;
        for (SpaceExtractor.EntryInfo e : entries) {
            if (e.name.equals("notes.txt")) wantSize = e.uncompressedSize;
        }
        check(notes.isFile() && notes.length() == wantSize,
                "rescued file has its full size (CRC verified by the engine)");

        System.out.println();
        System.out.println(failures == 0 ? "RESCUE TEST RESULT: PASS"
                : "RESCUE TEST RESULT: FAIL (" + failures + ")");
        System.exit(failures == 0 ? 0 : 1);
    }
}
