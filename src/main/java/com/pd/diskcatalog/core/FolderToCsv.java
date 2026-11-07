package com.pd.diskcatalog.core;

import com.opencsv.CSVReader;
import com.opencsv.CSVReaderBuilder;
import com.opencsv.CSVWriterBuilder;
import com.opencsv.ICSVWriter;
import com.opencsv.RFC4180ParserBuilder;
import com.opencsv.exceptions.CsvMalformedLineException;
import com.opencsv.exceptions.CsvValidationException;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.StringJoiner;
import java.util.concurrent.TimeUnit;
import java.util.function.LongConsumer;
import java.util.regex.Pattern;

/**
 * Lists every file below a folder into a CSV file.
 *
 * Usage:
 *   java -jar disk-catalog-1.0.jar [-c|--continue] [-r|--retry] [--nohash] <rootFolder> <outputCsv>
 *   java -cp disk-catalog-1.0.jar com.pd.diskcatalog.core.FolderToCsv [-c|--continue] [-r|--retry] [--nohash] <rootFolder> <outputCsv>
 *
 * The options cannot be combined with each other.
 *
 * With -r / --retry, outputCsv must already exist. Only its rows with missing data (empty size,
 * modified or sha256) are read again from disk; each attempt and a summary are reported, rows
 * that are now complete are replaced, and every other row is kept as it is. The disk is not
 * scanned for new files.
 *
 * With --nohash no file is read: the sha256 column is still there but empty, which makes a
 * listing of a large tree take seconds instead of hours. It cannot be combined with --continue.
 *
 * With -c / --continue, outputCsv must already exist (from an earlier, possibly interrupted,
 * run). It is renamed to outputCsv + "_prev" (e.g. "list.csv_prev"), a new outputCsv is written
 * in full, and a file whose path, size and modified time are exactly as in the previous CSV gets
 * the previous hash instead of being read. The _prev file is deleted once the new CSV is complete.
 *
 * One row per regular file, after a header row:
 *      path       relative to the root folder, '/'-separated on every OS, e.g. "photos/2024/a.jpg"
 *      name       file name, e.g. "a.jpg"
 *      extension  text after the last '.', without the dot; empty for "README", ".bashrc", "file."
 *      size       in bytes
 *      modified   last-modified time as Instant.toString(), e.g. "2024-05-30T13:45:07.123Z"
 *      sha256     lower-case hex SHA-256 of the content
 *
 * Order: the files of a folder come first, sorted by name, then each sub-folder (sorted by name)
 * is listed the same way, recursively. Names are compared with String.compareTo, so the order
 * is the same on every OS (and upper case sorts before lower case).
 *
 * The CSV is RFC 4180: comma separated, CRLF line ends, fields quoted only when needed, quotes
 * doubled, UTF-8 without a BOM. Symbolic links are followed; a link that points back to one of
 * its own parent folders is skipped. The output CSV is never listed, even when it lies inside
 * the root folder.
 *
 * A file that cannot be read is still listed, with empty size, modified and sha256, and the
 * error goes to standard error. A folder that cannot be read is reported and its content is
 * missing from the CSV.
 *
 * A {@link Listener} passed to {@link #run(String[], PrintStream, PrintStream, long, Listener)} is
 * told about the progress (the GUI uses it) and can cancel the run. A cancelled run stops as an
 * interrupted one would: a normal run leaves the CSV with the rows written so far (a continue run
 * can complete it), a continue run leaves the _prev file for the next continue run, and a retry
 * run leaves the CSV as it was.
 *
 * Exit codes: 0 success, 1 some file or folder could not be read (the rest is still listed) or
 * the CSV could not be written, 2 bad arguments, 3 cancelled through the listener.
 */
public final class FolderToCsv {

    /** One-line summary of the tool. */
    public static final String DESCRIPTION =
            "Lists every file of a folder tree into a CSV with size, modification time and SHA-256.";

    /** Exit code of a run cancelled through {@link Listener#isCancelled()}. */
    public static final int CANCELLED = 3;

    /** The header row of every CSV this tool writes. Do not modify. */
    public static final String[] HEADER = {"path", "name", "extension", "size", "modified", "sha256"};

    /**
     * Told how a run is progressing, and asked whether it should stop. Every method has an empty
     * default. The methods are called on the thread that runs the tool, often (up to once per 64 KB
     * hashed), so they must be quick.
     */
    public interface Listener {
        /** Does nothing and never cancels. */
        Listener NONE = new Listener() {
        };

