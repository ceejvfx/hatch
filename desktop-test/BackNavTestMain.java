package com.cjd.spaceextract;

/** Desktop proof of the Back-button matrix (BackNav). */
public class BackNavTestMain {

    private static int checks;

    private static void expect(String what, BackNav.Snapshot s, int want) {
        int got = BackNav.decide(s);
        checks++;
        if (got != want) {
            throw new AssertionError(what + ": want action " + want
                    + " but got " + got);
        }
        System.out.println("ok - " + what);
    }

    private static BackNav.Snapshot base() {
        return new BackNav.Snapshot();
    }

    public static void main(String[] args) {
        // Dialogs and tutorials always close first.
        BackNav.Snapshot s = base();
        s.dialogOpen = true;
        s.status = BackNav.STATUS_RUNNING;
        expect("dialog over running job dismisses", s,
                BackNav.DISMISS_DIALOG);
        s = base();
        s.tutorialOpen = true;
        s.tab = 3;
        expect("tutorial hides before tab change", s,
                BackNav.HIDE_TUTORIAL);

        // Files tab: search, selection, biggest, folders, root.
        s = base();
        s.tab = BackNav.TAB_FILES;
        s.browseVisible = true;
        s.searchActive = true;
        s.selectMode = true;
        s.browseCanUp = true;
        expect("files search cancels first", s, BackNav.CLEAR_SEARCH);
        s.searchActive = false;
        expect("selection cancels next", s, BackNav.CANCEL_SELECTION);
        s.selectMode = false;
        s.browseMode = BackNav.BROWSE_BIGGEST;
        expect("biggest list returns to browser", s,
                BackNav.BROWSE_EXIT_BIGGEST);
        s.browseMode = 0;
        expect("folder goes up", s, BackNav.BROWSE_UP);
        s.browseCanUp = false;
        expect("browser root goes home", s, BackNav.BROWSE_TO_HOME);
        s.browseVisible = false;
        expect("permission screen goes home", s,
                BackNav.BROWSE_TO_HOME);

        // Other tabs go home first, even with a job running.
        s = base();
        s.tab = 2;
        s.status = BackNav.STATUS_RUNNING;
        expect("history tab goes home", s, BackNav.TAB_TO_HOME);
        s.tab = 3;
        expect("settings tab goes home", s, BackNav.TAB_TO_HOME);

        // Game destination flow.
        s = base();
        s.gameFlowOpen = true;
        s.hasPick = true;
        expect("game access closes to confirm", s,
                BackNav.GAME_FLOW_CLOSE);
        s.gameListOpen = true;
        s.gameListFromAccess = true;
        expect("game list returns to access choice", s,
                BackNav.GAME_LIST_TO_ACCESS);
        s.gameListFromAccess = false;
        expect("game list opened directly closes to confirm", s,
                BackNav.GAME_FLOW_CLOSE);
        s.searchActive = true;
        expect("game search cancels first", s, BackNav.CLEAR_SEARCH);
        s.searchActive = false;
        s.expandedOpen = true;
        expect("expanded game collapses", s,
                BackNav.COLLAPSE_EXPANDED);

        // Running job: never a silent exit.
        s = base();
        s.status = BackNav.STATUS_RUNNING;
        s.hasPick = true;
        expect("running job asks before leaving", s,
                BackNav.RUNNING_CONFIRM_LEAVE);

        // Result screen.
        s = base();
        s.status = BackNav.STATUS_RESULT;
        s.searchActive = true;
        expect("result search cancels first", s,
                BackNav.CLEAR_SEARCH);
        s.searchActive = false;
        s.detailsOpen = true;
        expect("result details collapse", s,
                BackNav.COLLAPSE_EXPANDED);
        s.detailsOpen = false;
        s.expandedOpen = true;
        expect("result folders collapse", s,
                BackNav.COLLAPSE_EXPANDED);
        s.expandedOpen = false;
        expect("result returns to pick screen", s,
                BackNav.RESULT_TO_PICK);

        // Confirm screen: back forgets the pick, nothing else.
        s = base();
        s.hasPick = true;
        s.searchActive = true;
        expect("inside search cancels first", s,
                BackNav.CLEAR_SEARCH);
        s.searchActive = false;
        s.expandedOpen = true;
        expect("inside folders collapse", s,
                BackNav.COLLAPSE_EXPANDED);
        s.expandedOpen = false;
        expect("confirm returns to pick screen", s,
                BackNav.CONFIRM_CLEAR_PICK);

        // Root: double-back to exit.
        s = base();
        expect("root first back only warns", s, BackNav.EXIT_TOAST);
        s.exitArmed = true;
        expect("root second back exits", s, BackNav.EXIT);

        System.out.println("BackNav: " + checks + " checks passed");
    }
}
