import com.cjd.spaceextract.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;

/** Password ZIP proofs: ZipCrypto + WinZip AES-128/256, wrong
 *  password leaves the archive untouched, correct password
 *  shrink-extracts to zero with contents intact. */
public class PasswordTestMain {
    static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
        System.out.println("ok - " + msg);
    }

    public static void main(String[] args) throws Exception {
        Path fixtures = Paths.get(args[0]);
        Path run = Paths.get(args[1]);
        Files.createDirectories(run);
        char[] pw = "hatch-test-123".toCharArray();
        for (String name : new String[]{"zipcrypto.zip", "aes256.zip", "aes128_stored.zip"}) {
            Path src = fixtures.resolve(name);
            // Wrong password: refused in preflight, archive untouched.
            Path wrong = run.resolve("wrong-" + name);
            Files.copy(src, wrong, StandardCopyOption.REPLACE_EXISTING);
            long sizeBefore = Files.size(wrong);
            RafArchiveFile raf = new RafArchiveFile(wrong.toFile());
            List<SpaceExtractor.EntryInfo> entries =
                    SpaceExtractor.readCentralDirectory(raf);
            check(SpaceExtractor.anyEncrypted(entries), name + " seen as encrypted");
            check(!SpaceExtractor.verifyPassword(raf, entries, "nope".toCharArray()),
                    name + " wrong password rejected");
            check(SpaceExtractor.verifyPassword(raf, entries, pw),
                    name + " right password accepted");
            SpaceExtractor ex = new SpaceExtractor();
            ex.setPassword("nope".toCharArray());
            boolean refused = false;
            try {
                ex.extract(raf, entries,
                        new FileOutputSink(run.resolve("wrong-out").toFile()),
                        null, false);
            } catch (IOException e) {
                refused = e.getMessage().contains("password");
            }
            raf.close();
            check(refused, name + " wrong-password extraction refused");
            check(Files.size(wrong) == sizeBefore,
                    name + " untouched after wrong password");

            // Right password: shrink-extract, contents exact.
            Path work = run.resolve("work-" + name);
            Files.copy(src, work, StandardCopyOption.REPLACE_EXISTING);
            Path out = run.resolve("out-" + name);
            RafArchiveFile raf2 = new RafArchiveFile(work.toFile());
            List<SpaceExtractor.EntryInfo> entries2 =
                    SpaceExtractor.readCentralDirectory(raf2);
            SpaceExtractor ex2 = new SpaceExtractor();
            ex2.setPassword(pw);
            SpaceExtractor.Result r = ex2.extract(raf2, entries2,
                    new FileOutputSink(out.toFile()), null, false);
            raf2.close();
            check(r.success, name + " extracted");
            check(Files.size(work) == 0, name + " shrunk to zero");
            String hello = new String(Files.readAllBytes(out.resolve("hello.txt")));
            check(hello.startsWith("Hello from a password ZIP."),
                    name + " hello.txt contents");
            byte[] data = Files.readAllBytes(out.resolve("folder/data.bin"));
            check(data.length == 5120 && data[255] == (byte) 255 && data[256] == 0,
                    name + " data.bin contents");
        }
        System.out.println("PASSWORD PROOFS PASSED");
    }
}