        /** The tree is being scanned: filesFound so far, folder is the one being listed now. */
        default void scanning(int filesFound, String folder) {
        }

        /**
         * The files are about to be processed. bytesToProcess is what the byte progress counts up
         * to, or -1 when the progress is by file count only (retry mode, and --nohash, which reads no file).
         */
        default void started(int files, long bytesToProcess) {
        }

        /** Part of the file number (1-based) has been hashed; bytesDone counts every file so far. */
        default void hashing(int number, int total, long bytesDone, long bytesTotal, String path,
                             long fileBytesDone, long fileSize) {
        }

        /** File number (1-based) is done, whether it succeeded or failed; bytesDone/bytesTotal as in started. */
        default void fileDone(int number, int total, long bytesDone, long bytesTotal, String path) {
        }

        /** Checked before each file and while a file is being hashed; true stops the run with {@link #CANCELLED}. */
        default boolean isCancelled() {
            return false;
        }
    }

    /** Thrown inside the run when the listener asks to cancel; never leaves {@link #run}. */
    private static final class CancelledException extends RuntimeException {
        CancelledException() {
            super("cancelled", null, false, false);
        }
    }

    private static void checkCancelled(Listener listener) {
        if (listener.isCancelled()) throw new CancelledException();
    }

    private static final Comparator<Path> BY_NAME = Comparator.comparing(p -> p.getFileName().toString());

    private static final int BUFFER_SIZE = 64 * 1024;

    /** Reused between files, so a tree of many small files does not allocate a new buffer for each one. */
    private static final ThreadLocal<byte[]> READ_BUFFER = ThreadLocal.withInitial(() -> new byte[BUFFER_SIZE]);

    /** How often a file that is still being hashed gets a progress line. */
    private static final long PROGRESS_INTERVAL_NANOS = TimeUnit.SECONDS.toNanos(5);

    public static void main(String[] args) {
        System.exit(run(args, System.out, System.err));
    }

    /** Does all the work of {@link #main} and returns the exit code instead of exiting. */
    static int run(String[] args, PrintStream out, PrintStream err) {
        return run(args, out, err, PROGRESS_INTERVAL_NANOS);
    }

    /** As {@link #run(String[], PrintStream, PrintStream)}, with the time between progress lines within a file. */
    static int run(String[] args, PrintStream out, PrintStream err, long progressIntervalNanos) {
        return run(args, out, err, progressIntervalNanos, Listener.NONE);
    }

    /**
     * As {@link #run(String[], PrintStream, PrintStream, long)}, telling listener about the progress.
     * Returns {@link #CANCELLED} if the listener cancelled the run.
     */
    public static int run(String[] args, PrintStream out, PrintStream err, long progressIntervalNanos,
                          Listener listener) {
        try {
            return runChecked(args, out, err, progressIntervalNanos, listener);
        } catch (CancelledException e) {
            out.println();
            out.println("Cancelled.");
            return CANCELLED;
        }
    }

    /** The time between progress lines within a file that {@link #main} uses. */
    public static long defaultProgressIntervalNanos() {
        return PROGRESS_INTERVAL_NANOS;
    }

