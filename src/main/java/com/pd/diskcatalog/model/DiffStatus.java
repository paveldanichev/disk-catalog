package com.pd.diskcatalog.model;

/** How a file of the second catalog compares with the first one. */
public enum DiffStatus {
    /** Only in the second catalog. */
    ADDED("Added"),
    /** Only in the first catalog. */
    REMOVED("Removed"),
    /** In both catalogs, with different content according to the {@link ModifiedCriterion}. */
    MODIFIED("Modified"),
    /** In both catalogs, the same according to the {@link ModifiedCriterion}. */
    UNCHANGED("Unchanged");

    private final String label;

    DiffStatus(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    @Override
    public String toString() {
        return label;
    }
}
