import com.cjd.spaceextract.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;

/** Audit regressions: preflight must refuse dangerous ZIP layouts
 *  before any truncation, and 7z/RAR names must be cleaned. */
public class AuditTestMain {
    static int fails = 0;
    static void check(String name, boolean ok) {
        System.out.println((ok ? "  OK   " : "  FAIL ") + name);
        if (!ok) fails++;
    }
    static SpaceExtractor.EntryInfo entry(String name, int method, long lho, long comp, long uncomp) {
        SpaceExtractor.EntryInfo e = new SpaceExtractor.EntryInfo();
        e.name = name; e.method = method; e.localHeaderOffset = lho;
        e.dataStart = lho + 30 + name.length();
        e.compressedSize = comp; e.uncompressedSize = uncomp;
        e.directory = name.endsWith("/");
        return e;
    }
    static boolean refused(List<SpaceExtractor.EntryInfo> entries, File zip, File dest) {
        long before = zip.length();
        try {
            new SpaceExtractor().extract(new RafArchiveFile(zip), entries,
                    new FileOutputSink(dest), null, false);
            return false;
        } catch (Exception e) {
            return zip.length() == before;
        }
    }
    public static void main(String[] args) throws Exception {
        Path dir = Files.createTempDirectory("hatch-audit");
        File zip = dir.resolve("work.zip").toFile();
        Files.write(zip.toPath(), new byte[4096]);
        File dest = dir.resolve("out").toFile(); dest.mkdirs();

        check("overlapping entries refused, ZIP untouched", refused(Arrays.asList(
                entry("a.txt", 0, 0, 100, 100),
                entry("b.txt", 0, 50, 100, 100)), zip, dest));
        check("duplicate names refused, ZIP untouched", refused(Arrays.asList(
                entry("a.txt", 0, 0, 10, 10),
                entry("a.txt", 0, 200, 10, 10)), zip, dest));
        check("unsupported method refused before truncation", refused(Arrays.asList(
                entry("a.txt", 0, 0, 10, 10),
                entry("b.txt", 99, 200, 10, 10)), zip, dest));
        check("file/folder name clash refused", refused(Arrays.asList(
                entry("a", 0, 0, 10, 10),
                entry("a/b.txt", 0, 200, 10, 10)), zip, dest));
        check("entry past end of file refused", refused(Collections.singletonList(
                entry("a.txt", 0, 4000, 500, 500)), zip, dest));

        // 7z/RAR-style traversal name is cleaned into the destination.
        File src = dir.resolve("src.bin").toFile();
        Files.write(src.toPath(), "hello".getBytes("UTF-8"));
        SimpleArchive.Listing listing = new SimpleArchive.Listing();
        SimpleArchive.SEntry se = new SimpleArchive.SEntry();
        se.name = "../../evil.txt"; se.size = 5; se.packedSize = 5;
        se.dataOffset = 0; se.supported = true;
        listing.entries.add(se);
        SimpleArchive.Result r = SimpleArchive.extract(
                new RafArchiveFile(src), listing, new FileOutputSink(dest), null);
        check("traversal name extracted inside destination",
                r.entries.get(0).ok && new File(dest, "evil.txt").isFile()
                        && !dir.resolve("evil.txt").toFile().exists());

        System.out.println(fails == 0 ? "AUDIT TEST RESULT: PASS" : "AUDIT TEST RESULT: FAIL");
        if (fails > 0) System.exit(1);
    }
}
