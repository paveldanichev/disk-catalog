package com.pd.diskcatalog.core;

import com.opencsv.CSVReader;
import com.opencsv.CSVReaderBuilder;
import com.opencsv.ICSVWriter;
import com.opencsv.RFC4180ParserBuilder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.io.StringWriter;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.abort;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Tests of {@link FolderToCsv}: the helpers directly, and the whole tool through
 * {@link FolderToCsv#run}, which is main() without the System.exit.
 */
class FolderToCsvTest {

    private static final String SHA256_EMPTY = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855";
    private static final String SHA256_ABC = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";
    private static final int MB = 1024 * 1024;

    @TempDir
    Path dir;

    private final List<Path> junctions = new ArrayList<>();

    private record Result(int exitCode, String out, String err) {
    }

    // ---------------------------------------------------------------- helpers

    @ParameterizedTest
    @CsvSource(value = {
            "a.txt,          txt",
            "archive.tar.gz, gz",
            "Photo.JPG,      JPG",
            "README,         ''",
            ".bashrc,        ''",
            ".config.json,   json",
            "trailing.,      ''",
            "a..b,           b",
    })
    void extensionIsTextAfterLastDot(String name, String expected) {
        assertEquals(expected, FolderToCsv.extension(name));
    }

    @Test
    void relativePathUsesForwardSlashesOnEveryOs() {
        Path root = dir.resolve("root");

        assertEquals("a.txt", FolderToCsv.relativePath(root, root.resolve("a.txt")));
        assertEquals("x/y/z.txt", FolderToCsv.relativePath(root, root.resolve("x").resolve("y").resolve("z.txt")));
    }

    @Test
    void sha256OfKnownContents() throws Exception {
        assertEquals(SHA256_EMPTY, FolderToCsv.sha256Hex(Files.write(dir.resolve("empty"), new byte[0])));
        assertEquals(SHA256_ABC, FolderToCsv.sha256Hex(Files.writeString(dir.resolve("abc"), "abc")));
    }

    @Test
    void sha256OfFileLargerThanTheReadBuffer() throws Exception {
        byte[] data = new byte[3 * MB + 3];
        new Random(42).nextBytes(data);
        Path f = Files.write(dir.resolve("big.bin"), data);

        String expected = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        assertEquals(expected, FolderToCsv.sha256Hex(f));
    }

    @Test
    void sha256OfFileWhoseSizeIsAnExactMultipleOfTheReadBuffer() throws Exception {
        byte[] data = new byte[2 * MB];
        new Random(43).nextBytes(data);
        Path f = Files.write(dir.resolve("big.bin"), data);

        String expected = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        assertEquals(expected, FolderToCsv.sha256Hex(f));
    }

    @Test
    void reusedReadBufferDoesNotLeakDataBetweenFiles() throws Exception {
        byte[] data = new byte[2 * MB];
        new Random(44).nextBytes(data);
        FolderToCsv.sha256Hex(Files.write(dir.resolve("big.bin"), data));

        assertEquals(SHA256_ABC, FolderToCsv.sha256Hex(Files.writeString(dir.resolve("abc"), "abc")));
        assertEquals(SHA256_EMPTY, FolderToCsv.sha256Hex(Files.write(dir.resolve("empty"), new byte[0])));
    }

    @Test
    void describeFillsEveryColumn() throws Exception {
        Path root = Files.createDirectory(dir.resolve("root"));
        Path f = Files.writeString(Files.createDirectories(root.resolve("sub")).resolve("notes.md"), "abc");
        Files.setLastModifiedTime(f, FileTime.from(Instant.parse("2024-05-30T13:45:07.123Z")));

        assertArrayEquals(new String[]{"sub/notes.md", "notes.md", "md", "3", "2024-05-30T13:45:07.123Z", SHA256_ABC},
                FolderToCsv.describe(root, f));
    }

    @Test
    void modifiedTimeWithoutFractionMatchesInstantToString() throws Exception {
        Path f = Files.writeString(dir.resolve("a.txt"), "x");
        Files.setLastModifiedTime(f, FileTime.from(Instant.parse("1999-12-31T23:59:59Z")));

        assertEquals("1999-12-31T23:59:59Z", FolderToCsv.describe(dir, f)[4]);
    }

    @Test
    void csvWriterFollowsRfc4180() {
        StringWriter sw = new StringWriter();
        try (ICSVWriter w = FolderToCsv.newCsvWriter(sw)) {
            w.writeNext(new String[]{"plain", "with,comma", "with \"quote\"", "multi\nline", "", "back\\slash"}, false);
            w.writeNext(new String[]{"second", "row"}, false);
        } catch (IOException e) {
            fail(e);
        }

        assertEquals("plain,\"with,comma\",\"with \"\"quote\"\"\",\"multi\nline\",,back\\slash\r\n"
                + "second,row\r\n", sw.toString());
    }

    // ---------------------------------------------------------------- ordering

    @Test
    void ordersFilesBeforeFoldersAndBothByName() throws Exception {
        Path root = Files.createDirectory(dir.resolve("root"));
        // Root: files z.txt, B.txt, a.txt and folders a, c, b.
        touch(root, "z.txt");
        touch(root, "B.txt");
        touch(root, "a.txt");
        touch(root, "c/2.txt");
        touch(root, "c/1.txt");
        touch(root, "a/y/deep.txt");
        touch(root, "a/x/inner.txt");
        touch(root, "a/m.txt");
        touch(root, "a/k.txt");
        touch(root, "b/only.txt");
        Files.createDirectories(root.resolve("b/empty"));

        assertEquals(List.of(
                        "B.txt", "a.txt", "z.txt",           // root files; 'B' < 'a' (String.compareTo)
                        "a/k.txt", "a/m.txt",                // folder a: files first
                        "a/x/inner.txt", "a/y/deep.txt",     // then its sub-folders
                        "b/only.txt",                        // b/empty adds nothing
                        "c/1.txt", "c/2.txt"),
                paths(runOk(root)));
    }

    @Test
    void fileNamedLikeAFolderStillComesFirst() throws Exception {
        Path root = Files.createDirectory(dir.resolve("root"));
        touch(root, "0/inside.txt");
        touch(root, "zzz");

        assertEquals(List.of("zzz", "0/inside.txt"), paths(runOk(root)));
    }

    @Test
    void ordersByFullNameNotByExtension() throws Exception {
        Path root = Files.createDirectory(dir.resolve("root"));
        touch(root, "file10.txt");
        touch(root, "file2.txt");
        touch(root, "file1.txt");
        touch(root, "file.txt");
        touch(root, "file-a.txt");

        assertEquals(List.of("file-a.txt", "file.txt", "file1.txt", "file10.txt", "file2.txt"), paths(runOk(root)));
    }

    @Test
    void handlesDeepNesting() throws Exception {
        Path root = Files.createDirectory(dir.resolve("root"));
        StringBuilder rel = new StringBuilder();
        for (int i = 0; i < 30; i++) rel.append("d").append(i).append('/');
        touch(root, rel + "leaf.txt");

        assertEquals(List.of(rel + "leaf.txt"), paths(runOk(root)));
    }

    // ---------------------------------------------------------------- CSV content

    @Test
    void writesHeaderAndOneRowPerFileWithAllColumns() throws Exception {
        Path root = Files.createDirectory(dir.resolve("root"));
        Path a = Files.writeString(root.resolve("a.txt"), "abc");
        Path e = Files.write(Files.createDirectory(root.resolve("sub")).resolve("empty"), new byte[0]);
        Files.setLastModifiedTime(a, FileTime.from(Instant.parse("2024-05-30T13:45:07.123Z")));
        Files.setLastModifiedTime(e, FileTime.from(Instant.parse("2020-01-01T00:00:00Z")));
        Path csv = dir.resolve("out.csv");

        Result r = run(root.toString(), csv.toString());

        assertEquals(0, r.exitCode(), r.err());
        String raw = Files.readString(csv, StandardCharsets.UTF_8);
        assertEquals("path,name,extension,size,modified,sha256\r\n"
                + "a.txt,a.txt,txt,3,2024-05-30T13:45:07.123Z," + SHA256_ABC + "\r\n"
                + "sub/empty,empty,,0,2020-01-01T00:00:00Z," + SHA256_EMPTY + "\r\n", raw);
    }

    @Test
    void escapesNamesThatNeedQuotingAndRoundTripsThroughAnRfc4180Parser() throws Exception {
        Path root = Files.createDirectory(dir.resolve("root"));
        List<String> names = List.of("with,comma.txt", "with space.txt", "it's.txt", "семья.txt", "日本語.txt", "emoji😀.txt");
        for (String n : names) {
            try {
                Files.writeString(root.resolve(n), n);
            } catch (InvalidPathException | IOException e) {
                abort("File system cannot store the name " + n + ": " + e);
            }
        }

        List<String[]> rows = runOk(root);

        assertEquals(names.stream().sorted().toList(), rows.stream().map(row -> row[1]).toList());
        for (String[] row : rows) {
            assertEquals(row[1], row[0]);
            byte[] content = row[1].getBytes(StandardCharsets.UTF_8);
            assertEquals(Integer.toString(content.length), row[3]);
            assertEquals(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content)), row[5]);
        }
        String raw = Files.readString(dir.resolve("out.csv"), StandardCharsets.UTF_8);
        assertTrue(raw.contains("\"with,comma.txt\",\"with,comma.txt\",txt,"), raw);
    }

    @Test
    void quotesAndNewlinesInNamesAreEscaped() throws Exception {
        assumeTrue(!isWindows(), "Windows does not allow '\"' or newlines in file names");
        Path root = Files.createDirectory(dir.resolve("root"));
        String name = "say \"hi\"\nnow.txt";
        try {
            Files.writeString(root.resolve(name), "abc");
        } catch (InvalidPathException | IOException e) {
            abort("File system cannot store the name: " + e);
        }

        List<String[]> rows = runOk(root);

        assertEquals(1, rows.size());
        assertEquals(name, rows.get(0)[0]);
        assertEquals(name, rows.get(0)[1]);
        assertTrue(Files.readString(dir.resolve("out.csv")).contains("\"say \"\"hi\"\"\nnow.txt\""));
    }

    @Test
    void emptyRootGivesHeaderOnly() throws Exception {
        Path root = Files.createDirectory(dir.resolve("root"));
        Files.createDirectories(root.resolve("a/b/c"));
        Path csv = dir.resolve("out.csv");

        Result r = run(root.toString(), csv.toString());

        assertEquals(0, r.exitCode(), r.err());
        assertEquals("path,name,extension,size,modified,sha256\r\n", Files.readString(csv));
        assertTrue(r.out().contains("Found 0 file(s), 0 byte(s)."), r.out());
        assertTrue(r.out().contains("Done. 0 file(s) listed, 0 byte(s); 0 failed, 0 skipped."), r.out());
    }

    @Test
    void listsHiddenFiles() throws Exception {
        Path root = Files.createDirectory(dir.resolve("root"));
        Path hidden = touch(root, ".hidden");
        touch(root, ".git/config");
        if (isWindows()) Files.setAttribute(hidden, "dos:hidden", true);

        assertEquals(List.of(".hidden", ".git/config"), paths(runOk(root)));
    }

    @Test
    void outputCsvInsideRootIsNotListed() throws Exception {
        Path root = Files.createDirectory(dir.resolve("root"));
        touch(root, "a.txt");
        touch(root, "sub/b.txt");
        touch(root, "other/listing.csv"); // same name, different folder: listed
        Path csv = root.resolve("sub").resolve("listing.csv");

        Result r = run(root.toString(), csv.toString());

        assertEquals(0, r.exitCode(), r.err());
        assertEquals(List.of("a.txt", "other/listing.csv", "sub/b.txt"), paths(readCsv(csv)));
    }

    @Test
    void overwritesExistingCsvAndCreatesMissingParentFolders() throws Exception {
        Path root = Files.createDirectory(dir.resolve("root"));
        touch(root, "a.txt");
        Path csv = dir.resolve("x/y/out.csv");

        assertEquals(0, run(root.toString(), csv.toString()).exitCode());
        Files.writeString(csv, "old content that is longer than the new one ".repeat(100));
        assertEquals(0, run(root.toString(), csv.toString()).exitCode());

        assertEquals(List.of("a.txt"), paths(readCsv(csv)));
    }

    @Test
    void acceptsRelativeAndUnnormalizedRootPath() throws Exception {
        Path root = Files.createDirectory(dir.resolve("root"));
        touch(root, "a.txt");
        Path csv = dir.resolve("out.csv");

        Result r = run(root.resolve("..").resolve("root").resolve(".").toString(), csv.toString());

        assertEquals(0, r.exitCode(), r.err());
        assertEquals(List.of("a.txt"), paths(readCsv(csv)));
    }

    // ---------------------------------------------------------------- progress

    @Test
    void printsProgressAndSummary() throws Exception {
        Path root = Files.createDirectory(dir.resolve("root"));
        Files.write(root.resolve("a.bin"), new byte[3 * MB]);
        Files.write(Files.createDirectory(root.resolve("s")).resolve("b.bin"), new byte[MB]);

        Result r = run(root.toString(), dir.resolve("out.csv").toString());

        assertEquals(0, r.exitCode(), r.err());
        assertTrue(r.out().contains("Listing files in: " + root), r.out());
        assertTrue(r.out().contains("Writing CSV to  : " + dir.resolve("out.csv")), r.out());
        assertTrue(r.out().contains("Found 2 file(s), 4194304 byte(s). Hashing..."), r.out());
        assertTrue(r.out().contains("[1/2]  75.0% 3.0/4.0 MB a.bin"), r.out());
        assertTrue(r.out().contains("[2/2] 100.0% 4.0/4.0 MB s/b.bin"), r.out());
        assertTrue(r.out().contains("Done. 2 file(s) listed, 4194304 byte(s); 0 failed, 0 skipped."), r.out());
        assertEquals("", r.err());
    }

    @Test
    void progressPercentFollowsBytesNotFileCount() throws Exception {
        Path root = Files.createDirectory(dir.resolve("root"));
        Files.write(root.resolve("a.bin"), new byte[MB / 2]);
        Files.write(root.resolve("b.bin"), new byte[MB / 2]);
        Files.write(root.resolve("c.bin"), new byte[11 * MB]);

        Result r = run(root.toString(), dir.resolve("out.csv").toString());

        assertEquals(0, r.exitCode(), r.err());
        // Two of three files are done at only 8.3% of the bytes. MB values line up under each other.
        assertTrue(r.out().contains("[1/3]   4.2%  0.5/12.0 MB a.bin"), r.out());
        assertTrue(r.out().contains("[2/3]   8.3%  1.0/12.0 MB b.bin"), r.out());
        assertTrue(r.out().contains("[3/3] 100.0% 12.0/12.0 MB c.bin"), r.out());
    }

    @Test
    void withoutHashesProgressPercentFollowsFileCount() throws Exception {
        Path root = Files.createDirectory(dir.resolve("root"));
        Files.write(root.resolve("a.bin"), new byte[MB / 2]);
        Files.write(root.resolve("b.bin"), new byte[MB / 2]);
        Files.write(root.resolve("c.bin"), new byte[11 * MB]);

        Result r = run("--nohash", root.toString(), dir.resolve("out.csv").toString());

        assertEquals(0, r.exitCode(), r.err());
        // No file is read, so the bytes say nothing about the time left.
        assertTrue(r.out().contains("[1/3]  33.3% a.bin" + System.lineSeparator()), r.out());
        assertTrue(r.out().contains("[2/3]  66.7% b.bin" + System.lineSeparator()), r.out());
        assertTrue(r.out().contains("[3/3] 100.0% c.bin" + System.lineSeparator()), r.out());
        assertFalse(r.out().contains(" MB "), r.out());
    }

    @Test
    void printsProgressWhileAFileIsBeingHashed() throws Exception {
        Path root = Files.createDirectory(dir.resolve("root"));
        Files.write(root.resolve("a.bin"), new byte[MB]);
        Files.write(root.resolve("b.bin"), new byte[3 * MB]);
        Path csv = dir.resolve("out.csv");
        ByteArrayOutputStream out = new ByteArrayOutputStream();

        // Interval 0: a progress line after every 64 KB read.
        int code = FolderToCsv.run(new String[]{root.toString(), csv.toString()},
                new PrintStream(out, true, StandardCharsets.UTF_8), System.err, 0);

        assertEquals(0, code);
        String text = out.toString(StandardCharsets.UTF_8);
        assertTrue(text.contains("[1/2]   1.6% 0.1/4.0 MB a.bin (hashing, 0.1/1.0 MB of this file)"), text);
        assertTrue(text.contains("[1/2]  25.0% 1.0/4.0 MB a.bin" + System.lineSeparator()), text);
        // The second file's line adds to what the first one already processed.
        assertTrue(text.contains("[2/2]  26.6% 1.1/4.0 MB b.bin (hashing, 0.1/3.0 MB of this file)"), text);
        assertTrue(text.contains("[2/2] 100.0% 4.0/4.0 MB b.bin" + System.lineSeparator()), text);
        // A finished file gets its normal line, not a "still hashing" one.
        assertFalse(text.contains("1.0/1.0 MB of this file"), text);
        assertFalse(text.contains("3.0/3.0 MB of this file"), text);
        assertEquals(List.of("a.bin", "b.bin"), paths(readCsv(csv)));
    }

    @Test
    void shortHashingPrintsNoInFileProgress() throws Exception {
        Path root = Files.createDirectory(dir.resolve("root"));
        Files.write(root.resolve("a.bin"), new byte[MB]);

        Result r = run(root.toString(), dir.resolve("out.csv").toString());

        assertEquals(0, r.exitCode(), r.err());
        assertFalse(r.out().contains("(hashing"), r.out());
    }

    @Test
    void sha256ReportsGrowingByteCountsAndKeepsTheHash() throws Exception {
        byte[] data = new byte[3 * MB + 3];
        new Random(7).nextBytes(data);
        Path f = Files.write(dir.resolve("big.bin"), data);
        List<Long> reports = new ArrayList<>();

        String hash = FolderToCsv.sha256Hex(f, 0, reports::add);

        assertEquals(FolderToCsv.sha256Hex(f), hash);
        assertTrue(reports.size() > 1, reports.toString());
        for (int i = 1; i < reports.size(); i++) assertTrue(reports.get(i) > reports.get(i - 1), reports.toString());
        assertEquals(data.length, reports.get(reports.size() - 1));
    }

    @Test
    void sha256DoesNotReportBeforeTheIntervalHasPassed() throws Exception {
        Path f = Files.write(dir.resolve("big.bin"), new byte[MB]);
        List<Long> reports = new ArrayList<>();

        FolderToCsv.sha256Hex(f, Long.MAX_VALUE, reports::add);

        assertEquals(List.of(), reports);
    }

    @Test
    void describeDoesNotReportAFileThatIsFullyHashed() throws Exception {
        Path big = Files.write(dir.resolve("big.bin"), new byte[3 * MB]);
        Path empty = Files.write(dir.resolve("empty.bin"), new byte[0]);
        List<Long> reports = new ArrayList<>();

        FolderToCsv.describe(dir, big, 0, (done, size) -> {
            assertEquals(3 * MB, size);
            reports.add(done);
        });
        FolderToCsv.describe(dir, empty, 0, (done, size) -> fail("empty file reported"));

        assertFalse(reports.isEmpty());
        assertTrue(reports.stream().allMatch(done -> done < 3 * MB), reports.toString());
    }

    @Test
    void eachRowIsOnDiskBeforeItsProgressLineIsPrinted() throws Exception {
        Path root = Files.createDirectory(dir.resolve("root"));
        touch(root, "a.txt");
        touch(root, "b.txt");
        touch(root, "s/c.txt");
        Path csv = dir.resolve("out.csv");

        // Each time a "Found" or progress line completes, counts the lines another reader of the CSV sees.
        List<Integer> linesOnDisk = new ArrayList<>();
        OutputStream watcher = new OutputStream() {
            private final ByteArrayOutputStream line = new ByteArrayOutputStream();

            @Override
            public void write(int b) throws IOException {
                line.write(b);
                if (b != '\n') return;
                String text = line.toString(StandardCharsets.UTF_8);
                line.reset();
                if (text.startsWith("Found") || text.startsWith("  [")) {
                    linesOnDisk.add(Files.readAllLines(csv, StandardCharsets.UTF_8).size());
                }
            }
        };

        int code = FolderToCsv.run(new String[]{root.toString(), csv.toString()},
                new PrintStream(watcher, true, StandardCharsets.UTF_8), System.err);

        assertEquals(0, code);
        assertEquals(List.of(1, 2, 3, 4), linesOnDisk); // the header, then one more row per file
    }

    // ---------------------------------------------------------------- arguments

    @Test
    void wrongArgumentCountPrintsUsage() {
        for (String[] args : List.of(new String[0], new String[]{"one"}, new String[]{"a", "b", "c"})) {
            Result r = run(args);
            assertEquals(2, r.exitCode(), Arrays.toString(args));
            assertTrue(r.err().contains(
                    "Usage: java -jar disk-catalog-1.0.jar [-c|--continue] [-r|--retry] [--nohash]"), r.err());
        }
    }

    @Test
    void unknownOptionPrintsUsage() throws Exception {
        Path root = Files.createDirectory(dir.resolve("root"));

        Result r = run("-x", root.toString(), dir.resolve("out.csv").toString());

        assertEquals(2, r.exitCode());
        assertTrue(r.err().contains("Unknown option: -x"), r.err());
        assertTrue(r.err().contains("Usage:"), r.err());
        assertFalse(Files.exists(dir.resolve("out.csv")));
    }

    @Test
    void rejectsMissingRoot() {
        Path csv = dir.resolve("out.csv");

        Result r = run(dir.resolve("nope").toString(), csv.toString());

        assertEquals(2, r.exitCode());
        assertTrue(r.err().contains("Root folder does not exist or is not a directory"), r.err());
        assertFalse(Files.exists(csv));
    }

    @Test
    void rejectsRootThatIsAFile() throws Exception {
        Path file = touch(dir, "file.txt");

        Result r = run(file.toString(), dir.resolve("out.csv").toString());

        assertEquals(2, r.exitCode());
        assertTrue(r.err().contains("Root folder does not exist or is not a directory"), r.err());
    }

    @Test
    void rejectsOutputThatIsADirectory() throws Exception {
        Path root = Files.createDirectory(dir.resolve("root"));

        Result r = run(root.toString(), dir.toString());

        assertEquals(2, r.exitCode());
        assertTrue(r.err().contains("Output CSV path is a directory"), r.err());
    }

    @Test
    void failsWhenOutputCannotBeCreated() throws Exception {
        Path root = Files.createDirectory(dir.resolve("root"));
        Path blocker = touch(dir, "blocker"); // a file where a parent folder is needed

        Result r = run(root.toString(), blocker.resolve("out.csv").toString());

        assertEquals(1, r.exitCode());
        assertTrue(r.err().contains("Cannot create the folder of the output CSV"), r.err());
    }

    // ---------------------------------------------------------------- unreadable entries and links

    @Test
    void unreadableFileIsListedWithEmptyPropertiesAndReported() throws Exception {
        Path root = Files.createDirectory(dir.resolve("root"));
        Path a = Files.writeString(root.resolve("a.txt"), "abc");
        Path locked = touch(root, "b.txt");
        Path c = Files.writeString(Files.createDirectory(root.resolve("sub")).resolve("c"), "");
        Files.setLastModifiedTime(a, FileTime.from(Instant.parse("2024-05-30T13:45:07Z")));
        Files.setLastModifiedTime(c, FileTime.from(Instant.parse("2020-01-01T00:00:00Z")));
        Path csv = dir.resolve("out.csv");

        Result r;
        if (isWindows()) {
            // Windows byte-range locks are mandatory: any other handle fails to read the file.
            try (FileChannel ch = FileChannel.open(locked, StandardOpenOption.WRITE);
                 FileLock ignored = ch.lock()) {
                r = run(root.toString(), csv.toString());
            }
        } else {
            Files.setPosixFilePermissions(locked, PosixFilePermissions.fromString("---------"));
            try {
                assumeTrue(!Files.isReadable(locked), "running as root, permissions are not enforced");
                r = run(root.toString(), csv.toString());
            } finally {
                Files.setPosixFilePermissions(locked, PosixFilePermissions.fromString("rw-------"));
            }
        }

        assertEquals(1, r.exitCode());
        assertTrue(r.err().contains("[FAIL] b.txt : "), r.err());
        assertFalse(r.err().contains("a.txt") || r.err().contains("sub/c"), r.err());
        assertTrue(r.out().contains("[2/3]") && r.out().contains("b.txt"), r.out());
        assertTrue(r.out().contains("[3/3] 100.0%"), r.out()); // the failed file's bytes count as processed
        assertTrue(r.out().contains("Done. 3 file(s) listed, 3 byte(s); 1 failed, 0 skipped."), r.out());
        assertEquals("path,name,extension,size,modified,sha256\r\n"
                + "a.txt,a.txt,txt,3,2024-05-30T13:45:07Z," + SHA256_ABC + "\r\n"
                + "b.txt,b.txt,txt,,,\r\n"
                + "sub/c,c,,0,2020-01-01T00:00:00Z," + SHA256_EMPTY + "\r\n",
                Files.readString(csv, StandardCharsets.UTF_8));
    }

    @Test
    void unreadableRowKeepsPathNameAndExtensionOnly() {
        Path root = dir.resolve("root");

        assertArrayEquals(new String[]{"x/y/report.final.pdf", "report.final.pdf", "pdf", "", "", ""},
                FolderToCsv.unreadableRow(root, root.resolve("x").resolve("y").resolve("report.final.pdf")));
        assertArrayEquals(new String[]{"Makefile", "Makefile", "", "", "", ""},
                FolderToCsv.unreadableRow(root, root.resolve("Makefile")));
    }

    @Test
    void severalUnreadableFilesDoNotStopTheListing() throws Exception {
        assumeTrue(isWindows() || supportsPosix(), "needs file locks or POSIX permissions");
        Path root = Files.createDirectory(dir.resolve("root"));
        List<Path> files = new ArrayList<>();
        for (int i = 0; i < 6; i++) files.add(touch(root, "f" + i + ".txt"));
        List<Path> blocked = List.of(files.get(0), files.get(2), files.get(5)); // first, middle and last
        Path csv = dir.resolve("out.csv");

        List<FileChannel> locks = new ArrayList<>();
        Result r;
        try {
            for (Path b : blocked) {
                if (isWindows()) {
                    FileChannel ch = FileChannel.open(b, StandardOpenOption.WRITE);
                    locks.add(ch);
                    ch.lock();
                } else {
                    Files.setPosixFilePermissions(b, PosixFilePermissions.fromString("---------"));
                    assumeTrue(!Files.isReadable(b), "running as root, permissions are not enforced");
                }
            }
            r = run(root.toString(), csv.toString());
        } finally {
            for (FileChannel ch : locks) ch.close();
            if (!isWindows()) {
                for (Path b : blocked) Files.setPosixFilePermissions(b, PosixFilePermissions.fromString("rw-------"));
            }
        }

        assertEquals(1, r.exitCode());
        assertTrue(r.out().contains("Done. 6 file(s) listed"), r.out());
        assertTrue(r.out().contains("3 failed"), r.out());
        List<String[]> rows = readCsv(csv);
        assertEquals(List.of("f0.txt", "f1.txt", "f2.txt", "f3.txt", "f4.txt", "f5.txt"), paths(rows));
        for (int i = 0; i < 6; i++) {
            String[] row = rows.get(i);
            boolean isBlocked = i == 0 || i == 2 || i == 5;
            assertTrue(r.err().contains("[FAIL] f" + i + ".txt") == isBlocked, r.err());
            assertEquals(isBlocked, row[5].isEmpty(), Arrays.toString(row));
            assertEquals(isBlocked, row[4].isEmpty(), Arrays.toString(row));
            assertEquals(isBlocked, row[3].isEmpty(), Arrays.toString(row));
            assertEquals("txt", row[2]);
        }
    }

    @Test
    void unreadableFolderIsReportedAndTheRestIsListed() throws Exception {
        assumeTrue(supportsPosix(), "needs POSIX permissions");
        Path root = Files.createDirectory(dir.resolve("root"));
        touch(root, "a/1.txt");
        Path closed = Files.createDirectories(root.resolve("b"));
        touch(root, "b/hidden.txt");
        touch(root, "c/3.txt");
        Path csv = dir.resolve("out.csv");

        Result r;
        Files.setPosixFilePermissions(closed, PosixFilePermissions.fromString("---------"));
        try {
            assumeTrue(!Files.isReadable(closed), "running as root, permissions are not enforced");
            r = run(root.toString(), csv.toString());
        } finally {
            Files.setPosixFilePermissions(closed, PosixFilePermissions.fromString("rwx------"));
        }

        assertEquals(1, r.exitCode());
        assertTrue(r.err().contains("[FAIL] b : cannot list folder"), r.err());
        assertEquals(List.of("a/1.txt", "c/3.txt"), paths(readCsv(csv)));
    }

    @Test
    void followsLinkToFile() throws Exception {
        Path root = Files.createDirectory(dir.resolve("root"));
        Path target = Files.writeString(dir.resolve("outside.txt"), "abc");
        symlink(root.resolve("link.txt"), target);

        List<String[]> rows = runOk(root);

        assertEquals(1, rows.size());
        assertEquals("link.txt", rows.get(0)[0]);
        assertEquals("3", rows.get(0)[3]);
        assertEquals(SHA256_ABC, rows.get(0)[5]);
    }

    @Test
    void followsLinkToFolderAndListsItLikeAFolder() throws Exception {
        Path root = Files.createDirectory(dir.resolve("root"));
        touch(dir, "outside/x.txt");
        touch(root, "z.txt");
        folderLink(root.resolve("linked"), dir.resolve("outside"));

        assertEquals(List.of("z.txt", "linked/x.txt"), paths(runOk(root)));
    }

    @Test
    void skipsLinkBackToAParentFolder() throws Exception {
        Path root = Files.createDirectory(dir.resolve("root"));
        touch(root, "a.txt");
        touch(root, "sub/b.txt");
        folderLink(root.resolve("sub").resolve("loop"), root);
        Path csv = dir.resolve("out.csv");

        Result r = run(root.toString(), csv.toString());

        assertEquals(0, r.exitCode(), r.err());
        assertTrue(r.err().contains("[SKIP] sub/loop : link back to a parent folder"), r.err());
        assertTrue(r.out().contains("0 failed, 1 skipped."), r.out());
        assertEquals(List.of("a.txt", "sub/b.txt"), paths(readCsv(csv)));
    }

    @Test
    void sameFolderLinkedTwiceIsListedTwice() throws Exception {
        Path root = Files.createDirectory(dir.resolve("root"));
        touch(dir, "shared/s.txt");
        folderLink(root.resolve("one"), dir.resolve("shared"));
        folderLink(root.resolve("two"), dir.resolve("shared"));

        assertEquals(List.of("one/s.txt", "two/s.txt"), paths(runOk(root)));
    }

    @Test
    void skipsBrokenLink() throws Exception {
        Path root = Files.createDirectory(dir.resolve("root"));
        touch(root, "a.txt");
        symlink(root.resolve("broken"), dir.resolve("does-not-exist"));
        Path csv = dir.resolve("out.csv");

        Result r = run(root.toString(), csv.toString());

        assertEquals(0, r.exitCode(), r.err());
        assertTrue(r.err().contains("[SKIP] broken : not a regular file or folder"), r.err());
        assertEquals(List.of("a.txt"), paths(readCsv(csv)));
    }

    // ---------------------------------------------------------------- continue mode

    private static final String FAKE_A = "a".repeat(64);
    private static final String FAKE_B = "b".repeat(64);
    private static final String FAKE_C = "c".repeat(64);

    @Test
    void continueReusesHashesOfUnchangedFilesOnly() throws Exception {
        Path root = Files.createDirectory(dir.resolve("root"));
        Path same = Files.writeString(root.resolve("same.txt"), "abc");
        Path grown = Files.writeString(root.resolve("grown.txt"), "abc");
        Path touched = Files.writeString(root.resolve("touched.txt"), "abc");
        Path gone = Files.writeString(root.resolve("gone.txt"), "abc");
        Path csv = dir.resolve("out.csv");
        assertEquals(0, run(root.toString(), csv.toString()).exitCode());
        // A fake hash in the CSV shows whether a file's hash was taken from it or computed again.
        replaceHashes(csv, FAKE_A);

        Files.writeString(grown, "abcd");                                          // size changed
        Files.setLastModifiedTime(touched, FileTime.from(Instant.parse("2001-01-01T00:00:00Z"))); // time changed
        Files.delete(gone);
        Files.writeString(root.resolve("new.txt"), "abc");

        Result r = run("-c", root.toString(), csv.toString());

        assertEquals(0, r.exitCode(), r.err());
        Map<String, String> hashes = hashesByPath(readCsv(csv));
        assertEquals(List.of("grown.txt", "new.txt", "same.txt", "touched.txt"), List.copyOf(hashes.keySet()));
        assertEquals(FAKE_A, hashes.get("same.txt"));
        assertEquals(FolderToCsv.sha256Hex(grown), hashes.get("grown.txt"));
        assertEquals(SHA256_ABC, hashes.get("touched.txt"));
        assertEquals(SHA256_ABC, hashes.get("new.txt"));
        assertFalse(Files.exists(dir.resolve("out.csv_prev")), "the previous CSV is deleted at the end");
        assertTrue(r.out().contains("Previous CSV    : " + dir.resolve("out.csv_prev") + " (4 hash(es) to reuse)"), r.out());
        assertTrue(r.out().contains("Found 4 file(s), 13 byte(s); 1 unchanged since the previous CSV, 3 to hash (10 byte(s))."), r.out());
        assertTrue(r.out().contains("same.txt (unchanged)"), r.out());
        assertFalse(r.out().contains("new.txt (unchanged)"), r.out());
        assertTrue(r.out().contains("Done. 4 file(s) listed, 13 byte(s); 1 hash(es) reused from the previous CSV, 0 failed, 0 skipped."), r.out());
    }

    @Test
    void continueOptionMayComeLastInItsLongForm() throws Exception {
        Path root = Files.createDirectory(dir.resolve("root"));
        Files.writeString(root.resolve("a.txt"), "abc");
        Path csv = dir.resolve("out.csv");
        assertEquals(0, run(root.toString(), csv.toString()).exitCode());
        replaceHashes(csv, FAKE_A);

        Result r = run(root.toString(), csv.toString(), "--continue");

        assertEquals(0, r.exitCode(), r.err());
        assertEquals(FAKE_A, hashesByPath(readCsv(csv)).get("a.txt"));
    }

    @Test
    void continueKeepsTheRowsOtherColumnsFresh() throws Exception {
        Path root = Files.createDirectory(dir.resolve("root"));
        Path a = Files.writeString(root.resolve("a.txt"), "abc");
        Files.setLastModifiedTime(a, FileTime.from(Instant.parse("2024-05-30T13:45:07.123Z")));
        Path csv = dir.resolve("out.csv");
        writeCsv(csv, List.<String[]>of(new String[]{"a.txt", "old name", "old", "3", "2024-05-30T13:45:07.123Z", FAKE_A}));

        Result r = run("-c", root.toString(), csv.toString());

        assertEquals(0, r.exitCode(), r.err());
        assertEquals("path,name,extension,size,modified,sha256\r\n"
                + "a.txt,a.txt,txt,3,2024-05-30T13:45:07.123Z," + FAKE_A + "\r\n", Files.readString(csv));
    }

    @Test
    void continueRehashesFilesThatHadNoHash() throws Exception {
        Path root = Files.createDirectory(dir.resolve("root"));
        Path a = Files.writeString(root.resolve("a.txt"), "abc");
        Files.setLastModifiedTime(a, FileTime.from(Instant.parse("2024-05-30T13:45:07Z")));
        Path csv = dir.resolve("out.csv");
        writeCsv(csv, List.<String[]>of(new String[]{"a.txt", "a.txt", "txt", "", "", ""}));

        Result r = run("-c", root.toString(), csv.toString());

        assertEquals(0, r.exitCode(), r.err());
        assertEquals(SHA256_ABC, hashesByPath(readCsv(csv)).get("a.txt"));
        assertTrue(r.out().contains("(0 hash(es) to reuse)"), r.out());
    }

    @Test
    void continueProgressCountsOnlyTheBytesToHash() throws Exception {
        Path root = Files.createDirectory(dir.resolve("root"));
        Files.write(root.resolve("a.bin"), new byte[3 * MB]);
        Path csv = dir.resolve("out.csv");
        assertEquals(0, run(root.toString(), csv.toString()).exitCode());
        Files.write(root.resolve("b.bin"), new byte[MB]);

        Result r = run("-c", root.toString(), csv.toString());

        assertEquals(0, r.exitCode(), r.err());
        assertTrue(r.out().contains("[1/2]   0.0% 0.0/1.0 MB a.bin (unchanged)"), r.out());
        assertTrue(r.out().contains("[2/2] 100.0% 1.0/1.0 MB b.bin" + System.lineSeparator()), r.out());
        assertTrue(r.out().contains("Done. 2 file(s) listed, 4194304 byte(s); 1 hash(es) reused"), r.out());
    }

    @Test
    void continueNeedsAnExistingCsv() throws Exception {
        Path root = Files.createDirectory(dir.resolve("root"));
        touch(root, "a.txt");
        Path csv = dir.resolve("out.csv");

        Result r = run("-c", root.toString(), csv.toString());

        assertEquals(2, r.exitCode());
        assertTrue(r.err().contains("In continue mode the output CSV must already exist: " + csv), r.err());
        assertFalse(Files.exists(csv));
        assertFalse(Files.exists(dir.resolve("out.csv_prev")));
    }

    @Test
    void continueRefusesACsvNotWrittenByTheTool() throws Exception {
        Path root = Files.createDirectory(dir.resolve("root"));
        touch(root, "a.txt");
        Path csv = Files.writeString(dir.resolve("out.csv"), "name,amount\r\nrent,1000\r\n");

        Result r = run("-c", root.toString(), csv.toString());

        assertEquals(2, r.exitCode());
        assertTrue(r.err().contains("Not a CSV written by FolderToCsv"), r.err());
        assertEquals("name,amount\r\nrent,1000\r\n", Files.readString(csv), "left untouched");
        assertFalse(Files.exists(dir.resolve("out.csv_prev")));
    }

    @Test
    void continueAfterAnInterruptedRunIgnoresTheCutLastRow() throws Exception {
        Path root = Files.createDirectory(dir.resolve("root"));
        Path a = Files.writeString(root.resolve("a.txt"), "abc");
        Path b = Files.writeString(root.resolve("b.txt"), "abc");
        Files.writeString(root.resolve("c.txt"), "abc");
        Path csv = dir.resolve("out.csv");
        String[] rowA = FolderToCsv.describe(root, a);
        String[] rowB = FolderToCsv.describe(root, b);
        rowA[5] = FAKE_A;
        rowB[5] = FAKE_B;
        writeCsv(csv, List.of(rowA, rowB));
        String full = Files.readString(csv);
        Files.writeString(csv, full.substring(0, full.length() - 10)); // b.txt's hash is cut short

        Result r = run("-c", root.toString(), csv.toString());

        assertEquals(0, r.exitCode(), r.err());
        Map<String, String> hashes = hashesByPath(readCsv(csv));
        assertEquals(FAKE_A, hashes.get("a.txt"));
        assertEquals(SHA256_ABC, hashes.get("b.txt"));
        assertEquals(SHA256_ABC, hashes.get("c.txt"));
    }

    @Test
    void continueAfterARunCutInsideAQuotedName() throws Exception {
        Path root = Files.createDirectory(dir.resolve("root"));
        Path a = Files.writeString(root.resolve("a.txt"), "abc");
        Files.writeString(root.resolve("with,comma.txt"), "abc");
        Path csv = dir.resolve("out.csv");
        String[] rowA = FolderToCsv.describe(root, a);
        rowA[5] = FAKE_A;
        writeCsv(csv, List.<String[]>of(rowA));
        Files.writeString(csv, "\"with,com", StandardOpenOption.APPEND); // a quote that never ends

        Result r = run("-c", root.toString(), csv.toString());

        assertEquals(0, r.exitCode(), r.err());
        Map<String, String> hashes = hashesByPath(readCsv(csv));
        assertEquals(FAKE_A, hashes.get("a.txt"));
        assertEquals(SHA256_ABC, hashes.get("with,comma.txt"));
    }

    @Test
    void continueAcceptsAnEmptyCsvLeftBeforeItsHeader() throws Exception {
        Path root = Files.createDirectory(dir.resolve("root"));
        touch(root, "a.txt");
        Path csv = Files.write(dir.resolve("out.csv"), new byte[0]);

        Result r = run("-c", root.toString(), csv.toString());

        assertEquals(0, r.exitCode(), r.err());
        assertEquals(List.of("a.txt"), paths(readCsv(csv)));
    }

    @Test
    void continueAfterAnInterruptedContinueRunUsesBothFiles() throws Exception {
        Path root = Files.createDirectory(dir.resolve("root"));
        Path a = Files.writeString(root.resolve("a.txt"), "abc");
        Path b = Files.writeString(root.resolve("b.txt"), "abc");
        Path c = Files.writeString(root.resolve("c.txt"), "abc");
        Path csv = dir.resolve("out.csv");
        Path prev = dir.resolve("out.csv_prev");
        // The older full listing was moved to _prev; the newer run got as far as a.txt.
        String[] rowA = FolderToCsv.describe(root, a);
        String[] rowB = FolderToCsv.describe(root, b);
        String[] rowC = FolderToCsv.describe(root, c);
        rowA[5] = FAKE_A;
        rowB[5] = FAKE_B;
        rowC[5] = FAKE_C;
        writeCsv(prev, List.of(rowA.clone(), rowB, rowC));
        rowA[5] = FAKE_C;
        writeCsv(csv, List.<String[]>of(rowA));

        Result r = run("-c", root.toString(), csv.toString());

        assertEquals(0, r.exitCode(), r.err());
        assertEquals(Map.of("a.txt", FAKE_C, "b.txt", FAKE_B, "c.txt", FAKE_C), hashesByPath(readCsv(csv)));
        assertFalse(Files.exists(prev));
        assertFalse(Files.exists(dir.resolve("out.csv_prev.tmp")));
    }

    @Test
    void continueWithOnlyThePreviousCsvLeft() throws Exception {
        Path root = Files.createDirectory(dir.resolve("root"));
        Path a = Files.writeString(root.resolve("a.txt"), "abc");
        Path csv = dir.resolve("out.csv");
        String[] rowA = FolderToCsv.describe(root, a);
        rowA[5] = FAKE_A;
        writeCsv(dir.resolve("out.csv_prev"), List.<String[]>of(rowA));

        Result r = run("-c", root.toString(), csv.toString());

        assertEquals(0, r.exitCode(), r.err());
        assertEquals(FAKE_A, hashesByPath(readCsv(csv)).get("a.txt"));
        assertFalse(Files.exists(dir.resolve("out.csv_prev")));
    }

    @Test
    void continueDoesNotListThePreviousCsvInsideRoot() throws Exception {
        Path root = Files.createDirectory(dir.resolve("root"));
        touch(root, "a.txt");
        Path csv = root.resolve("listing.csv");
        assertEquals(0, run(root.toString(), csv.toString()).exitCode());

        Result r = run("-c", root.toString(), csv.toString());

        assertEquals(0, r.exitCode(), r.err());
        assertEquals(List.of("a.txt"), paths(readCsv(csv)));
        assertFalse(Files.exists(root.resolve("listing.csv_prev")));
    }

    @Test
    void continueReusesTheHashOfALockedButUnchangedFile() throws Exception {
        assumeTrue(isWindows(), "needs Windows mandatory file locks");
        Path root = Files.createDirectory(dir.resolve("root"));
        Path locked = Files.writeString(root.resolve("locked.db"), "abc");
        Path csv = dir.resolve("out.csv");
        assertEquals(0, run(root.toString(), csv.toString()).exitCode());

        Result r;
        try (FileChannel ch = FileChannel.open(locked, StandardOpenOption.WRITE);
             FileLock ignored = ch.lock()) {
            r = run("-c", root.toString(), csv.toString());
        }

        assertEquals(0, r.exitCode(), r.err());
        assertEquals(SHA256_ABC, hashesByPath(readCsv(csv)).get("locked.db"));
    }

    @Test
    void previousCsvPathAppendsPrevToTheName() {
        assertEquals(dir.resolve("list.csv_prev"), FolderToCsv.previousCsvPath(dir.resolve("list.csv")));
        assertEquals(dir.resolve("list_prev"), FolderToCsv.previousCsvPath(dir.resolve("list")));
    }

    // ---------------------------------------------------------------- --nohash

    @Test
    void nohashLeavesTheHashColumnEmpty() throws Exception {
        Path root = Files.createDirectory(dir.resolve("root"));
        Path a = Files.writeString(root.resolve("a.txt"), "abc");
        Path e = Files.write(Files.createDirectory(root.resolve("sub")).resolve("empty"), new byte[0]);
        Files.setLastModifiedTime(a, FileTime.from(Instant.parse("2024-05-30T13:45:07.123Z")));
        Files.setLastModifiedTime(e, FileTime.from(Instant.parse("2020-01-01T00:00:00Z")));
        Path csv = dir.resolve("out.csv");

        Result r = run(root.toString(), csv.toString(), "--nohash");

        assertEquals(0, r.exitCode(), r.err());
        assertEquals("path,name,extension,size,modified,sha256\r\n"
                + "a.txt,a.txt,txt,3,2024-05-30T13:45:07.123Z,\r\n"
                + "sub/empty,empty,,0,2020-01-01T00:00:00Z,\r\n", Files.readString(csv, StandardCharsets.UTF_8));
        assertTrue(r.out().contains("Found 2 file(s), 3 byte(s). Listing without hashes..."), r.out());
        assertTrue(r.out().contains("[2/2] 100.0%"), r.out());
        assertTrue(r.out().contains("Done. 2 file(s) listed, 3 byte(s); 0 failed, 0 skipped."), r.out());
    }

    @Test
    void nohashDoesNotReadTheFiles() throws Exception {
        assumeTrue(isWindows(), "needs Windows mandatory file locks");
        Path root = Files.createDirectory(dir.resolve("root"));
        Path locked = Files.writeString(root.resolve("locked.db"), "abc");
        Path csv = dir.resolve("out.csv");

        Result r;
        try (FileChannel ch = FileChannel.open(locked, StandardOpenOption.WRITE);
             FileLock ignored = ch.lock()) {
            r = run("--nohash", root.toString(), csv.toString());
        }

        assertEquals(0, r.exitCode(), r.err());
        String[] row = readCsv(csv).get(0);
        assertEquals("3", row[3]);
        assertFalse(row[4].isEmpty());
        assertEquals("", row[5]);
    }

    @Test
    void nohashPrintsNoInFileProgress() throws Exception {
        Path root = Files.createDirectory(dir.resolve("root"));
        Files.write(root.resolve("a.bin"), new byte[MB]);
        ByteArrayOutputStream out = new ByteArrayOutputStream();

        int code = FolderToCsv.run(new String[]{"--nohash", root.toString(), dir.resolve("out.csv").toString()},
                new PrintStream(out, true, StandardCharsets.UTF_8), System.err, 0);

        assertEquals(0, code);
        assertFalse(out.toString(StandardCharsets.UTF_8).contains("(hashing"));
    }

    @Test
    void describeWithoutHash() throws Exception {
        Path f = Files.writeString(dir.resolve("notes.md"), "abc");
        Files.setLastModifiedTime(f, FileTime.from(Instant.parse("2024-05-30T13:45:07Z")));

        assertArrayEquals(new String[]{"notes.md", "notes.md", "md", "3", "2024-05-30T13:45:07Z", ""},
                FolderToCsv.describe(dir, f, false, new FolderToCsv.PreviousHashes(), 0,
                        (done, size) -> fail("nothing is hashed")));
    }

    @Test
    void nohashCannotBeCombinedWithContinue() throws Exception {
        Path root = Files.createDirectory(dir.resolve("root"));
        touch(root, "a.txt");
        Path csv = dir.resolve("out.csv");
        assertEquals(0, run(root.toString(), csv.toString()).exitCode());
        String before = Files.readString(csv);

        Result r = run("-c", "--nohash", root.toString(), csv.toString());

        assertEquals(2, r.exitCode());
        assertTrue(r.err().contains("--continue and --nohash cannot be used together"), r.err());
        assertEquals(before, Files.readString(csv));
        assertFalse(Files.exists(dir.resolve("out.csv_prev")));
    }

    @Test
    void continueFromANohashCsvHashesEveryFile() throws Exception {
        Path root = Files.createDirectory(dir.resolve("root"));
        Files.writeString(root.resolve("a.txt"), "abc");
        Path csv = dir.resolve("out.csv");
        assertEquals(0, run("--nohash", root.toString(), csv.toString()).exitCode());

        Result r = run("-c", root.toString(), csv.toString());

        assertEquals(0, r.exitCode(), r.err());
        assertEquals(SHA256_ABC, hashesByPath(readCsv(csv)).get("a.txt"));
        assertTrue(r.out().contains("(0 hash(es) to reuse)"), r.out());
    }

    // ---------------------------------------------------------------- retry mode

    @Test
    void retryCompletesOnlyRowsWithMissingDataAndKeepsTheRest() throws Exception {
        Path root = Files.createDirectory(dir.resolve("root"));
        Path a = Files.writeString(root.resolve("a.txt"), "abc");
        Path b = Files.writeString(root.resolve("b.txt"), "abc");
        Path c = Files.writeString(Files.createDirectory(root.resolve("sub")).resolve("c.txt"), "abcd");
        Files.writeString(root.resolve("new.txt"), "not in the CSV, so not added");
        Files.setLastModifiedTime(b, FileTime.from(Instant.parse("2024-05-30T13:45:07Z")));
        Files.setLastModifiedTime(c, FileTime.from(Instant.parse("2020-01-01T00:00:00Z")));
        String[] rowA = FolderToCsv.describe(root, a);
        rowA[5] = FAKE_A; // complete: must be kept as it is, not re-read
        Path csv = dir.resolve("out.csv");
        writeCsv(csv, List.of(
                rowA,
                new String[]{"b.txt", "b.txt", "txt", "", "", ""},                         // unreadable last time
                new String[]{"gone.txt", "gone.txt", "txt", "", "", ""},                   // deleted since
                new String[]{"sub/c.txt", "c.txt", "txt", "4", "2020-01-01T00:00:00Z", ""})); // listed with --nohash

        Result r = run("-r", root.toString(), csv.toString());

        assertEquals(1, r.exitCode(), r.err());
        assertEquals("path,name,extension,size,modified,sha256\r\n"
                + String.join(",", rowA) + "\r\n"
                + "b.txt,b.txt,txt,3,2024-05-30T13:45:07Z," + SHA256_ABC + "\r\n"
                + "gone.txt,gone.txt,txt,,,\r\n"
                + "sub/c.txt,c.txt,txt,4,2020-01-01T00:00:00Z," + FolderToCsv.sha256Hex(c) + "\r\n",
                Files.readString(csv, StandardCharsets.UTF_8));
        assertTrue(r.out().contains("Retrying CSV    : " + csv), r.out());
        assertTrue(r.out().contains("Found 4 row(s), 3 with missing data. Retrying..."), r.out());
        assertTrue(r.out().contains("[1/3] OK     b.txt (3 byte(s))"), r.out());
        assertTrue(r.out().contains("[2/3] FAILED gone.txt"), r.out());
        assertTrue(r.out().contains("[3/3] OK     sub/c.txt (4 byte(s))"), r.out());
        assertTrue(r.err().contains("[FAIL] gone.txt : java.io.IOException: file not found"), r.err());
        assertTrue(r.out().contains("Done. 3 file(s) had missing data: 2 completed, 1 still missing."), r.out());
        assertFalse(Files.exists(dir.resolve("out.csv.tmp")));
    }

    @Test
    void retryWithNothingMissingExits0AndKeepsTheContent() throws Exception {
        Path root = Files.createDirectory(dir.resolve("root"));
        touch(root, "a.txt");
        touch(root, "with,comma.txt");
        Path csv = dir.resolve("out.csv");
        assertEquals(0, run(root.toString(), csv.toString()).exitCode());
        byte[] before = Files.readAllBytes(csv);

        Result r = run("--retry", root.toString(), csv.toString());

        assertEquals(0, r.exitCode(), r.err());
        assertArrayEquals(before, Files.readAllBytes(csv));
        assertTrue(r.out().contains("Found 2 row(s), 0 with missing data."), r.out());
        assertTrue(r.out().contains("Done. 0 file(s) had missing data: 0 completed, 0 still missing."), r.out());
    }

    @Test
    void retryAfterALockIsReleased() throws Exception {
        assumeTrue(isWindows(), "needs Windows mandatory file locks");
        Path root = Files.createDirectory(dir.resolve("root"));
        Path locked = Files.writeString(root.resolve("locked.db"), "abc");
        Path csv = dir.resolve("out.csv");

        Result first;
        Result stillLocked;
        try (FileChannel ch = FileChannel.open(locked, StandardOpenOption.WRITE);
             FileLock ignored = ch.lock()) {
            first = run(root.toString(), csv.toString());
            stillLocked = run("-r", root.toString(), csv.toString());
        }
        Result retried = run("-r", root.toString(), csv.toString());

        assertEquals(1, first.exitCode());
        assertEquals(1, stillLocked.exitCode());
        assertTrue(stillLocked.out().contains("[1/1] FAILED locked.db"), stillLocked.out());
        assertTrue(stillLocked.out().contains("1 file(s) had missing data: 0 completed, 1 still missing."), stillLocked.out());
        assertEquals(0, retried.exitCode(), retried.err());
        assertTrue(retried.out().contains("[1/1] OK     locked.db"), retried.out());
        assertEquals(SHA256_ABC, hashesByPath(readCsv(csv)).get("locked.db"));
    }

    @Test
    void retryCompletesARowCutShortByAnInterruptedRun() throws Exception {
        Path root = Files.createDirectory(dir.resolve("root"));
        Path a = Files.writeString(root.resolve("a.txt"), "abc");
        Path csv = dir.resolve("out.csv");
        writeCsv(csv, List.<String[]>of(FolderToCsv.describe(root, a)));
        String full = Files.readString(csv);
        Files.writeString(csv, full.substring(0, full.length() - 10)); // the hash is cut short

        Result r = run("-r", root.toString(), csv.toString());

        assertEquals(0, r.exitCode(), r.err());
        assertEquals(SHA256_ABC, hashesByPath(readCsv(csv)).get("a.txt"));
        assertTrue(r.out().contains("1 completed, 0 still missing."), r.out());
    }

    @Test
    void retryDropsALastLineCutInsideAQuotedNameWithAWarning() throws Exception {
        Path root = Files.createDirectory(dir.resolve("root"));
        Path a = Files.writeString(root.resolve("a.txt"), "abc");
        Path csv = dir.resolve("out.csv");
        writeCsv(csv, List.<String[]>of(FolderToCsv.describe(root, a)));
        Files.writeString(csv, "\"with,com", StandardOpenOption.APPEND);

        Result r = run("-r", root.toString(), csv.toString());

        assertEquals(0, r.exitCode(), r.err());
        assertTrue(r.err().contains("[WARN] the last line of the CSV is cut short"), r.err());
        assertEquals(List.of("a.txt"), paths(readCsv(csv)));
    }

    @Test
    void retryDoesNotReadOutsideTheRootFolder() throws Exception {
        Path root = Files.createDirectory(dir.resolve("root"));
        Files.writeString(dir.resolve("outside.txt"), "abc");
        Path csv = dir.resolve("out.csv");
        writeCsv(csv, List.<String[]>of(new String[]{"../outside.txt", "outside.txt", "txt", "", "", ""}));

        Result r = run("-r", root.toString(), csv.toString());

        assertEquals(1, r.exitCode());
        assertTrue(r.err().contains("path is outside the root folder"), r.err());
        assertEquals("", readCsv(csv).get(0)[5]);
    }

    @Test
    void retryNeedsAnExistingCsv() throws Exception {
        Path root = Files.createDirectory(dir.resolve("root"));
        Path csv = dir.resolve("out.csv");

        Result r = run("-r", root.toString(), csv.toString());

        assertEquals(2, r.exitCode());
        assertTrue(r.err().contains("In retry mode the CSV must already exist: " + csv), r.err());
        assertFalse(Files.exists(csv));
    }

    @Test
    void retryRefusesACsvNotWrittenByTheTool() throws Exception {
        Path root = Files.createDirectory(dir.resolve("root"));
        Path csv = Files.writeString(dir.resolve("out.csv"), "name,amount\r\nrent,\r\n");

        Result r = run("-r", root.toString(), csv.toString());

        assertEquals(2, r.exitCode());
        assertTrue(r.err().contains("Not a CSV written by FolderToCsv"), r.err());
        assertEquals("name,amount\r\nrent,\r\n", Files.readString(csv));
    }

    @Test
    void retryCannotBeCombinedWithTheOtherOptions() throws Exception {
        Path root = Files.createDirectory(dir.resolve("root"));
        Path csv = Files.writeString(dir.resolve("out.csv"), "path,name,extension,size,modified,sha256\r\n");

        Result withContinue = run("-r", "-c", root.toString(), csv.toString());
        Result withNohash = run("--nohash", "--retry", root.toString(), csv.toString());

        assertEquals(2, withContinue.exitCode());
        assertTrue(withContinue.err().contains("--retry cannot be used together with --continue"), withContinue.err());
        assertEquals(2, withNohash.exitCode());
        assertTrue(withNohash.err().contains("--retry cannot be used together with --nohash"), withNohash.err());
    }

    @Test
    void resolveRelativeStaysInsideRoot() throws Exception {
        Path root = dir.resolve("root");

        assertEquals(root.resolve("x").resolve("y.txt"), FolderToCsv.resolveRelative(root, "x/y.txt"));
        assertThrows(IOException.class, () -> FolderToCsv.resolveRelative(root, "../y.txt"));
        assertThrows(IOException.class, () -> FolderToCsv.resolveRelative(root, "x/../.."));
        assertThrows(IOException.class, () -> FolderToCsv.resolveRelative(root, ""));
    }

    @Test
    void isCompleteNeedsSizeModifiedAndAValidHash() {
        assertTrue(FolderToCsv.isComplete(new String[]{"a", "a", "", "1", "2020-01-01T00:00:00Z", FAKE_A}));
        assertFalse(FolderToCsv.isComplete(new String[]{"a", "a", "", "", "2020-01-01T00:00:00Z", FAKE_A}));
        assertFalse(FolderToCsv.isComplete(new String[]{"a", "a", "", "1", "", FAKE_A}));
        assertFalse(FolderToCsv.isComplete(new String[]{"a", "a", "", "1", "2020-01-01T00:00:00Z", ""}));
        assertFalse(FolderToCsv.isComplete(new String[]{"a", "a", "", "1", "2020-01-01T00:00:00Z", "abc"}));
        assertFalse(FolderToCsv.isComplete(new String[]{"a", "a", ""}));
    }

    // ---------------------------------------------------------------- utilities

    /** Writes a CSV as the tool does: the header, then the rows. */
    private static void writeCsv(Path csv, List<String[]> rows) throws IOException {
        try (ICSVWriter w = FolderToCsv.newCsvWriter(Files.newBufferedWriter(csv, StandardCharsets.UTF_8))) {
            w.writeNext(FolderToCsv.HEADER, false);
            for (String[] row : rows) w.writeNext(row, false);
        }
    }

    /** Sets the sha256 of every row of the CSV to hash. */
    private static void replaceHashes(Path csv, String hash) throws Exception {
        List<String[]> rows = readCsv(csv);
        for (String[] row : rows) row[5] = hash;
        writeCsv(csv, rows);
    }

    private static Map<String, String> hashesByPath(List<String[]> rows) {
        Map<String, String> hashes = new LinkedHashMap<>();
        for (String[] row : rows) hashes.put(row[0], row[5]);
        return hashes;
    }

    private Result run(String... args) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int code = FolderToCsv.run(args,
                new PrintStream(out, true, StandardCharsets.UTF_8),
                new PrintStream(err, true, StandardCharsets.UTF_8));
        return new Result(code, out.toString(StandardCharsets.UTF_8), err.toString(StandardCharsets.UTF_8));
    }

    /** Runs the tool on root into dir/out.csv, expects success and returns the data rows. */
    private List<String[]> runOk(Path root) throws Exception {
        Path csv = dir.resolve("out.csv");
        Result r = run(root.toString(), csv.toString());
        assertEquals(0, r.exitCode(), r.err());
        return readCsv(csv);
    }

    /** Parses the CSV with opencsv's RFC 4180 parser, checks the header and returns the data rows. */
    static List<String[]> readCsv(Path csv) throws Exception {
        try (CSVReader reader = new CSVReaderBuilder(Files.newBufferedReader(csv, StandardCharsets.UTF_8))
                .withCSVParser(new RFC4180ParserBuilder().build())
                .build()) {
            List<String[]> rows = reader.readAll();
            assertArrayEquals(FolderToCsv.HEADER, rows.get(0));
            for (String[] row : rows) assertEquals(6, row.length, Arrays.toString(row));
            return rows.subList(1, rows.size());
        }
    }

    static List<String> paths(List<String[]> rows) {
        return rows.stream().map(row -> row[0]).toList();
    }

    /** Creates the file (and its folders) at a '/'-separated path below base. */
    private static Path touch(Path base, String rel) throws IOException {
        Path p = base;
        for (String part : rel.split("/")) p = p.resolve(part);
        Files.createDirectories(p.getParent());
        return Files.writeString(p, rel);
    }

    private static void symlink(Path link, Path target) {
        try {
            Files.createSymbolicLink(link, target);
        } catch (IOException | UnsupportedOperationException e) {
            abort("Cannot create symbolic links here (on Windows this needs Developer Mode or admin): " + e);
        }
    }

    /**
     * Links a folder: a junction on Windows (needs no special rights, and is what Windows users
     * meet most), a symbolic link elsewhere.
     */
    private void folderLink(Path link, Path target) throws IOException, InterruptedException {
        if (!isWindows()) {
            symlink(link, target);
            return;
        }
        Process p = new ProcessBuilder("cmd", "/c", "mklink", "/J", link.toString(), target.toString())
                .redirectErrorStream(true)
                .start();
        String output = new String(p.getInputStream().readAllBytes());
        assertEquals(0, p.waitFor(), output);
        assertTrue(Files.isDirectory(link), output);
        junctions.add(link);
    }

    /** @TempDir cannot delete junctions, so remove them (not their targets) first. */
    @AfterEach
    void deleteJunctions() throws IOException {
        for (Path j : junctions) Files.deleteIfExists(j);
    }

    private static boolean isWindows() {
        return System.getProperty("os.name").toLowerCase().startsWith("windows");
    }

    private static boolean supportsPosix() {
        return FileSystems.getDefault().supportedFileAttributeViews().contains("posix");
    }
}
