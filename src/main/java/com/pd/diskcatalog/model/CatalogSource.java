package com.pd.diskcatalog.model;

import com.pd.diskcatalog.core.FolderToCsv;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * The rows of one catalog CSV as read from disk. A comparison keeps its two sources, so it can be
 * rebuilt with other base folders without reading the files again.
 */
public final class CatalogSource {

    private final String name;
    private final List<String[]> rows;
    private final List<String> warnings;
    private CatalogTree folders;

    private CatalogSource(String name, List<String[]> rows, List<String> warnings) {
        this.name = name;
        this.rows = rows;
        this.warnings = warnings;
    }

    /** Reads a catalog CSV. Throws {@link FolderToCsv.NotAListingException} if it is not one. */
    public static CatalogSource load(Path csv) throws IOException {
        FolderToCsv.Listing listing = FolderToCsv.readListing(csv);
        String name = csv.getFileName().toString();
        List<String> warnings = new ArrayList<>();
        if (listing.cutShort()) warnings.add(name + ": the last line is cut short (an interrupted run?) and is left out");
        return new CatalogSource(name, listing.rows(), warnings);
    }

    /** A source of rows already in memory (data rows, without the header). */
    public static CatalogSource of(String name, List<String[]> rows) {
        return new CatalogSource(name, rows, List.of());
    }

    /** The CSV file name, e.g. "photos.csv". */
    public String name() {
        return name;
    }

    /** The data rows, without the header. Do not modify. */
    public List<String[]> rows() {
        return rows;
    }

    /** Problems found while reading the file. */
    public List<String> warnings() {
        return warnings;
    }

    /**
     * The folders of this catalog, with file counts and sizes but no file entries, for choosing a
     * base folder. Built on the first call (which can take a moment for a large catalog), then kept.
     */
    public synchronized CatalogTree folders() {
        if (folders == null) folders = CatalogTree.foldersOf(name, rows);
        return folders;
    }

    /** Whether {@link #folders()} is already built, so calling it is instant. */
    public synchronized boolean hasFolders() {
        return folders != null;
    }
}
