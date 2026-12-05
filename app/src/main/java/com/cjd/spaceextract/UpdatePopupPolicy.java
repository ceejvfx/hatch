package com.cjd.spaceextract;

/**
 * The pure decision behind the update popup, kept free of
 * Android calls so the desktop proof can check it.
 *
 * The popup is due when all three hold:
 *  - there is a pending update — {@link UpdateCheck#pendingUpdate}
 *    has already decided that means newer than the installed
 *    version and not skipped, and hands its version code here
 *    (0 when there is none);
 *  - that version's popup has not been shown yet on this
 *    install — the popup appears at most once per version,
 *    however it was triggered;
 *  - no extraction job is running — a job is never interrupted;
 *    the popup is offered again when the job ends or the app is
 *    next opened.
 */
final class UpdatePopupPolicy {

    private UpdatePopupPolicy() {
    }

    static boolean due(int pendingVersionCode, int shownVersionCode,
                       boolean jobRunning) {
        return pendingVersionCode > 0
                && pendingVersionCode != shownVersionCode
                && !jobRunning;
    }
}
