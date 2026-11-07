package com.pd.diskcatalog.model;

import com.pd.diskcatalog.core.FolderToCsv;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The folder tree of a catalog CSV written by {@link FolderToCsv}, or of the comparison of two
 * such catalogs. Folders exist only as the parents of files: an empty folder is not in a catalog.
 */
public final class CatalogTree {

    private final FolderNode root;
    private final boolean comparison;
    private final String firstName;
    private final String secondName;
    private final List<FileEntry> allFiles = new ArrayList<>();
    private ModifiedCriterion criterion;
    private int fallbackCount;
    private int unreadableCount;
    private final List<String> warnings = new ArrayList<>();
    private CatalogSource firstSource;
    private CatalogSource secondSource;
    private String firstBase = "";
    private String secondBase = "";

    private CatalogTree(String rootName, boolean comparison, String firstName, String secondName) {
        this.root = new FolderNode(rootName, null);
        this.comparison = comparison;
        this.firstName = firstName;
        this.secondName = secondName;
    }

    // ---------------------------------------------------------------- building

    /** Reads a catalog CSV. Throws {@link FolderToCsv.NotAListingException} if it is not one. */
    public static CatalogTree load(Path csv) throws IOException {
        FolderToCsv.Listing listing = FolderToCsv.readListing(csv);
        String name = csv.getFileName().toString();
        CatalogTree tree = of(name, listing.rows());
        if (listing.cutShort()) tree.warnings.add(name + ": the last line is cut short (an interrupted run?) and is left out");
        return tree;
    }

    /** Reads two catalog CSVs and compares them as a whole. */
    public static CatalogTree compare(Path first, Path second, ModifiedCriterion criterion) throws IOException {
        return compare(CatalogSource.load(first), "", CatalogSource.load(second), "", criterion);
    }

    /**
     * Compares the files below firstBase in the first catalog with those below secondBase in the
     * second; everything outside the base folders is ignored, and paths are compared relative to
     * them. An empty base is the whole catalog. A base is matched exactly, or else ignoring case.
     *
     * @throws IllegalArgumentException if a base folder is not in its catalog
     */
    public static CatalogTree compare(CatalogSource first, String firstBase, CatalogSource second, String secondBase,
                                      ModifiedCriterion criterion) {
        String baseA = normalizeBase(firstBase);
        String baseB = normalizeBase(secondBase);
        Under a = under(first, baseA);
        Under b = under(second, baseB);
        CatalogTree tree = compare(label(first.name(), a.base()), a.rows(), label(second.name(), b.base()), b.rows(),
                criterion, first.name(), second.name());
        tree.firstSource = first;
        tree.secondSource = second;
        tree.firstBase = a.base();
        tree.secondBase = b.base();
        tree.warnings.addAll(first.warnings());
        tree.warnings.addAll(second.warnings());
        return tree;
    }

    /** This comparison again, with other base folders and the same criterion. */
    public CatalogTree rebase(String firstBase, String secondBase) {
        if (firstSource == null) throw new IllegalStateException("not a comparison of catalog sources");
        CatalogTree tree = compare(firstSource, firstBase, secondSource, secondBase, criterion);
        tree.warnings.clear(); // already shown when the catalogs were loaded
        return tree;
    }

    /** "Photos/2024" for "/Photos/2024/", "\Photos\2024" or " Photos/2024 "; "" for the whole catalog. */
    public static String normalizeBase(String base) {
        if (base == null) return "";
        String b = base.trim().replace('\\', '/');
        while (b.startsWith("/")) b = b.substring(1);
        while (b.endsWith("/")) b = b.substring(0, b.length() - 1);
        return b;
    }

    /** "photos.csv" for the whole catalog, "photos.csv:/2024" for a base folder. */
    private static String label(String name, String base) {
        return base.isEmpty() ? name : name + ":/" + base;
    }

    /** The rows below a base folder with paths relative to it, and the base as found in the catalog. */
    private record Under(String base, List<String[]> rows) {
    }

