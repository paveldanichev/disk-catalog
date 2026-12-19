package com.pd.diskcatalog.model;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;
import java.util.Set;

/**
 * The largest files and the largest folders below a folder, at any depth. One walk over the tree
 * keeps the N largest of each in a min-heap, so it stays fast for millions of files. In a
 * comparison only what the shown changes let through is ranked, so every item can be shown in the
 * explorer.
 */
public final class SizeRanking {

    private SizeRanking() {
    }

    /** A ranked file or folder and its size (what is shown of it, for a folder). */
    public record Item(FolderNode folder, FileEntry file, long size) {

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

    /**
     * The ranking below a folder.
     *
     * @param start   the folder ranked below
     * @param total   the bytes below start: what the shares are of
     * @param files   the largest files, largest first
     * @param folders the largest folders, largest first
     */
    public record Result(FolderNode start, long total, List<Item> files, List<Item> folders) {

        /** The share of the total an item takes, between 0 and 1. */
        public double share(Item item) {
            return total <= 0 ? 0 : (double) item.size() / total;
        }
    }

    /** Largest first; equal sizes in path order, so the result does not depend on the walk. */
    static final Comparator<Item> LARGEST_FIRST = Comparator.comparingLong(Item::size).reversed()
            .thenComparing(Item::path);

    /**
     * Ranks the files and the folders below start (not start itself), keeping the limit largest
     * of each. Empty files and folders are left out. A folder whose bytes are all in one of its
     * sub-folders is left out as well: that sub-folder stands for it, so a large folder deep down
     * is not listed again for each of its parents.
     */
    public static Result of(FolderNode start, Set<DiffStatus> shown, int limit) {
        PriorityQueue<Item> files = new PriorityQueue<>(LARGEST_FIRST.reversed());
        PriorityQueue<Item> folders = new PriorityQueue<>(LARGEST_FIRST.reversed());
        walk(start, shown, limit, files, folders, true);
        return new Result(start, start.totalSize(shown), sorted(files), sorted(folders));
    }

    private static void walk(FolderNode folder, Set<DiffStatus> shown, int limit, PriorityQueue<Item> files,
                             PriorityQueue<Item> folders, boolean isStart) {
        long size = folder.totalSize(shown);
        if (size <= 0) return;
        List<FolderNode> subs = folder.visibleFolders(shown);
        if (!isStart && !isPassThrough(size, subs, shown)) offer(folders, new Item(folder, null, size), limit);
        for (FileEntry f : folder.visibleFiles(shown)) {
            long s = f.current().sizeOrZero();
            if (s > 0) offer(files, new Item(null, f, s), limit);
        }
        for (FolderNode sub : subs) walk(sub, shown, limit, files, folders, false);
    }

    /** Whether one sub-folder holds all of the folder's bytes. */
    private static boolean isPassThrough(long size, List<FolderNode> subs, Set<DiffStatus> shown) {
        for (FolderNode sub : subs) if (sub.totalSize(shown) == size) return true;
        return false;
    }

    private static void offer(PriorityQueue<Item> heap, Item item, int limit) {
        if (limit <= 0) return;
        if (heap.size() < limit) {
            heap.add(item);
        } else if (LARGEST_FIRST.compare(item, heap.peek()) < 0) {
            heap.poll();
            heap.add(item);
        }
    }

    private static List<Item> sorted(PriorityQueue<Item> heap) {
        List<Item> list = new ArrayList<>(heap);
        list.sort(LARGEST_FIRST);
        return list;
    }
}