    private static int runChecked(String[] args, PrintStream out, PrintStream err, long progressIntervalNanos,
                                  Listener listener) {
        boolean continueMode = false;
        boolean retryMode = false;
        boolean hash = true;
        List<String> positional = new ArrayList<>();
        for (String arg : args) {
            if (arg.equals("-c") || arg.equals("--continue")) {
                continueMode = true;
            } else if (arg.equals("-r") || arg.equals("--retry")) {
                retryMode = true;
            } else if (arg.equals("--nohash")) {
                hash = false;
            } else if (arg.startsWith("-") && arg.length() > 1) {
                err.println("Unknown option: " + arg);
                printUsage(err);
                return 2;
            } else {
                positional.add(arg);
            }
        }
        if (positional.size() != 2) {
            printUsage(err);
            return 2;
        }
        if (continueMode && !hash) {
            err.println("--continue and --nohash cannot be used together: continue mode is about reusing hashes");
            printUsage(err);
            return 2;
        }
        if (retryMode && (continueMode || !hash)) {
            err.println("--retry cannot be used together with " + (continueMode ? "--continue" : "--nohash"));
            printUsage(err);
            return 2;
        }

        final Path root;
        final Path csv;
        try {
            root = Paths.get(positional.get(0)).toAbsolutePath().normalize();
            csv = Paths.get(positional.get(1)).toAbsolutePath().normalize();
        } catch (InvalidPathException e) {
            err.println("Invalid path: " + e.getMessage());
            return 2;
        }
        if (!Files.isDirectory(root)) {
            err.println("Root folder does not exist or is not a directory: " + root);
            return 2;
        }
        if (Files.isDirectory(csv)) {
            err.println("Output CSV path is a directory: " + csv);
            return 2;
        }
        if (retryMode) return retry(root, csv, out, err, progressIntervalNanos, listener);
        Path prev = continueMode ? previousCsvPath(csv) : null;
        // A _prev file alone is what an interrupted continue run can leave, so it is accepted too.
        if (continueMode && !Files.isRegularFile(csv) && !Files.isRegularFile(prev)) {
            err.println("In continue mode the output CSV must already exist: " + csv);
            return 2;
        }

        out.println("Listing files in: " + root);
        out.println("Writing CSV to  : " + csv);

        PreviousHashes previous = new PreviousHashes();
        if (continueMode) {
            int code = takeOverPrevious(csv, prev, previous, out, err);
            if (code != 0) return code;
        } else {
            try {
                if (csv.getParent() != null) Files.createDirectories(csv.getParent());
            } catch (IOException e) {
                err.println("Cannot create the folder of the output CSV: " + e);
                return 1;
            }
        }

        int exitCode;
        // The CSV is created before scanning so the scan can recognise it and leave it out.
        try (Writer w = Files.newBufferedWriter(csv, StandardCharsets.UTF_8);
             ICSVWriter writer = newCsvWriter(w)) {
            writer.writeNext(HEADER, false);
            writer.flush();

            Scan scan = scan(root, prev == null ? List.of(csv) : List.of(csv, prev), err, listener);
            int total = scan.files.size();

            // Bytes still to hash: a file whose hash is taken from the previous CSV costs no time.
            long[] work = new long[total];
            long totalBytes = 0;
            long workBytes = 0;
            int unchanged = 0;
            for (int i = 0; i < total; i++) {
                checkCancelled(listener);
                Path file = scan.files.get(i);
                try {
                    BasicFileAttributes attrs = Files.readAttributes(file, BasicFileAttributes.class);
                    totalBytes += attrs.size();
                    if (!previous.isEmpty() && previous.find(relativePath(root, file),
                            Long.toString(attrs.size()), modified(attrs)) != null) {
                        unchanged++;
                    } else {
                        work[i] = attrs.size();
                        workBytes += attrs.size();
                    }
                } catch (IOException e) {
                    // reported later when the file is described
                }
            }
            if (continueMode) {
                out.printf(Locale.ROOT, "Found %d file(s), %d byte(s); %d unchanged since the previous CSV,"
                                + " %d to hash (%d byte(s)). Hashing...%n",
                        total, totalBytes, unchanged, total - unchanged, workBytes);
            } else {
                out.printf(Locale.ROOT, "Found %d file(s), %d byte(s). %s...%n", total, totalBytes,
                        hash ? "Hashing" : "Listing without hashes");
            }

            final long progressTotal = workBytes;
            // Without hashes no file is read, so the time goes by file count, not by bytes.
            listener.started(total, hash ? progressTotal : -1);
            int width = Integer.toString(total).length();
            int mbWidth = String.format(Locale.ROOT, "%.1f", mb(progressTotal)).length();
            String progressFormat = "  [%" + width + "d/%d] %5.1f%% %" + mbWidth + ".1f/%.1f MB %s";
            int listed = 0;
            int reused = 0;
            long listedBytes = 0;
            long processedBytes = 0; // also counts files that failed, so progress still ends at 100%
            for (int i = 0; i < total; i++) {
                checkCancelled(listener);
                Path file = scan.files.get(i);
                String rel = relativePath(root, file);
                int number = i + 1;
                long processedBefore = processedBytes;
                HashProgress hashProgress = new HashProgress() {
                    @Override
                    public void update(long fileDone, long fileSize) {
                        out.printf(Locale.ROOT, progressFormat + " (hashing, %.1f/%.1f MB of this file)%n",
                                number, total, percent(processedBefore + fileDone, progressTotal),
                                mb(processedBefore + fileDone), mb(progressTotal), rel, mb(fileDone), mb(fileSize));
                    }

                    @Override
                    public void read(long fileDone, long fileSize) {
                        checkCancelled(listener);
                        listener.hashing(number, total, processedBefore + fileDone, progressTotal, rel,
                                fileDone, fileSize);
                    }
                };
                String[] row;
                boolean wasReused = false;
                try {
                    row = describe(root, file, hash, previous, progressIntervalNanos, hashProgress);
                    long size = Long.parseLong(row[3]);
                    listedBytes += size;
                    wasReused = previous.find(row[0], row[3], row[4]) != null;
                    if (wasReused) {
                        reused++;
                    } else {
                        processedBytes += size;
                    }
                } catch (CancelledException e) {
                    throw e; // the row of a file cancelled half-way is not written
                } catch (IOException | RuntimeException e) {
                    scan.failed++;
                    err.printf("  [FAIL] %s : %s%n", rel, e);
                    row = unreadableRow(root, file);
                    processedBytes += work[i];
                }
                writer.writeNext(row, false);
                writer.flush(); // hashing can take hours: make every row visible in the CSV right away
                listed++;
                if (hash) {
                    out.printf(Locale.ROOT, progressFormat + "%s%n", number, total,
                            percent(processedBytes, progressTotal), mb(processedBytes), mb(progressTotal), rel,
                            wasReused ? " (unchanged)" : "");
                } else {
                    // No file is read: the time goes by file count, and bytes would be a false measure.
                    out.printf(Locale.ROOT, "  [%" + width + "d/%d] %5.1f%% %s%n", number, total,
                            percent(number, total), rel);
                }
                listener.fileDone(number, total, hash ? processedBytes : -1, hash ? progressTotal : -1, rel);
            }

            if (writer.checkError()) throw writer.getException();

            if (continueMode) {
                out.printf(Locale.ROOT, "%nDone. %d file(s) listed, %d byte(s); %d hash(es) reused from the previous CSV,"
                        + " %d failed, %d skipped.%n", listed, listedBytes, reused, scan.failed, scan.skipped);
            } else {
                out.printf(Locale.ROOT, "%nDone. %d file(s) listed, %d byte(s); %d failed, %d skipped.%n",
                        listed, listedBytes, scan.failed, scan.skipped);
            }
            exitCode = scan.failed > 0 ? 1 : 0;
        } catch (IOException e) {
            err.println("Failed to write the CSV " + csv + ": " + e);
            return 1; // the previous CSV is kept, so a new continue run can still use it
        }

        if (prev != null) {
            try {
                Files.deleteIfExists(prev);
            } catch (IOException e) {
                err.println("Cannot delete the previous CSV " + prev + ": " + e);
                return 1;
            }
        }
        return exitCode;
    }

