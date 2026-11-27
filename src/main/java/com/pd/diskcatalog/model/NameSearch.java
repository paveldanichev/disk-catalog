package com.pd.diskcatalog.model;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Finds the files and folders of a catalog whose name matches a text or a regular expression.
 * The name matches when the text (or the expression) is found anywhere in it, like Notepad++'s
 * Find. In a comparison only what the shown changes let through is searched, so every hit can
 * be shown in the explorer.
 */
public final class NameSearch {

    /** A search never returns more hits than this, so that a search for "e" stays usable. */
    public static final int MAX_HITS = 100_000;

    private NameSearch() {
    }

    /** A file or a folder whose name matched, with where the match is in the name. */
    public record Hit(FolderNode folder, FileEntry file, int start, int end) {

        public boolean isFolder() {
            return folder != null;
        }

        public String name() {
            return folder != null ? folder.name() : file.name();
        }

        /** The path relative to the catalog root, '/'-separated. */
        public String path() {
            return folder != null ? folder.path() : file.path();
        }
    }

    /** The hits in tree order, and how many there are of each kind. */
    public record Result(List<Hit> hits, int folders, int files, boolean truncated) {

        public int count() {
            return hits.size();
        }
    }

    /**
     * The pattern for a text: the text itself, or a regular expression when regex is set.
     *
     * @throws PatternSyntaxException when regex is set and the text is not a valid expression
     */
    public static Pattern pattern(String text, boolean ignoreCase, boolean regex) {
        int flags = ignoreCase ? Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE : 0;
        return Pattern.compile(regex ? text : Pattern.quote(text), flags);
    }

    /** Searches every folder below root (not root itself) and every file. */
    public static Result find(FolderNode root, Set<DiffStatus> shown, Pattern pattern) {
        return find(root, shown, pattern, MAX_HITS);
    }

    /**
     * Searches the folders below root (not root itself, which is named after the catalog) and
     * their files: each folder, then its files, then its sub-folders. Only what is visible for
     * shown is searched (everything when shown is null). Stops after limit hits.
     */
    public static Result find(FolderNode root, Set<DiffStatus> shown, Pattern pattern, int limit) {
        List<Hit> hits = new ArrayList<>();
        int[] counts = new int[2];
        boolean complete = walk(root, shown, pattern.matcher(""), limit, hits, counts, true);
        return new Result(hits, counts[0], counts[1], !complete);
    }

    /** Adds the hits of folder and below; false when the limit was reached. */
    private static boolean walk(FolderNode folder, Set<DiffStatus> shown, Matcher m, int limit, List<Hit> hits,
                                int[] counts, boolean isRoot) {
        if (!isRoot && m.reset(folder.name()).find()) {
            if (hits.size() >= limit) return false;
            hits.add(new Hit(folder, null, m.start(), m.end()));
            counts[0]++;
        }
        for (FileEntry f : folder.visibleFiles(shown)) {
            if (m.reset(f.name()).find()) {
                if (hits.size() >= limit) return false;
                hits.add(new Hit(null, f, m.start(), m.end()));
                counts[1]++;
            }
        }
        for (FolderNode sub : folder.visibleFolders(shown)) {
            if (!walk(sub, shown, m, limit, hits, counts, false)) return false;
        }
        return true;
    }
}
