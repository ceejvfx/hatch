package com.cjd.spaceextract;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Finds the game folders under Android/obb and Android/data
 * through a PrivBackend, and measures them. Pure Java (the
 * backend does all the touching), so the desktop tests drive it
 * through the same fake-root harness as the pack proofs.
 */
public final class GameFolders {

    public static final class GameRef {
        public final String pkg;
        public final boolean hasObb;
        public final boolean hasData;
        public final String obbPath;  // absolute, or null
        public final String dataPath; // absolute, or null

        GameRef(String pkg, boolean hasObb, boolean hasData,
                String obbPath, String dataPath) {
            this.pkg = pkg;
            this.hasObb = hasObb;
            this.hasData = hasData;
            this.obbPath = obbPath;
            this.dataPath = dataPath;
        }
    }

    private GameFolders() {
    }

    /**
     * Every package that has a folder in Android/obb, Android/data,
     * or both, under the given storage root (an absolute path like
     * "/storage/emulated/0"). Sorted by package name; the UI
     * re-sorts by size once sizes are known.
     */
    public static List<GameRef> gather(PrivBackend backend, String storageRoot)
            throws IOException {
        List<String> obbPkgs = childDirs(backend, storageRoot + "/Android/obb");
        List<String> dataPkgs = childDirs(backend, storageRoot + "/Android/data");
        List<String> all = new ArrayList<>(obbPkgs);
        for (String p : dataPkgs) {
            if (!all.contains(p)) all.add(p);
        }
        Collections.sort(all);
        List<GameRef> out = new ArrayList<>();
        for (String pkg : all) {
            boolean obb = obbPkgs.contains(pkg);
            boolean data = dataPkgs.contains(pkg);
            out.add(new GameRef(pkg, obb, data,
                    obb ? storageRoot + "/Android/obb/" + pkg : null,
                    data ? storageRoot + "/Android/data/" + pkg : null));
        }
        return out;
    }

    private static List<String> childDirs(PrivBackend backend, String dir)
            throws IOException {
        List<String> names = new ArrayList<>();
        List<PrivProtocol.Node> nodes;
        try {
            nodes = backend.list(dir);
        } catch (IOException e) {
            return names; // folder missing or unreadable: no games there
        }
        for (PrivProtocol.Node n : nodes) {
            if (n.directory) names.add(n.name);
        }
        return names;
    }

    /** Total size of a folder tree, counted through the backend. */
    public static long folderSize(PrivBackend backend, String path) throws IOException {
        long total = 0;
        List<PrivProtocol.Node> nodes = backend.list(path);
        for (PrivProtocol.Node n : nodes) {
            String child = path + "/" + n.name;
            if (n.directory) {
                total += folderSize(backend, child);
            } else {
                total += Math.max(0, n.size);
            }
        }
        return total;
    }
}
