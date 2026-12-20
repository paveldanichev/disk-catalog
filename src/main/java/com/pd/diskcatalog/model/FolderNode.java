package com.pd.diskcatalog.model;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;

/**
 * A folder of a catalog: its sub-folders, its files, and totals over everything below it. In a
 * comparison the totals are also kept per {@link DiffStatus}, so that what is visible for any set
 * of shown statuses can be answered without walking the tree again.
 */
public final class FolderNode {

    /** Case-insensitive like Explorer, with names that differ only in case still kept apart. */
    public static final Comparator<String> NAME_ORDER =
            String.CASE_INSENSITIVE_ORDER.thenComparing(Comparator.naturalOrder());

    private static final int STATUSES = DiffStatus.values().length;

    private final String name;
    private final FolderNode parent;
    private final String path;
    private final TreeMap<String, FolderNode> folders = new TreeMap<>(NAME_ORDER);
    private final List<FileEntry> files = new ArrayList<>();

    private long totalSize;
    private int totalFiles;
    private int totalFolders;
    private final int[] filesByStatus = new int[STATUSES];
    private final long[] sizeByStatus = new long[STATUSES];
    /** Bytes per status on each side of a comparison (a removed file has no second side). */
    private final long[] firstSizeByStatus = new long[STATUSES];
    private final long[] secondSizeByStatus = new long[STATUSES];
    private int countedFiles;
    private long countedSize;
    /** The newest modification time below this folder; per status and side in a comparison. */
    private Instant latestModified;
    private final Instant[] latestFirstByStatus = new Instant[STATUSES];
    private final Instant[] latestSecondByStatus = new Instant[STATUSES];

    FolderNode(String name, FolderNode parent) {
        this.name = name;
        this.parent = parent;
        this.path = parent == null ? "" : parent.path.isEmpty() ? name : parent.path + "/" + name;
    }

    /** The folder name; the root is named after the catalog. */
    public String name() {
        return name;
    }

    public FolderNode parent() {
        return parent;
    }

    public boolean isRoot() {
        return parent == null;
    }

    /** The path relative to the catalog root, '/'-separated; empty for the root. */
    public String path() {
        return path;
    }

    /** The sub-folders, in {@link #NAME_ORDER}. */
    public Collection<FolderNode> folders() {
        return folders.values();
    }

    public FolderNode folder(String name) {
        return folders.get(name);
    }

    /** The files directly in this folder, in catalog order. */
    public List<FileEntry> files() {
        return files;
    }

    /** Bytes in every file below this folder (the newest side in a comparison). */
    public long totalSize() {
        return totalSize;
    }

    /** Files below this folder, at any depth. */
    public int totalFiles() {
        return totalFiles;
    }

    /** Folders below this folder, at any depth. */
    public int totalFolders() {
        return totalFolders;
    }

    /** Files below this folder with the given status (comparisons only). */
    public int totalFiles(DiffStatus status) {
        return filesByStatus[status.ordinal()];
    }

    /** Files below this folder whose status is in shown; every file when shown is null. */
    public int totalFiles(Set<DiffStatus> shown) {
        if (shown == null) return totalFiles;
        int n = 0;
        for (DiffStatus s : shown) n += filesByStatus[s.ordinal()];
        return n;
    }

    /** Bytes in the files below this folder whose status is in shown; all when shown is null. */
    public long totalSize(Set<DiffStatus> shown) {
        if (shown == null) return totalSize;
        long n = 0;
        for (DiffStatus s : shown) n += sizeByStatus[s.ordinal()];
        return n;
    }

    /**
     * Bytes on one side of a comparison in the files below this folder whose status is in shown
     * (every status when shown is null); null when none of those files is in that side's catalog,
     * as for a folder that was added (first side) or removed (second side).
     */
    public Long sideSize(Set<DiffStatus> shown, boolean secondSide) {
        DiffStatus absent = secondSide ? DiffStatus.REMOVED : DiffStatus.ADDED;
        long[] sizes = secondSide ? secondSizeByStatus : firstSizeByStatus;
        long n = 0;
        boolean any = false;
        for (DiffStatus s : shown == null ? EnumSet.allOf(DiffStatus.class) : shown) {
            if (s == absent || filesByStatus[s.ordinal()] == 0) continue;
            any = true;
            n += sizes[s.ordinal()];
        }
        return any ? n : null;
    }

    /**
     * The newest modification time of the files below this folder, at any depth (the newest side
     * in a comparison); null when no file has one. A catalog lists no folder times, so this is
     * what the folder's "Date modified" shows.
     */
    public Instant latestModified() {
        return latestModified;
    }

    /**
     * The newest modification time on one side of a comparison, of the files below this folder
     * whose status is in shown (every status when shown is null); null when there is none.
     */
    public Instant latestModified(Set<DiffStatus> shown, boolean secondSide) {
        Instant[] byStatus = secondSide ? latestSecondByStatus : latestFirstByStatus;
        Instant latest = null;
        for (DiffStatus s : shown == null ? EnumSet.allOf(DiffStatus.class) : shown) {
            latest = later(latest, byStatus[s.ordinal()]);
        }
        return latest;
    }

