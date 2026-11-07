package com.pd.diskcatalog.model;

import java.util.Objects;

/** How two catalog rows of the same path are compared to decide whether the file was modified. */
public enum ModifiedCriterion {
    /**
     * Path + SHA-256: modified when the hashes differ. When either row has no hash (a catalog made
     * without hashes, or an unreadable file) the rows are compared by size and modified time instead.
     */
    HASH("Hash (SHA-256)"),
    /** Path + size + modified time: modified when either differs. */
    SIZE_AND_TIME("Size + modified time");

    private final String label;

    ModifiedCriterion(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    @Override
    public String toString() {
        return label;
    }

    /** Whether comparing these two rows has to fall back to size and modified time. */
    public boolean fallsBack(FileInfo first, FileInfo second) {
        return this == HASH && !(first.hasHash() && second.hasHash());
    }

    /** MODIFIED or UNCHANGED for two rows of the same path. */
    public DiffStatus compare(FileInfo first, FileInfo second) {
        boolean same;
        if (this == HASH && first.hasHash() && second.hasHash()) {
            same = first.sha256().equals(second.sha256());
        } else {
            same = Objects.equals(first.sizeText(), second.sizeText())
                    && Objects.equals(first.modifiedText(), second.modifiedText());
        }
        return same ? DiffStatus.UNCHANGED : DiffStatus.MODIFIED;
    }
}
