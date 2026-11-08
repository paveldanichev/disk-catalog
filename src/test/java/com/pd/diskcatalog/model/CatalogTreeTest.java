package com.pd.diskcatalog.model;

import com.pd.diskcatalog.core.FolderToCsv;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Tests of {@link CatalogTree} built from a single catalog. */
class CatalogTreeTest {

    private static final String H1 = "1".repeat(64);
    private static final String H2 = "2".repeat(64);

    @TempDir
    Path dir;

    static String[] row(String path, String size, String modified, String sha) {
        String name = path.substring(path.lastIndexOf('/') + 1);
        int dot = name.lastIndexOf('.');
        return new String[]{path, name, dot <= 0 ? "" : name.substring(dot + 1), size, modified, sha};
    }

    @Test
    void buildsFoldersFromPathsWithTotals() {
        CatalogTree t = CatalogTree.of("list.csv", List.of(
                row("a.txt", "10", "2024-01-01T00:00:00Z", H1),
                row("photos/2024/x.jpg", "100", "2024-01-02T00:00:00Z", H2),
                row("photos/2024/y.jpg", "200", "2024-01-03T00:00:00Z", H2),
                row("photos/z.png", "5", "2024-01-04T00:00:00Z", H1)));

        FolderNode root = t.root();
        assertEquals("list.csv", root.name());
        assertTrue(root.isRoot());
        assertEquals(4, root.totalFiles());
        assertEquals(315, root.totalSize());
        assertEquals(2, root.totalFolders());
        assertEquals(List.of("a.txt"), root.files().stream().map(FileEntry::name).toList());

        FolderNode photos = root.folder("photos");
        assertEquals("photos", photos.path());
        assertEquals(3, photos.totalFiles());
        assertEquals(305, photos.totalSize());
        FolderNode y2024 = t.folderAt("photos/2024");
        assertSame(y2024, photos.folder("2024"));
        assertEquals("photos/2024", y2024.path());
        assertEquals(List.of(root, photos, y2024), y2024.pathFromRoot());
        assertEquals(300, y2024.totalSize());
        assertSame(root, t.folderAt(""));
        assertNull(t.folderAt("nope"));

        FileEntry x = y2024.files().get(0);
        assertEquals("photos/2024/x.jpg", x.path());
        assertEquals("jpg", x.extension());
        assertEquals(100L, x.current().size());
        assertEquals(Instant.parse("2024-01-02T00:00:00Z"), x.current().modified());
        assertTrue(x.current().hasHash());
        assertNull(x.status());
        assertSame(y2024, x.folder());
        assertFalse(t.isComparison());
    }

    @Test
    void aFolderIsModifiedWhenTheNewestFileBelowItWas() {
        CatalogTree t = CatalogTree.of("list.csv", List.of(
                row("a.txt", "10", "2024-01-01T00:00:00Z", H1),
                row("photos/2024/x.jpg", "100", "2024-03-05T10:00:00Z", H2),
                row("photos/2024/y.jpg", "200", "2024-01-03T00:00:00Z", H2),
                row("photos/z.png", "5", "2024-02-04T00:00:00Z", H1),
                row("photos/broken.png", "", "", ""),        // unreadable: no time
                row("empty/unreadable.bin", "", "", "")));

        assertEquals(Instant.parse("2024-03-05T10:00:00Z"), t.root().latestModified());
        assertEquals(Instant.parse("2024-03-05T10:00:00Z"), t.folderAt("photos").latestModified(),
                "a sub-folder's newer file counts for the folder");
        assertEquals(Instant.parse("2024-03-05T10:00:00Z"), t.folderAt("photos/2024").latestModified());
        assertNull(t.folderAt("empty").latestModified(), "no file with a time");
    }

    @Test
    void foldersAreOrderedLikeExplorer() {
        CatalogTree t = CatalogTree.of("c", List.of(
                row("b/1", "1", "", ""), row("A/1", "1", "", ""), row("a/1", "1", "", ""), row("C/1", "1", "", "")));

        assertEquals(List.of("A", "a", "b", "C"), t.root().folders().stream().map(FolderNode::name).toList());
    }

    @Test
    void unreadableRowsAreKeptWithUnknownSizeAndCounted() {
        CatalogTree t = CatalogTree.of("c", List.of(
                row("ok.txt", "3", "2024-01-01T00:00:00Z", H1),
                row("locked.db", "", "", "")));

        assertEquals(1, t.unreadableCount());
        FileEntry locked = t.root().files().get(1);
        assertEquals(List.of(locked), t.unreadableFiles());
        assertNull(locked.current().size());
        assertFalse(locked.current().isReadable());
        assertEquals(3, t.root().totalSize());
        assertEquals(2, t.root().totalFiles());
    }

    @Test
    void blankAndShortRowsDoNotBreakTheTree() {
        CatalogTree t = CatalogTree.of("c", List.of(
                new String[]{""},
                new String[]{"short/file.md"},
                row("x", "1", "", "")));

        assertEquals(2, t.root().totalFiles());
        FileEntry shortRow = t.folderAt("short").files().get(0);
        assertEquals("md", shortRow.extension());
        assertNull(shortRow.current().size());
    }

    @Test
    void aPathListedTwiceIsKeptOnceWithAWarning() {
        CatalogTree t = CatalogTree.of("c", List.of(row("a", "1", "", ""), row("a", "2", "", "")));

        assertEquals(1, t.root().totalFiles());
        assertEquals(2L, t.root().files().get(0).current().size());
        assertEquals(1, t.warnings().size());
    }

    @Test
    void loadReadsACsvWrittenByFolderToCsv() throws Exception {
        Path root = Files.createDirectory(dir.resolve("root"));
        Files.writeString(root.resolve("a.txt"), "abc");
        Files.writeString(Files.createDirectories(root.resolve("sub/deeper")).resolve("with,comma.txt"), "x");
        Path csv = dir.resolve("list.csv");
        assertEquals(0, FolderToCsv.run(new String[]{root.toString(), csv.toString()},
                new java.io.PrintStream(java.io.OutputStream.nullOutputStream()), System.err, Long.MAX_VALUE,
                FolderToCsv.Listener.NONE));

        CatalogTree t = CatalogTree.load(csv);

        assertEquals("list.csv", t.root().name());
        assertEquals(2, t.root().totalFiles());
        assertEquals(4, t.root().totalSize());
        assertEquals("with,comma.txt", t.folderAt("sub/deeper").files().get(0).name());
        assertTrue(t.warnings().isEmpty());
    }

    @Test
    void loadRefusesACsvNotWrittenByTheTool() throws Exception {
        Path csv = Files.writeString(dir.resolve("other.csv"), "name,amount\r\nrent,1\r\n");

        assertThrows(FolderToCsv.NotAListingException.class, () -> CatalogTree.load(csv));
    }

    @Test
    void loadWarnsAboutALastLineCutShort() throws Exception {
        Path csv = Files.writeString(dir.resolve("cut.csv"),
                "path,name,extension,size,modified,sha256\r\na,a,,1,2024-01-01T00:00:00Z,\r\n\"b,cut");

        CatalogTree t = CatalogTree.load(csv);

        assertEquals(1, t.root().totalFiles());
        assertEquals(1, t.warnings().size());
    }
}
