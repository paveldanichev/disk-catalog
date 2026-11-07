package com.pd.diskcatalog.core;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Tests of the {@link FolderToCsv.Listener} the GUI uses: progress callbacks and cancellation. */
class FolderToCsvListenerTest {

    private static final int MB = 1024 * 1024;

    @TempDir
    Path dir;

    private record Result(int exitCode, String out, String err) {
    }

    /** Records every callback, and cancels once cancelAfterFiles files are done (never when negative). */
    private static final class Recorder implements FolderToCsv.Listener {
        final List<String> events = new ArrayList<>();
        final int cancelAfterFiles;
        int done;
        int hashingCalls;
        boolean cancelWhileHashing;

        Recorder(int cancelAfterFiles) {
            this.cancelAfterFiles = cancelAfterFiles;
        }

        @Override
        public void scanning(int filesFound, String folder) {
            events.add("scan " + filesFound + " '" + folder + "'");
        }

        @Override
        public void started(int files, long bytesToProcess) {
            events.add("started " + files + " " + bytesToProcess);
        }

        @Override
        public void hashing(int number, int total, long bytesDone, long bytesTotal, String path,
                            long fileBytesDone, long fileSize) {
            hashingCalls++;
        }

        @Override
        public void fileDone(int number, int total, long bytesDone, long bytesTotal, String path) {
            done++;
            events.add("done " + number + "/" + total + " " + bytesDone + "/" + bytesTotal + " " + path);
        }

        @Override
        public boolean isCancelled() {
            if (cancelWhileHashing && hashingCalls > 2) return true;
            return cancelAfterFiles >= 0 && done >= cancelAfterFiles;
        }
    }

