package com.pd.diskcatalog.model;

/**
 * A file of a catalog, or of the comparison of two catalogs. In a single catalog only
 * {@link #first()} is set and the status is null. In a comparison either side may be null: a file
 * only in the first catalog was removed, one only in the second was added.
 */
public final class FileEntry {

    private final String path;
    private final String name;
    private final String extension;
    private final FolderNode folder;
    private FileInfo first;
    private FileInfo second;
    private DiffStatus status;

    FileEntry(String path, String name, String extension, FolderNode folder) {
        this.path = path;
        this.name = name;
        this.extension = extension;
        this.folder = folder;
    }

    /** The path relative to the catalog root, '/'-separated, e.g. "photos/2024/a.jpg". */
    public String path() {
        return path;
    }

    public String name() {
        return name;
    }

    /** Text after the last '.', without the dot; empty when there is none. */
    public String extension() {
        return extension;
    }

    public FolderNode folder() {
        return folder;
    }

    /** The row of the (first) catalog, or null if the file was added. */
    public FileInfo first() {
        return first;
    }

    /** The row of the second catalog in a comparison, or null. */
    public FileInfo second() {
        return second;
    }

    /** The newest known row: the second catalog's if it has the file, else the first's. */
    public FileInfo current() {
        return second != null ? second : first;
    }

    /** The comparison result, or null in a single catalog. */
    public DiffStatus status() {
        return status;
    }

    void setFirst(FileInfo first) {
        this.first = first;
    }

    void setSecond(FileInfo second) {
        this.second = second;
    }

    void setStatus(DiffStatus status) {
        this.status = status;
    }

    @Override
    public String toString() {
        return path;
    }
}
