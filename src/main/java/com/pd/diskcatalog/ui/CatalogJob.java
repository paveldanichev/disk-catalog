package com.pd.diskcatalog.ui;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** A FolderToCsv run chosen in the {@link CreateCatalogDialog}. */
record CatalogJob(Path root, Path csv, Mode mode) {

    /** The FolderToCsv modes; they cannot be combined, so exactly one is chosen. */
    enum Mode {
        FULL("Full catalog with hashes", null,
                "Lists every file with size, modification time and SHA-256. Reads every byte, so a large tree "
                        + "can take hours. An existing CSV is overwritten."),
        NO_HASH("Without hashes (--nohash)", "--nohash",
                "Lists every file with size and modification time only; the sha256 column stays empty. "
                        + "No file is read, so even a large tree takes seconds."),
        CONTINUE("Continue / update (--continue)", "--continue",
                "The CSV must already exist (for example from an interrupted or older run). The tree is listed "
                        + "again, and files whose path, size and modification time are unchanged keep their hash "
                        + "instead of being read again."),
        RETRY("Retry missing rows (--retry)", "--retry",
                "The CSV must already exist. Only its rows with missing data (files that could not be read, or "
                        + "listed without hashes) are read again; every other row is kept. No new files are added.");

        final String label;
        final String option;
        final String description;

        Mode(String label, String option, String description) {
            this.label = label;
            this.option = option;
            this.description = description;
        }

        /** Whether the output CSV has to exist already. */
        boolean needsExistingCsv() {
            return this == CONTINUE || this == RETRY;
        }
    }

    /** The FolderToCsv command-line arguments of this job. */
    String[] args() {
        List<String> args = new ArrayList<>();
        if (mode.option != null) args.add(mode.option);
        args.add(root.toString());
        args.add(csv.toString());
        return args.toArray(String[]::new);
    }
}
