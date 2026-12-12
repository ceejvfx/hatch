package com.cjd.spaceextract;

/**
 * The phone Back button's route through Hatch, as one pure
 * decision: MainActivity snapshots what is on screen, this
 * class says what one Back press should do, and MainActivity
 * carries it out. Keeping the decision free of Android views
 * lets the desktop proofs walk the whole back matrix.
 *
 * The rule, top to bottom: a dialog or tutorial closes first;
 * then search and selection modes cancel; then the current
 * screen steps back to the screen before it (folder up, game
 * list to access choice, confirm to the pick screen, result
 * to the pick screen); a non-home tab goes home first; a
 * running job is never killed or silently left — Back asks;
 * and only the home root can exit, on a second press.
 * Back never touches the picked ZIP itself: leaving the
 * confirm screen only forgets the pick.
 */
final class BackNav {

    static final int DISMISS_DIALOG = 1;
    static final int HIDE_TUTORIAL = 2;
    static final int CLEAR_SEARCH = 3;
    static final int CANCEL_SELECTION = 4;
    static final int COLLAPSE_EXPANDED = 5;
    static final int BROWSE_EXIT_BIGGEST = 6;
    static final int BROWSE_UP = 7;
    static final int BROWSE_TO_HOME = 8;
    static final int TAB_TO_HOME = 9;
    static final int GAME_LIST_TO_ACCESS = 10;
    static final int GAME_FLOW_CLOSE = 11;
    static final int RUNNING_CONFIRM_LEAVE = 12;
    static final int RESULT_TO_PICK = 13;
    static final int CONFIRM_CLEAR_PICK = 14;
    static final int EXIT_TOAST = 15;
    static final int EXIT = 16;

    // Tabs, matching MainActivity's TAB_* values.
    static final int TAB_HOME = 0;
    static final int TAB_FILES = 1;

    // Browser modes, matching MainActivity's BROWSE_* values.
    static final int BROWSE_BIGGEST = 1;

    // Job status, simplified for the decision.
    static final int STATUS_IDLE = 0;    // idle or paused
    static final int STATUS_RUNNING = 1;
    static final int STATUS_RESULT = 2;  // done or failed

    /** What is on screen right now, in plain fields. */
    static final class Snapshot {
        boolean dialogOpen;
        boolean tutorialOpen;
        int tab = TAB_HOME;
        boolean browseVisible;
        int browseMode;
        boolean browseCanUp;
        boolean searchActive;
        boolean selectMode;
        boolean expandedOpen;
        boolean detailsOpen;
        boolean gameFlowOpen;
        boolean gameListOpen;
        boolean gameListFromAccess;
        boolean hasPick;
        int status = STATUS_IDLE;
        boolean exitArmed;
    }

    private BackNav() {
    }

    static int decide(Snapshot s) {
        if (s.dialogOpen) return DISMISS_DIALOG;
        if (s.tutorialOpen) return HIDE_TUTORIAL;

        if (s.tab == TAB_FILES) {
            if (s.browseVisible) {
                if (s.searchActive) return CLEAR_SEARCH;
                if (s.selectMode) return CANCEL_SELECTION;
                if (s.browseMode == BROWSE_BIGGEST) {
                    return BROWSE_EXIT_BIGGEST;
                }
                if (s.browseCanUp) return BROWSE_UP;
            }
            // Browser root, folder-pick entry folder, or the
            // permission screen: back to Home (the confirm
            // screen when a folder was being chosen).
            return BROWSE_TO_HOME;
        }
        if (s.tab != TAB_HOME) return TAB_TO_HOME;

        if (s.gameFlowOpen) {
            if (s.gameListOpen) {
                if (s.searchActive) return CLEAR_SEARCH;
                if (s.expandedOpen) return COLLAPSE_EXPANDED;
                return s.gameListFromAccess
                        ? GAME_LIST_TO_ACCESS : GAME_FLOW_CLOSE;
            }
            return GAME_FLOW_CLOSE;
        }

        if (s.status == STATUS_RUNNING) return RUNNING_CONFIRM_LEAVE;

        if (s.status == STATUS_RESULT) {
            if (s.searchActive) return CLEAR_SEARCH;
            if (s.expandedOpen || s.detailsOpen) {
                return COLLAPSE_EXPANDED;
            }
            return RESULT_TO_PICK;
        }

        if (s.hasPick) {
            if (s.searchActive) return CLEAR_SEARCH;
            if (s.expandedOpen) return COLLAPSE_EXPANDED;
            return CONFIRM_CLEAR_PICK;
        }

        return s.exitArmed ? EXIT : EXIT_TOAST;
    }
}