    private static void printUsage(PrintStream err) {
        err.println("Usage: java -jar disk-catalog-1.0.jar [-c|--continue] [-r|--retry] [--nohash]"
                + " <rootFolder> <outputCsv>");
        err.println("   or: java -cp disk-catalog-1.0.jar " + FolderToCsv.class.getName()
                + " [-c|--continue] [-r|--retry] [--nohash] <rootFolder> <outputCsv>");
        err.println("  -c, --continue  <outputCsv> must exist; its hashes are reused for files whose path,");
        err.println("                  size and modification time are unchanged, instead of reading them again");
        err.println("  -r, --retry     <outputCsv> must exist; only its rows with missing data are read again");
        err.println("                  from disk and completed, every other row is kept as it is");
        err.println("  --nohash        do not read the files: the sha256 column is left empty");
        err.println("The options cannot be combined with each other.");
    }

    /**
     * Retry mode: reads the existing CSV and, only for its rows with missing data (empty size,
     * modified or sha256, or a row cut short), reads the file on disk again. A row that can now
     * be completed is replaced; one that still cannot is kept exactly as it was. Every other row
     * is kept as it was, in the same order, and the disk is not scanned for new files. The CSV is
     * rewritten through a temporary file at the end, so an interrupted retry changes nothing.
     */
    static int retry(Path root, Path csv, PrintStream out, PrintStream err, long progressIntervalNanos) {
        return retry(root, csv, out, err, progressIntervalNanos, Listener.NONE);
    }

