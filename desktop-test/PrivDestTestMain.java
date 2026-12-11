package com.cjd.spaceextract;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.List;

/**
 * Desktop proof for item 1 (extract into game folders):
 *
 *   - a real helper subprocess (RootHelperMain, the exact class the
 *     root mode starts through `su` on a phone) is driven through
 *     RootBackend -> PrivClient -> PrivProtocol -> PrivServer,
 *     using a fake `su` script that answers `id` as root and
 *     launches the helper with a plain JVM;
 *   - GameFolders.gather finds a fake game under Android/obb;
 *   - a ZIP is shrink-extracted through PrivOutputSink into that
 *     game's OBB folder: every file lands there SHA-256 identical
 *     to a plain extraction, and the SOURCE archive still shrinks
 *     to zero (the destination being privileged changes nothing
 *     about the source side);
 *   - the corrupt ZIP stops at its damaged file through the same
 *     sink, and the archive is not truncated past it.
 *
 * Usage: PrivDestTestMain <workDir> <classPath> <goodZip> <corruptZip>
 */
public class PrivDestTestMain {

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

    private static void deleteTree(File f) {
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null) for (File k : kids) deleteTree(k);
        }
        f.delete();
    }

    private static SpaceExtractor.Result extractAll(File zip, OutputSink sink)
            throws Exception {
        RafArchiveFile raf = new RafArchiveFile(zip);
        List<SpaceExtractor.EntryInfo> entries =
                SpaceExtractor.readCentralDirectory(raf);
        return new SpaceExtractor().extract(raf, entries, sink, null, false);
    }

    public static void main(String[] args) throws Exception {
        File work = new File(args[0]);
        String classPath = args[1];
        File goodZipSrc = new File(args[2]);
        File corruptZipSrc = new File(args[3]);
        deleteTree(work);
        File phone = new File(work, "phone");
        File obbGame = new File(phone, "Android/obb/com.test.game");
        obbGame.mkdirs();
        new File(phone, "Android/data/com.test.game/files").mkdirs();

        // A fake `su`: answers `id` as root, and "starts" the helper
        // by running it with a plain JVM.
        File fakeSu = new File(work, "fakesu.sh");
        String script = "#!/bin/sh\n"
                + "if [ \"$2\" = \"id\" ]; then\n"
                + "  echo \"uid=0(root) gid=0(root) groups=0(root)\"\n"
                + "  exit 0\n"
                + "fi\n"
                + "exec java -cp '" + classPath
                + "' com.cjd.spaceextract.RootHelperMain\n";
        Files.write(fakeSu.toPath(), script.getBytes("UTF-8"));
        fakeSu.setExecutable(true);
        String[] launcher = {fakeSu.getAbsolutePath(), "-c"};

        System.out.println("### Root detection (fake su)");
        check(RootBackend.detectRoot(launcher, 15), "detectRoot sees uid=0");

        RootBackend backend = new RootBackend("ignored.apk", launcher);
        String storageRoot = phone.getAbsolutePath();

        System.out.println("### Game discovery through the backend");
        List<GameFolders.GameRef> games = GameFolders.gather(backend, storageRoot);
        check(games.size() == 1 && games.get(0).pkg.equals("com.test.game")
                        && games.get(0).hasObb && games.get(0).hasData,
                "gather finds the game with both folders");
        check(GameFolders.folderSize(backend, obbGame.getAbsolutePath()) == 0,
                "folderSize works through the backend");

        System.out.println("### Shrink-extract INTO the game folder");
        File zip = new File(work, "work.zip");
        Files.copy(goodZipSrc.toPath(), zip.toPath(),
                StandardCopyOption.REPLACE_EXISTING);
        File plainDest = new File(work, "plain");
        SpaceExtractor.Result plain = extractAll(zip, new FileOutputSink(plainDest));
        check(plain.success, "plain reference extraction succeeds");
        // The reference run consumed that copy; use a fresh one for
        // the privileged run.
        Files.copy(goodZipSrc.toPath(), zip.toPath(),
                StandardCopyOption.REPLACE_EXISTING);
        SpaceExtractor.Result priv = extractAll(zip,
                new PrivOutputSink(backend, obbGame.getAbsolutePath()));
        check(priv.success, "privileged extraction succeeds");
        check(zip.length() == 0,
                "source archive still shrank to zero (got " + zip.length() + ")");
        boolean identical = true;
        for (SpaceExtractor.EntryResult er : plain.entries) {
            if (!er.ok || er.name.endsWith("/")) continue;
            File a = new File(plainDest, er.name);
            File b = new File(obbGame, er.name);
            if (!b.isFile() || !sha256(a).equals(sha256(b))) identical = false;
        }
        check(identical, "every file in the game folder is SHA-256 identical");

        System.out.println("### CRC stop-rule through the privileged sink");
        File czip = new File(work, "corrupt.zip");
        Files.copy(corruptZipSrc.toPath(), czip.toPath(),
                StandardCopyOption.REPLACE_EXISTING);
        long startLen = czip.length();
        File obb2 = new File(phone, "Android/obb/com.test.two");
        obb2.mkdirs();
        SpaceExtractor.Result stopped = extractAll(czip,
                new PrivOutputSink(backend, obb2.getAbsolutePath()));
        check(!stopped.success, "damaged ZIP stops through the backend too");
        check(czip.length() > 0 && czip.length() < startLen,
                "archive truncated only up to the damaged file ("
                        + czip.length() + " of " + startLen + " bytes left)");
        check(new File(obb2, "big_file.bin").isFile(),
                "files before the damaged one are in the game folder");
        check(!new File(obb2, "data/stored_blob.bin").exists(),
                "the damaged file itself was not left behind");

        backend.close();
        System.out.println();
        System.out.println(failures == 0 ? "PRIV DEST TEST RESULT: PASS"
                : "PRIV DEST TEST RESULT: FAIL (" + failures + ")");
        System.exit(failures == 0 ? 0 : 1);
    }
}