    private static Under under(CatalogSource source, String base) {
        if (base.isEmpty()) return new Under(base, source.rows());
        List<String[]> rows = filter(source.rows(), base, false);
        if (!rows.isEmpty()) return new Under(base, rows);
        for (String[] row : source.rows()) {
            if (!isBlank(row) && isUnder(row[0], base, true)) {
                // Use the catalog's spelling, so that only one of two folders differing in case is taken.
                String found = row[0].substring(0, base.length());
                return new Under(found, filter(source.rows(), found, false));
            }
        }
        throw new IllegalArgumentException("The folder /" + base + " is not in the catalog " + source.name() + ".");
    }

    private static List<String[]> filter(List<String[]> rows, String base, boolean ignoreCase) {
        List<String[]> list = new ArrayList<>();
        int cut = base.length() + 1;
        for (String[] row : rows) {
            if (isBlank(row) || !isUnder(row[0], base, ignoreCase)) continue;
            String[] copy = row.clone();
            copy[0] = row[0].substring(cut);
            list.add(copy);
        }
        return list;
    }

    private static boolean isUnder(String path, String base, boolean ignoreCase) {
        return path.length() > base.length() + 1 && path.charAt(base.length()) == '/'
                && path.regionMatches(ignoreCase, 0, base, 0, base.length());
    }

    /** The folders of a catalog with their file counts and sizes, without file entries. */
    static CatalogTree foldersOf(String name, List<String[]> rows) {
        CatalogTree tree = new CatalogTree(name, false, name, null);
        for (String[] row : rows) {
            if (isBlank(row)) continue;
            String[] parts = row[0].split("/");
            FolderNode folder = tree.root;
            for (int i = 0; i < parts.length - 1; i++) {
                if (parts[i].isEmpty() || parts[i].equals(".")) continue;
                folder = folder.getOrCreateFolder(parts[i]);
            }
            folder.countFile(info(row).sizeOrZero());
        }
        tree.root.recompute();
        return tree;
    }

    /** The tree of one catalog's data rows (without the header). */
    public static CatalogTree of(String name, List<String[]> rows) {
        CatalogTree tree = new CatalogTree(name, false, name, null);
        Map<String, FileEntry> byPath = new HashMap<>();
        for (String[] row : rows) {
            if (isBlank(row)) continue;
            FileEntry e = byPath.get(row[0]);
            if (e != null) {
                tree.warnings.add("Path listed twice, the last row is used: " + row[0]);
            } else {
                e = tree.entryFor(row[0], row);
                if (e == null) continue;
                byPath.put(row[0], e);
                tree.allFiles.add(e);
            }
            e.setFirst(info(row));
        }
        for (FileEntry e : tree.allFiles) if (!e.first().isReadable()) tree.unreadableCount++;
        tree.root.recompute();
        return tree;
    }

    /** The comparison of two catalogs' data rows (without the headers), as a whole. */
    public static CatalogTree compare(String firstName, List<String[]> first, String secondName, List<String[]> second,
                                      ModifiedCriterion criterion) {
        return compare(CatalogSource.of(firstName, first), "", CatalogSource.of(secondName, second), "", criterion);
    }

    private static CatalogTree compare(String firstLabel, List<String[]> first, String secondLabel,
                                       List<String[]> second, ModifiedCriterion criterion,
                                       String firstName, String secondName) {
        CatalogTree tree = new CatalogTree(firstLabel + " ↔ " + secondLabel, true, firstName, secondName);
        Map<String, FileEntry> byPath = new HashMap<>();
        for (String[] row : first) {
            if (isBlank(row)) continue;
            FileEntry e = byPath.get(row[0]);
            if (e == null) {
                e = tree.entryFor(row[0], row);
                if (e == null) continue;
                byPath.put(row[0], e);
                tree.allFiles.add(e);
            }
            e.setFirst(info(row));
        }
        for (String[] row : second) {
            if (isBlank(row)) continue;
            FileEntry e = byPath.get(row[0]);
            if (e == null) {
                e = tree.entryFor(row[0], row);
                if (e == null) continue;
                byPath.put(row[0], e);
                tree.allFiles.add(e);
            }
            e.setSecond(info(row));
        }
        for (FileEntry e : tree.allFiles) if (!e.current().isReadable()) tree.unreadableCount++;
        tree.setCriterion(criterion);
        return tree;
    }

