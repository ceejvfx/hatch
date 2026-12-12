import com.cjd.spaceextract.Friendly;

/** Desktop proof for the v0.10 friendly pass: the first-run guide
 *  shows once and never interrupts, and its text covers the
 *  low-storage technique, the original ZIP's fate, the Keep
 *  choice and offline use, in plain English with no emojis. */
public class FriendlyTestMain {
    private static void check(boolean cond, String what) {
        if (!cond) throw new AssertionError("FAILED: " + what);
        System.out.println("ok - " + what);
    }

    public static void main(String[] args) {
        check(Friendly.shouldShowGuide(false, false),
                "guide shows on first run");
        check(!Friendly.shouldShowGuide(true, false),
                "guide does not show again once seen");
        check(!Friendly.shouldShowGuide(false, true),
                "guide never interrupts a job or shared file");
        check(!Friendly.shouldShowGuide(true, true),
                "seen + busy still does not show");
        check("Choose a ZIP to open".equals(Friendly.CHOOSE_ZIP),
                "main action label is the consistent one");
        String body = Friendly.GUIDE_BODY;
        check(body.contains("almost full"), "guide names the low-space case");
        check(body.contains("shrinks the ZIP"), "guide explains shrinking");
        check(body.contains("largest file"), "guide explains space needed");
        check(body.contains("gone when"), "guide says ZIP is gone at end");
        check(body.contains("Keep the original ZIP"),
                "guide names the Keep choice");
        check(body.contains("offline"), "guide says it works offline");
        check(body.contains("Settings"), "guide says where to re-open it");
        check(body.chars().allMatch(c -> c < 0x2500),
                "guide text has no emojis or symbols");
        check("1.2 MB".equals(Friendly.formatBytes(1234567)),
                "formatBytes unchanged");
        check("game.zip".equals(Friendly.shortName("/a/b/game.zip")),
                "shortName unchanged");
        System.out.println("FriendlyTestMain: all checks passed");
    }
}