    private static int retry(Path root, Path csv, PrintStream out, PrintStream err, long progressIntervalNanos,
                             Listener listener) {
        if (!Files.isRegularFile(csv)) {
            err.println("In retry mode the CSV must already exist: " + csv);
            return 2;
        }
        out.println("Root folder     : " + root);
        out.println("Retrying CSV    : " + csv);

        Listing listing;
        try {
            listing = readListing(csv);
        } catch (NotAListingException e) {
            err.println(e.getMessage());
            return 2;
        } catch (IOException e) {
            err.println("Cannot read the CSV " + csv + ": " + e);
            return 1;
        }
        if (listing.cutShort()) {
            err.println("  [WARN] the last line of the CSV is cut short (an interrupted run?) and is dropped");
        }

        List<String[]> rows = new ArrayList<>(listing.rows());
        List<Integer> missing = new ArrayList<>();
        for (int i = 0; i < rows.size(); i++) {
            String[] row = rows.get(i);
            boolean blankLine = row.length == 1 && row[0].isEmpty();
            if (!blankLine && !isComplete(row)) missing.add(i);
        }
        int total = missing.size();
        out.printf(Locale.ROOT, "Found %d row(s), %d with missing data. Retrying...%n", rows.size(), total);
        listener.started(total, -1);

        int width = Integer.toString(total).length();
        String numberFormat = "  [%" + width + "d/%d] ";
        int completed = 0;
        for (int n = 0; n < total; n++) {
            checkCancelled(listener); // nothing is written before the end, so the CSV stays as it was
            int index = missing.get(n);
            String rel = rows.get(index)[0];
            int rowNumber = n + 1;
            String number = String.format(Locale.ROOT, numberFormat, rowNumber, total);
            HashProgress hashProgress = new HashProgress() {
                @Override
                public void update(long fileDone, long fileSize) {
                    out.printf(Locale.ROOT, "%s%s (hashing, %.1f/%.1f MB of this file)%n",
                            number, rel, mb(fileDone), mb(fileSize));
                }

                @Override
                public void read(long fileDone, long fileSize) {
                    checkCancelled(listener);
                    listener.hashing(rowNumber, total, -1, -1, rel, fileDone, fileSize);
                }
            };
            try {
                Path file = resolveRelative(root, rel);
                if (!Files.isRegularFile(file)) {
                    throw new IOException(Files.exists(file) ? "not a regular file" : "file not found: " + file);
                }
                String[] row = describe(root, file, true, new PreviousHashes(), progressIntervalNanos, hashProgress);
                rows.set(index, row);
                completed++;
                out.printf(Locale.ROOT, "%sOK     %s (%s byte(s))%n", number, rel, row[3]);
            } catch (CancelledException e) {
                throw e;
            } catch (IOException | RuntimeException e) {
                err.printf("  [FAIL] %s : %s%n", rel, e);
                out.printf(Locale.ROOT, "%sFAILED %s%n", number, rel); // the reason is on err, as in a normal run
            }
            listener.fileDone(rowNumber, total, -1, -1, rel);
        }

        Path tmp = csv.resolveSibling(csv.getFileName() + ".tmp");
        try {
            try (Writer w = Files.newBufferedWriter(tmp, StandardCharsets.UTF_8);
                 ICSVWriter writer = newCsvWriter(w)) {
                writer.writeNext(HEADER, false);
                for (String[] row : rows) writer.writeNext(row, false);
                if (writer.checkError()) throw writer.getException();
            }
            Files.move(tmp, csv, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            err.println("Failed to write the CSV " + csv + " (it is left as it was): " + e);
            try {
                Files.deleteIfExists(tmp);
            } catch (IOException ignored) {
                // the temporary file is harmless
            }
            return 1;
        }

        out.printf(Locale.ROOT, "%nDone. %d file(s) had missing data: %d completed, %d still missing.%n",
                total, completed, total - completed);
        return completed < total ? 1 : 0;
    }

    /**
     * The file at a CSV path ('/'-separated, relative to root). Throws IOException if the path
     * leads outside root, or is root itself.
     */
    static Path resolveRelative(Path root, String rel) throws IOException {
        Path p = root;
        for (String part : rel.split("/")) p = p.resolve(part);
        p = p.normalize();
        if (!p.startsWith(root) || p.equals(root)) throw new IOException("path is outside the root folder");
        return p;
    }

    /** Where continue mode moves the existing CSV: its name with "_prev" appended, e.g. "list.csv_prev". */
    public static Path previousCsvPath(Path csv) {
        return csv.resolveSibling(csv.getFileName() + "_prev");
    }

    /**
     * Continue mode: loads the hashes of the existing CSV and moves it to the _prev file, which is
     * deleted once the new CSV is complete. If a _prev file is already there, an earlier continue
     * run was interrupted: the _prev file has the older full listing and the CSV the newer partial
     * one, so both are loaded (the CSV wins) and written together to the _prev file, so that
     * nothing known is lost if this run is interrupted too. Nothing is changed on disk unless both
     * files could be read. Returns 0, or the exit code to stop with.
     */
    static int takeOverPrevious(Path csv, Path prev, PreviousHashes previous, PrintStream out, PrintStream err) {
        boolean hasCsv = Files.exists(csv);
        boolean hasPrev = Files.exists(prev);
        try {
            if (hasPrev) previous.load(prev);
            if (hasCsv) previous.load(csv);
            if (hasCsv && hasPrev) {
                Path tmp = prev.resolveSibling(prev.getFileName() + ".tmp");
                previous.write(tmp);
                Files.move(tmp, prev, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } else if (hasCsv) {
                Files.move(csv, prev);
            }
        } catch (NotAListingException e) {
            err.println(e.getMessage());
            return 2;
        } catch (IOException e) {
            err.println("Cannot move the existing CSV aside to " + prev + ": " + e);
            return 1;
        }
        out.printf(Locale.ROOT, "Previous CSV    : %s (%d hash(es) to reuse)%n", prev, previous.size());
        return 0;
    }

    /** Thrown when a CSV to continue from does not start with the header this tool writes. */
    public static final class NotAListingException extends IOException {
        NotAListingException(String message) {
            super(message);
        }
    }

    private static final Pattern SHA256 = Pattern.compile("[0-9a-f]{64}");

    /**
     * The data rows of a CSV written by this tool.
     *
     * @param cutShort the file ended inside a quoted field (an interrupted run); that last row is not in rows
     */
    public record Listing(List<String[]> rows, boolean cutShort) {
    }

    /**
     * Reads a CSV written by this tool. An empty file (created, but interrupted before the header
     * was written) has no rows. Throws NotAListingException if the first line is not the header.
     */
    public static Listing readListing(Path csvFile) throws IOException {
        List<String[]> rows = new ArrayList<>();
        // InputStreamReader replaces bytes that are not UTF-8 (a cut multi-byte character) instead of failing.
        try (CSVReader reader = new CSVReaderBuilder(
                new InputStreamReader(Files.newInputStream(csvFile), StandardCharsets.UTF_8))
                .withCSVParser(new RFC4180ParserBuilder().build())
                .build()) {
            String[] header = reader.readNext();
            if (header == null) return new Listing(rows, false);
            if (!Arrays.equals(HEADER, header)) {
                throw new NotAListingException("Not a CSV written by FolderToCsv (its first line is not \""
                        + String.join(",", HEADER) + "\"): " + csvFile);
            }
            for (String[] row; (row = reader.readNext()) != null; ) rows.add(row);
        } catch (CsvMalformedLineException e) {
            return new Listing(rows, true); // a quoted field that never ends: the rows before it are kept
        } catch (CsvValidationException e) {
            throw new IOException(e); // only raised by validators, and none is set
        }
        return new Listing(rows, false);
    }

    /** Whether a row has all six columns with a size, a modified time and a valid hash. */
    public static boolean isComplete(String[] row) {
        return row.length == HEADER.length && !row[3].isEmpty() && !row[4].isEmpty()
                && SHA256.matcher(row[5]).matches();
    }

    /** The rows of a previous CSV that have a hash, by path. */
    static final class PreviousHashes {
        private final Map<String, String[]> rows = new LinkedHashMap<>();

        /**
         * Adds the rows of a CSV written by this tool; a row for a path already known replaces it.
         * Rows without a hash (unreadable files) are ignored, and so is a last row cut short by
         * an interrupted run.
         */
        void load(Path csvFile) throws IOException {
            for (String[] row : readListing(csvFile).rows()) add(row);
        }

        void add(String[] row) {
            if (row.length == HEADER.length && SHA256.matcher(row[5]).matches()) rows.put(row[0], row);
        }

        /** The hash of path if the previous CSV had it with exactly this size and modified time, else null. */
        String find(String path, String size, String modified) {
            String[] row = rows.get(path);
            return row != null && row[3].equals(size) && row[4].equals(modified) ? row[5] : null;
        }

        boolean isEmpty() {
            return rows.isEmpty();
        }

        int size() {
            return rows.size();
        }

        /** Writes every known row, after the header, to a new CSV file. */
        void write(Path csvFile) throws IOException {
            try (Writer w = Files.newBufferedWriter(csvFile, StandardCharsets.UTF_8);
                 ICSVWriter writer = newCsvWriter(w)) {
                writer.writeNext(HEADER, false);
                for (String[] row : rows.values()) writer.writeNext(row, false);
                if (writer.checkError()) throw writer.getException();
            }
        }
    }

    /** An RFC 4180 writer: ',' separator, '"' quotes doubled inside fields, CRLF line ends. */
    static ICSVWriter newCsvWriter(Writer w) {
        return new CSVWriterBuilder(w)
                .withSeparator(',')
                .withQuoteChar('"')
                .withEscapeChar('"')
                .withLineEnd(ICSVWriter.RFC4180_LINE_END)
                .build();
    }

    /** Result of walking the tree: the files in CSV order, plus problem counters. */
    static final class Scan {
        final List<Path> files = new ArrayList<>();
        int failed;
        int skipped;
    }

    /**
     * Collects every regular file under root in CSV order. Folders that cannot be read are
     * counted as failed; broken links, special files and link loops are counted as skipped.
     * The files in {@code exclude} (the output CSV and the previous one) are left out. Problems
     * are reported on err.
     */
    static Scan scan(Path root, List<Path> exclude, PrintStream err) {
        return scan(root, exclude, err, Listener.NONE);
    }

    /** As {@link #scan(Path, List, PrintStream)}, telling listener about each folder and checking for cancellation. */
    static Scan scan(Path root, List<Path> exclude, PrintStream err, Listener listener) {
        Scan scan = new Scan();
        Set<Path> ancestors = new HashSet<>();
        try {
            ancestors.add(root.toRealPath());
        } catch (IOException e) {
            scan.failed++;
            err.printf("  [FAIL] %s : %s%n", root, e);
            return scan;
        }
        scanFolder(root, root, exclude, ancestors, scan, err, listener);
        return scan;
    }

    private static void scanFolder(Path root, Path dir, List<Path> exclude, Set<Path> ancestors, Scan scan,
                                   PrintStream err, Listener listener) {
        checkCancelled(listener);
        listener.scanning(scan.files.size(), dir.equals(root) ? "" : relativePath(root, dir));
        List<Path> files = new ArrayList<>();
        List<Path> dirs = new ArrayList<>();
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(dir)) {
            for (Path p : entries) {
                if (Files.isDirectory(p)) {
                    dirs.add(p);
                } else if (Files.isRegularFile(p)) {
                    if (exclude.stream().noneMatch(x -> isSameFile(p, x))) files.add(p);
                } else {
                    scan.skipped++;
                    err.printf("  [SKIP] %s : not a regular file or folder (broken link?)%n", relativePath(root, p));
                }
            }
        } catch (IOException | DirectoryIteratorException e) {
            scan.failed++;
            err.printf("  [FAIL] %s : cannot list folder: %s%n",
                    dir.equals(root) ? root : relativePath(root, dir), e);
            return;
        }

        files.sort(BY_NAME);
        dirs.sort(BY_NAME);
        scan.files.addAll(files);

        for (Path d : dirs) {
            Path real;
            try {
                real = d.toRealPath();
            } catch (IOException e) {
                scan.failed++;
                err.printf("  [FAIL] %s : %s%n", relativePath(root, d), e);
                continue;
            }
            if (!ancestors.add(real)) {
                scan.skipped++;
                err.printf("  [SKIP] %s : link back to a parent folder%n", relativePath(root, d));
                continue;
            }
            scanFolder(root, d, exclude, ancestors, scan, err, listener);
            ancestors.remove(real);
        }
    }

    private static boolean isSameFile(Path p, Path other) {
        if (!p.getFileName().equals(other.getFileName())) return false; // cheap check first
        try {
            return Files.isSameFile(p, other);
        } catch (IOException e) {
            return false;
        }
    }

    /** Told how far the hashing of a file has come; never called once all its bytes are hashed. */
    interface HashProgress {
        void update(long fileBytesDone, long fileSize);

        /** Called after every block read while hashing, without regard to the reporting interval; may throw to stop. */
        default void read(long fileBytesDone, long fileSize) {
        }
    }

    /** The CSV row of one file. */
    static String[] describe(Path root, Path file) throws IOException {
        return describe(root, file, Long.MAX_VALUE, (done, size) -> { });
    }

    /** The CSV row of one file, reporting on the hashing about every reportEveryNanos. */
    static String[] describe(Path root, Path file, long reportEveryNanos, HashProgress progress) throws IOException {
        return describe(root, file, true, new PreviousHashes(), reportEveryNanos, progress);
    }

    /**
     * The CSV row of one file. Without hash, the sha256 column is empty and the file is not read.
     * Otherwise, if previous has the same path with the same size and modified time, its hash is
     * used and the file is not read either; else the file is hashed, reporting on the hashing
     * about every reportEveryNanos.
     */
    static String[] describe(Path root, Path file, boolean hash, PreviousHashes previous, long reportEveryNanos,
                             HashProgress progress) throws IOException {
        BasicFileAttributes attrs = Files.readAttributes(file, BasicFileAttributes.class);
        String rel = relativePath(root, file);
        String name = file.getFileName().toString();
        long fileSize = attrs.size();
        String size = Long.toString(fileSize);
        String modified = modified(attrs);
        if (!hash) return new String[]{rel, name, extension(name), size, modified, ""};
        String sha256 = previous.find(rel, size, modified);
        if (sha256 == null) {
            sha256 = sha256Hex(file, reportEveryNanos, done -> {
                if (done < fileSize) progress.update(done, fileSize);
            }, done -> progress.read(done, fileSize));
        }
        return new String[]{rel, name, extension(name), size, modified, sha256};
    }

    /** The modified column: last-modified time as Instant.toString(). */
    private static String modified(BasicFileAttributes attrs) {
        return attrs.lastModifiedTime().toInstant().toString();
    }

    /**
     * The CSV row of a file that could not be read: path, name and extension come from the path
     * alone; size, modified and sha256 are empty. All-or-nothing, so a row never mixes values
     * read before the failure with missing ones.
     */
    static String[] unreadableRow(Path root, Path file) {
        String name = file.getFileName().toString();
        return new String[]{relativePath(root, file), name, extension(name), "", "", ""};
    }

    /** Path of file relative to root, with '/' as separator on every OS. */
    static String relativePath(Path root, Path file) {
        StringJoiner joined = new StringJoiner("/");
        for (Path part : root.relativize(file)) joined.add(part.toString());
        return joined.toString();
    }

    /** Text after the last '.', or "" when there is none or the name only starts with a dot. */
    static String extension(String fileName) {
        int dot = fileName.lastIndexOf('.');
        return dot <= 0 ? "" : fileName.substring(dot + 1);
    }

    /** Lower-case hex SHA-256 of the file content. */
    static String sha256Hex(Path file) throws IOException {
        return sha256Hex(file, Long.MAX_VALUE, done -> { });
    }

    /** Lower-case hex SHA-256 of the file content; report gets the bytes hashed so far about every reportEveryNanos. */
    static String sha256Hex(Path file, long reportEveryNanos, LongConsumer report) throws IOException {
        return sha256Hex(file, reportEveryNanos, report, done -> { });
    }

    /** As {@link #sha256Hex(Path, long, LongConsumer)}; everyRead also gets the bytes hashed so far after every block. */
    static String sha256Hex(Path file, long reportEveryNanos, LongConsumer report, LongConsumer everyRead)
            throws IOException {
        MessageDigest md;
        try {
            md = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e); // every JDK has it
        }
        byte[] buf = READ_BUFFER.get();
        long done = 0;
        long lastReport = System.nanoTime();
        try (InputStream in = Files.newInputStream(file)) {
            for (int n; (n = in.read(buf)) > 0; ) {
                md.update(buf, 0, n);
                done += n;
                everyRead.accept(done);
                long now = System.nanoTime();
                if (now - lastReport >= reportEveryNanos) {
                    report.accept(done);
                    lastReport = now;
                }
            }
        }
        return HexFormat.of().formatHex(md.digest());
    }

    private static double percent(long done, long total) {
        return total == 0 ? 100.0 : Math.min(100.0, done * 100.0 / total);
    }

    private static double mb(long bytes) {
        return bytes / (1024.0 * 1024.0);
    }
}
