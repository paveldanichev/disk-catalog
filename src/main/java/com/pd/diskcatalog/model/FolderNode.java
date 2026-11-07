package com.pd.diskcatalog.model;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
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
    private int countedFiles;
    private long countedSize;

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

    /** Whether something below this folder is shown; always true when shown is null. */
    public boolean isVisible(Set<DiffStatus> shown) {
        return shown == null || totalFiles(shown) > 0;
    }

    /** Whether a file below this folder is not unchanged (comparisons only). */
    public boolean hasChanges() {
        return totalFiles - filesByStatus[DiffStatus.UNCHANGED.ordinal()] > 0;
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

    /** Recomputes the totals of this folder and everything below it. */
    /** Counts a file directly in this folder without keeping an entry for it (folder-only trees). */
    void countFile(long size) {
        countedFiles++;
        countedSize += size;
    }

    void recompute() {
        totalSize = countedSize;
        totalFiles = files.size() + countedFiles;
        totalFolders = folders.size();
        java.util.Arrays.fill(filesByStatus, 0);
        java.util.Arrays.fill(sizeByStatus, 0);
        for (FileEntry f : files) {
            long size = f.current().sizeOrZero();
            totalSize += size;
            if (f.status() != null) {
                filesByStatus[f.status().ordinal()]++;
                sizeByStatus[f.status().ordinal()] += size;
            }
        }
        for (FolderNode sub : folders.values()) {
            sub.recompute();
            totalSize += sub.totalSize;
            totalFiles += sub.totalFiles;
            totalFolders += sub.totalFolders;
            for (int i = 0; i < STATUSES; i++) {
                filesByStatus[i] += sub.filesByStatus[i];
                sizeByStatus[i] += sub.sizeByStatus[i];
            }
        }
    }

    @Override
    public String toString() {
        return name;
    }
}
