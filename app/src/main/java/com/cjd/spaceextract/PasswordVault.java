package com.cjd.spaceextract;

/**
 * The ZIP password for the current job, held ONLY in memory.
 * It is never written to disk, preferences, the saved job, the
 * queue, or an Intent. If the process dies or the job is resumed
 * later, the user is simply asked again.
 */
final class PasswordVault {
    private static char[] password;

    private PasswordVault() { }

    static synchronized void set(char[] pw) {
        clear();
        password = pw == null ? null : pw.clone();
    }

    static synchronized char[] get() {
        return password == null ? null : password.clone();
    }

    static synchronized boolean has() {
        return password != null && password.length > 0;
    }

    static synchronized void clear() {
        if (password != null) {
            java.util.Arrays.fill(password, '\0');
            password = null;
        }
    }
}