    private static Instant later(Instant a, Instant b) {
        if (a == null) return b;
        if (b == null) return a;
        return b.isAfter(a) ? b : a;
    }

    /** Whether something below this folder is shown; always true when shown is null. */
    public boolean isVisible(Set<DiffStatus> shown) {
        return shown == null || totalFiles(shown) > 0;
    }

    /** Whether a file below this folder is not unchanged (comparisons only). */
    public boolean hasChanges() {
        return totalFiles - filesByStatus[DiffStatus.UNCHANGED.ordinal()] > 0;
    }

    /**
     * How the folder changed between the two catalogs: ADDED when every file below it was added
     * (the folder is new in the second catalog), REMOVED when every file was removed (it is gone),
     * MODIFIED for any other mix of changes, UNCHANGED when nothing below it changed. Null outside
     * a comparison.
     */
    public DiffStatus status() {
        int known = 0;
        for (int n : filesByStatus) known += n;
        if (known == 0) return null;
        if (filesByStatus[DiffStatus.ADDED.ordinal()] == totalFiles) return DiffStatus.ADDED;
        if (filesByStatus[DiffStatus.REMOVED.ordinal()] == totalFiles) return DiffStatus.REMOVED;
        return hasChanges() ? DiffStatus.MODIFIED : DiffStatus.UNCHANGED;
    }

    /** The sub-folders that are visible for shown (all when shown is null). */
    public List<FolderNode> visibleFolders(Set<DiffStatus> shown) {
        List<FolderNode> list = new ArrayList<>(folders.size());
        for (FolderNode f : folders.values()) if (f.isVisible(shown)) list.add(f);
        return list;
    }

    /** The files of this folder that are visible for shown (all when shown is null). */
    public List<FileEntry> visibleFiles(Set<DiffStatus> shown) {
        if (shown == null) return files;
        List<FileEntry> list = new ArrayList<>();
        for (FileEntry f : files) if (f.status() != null && shown.contains(f.status())) list.add(f);
        return list;
    }

    /** The folders from the root down to this one. */
    public List<FolderNode> pathFromRoot() {
        List<FolderNode> list = new ArrayList<>();
        for (FolderNode n = this; n != null; n = n.parent) list.add(0, n);
        return list;
    }

    FolderNode getOrCreateFolder(String folderName) {
        return folders.computeIfAbsent(folderName, n -> new FolderNode(n, this));
    }

    void addFile(FileEntry file) {
        files.add(file);
    }

    /** Counts a file directly in this folder without keeping an entry for it (folder-only trees). */
    void countFile(long size) {
        countedFiles++;
        countedSize += size;
    }

    /** Recomputes the totals of this folder and everything below it. */
    void recompute() {
        totalSize = countedSize;
        totalFiles = files.size() + countedFiles;
        totalFolders = folders.size();
        Arrays.fill(filesByStatus, 0);
        Arrays.fill(sizeByStatus, 0);
        Arrays.fill(firstSizeByStatus, 0);
        Arrays.fill(secondSizeByStatus, 0);
        latestModified = null;
        Arrays.fill(latestFirstByStatus, null);
        Arrays.fill(latestSecondByStatus, null);
        for (FileEntry f : files) {
            long size = f.current().sizeOrZero();
            totalSize += size;
            latestModified = later(latestModified, f.current().modified());
            if (f.status() != null) {
                int s = f.status().ordinal();
                filesByStatus[s]++;
                sizeByStatus[s] += size;
                if (f.first() != null) firstSizeByStatus[s] += f.first().sizeOrZero();
                if (f.second() != null) secondSizeByStatus[s] += f.second().sizeOrZero();
                if (f.first() != null) latestFirstByStatus[s] = later(latestFirstByStatus[s], f.first().modified());
                if (f.second() != null) latestSecondByStatus[s] = later(latestSecondByStatus[s], f.second().modified());
            }
        }
        for (FolderNode sub : folders.values()) {
            sub.recompute();
            totalSize += sub.totalSize;
            totalFiles += sub.totalFiles;
            totalFolders += sub.totalFolders;
            latestModified = later(latestModified, sub.latestModified);
            for (int i = 0; i < STATUSES; i++) {
                filesByStatus[i] += sub.filesByStatus[i];
                sizeByStatus[i] += sub.sizeByStatus[i];
                firstSizeByStatus[i] += sub.firstSizeByStatus[i];
                secondSizeByStatus[i] += sub.secondSizeByStatus[i];
                latestFirstByStatus[i] = later(latestFirstByStatus[i], sub.latestFirstByStatus[i]);
                latestSecondByStatus[i] = later(latestSecondByStatus[i], sub.latestSecondByStatus[i]);
            }
        }
    }

    @Override
    public String toString() {
        return name;
    }
}
