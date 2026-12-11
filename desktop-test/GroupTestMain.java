import com.cjd.spaceextract.EntryGroups;

import java.util.ArrayList;
import java.util.List;

/**
 * Desktop check for the grouped file-list model (EntryGroups).
 *
 * Builds a game-like file list (thousands of files in folders like
 * nfsmw/CARS/350Z/...) plus a 50,000-file stress list, and verifies:
 * counts and totals, the biggest file, folders sorted by size with
 * the top-level "Files" group last, and search hits. Exit code 0
 * only when every expectation is met.
 */
public class GroupTestMain {

    private static int failures = 0;

    private static void check(String label, boolean ok) {
        System.out.println((ok ? "  PASS  " : "  FAIL  ") + label);
        if (!ok) failures++;
    }

    public static void main(String[] args) {
        // ---- A game-like list: nfsmw/CARS/<model>/<part>.BIN ----
        List<EntryGroups.Item> items = new ArrayList<>();
        String[] parts = {"GEOMETRY.BIN", "PREVINYL.BIN", "TEXTURES.BIN", "VINYLS.BIN"};
        long expectedTotal = 0;
        int expectedFiles = 0;
        for (int car = 0; car < 220; car++) {
            for (int p = 0; p < parts.length; p++) {
                long size = 1000L * (car + 1) + p * 137L;
                items.add(new EntryGroups.Item(
                        "nfsmw/CARS/CAR" + car + "/" + parts[p], size));
                expectedTotal += size;
                expectedFiles++;
            }
        }
        // One clearly biggest file, deep in a folder.
        items.add(new EntryGroups.Item("nfsmw/SOUND/music.big", 900_000_000L));
        expectedTotal += 900_000_000L;
        expectedFiles++;
        // A few top-level files.
        items.add(new EntryGroups.Item("readme.txt", 500));
        items.add(new EntryGroups.Item("nfsmw.zip.txt", 700));
        expectedTotal += 1200;
        expectedFiles += 2;
        // A folder entry itself (name ends with /) must be ignored.
        items.add(new EntryGroups.Item("nfsmw/CARS/", 0));

        EntryGroups.Model m = EntryGroups.build(items);
        check("file count = " + expectedFiles, m.fileCount == expectedFiles);
        check("total size matches", m.totalSize == expectedTotal);
        check("biggest file is the 900 MB one",
                m.biggestSize == 900_000_000L
                        && m.biggestName.equals("nfsmw/SOUND/music.big"));
        check("folder count = 222 (220 cars + SOUND + top level)",
                m.folders.size() == 222);
        check("biggest folder first (SOUND)",
                m.folders.get(0).path.equals("nfsmw/SOUND"));
        check("folders sorted by size, biggest first", isSortedBySizeDesc(m));
        EntryGroups.Folder last = m.folders.get(m.folders.size() - 1);
        check("top-level group is last and named Files",
                last.path.isEmpty() && last.displayName().equals("Files")
                        && last.count() == 2);
        EntryGroups.Folder car0 = findFolder(m, "nfsmw/CARS/CAR0");
        check("CAR0 has its 4 files with folder prefix split off",
                car0 != null && car0.count() == 4
                        && car0.files.get(0).baseName.equals("GEOMETRY.BIN")
                        && car0.files.get(0).folder.equals("nfsmw/CARS/CAR0"));

        List<EntryGroups.Item> hits = EntryGroups.search(m, "textures");
        check("search 'textures' finds one per car (220)", hits.size() == 220);
        check("search is case-insensitive",
                EntryGroups.search(m, "TEXTURES").size() == 220);
        check("search can match a folder name",
                EntryGroups.search(m, "sound").size() == 1);
        check("search with no match is empty",
                EntryGroups.search(m, "zzz-nope").isEmpty());

        // ---- Stress: 50,000 files, one folder holding 20,000 ----
        List<EntryGroups.Item> big = new ArrayList<>();
        for (int i = 0; i < 20000; i++) {
            big.add(new EntryGroups.Item("game/data/pack" + i + ".bin", 100 + i));
        }
        for (int d = 0; d < 3000; d++) {
            for (int f = 0; f < 10; f++) {
                big.add(new EntryGroups.Item("game/f" + d + "/file" + f + ".dat", 50));
            }
        }
        long t0 = System.nanoTime();
        EntryGroups.Model bm = EntryGroups.build(big);
        long buildMs = (System.nanoTime() - t0) / 1_000_000;
        check("stress: 50,000 files counted", bm.fileCount == 50000);
        check("stress: 3,001 folders", bm.folders.size() == 3001);
        EntryGroups.Folder pack = findFolder(bm, "game/data");
        check("stress: the 20,000-file folder is one group",
                pack != null && pack.count() == 20000);
        long t1 = System.nanoTime();
        List<EntryGroups.Item> bh = EntryGroups.search(bm, "pack19999");
        long searchMs = (System.nanoTime() - t1) / 1_000_000;
        check("stress: search finds the one matching file", bh.size() == 1);
        System.out.println("  build 50,000 entries: " + buildMs + " ms; search: "
                + searchMs + " ms");

        System.out.println(failures == 0 ? "ALL GROUP CHECKS PASSED"
                : failures + " GROUP CHECK(S) FAILED");
        System.exit(failures == 0 ? 0 : 1);
    }

    private static boolean isSortedBySizeDesc(EntryGroups.Model m) {
        // All folders except the last (top-level group) must descend.
        for (int i = 1; i < m.folders.size() - 1; i++) {
            if (m.folders.get(i).totalSize > m.folders.get(i - 1).totalSize) {
                return false;
            }
        }
        return true;
    }

    private static EntryGroups.Folder findFolder(EntryGroups.Model m, String path) {
        for (EntryGroups.Folder f : m.folders) {
            if (f.path.equals(path)) return f;
        }
        return null;
    }
}