    /** Re-classifies every file present in both catalogs and updates the folder totals. */
    public void setCriterion(ModifiedCriterion criterion) {
        if (!comparison) throw new IllegalStateException("not a comparison");
        this.criterion = criterion;
        fallbackCount = 0;
        for (FileEntry e : allFiles) {
            if (e.first() == null) {
                e.setStatus(DiffStatus.ADDED);
            } else if (e.second() == null) {
                e.setStatus(DiffStatus.REMOVED);
            } else {
                if (criterion.fallsBack(e.first(), e.second())) fallbackCount++;
                e.setStatus(criterion.compare(e.first(), e.second()));
            }
        }
        root.recompute();
    }

    private static boolean isBlank(String[] row) {
        return row.length == 0 || row[0].isEmpty();
    }

    /** The column, or "" for a row cut short. */
    private static String col(String[] row, int i) {
        return i < row.length ? row[i] : "";
    }

    private static FileInfo info(String[] row) {
        return FileInfo.of(col(row, 3), col(row, 4), col(row, 5));
    }

    /** The entry of path, created with its folders if needed; null for a path with no file name. */
    private FileEntry entryFor(String path, String[] row) {
        String[] parts = path.split("/");
        FolderNode folder = root;
        int last = parts.length - 1;
        while (last >= 0 && parts[last].isEmpty()) last--;
        if (last < 0) return null;
        for (int i = 0; i < last; i++) {
            if (parts[i].isEmpty() || parts[i].equals(".")) continue;
            folder = folder.getOrCreateFolder(parts[i]);
        }
        String name = parts[last];
        String extension;
        if (row.length > 2) {
            extension = row[2];
        } else {
            int dot = name.lastIndexOf('.');
            extension = dot <= 0 ? "" : name.substring(dot + 1);
        }
        FileEntry e = new FileEntry(path, name, extension, folder);
        folder.addFile(e);
        return e;
    }

    // ---------------------------------------------------------------- access

    public FolderNode root() {
        return root;
    }

    /** Whether this is the comparison of two catalogs. */
    public boolean isComparison() {
        return comparison;
    }

    /** The catalog's file name, or the first catalog's in a comparison. */
    public String firstName() {
        return firstName;
    }

    /** The second catalog's file name in a comparison, else null. */
    public String secondName() {
        return secondName;
    }

    /** The base folder of the first catalog in a comparison ('/'-separated, no leading '/'); "" for all of it. */
    public String firstBase() {
        return firstBase;
    }

    /** The base folder of the second catalog in a comparison; "" for all of it. */
    public String secondBase() {
        return secondBase;
    }

    /** The first catalog's rows in a comparison, else null. */
    public CatalogSource firstSource() {
        return firstSource;
    }

    /** The second catalog's rows in a comparison, else null. */
    public CatalogSource secondSource() {
        return secondSource;
    }

    /** The criterion of a comparison, else null. */
    public ModifiedCriterion criterion() {
        return criterion;
    }

    /** Files of both catalogs compared by size and time because a hash was missing (HASH criterion only). */
    public int fallbackCount() {
        return fallbackCount;
    }

    /** Rows of files that could not be read when the catalog was made (no size or modified time). */
    public int unreadableCount() {
        return unreadableCount;
    }

    /** The files that could not be read when the catalog was made (no size or modified time), in catalog order. */
    public List<FileEntry> unreadableFiles() {
        List<FileEntry> list = new ArrayList<>();
        for (FileEntry e : allFiles) if (!e.current().isReadable()) list.add(e);
        return list;
    }

    /** Every file, in catalog order (the first catalog's, then the files added in the second). */
    public List<FileEntry> files() {
        return allFiles;
    }

    /** Problems found while reading, for the status bar. */
    public List<String> warnings() {
        return warnings;
    }

    /** The folder at a '/'-separated path, or null. */
    public FolderNode folderAt(String path) {
        FolderNode node = root;
        if (path == null || path.isEmpty()) return node;
        for (String part : path.split("/")) {
            if (part.isEmpty()) continue;
            node = node.folder(part);
            if (node == null) return null;
        }
        return node;
    }
}
