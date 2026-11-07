package com.pd.diskcatalog.model;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.regex.Pattern;

/**
 * What one catalog says about a file: its size, modified time and SHA-256. The raw CSV texts are
 * kept for exact comparison; the parsed values are null when the CSV column is empty or invalid
 * (a file that could not be read).
 *
 * @param sizeText     the size column as written in the CSV
 * @param modifiedText the modified column as written in the CSV
 * @param sha256       the sha256 column; empty for a catalog made without hashes
 * @param size         the parsed size, or null
 * @param modified     the parsed modified time, or null
 */
public record FileInfo(String sizeText, String modifiedText, String sha256, Long size, Instant modified) {

    private static final Pattern SHA256 = Pattern.compile("[0-9a-f]{64}");

    /** Parses the size, modified and sha256 columns of a CSV row. */
    public static FileInfo of(String sizeText, String modifiedText, String sha256) {
        return new FileInfo(sizeText, modifiedText, sha256, parseSize(sizeText), parseInstant(modifiedText));
    }

    /** Whether the sha256 column holds a valid hash. */
    public boolean hasHash() {
        return SHA256.matcher(sha256).matches();
    }

    /** Whether size and modified time could be read (the row is not one of an unreadable file). */
    public boolean isReadable() {
        return size != null && modified != null;
    }

    /** The size, or 0 when unknown: what folder totals add up. */
    public long sizeOrZero() {
        return size == null ? 0 : size;
    }

    private static Long parseSize(String text) {
        if (text == null || text.isEmpty()) return null;
        try {
            return Long.parseLong(text);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Instant parseInstant(String text) {
        if (text == null || text.isEmpty()) return null;
        try {
            return Instant.parse(text);
        } catch (DateTimeParseException e) {
            return null;
        }
    }
}