    private Result run(FolderToCsv.Listener listener, String... args) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int code = FolderToCsv.run(args, new PrintStream(out, true, StandardCharsets.UTF_8),
                new PrintStream(err, true, StandardCharsets.UTF_8), Long.MAX_VALUE, listener);
        return new Result(code, out.toString(StandardCharsets.UTF_8), err.toString(StandardCharsets.UTF_8));
    }

    private Path sampleTree() throws Exception {
        Path root = Files.createDirectory(dir.resolve("root"));
        Files.writeString(root.resolve("a.txt"), "abc");
        Files.writeString(root.resolve("b.txt"), "abcd");
        Files.writeString(Files.createDirectory(root.resolve("sub")).resolve("c.txt"), "ab");
        return root;
    }

    @Test
    void reportsScanningStartAndEveryFile() throws Exception {
        Path root = sampleTree();
        Path csv = dir.resolve("out.csv");
        Recorder r = new Recorder(-1);

        Result result = run(r, root.toString(), csv.toString());

        assertEquals(0, result.exitCode(), result.err());
        assertEquals(List.of(
                "scan 0 ''", "scan 2 'sub'",
                "started 3 9",
                "done 1/3 3/9 a.txt", "done 2/3 7/9 b.txt", "done 3/3 9/9 sub/c.txt"), r.events);
    }

    @Test
    void withoutHashesProgressIsByFileCount() throws Exception {
        Path root = sampleTree();
        Recorder r = new Recorder(-1);

        Result result = run(r, "--nohash", root.toString(), dir.resolve("out.csv").toString());

        assertEquals(0, result.exitCode(), result.err());
        assertEquals(List.of(
                "scan 0 ''", "scan 2 'sub'",
                "started 3 -1",
                "done 1/3 -1/-1 a.txt", "done 2/3 -1/-1 b.txt", "done 3/3 -1/-1 sub/c.txt"), r.events);
    }

    @Test
    void reportsHashingOfEveryBlock() throws Exception {
        Path root = Files.createDirectory(dir.resolve("root"));
        Files.write(root.resolve("big.bin"), new byte[MB]);
        Recorder r = new Recorder(-1);

        assertEquals(0, run(r, root.toString(), dir.resolve("out.csv").toString()).exitCode());

        assertEquals(16, r.hashingCalls); // 1 MB in 64 KB blocks
    }

    @Test
    void listenerDoesNotChangeThePrintedOutput() throws Exception {
        Path root = sampleTree();
        Result withListener = run(new Recorder(-1), root.toString(), dir.resolve("one.csv").toString());
        Result without = run(FolderToCsv.Listener.NONE, root.toString(), dir.resolve("two.csv").toString());

        assertEquals(without.out().replace("two.csv", "one.csv"), withListener.out());
        assertEquals(Files.readString(dir.resolve("two.csv")), Files.readString(dir.resolve("one.csv")));
    }

    @Test
    void cancelLeavesThePartialCsvThatContinueCompletes() throws Exception {
        Path root = sampleTree();
        Path csv = dir.resolve("out.csv");

        Result cancelled = run(new Recorder(1), root.toString(), csv.toString());

        assertEquals(FolderToCsv.CANCELLED, cancelled.exitCode());
        assertTrue(cancelled.out().contains("Cancelled."), cancelled.out());
        assertFalse(cancelled.out().contains("Done."), cancelled.out());
        assertEquals(List.of("a.txt"), FolderToCsvTest.paths(FolderToCsvTest.readCsv(csv)));

        Result continued = run(FolderToCsv.Listener.NONE, "--continue", root.toString(), csv.toString());

        assertEquals(0, continued.exitCode(), continued.err());
        assertTrue(continued.out().contains("a.txt (unchanged)"), continued.out());
        assertEquals(List.of("a.txt", "b.txt", "sub/c.txt"), FolderToCsvTest.paths(FolderToCsvTest.readCsv(csv)));
    }

    @Test
    void cancelWhileHashingDoesNotWriteTheHalfHashedFile() throws Exception {
        Path root = Files.createDirectory(dir.resolve("root"));
        Files.writeString(root.resolve("a.txt"), "abc");
        Files.write(root.resolve("big.bin"), new byte[MB]);
        Path csv = dir.resolve("out.csv");
        Recorder r = new Recorder(-1);
        r.cancelWhileHashing = true;

        Result result = run(r, root.toString(), csv.toString());

        assertEquals(FolderToCsv.CANCELLED, result.exitCode());
        assertEquals("", result.err(), "a cancelled file is not reported as failed");
        assertEquals(List.of("a.txt"), FolderToCsvTest.paths(FolderToCsvTest.readCsv(csv)));
    }

    @Test
    void cancelledContinueKeepsThePreviousCsv() throws Exception {
        Path root = sampleTree();
        Path csv = dir.resolve("out.csv");
        assertEquals(0, run(FolderToCsv.Listener.NONE, root.toString(), csv.toString()).exitCode());
        String full = Files.readString(csv);

        Result r = run(new Recorder(1), "-c", root.toString(), csv.toString());

        assertEquals(FolderToCsv.CANCELLED, r.exitCode());
        assertEquals(full, Files.readString(FolderToCsv.previousCsvPath(csv)), "the _prev file is kept");
        assertEquals(0, run(FolderToCsv.Listener.NONE, "-c", root.toString(), csv.toString()).exitCode());
        assertEquals(full, Files.readString(csv));
        assertFalse(Files.exists(FolderToCsv.previousCsvPath(csv)));
    }

    @Test
    void cancelledRetryLeavesTheCsvAsItWas() throws Exception {
        Path root = sampleTree();
        Path csv = dir.resolve("out.csv");
        assertEquals(0, run(FolderToCsv.Listener.NONE, "--nohash", root.toString(), csv.toString()).exitCode());
        byte[] before = Files.readAllBytes(csv);
        Recorder rec = new Recorder(1);

        Result r = run(rec, "--retry", root.toString(), csv.toString());

        assertEquals(FolderToCsv.CANCELLED, r.exitCode());
        assertArrayEquals(before, Files.readAllBytes(csv));
        assertFalse(Files.exists(dir.resolve("out.csv.tmp")));
        assertEquals("started 3 -1", rec.events.get(0));
        assertEquals("done 1/3 -1/-1 a.txt", rec.events.get(1));
    }

    @Test
    void cancelDuringTheScanWritesOnlyTheHeader() throws Exception {
        Path root = sampleTree();
        Path csv = dir.resolve("out.csv");
        FolderToCsv.Listener cancelAtOnce = new FolderToCsv.Listener() {
            @Override
            public boolean isCancelled() {
                return true;
            }
        };

        Result r = run(cancelAtOnce, root.toString(), csv.toString());

        assertEquals(FolderToCsv.CANCELLED, r.exitCode());
        assertEquals("path,name,extension,size,modified,sha256\r\n", Files.readString(csv));
    }
}
