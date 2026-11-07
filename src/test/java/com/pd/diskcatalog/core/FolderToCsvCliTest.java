package com.pd.diskcatalog.core;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * End-to-end tests of {@link FolderToCsv#main}. main() calls System.exit, so each test runs it in
 * a separate JVM (with the test classpath, which holds opencsv) and checks the exit code, the
 * console output and the CSV written.
 */
class FolderToCsvCliTest {

    @TempDir
    Path dir;

    private record Result(int exitCode, String out, String err) {
    }

    @Test
    void writesCsvAndExits0() throws Exception {
        Path root = Files.createDirectory(dir.resolve("root"));
        Files.writeString(root.resolve("b.txt"), "b");
        Files.writeString(Files.createDirectory(root.resolve("a")).resolve("c.txt"), "c");
        Files.writeString(root.resolve("a.txt"), "a");
        Path csv = dir.resolve("out").resolve("list.csv");

        Result r = run(root.toString(), csv.toString());

        assertEquals(0, r.exitCode(), r.err());
        assertTrue(r.out().contains("Found 3 file(s), 3 byte(s). Hashing..."), r.out());
        assertTrue(r.out().contains("Done. 3 file(s) listed, 3 byte(s); 0 failed, 0 skipped."), r.out());
        assertEquals(List.of("a.txt", "b.txt", "a/c.txt"), FolderToCsvTest.paths(FolderToCsvTest.readCsv(csv)));
    }

    @Test
    void continueModeReusesTheExistingCsvAndExits0() throws Exception {
        Path root = Files.createDirectory(dir.resolve("root"));
        Files.writeString(root.resolve("a.txt"), "a");
        Path csv = dir.resolve("list.csv");
        assertEquals(0, run(root.toString(), csv.toString()).exitCode());

        Result r = run("--continue", root.toString(), csv.toString());

        assertEquals(0, r.exitCode(), r.err());
        assertTrue(r.out().contains("a.txt (unchanged)"), r.out());
        assertEquals(List.of("a.txt"), FolderToCsvTest.paths(FolderToCsvTest.readCsv(csv)));
        assertFalse(Files.exists(dir.resolve("list.csv_prev")));
    }

    @Test
    void nohashLeavesTheHashColumnEmptyAndExits0() throws Exception {
        Path root = Files.createDirectory(dir.resolve("root"));
        Files.writeString(root.resolve("a.txt"), "a");
        Path csv = dir.resolve("list.csv");

        Result r = run("--nohash", root.toString(), csv.toString());

        assertEquals(0, r.exitCode(), r.err());
        assertEquals("", FolderToCsvTest.readCsv(csv).get(0)[5]);
    }

    @Test
    void retryCompletesTheMissingRowAndExits0() throws Exception {
        Path root = Files.createDirectory(dir.resolve("root"));
        Files.writeString(root.resolve("a.txt"), "a");
        Path csv = dir.resolve("list.csv");
        assertEquals(0, run("--nohash", root.toString(), csv.toString()).exitCode());

        Result r = run("-r", root.toString(), csv.toString());

        assertEquals(0, r.exitCode(), r.err());
        assertTrue(r.out().contains("1 file(s) had missing data: 1 completed, 0 still missing."), r.out());
        assertEquals(64, FolderToCsvTest.readCsv(csv).get(0)[5].length());
    }

    @Test
    void retryExits1WhenAFileIsStillMissing() throws Exception {
        Path root = Files.createDirectory(dir.resolve("root"));
        Path csv = Files.writeString(dir.resolve("list.csv"),
                "path,name,extension,size,modified,sha256\r\ngone.txt,gone.txt,txt,,,\r\n");

        Result r = run("--retry", root.toString(), csv.toString());

        assertEquals(1, r.exitCode());
        assertTrue(r.out().contains("FAILED gone.txt"), r.out());
    }

    @Test
    void continueModeExits2WithoutAnExistingCsv() throws Exception {
        Path root = Files.createDirectory(dir.resolve("root"));

        Result r = run("-c", root.toString(), dir.resolve("list.csv").toString());

        assertEquals(2, r.exitCode());
        assertTrue(r.err().contains("must already exist"), r.err());
    }

    @Test
    void printsUsageAndExits2WithoutArguments() throws Exception {
        Result r = run();

        assertEquals(2, r.exitCode());
        assertTrue(r.err().contains("Usage:"), r.err());
    }

    @Test
    void exits2ForMissingRoot() throws Exception {
        Result r = run(dir.resolve("nope").toString(), dir.resolve("out.csv").toString());

        assertEquals(2, r.exitCode());
        assertTrue(r.err().contains("Root folder does not exist or is not a directory"), r.err());
    }

    private Result run(String... args) throws IOException, InterruptedException {
        Path java = Path.of(System.getProperty("java.home"), "bin", "java");
        List<String> cmd = new ArrayList<>(List.of(java.toString(), "-cp", System.getProperty("java.class.path"),
                FolderToCsv.class.getName()));
        cmd.addAll(List.of(args));

        Path stdout = dir.resolve("stdout.txt");
        Path stderr = dir.resolve("stderr.txt");
        Process p = new ProcessBuilder(cmd)
                .redirectOutput(stdout.toFile())
                .redirectError(stderr.toFile())
                .start();
        assertTrue(p.waitFor(60, TimeUnit.SECONDS), "FolderToCsv did not finish in time");
        Result r = new Result(p.exitValue(), Files.readString(stdout), Files.readString(stderr));
        Files.delete(stdout);
        Files.delete(stderr);
        return r;
    }
}
