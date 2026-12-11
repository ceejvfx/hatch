package com.cjd.spaceextract;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Groups a flat archive file list by folder, so the screens can show
 * a short summary plus collapsible folders instead of one endless
 * list of full paths (a game ZIP can hold tens of thousands of files).
 *
 * Pure Java with no Android classes, so the grouping can be tested
 * on the desktop like the extractor core.
 *
 * The model is built once from the archive's table of contents:
 * folders are sorted by total size, biggest first; files that sit at
 * the top level of the archive form a last group of their own.
 */
public class EntryGroups {

    /** One file inside the archive. */
    public static class Item {
        public final String name;     // full path inside the archive
        public final String baseName; // name without the folder part
        public final String folder;   // folder part ("" = top level)
        public final long size;

        public Item(String name, long size) {
            this.name = name;
            this.size = size;
            String clean = name.replace('\\', '/');
            while (clean.startsWith("/")) clean = clean.substring(1);
            if (clean.endsWith("/")) {
                // A folder entry itself, not a file: leave baseName
                // empty so build() skips it.
                this.folder = clean.substring(0, clean.length() - 1);
                this.baseName = "";
                return;
            }
            int slash = clean.lastIndexOf('/');
            if (slash >= 0) {
                this.folder = clean.substring(0, slash);
                this.baseName = clean.substring(slash + 1);
            } else {
                this.folder = "";
                this.baseName = clean;
            }
        }
    }

    /** All files that share one folder inside the archive. */
    public static class Folder {
        public final String path; // "" = files at the top level
        public final List<Item> files = new ArrayList<>();
        public long totalSize;

        Folder(String path) {
            this.path = path;
        }

        public int count() {
            return files.size();
        }

        /** Row title: the folder path, or "Files" for the top level. */
        public String displayName() {
            return path.isEmpty() ? "Files" : path;
        }
    }

    /** The grouped list plus the summary numbers for its header. */
    public static class Model {
        public final List<Folder> folders = new ArrayList<>();
        public int fileCount;
        public long totalSize;
        public String biggestName = "";
        public long biggestSize = -1;
    }

    public static Model build(List<Item> items) {
        Model model = new Model();
        Map<String, Folder> byPath = new LinkedHashMap<>();
        for (Item item : items) {
            if (item.baseName.isEmpty()) continue; // a folder entry itself
            Folder folder = byPath.get(item.folder);
            if (folder == null) {
                folder = new Folder(item.folder);
                byPath.put(item.folder, folder);
            }
            folder.files.add(item);
            folder.totalSize += item.size;
            model.fileCount++;
            model.totalSize += item.size;
            if (item.size > model.biggestSize) {
                model.biggestSize = item.size;
                model.biggestName = item.name;
            }
        }
        Folder topLevel = byPath.remove("");
        List<Folder> sorted = new ArrayList<>(byPath.values());
        sorted.sort((a, b) -> Long.compare(b.totalSize, a.totalSize));
        model.folders.addAll(sorted);
        if (topLevel != null) model.folders.add(topLevel); // always last
        return model;
    }

    /**
     * Files whose name (or folder) contains the search text, in the
     * order they appear in the grouped model. Matching is
     * case-insensitive; an empty query returns an empty list.
     */
    public static List<Item> search(Model model, String query) {
        List<Item> out = new ArrayList<>();
        if (model == null || query == null) return out;
        String q = query.trim().toLowerCase(Locale.US);
        if (q.isEmpty()) return out;
        for (Folder folder : model.folders) {
            for (Item item : folder.files) {
                if (item.name.toLowerCase(Locale.US).contains(q)) {
                    out.add(item);
                }
            }
        }
        return out;
    }
}
