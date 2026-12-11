package com.cjd.spaceextract;

/**
 * Desktop proof for the update popup decision
 * (UpdatePopupPolicy): the popup is due only for a pending
 * update whose version has not had its popup yet, and never
 * while a job is running. "Pending" itself — newer than the
 * installed version and not skipped — is decided by
 * UpdateCheck on the phone; this checks the pure truth table
 * the activity applies on top of it.
 */
public class UpdateTestMain {

    private static int failures = 0;

    private static void check(String label, boolean actual, boolean expected) {
        if (actual == expected) {
            System.out.println("PASS " + label);
        } else {
            failures++;
            System.out.println("FAIL " + label + " — expected " + expected
                    + " but got " + actual);
        }
    }

    public static void main(String[] args) {
        check("new version, never shown, no job -> popup",
                UpdatePopupPolicy.due(3, 0, false), true);
        check("same version already shown -> no second popup",
                UpdatePopupPolicy.due(3, 3, false), false);
        check("new version while a job runs -> held back",
                UpdatePopupPolicy.due(3, 0, true), false);
        check("nothing pending -> no popup",
                UpdatePopupPolicy.due(0, 0, false), false);
        check("nothing pending while a job runs -> no popup",
                UpdatePopupPolicy.due(0, 0, true), false);
        check("a still newer version pops again",
                UpdatePopupPolicy.due(4, 3, false), true);
        check("already shown and a job runs -> no popup",
                UpdatePopupPolicy.due(3, 3, true), false);

        if (failures > 0) {
            System.out.println("UPDATE TEST RESULT: FAIL (" + failures + ")");
            System.exit(1);
        }
        System.out.println("UPDATE TEST RESULT: PASS");
    }
}
