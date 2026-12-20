package com.pd.diskcatalog.model;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import static com.pd.diskcatalog.model.CatalogTreeTest.row;
import static com.pd.diskcatalog.model.DiffStatus.*;
import static org.junit.jupiter.api.Assertions.*;

/** Tests of comparing two catalogs with {@link CatalogTree#compare}. */
class CatalogDiffTest {

    private static final String H1 = "1".repeat(64);
    private static final String H2 = "2".repeat(64);
    private static final String T1 = "2024-01-01T00:00:00Z";
    private static final String T2 = "2024-06-01T00:00:00Z";

    private static final List<String[]> FIRST = List.of(
            row("same.txt", "3", T1, H1),
            row("content.txt", "3", T1, H1),      // same size and time, other hash
            row("touched.txt", "3", T1, H1),      // other time, same hash
            row("grown.txt", "3", T1, H1),        // other size and hash
            row("old/gone.txt", "7", T1, H1),
            row("docs/a.md", "1", T1, H1));
    private static final List<String[]> SECOND = List.of(
            row("same.txt", "3", T1, H1),
            row("content.txt", "3", T1, H2),
            row("touched.txt", "3", T2, H1),
            row("grown.txt", "4", T1, H2),
            row("docs/a.md", "1", T1, H1),
            row("docs/new/b.md", "9", T2, H2));

    private static Map<String, DiffStatus> statuses(CatalogTree t) {
        return t.files().stream().collect(Collectors.toMap(FileEntry::path, FileEntry::status));
    }

    @Test
    void byHashAFileIsModifiedWhenItsHashDiffers() {
        CatalogTree t = CatalogTree.compare("1.csv", FIRST, "2.csv", SECOND, ModifiedCriterion.HASH);

        assertEquals(Map.of(
                "same.txt", UNCHANGED, "content.txt", MODIFIED, "touched.txt", UNCHANGED, "grown.txt", MODIFIED,
                "old/gone.txt", REMOVED, "docs/a.md", UNCHANGED, "docs/new/b.md", ADDED), statuses(t));
        assertEquals(0, t.fallbackCount());
        assertTrue(t.isComparison());
        assertEquals("1.csv", t.firstName());
        assertEquals("2.csv", t.secondName());
    }

    @Test
    void bySizeAndTimeAFileIsModifiedWhenEitherDiffers() {
        CatalogTree t = CatalogTree.compare("1.csv", FIRST, "2.csv", SECOND, ModifiedCriterion.SIZE_AND_TIME);

        Map<String, DiffStatus> s = statuses(t);
        assertEquals(UNCHANGED, s.get("same.txt"));
        assertEquals(UNCHANGED, s.get("content.txt"), "same size and time: the content change goes unseen");
        assertEquals(MODIFIED, s.get("touched.txt"));
        assertEquals(MODIFIED, s.get("grown.txt"));
    }

    @Test
    void changingTheCriterionReclassifiesAndUpdatesTheTotals() {
        CatalogTree t = CatalogTree.compare("1.csv", FIRST, "2.csv", SECOND, ModifiedCriterion.HASH);
        assertEquals(2, t.root().totalFiles(MODIFIED));

        t.setCriterion(ModifiedCriterion.SIZE_AND_TIME);

        assertEquals(ModifiedCriterion.SIZE_AND_TIME, t.criterion());
        assertEquals(2, t.root().totalFiles(MODIFIED));
        assertEquals(MODIFIED, statuses(t).get("touched.txt"));
        assertEquals(UNCHANGED, statuses(t).get("content.txt"));
    }

    @Test
    void withoutAHashTheHashCriterionFallsBackToSizeAndTime() {
        List<String[]> first = List.of(row("a", "1", T1, ""), row("b", "1", T1, ""), row("c", "1", T1, H1));
        List<String[]> second = List.of(row("a", "1", T1, H1), row("b", "1", T2, ""), row("c", "1", T1, H1));

        CatalogTree t = CatalogTree.compare("1", first, "2", second, ModifiedCriterion.HASH);

        assertEquals(Map.of("a", UNCHANGED, "b", MODIFIED, "c", UNCHANGED), statuses(t));
        assertEquals(2, t.fallbackCount());
        t.setCriterion(ModifiedCriterion.SIZE_AND_TIME);
        assertEquals(0, t.fallbackCount());
    }

    @Test
    void foldersCountTheirFilesPerStatus() {
        CatalogTree t = CatalogTree.compare("1", FIRST, "2", SECOND, ModifiedCriterion.HASH);
        FolderNode root = t.root();

        assertEquals(1, root.totalFiles(ADDED));
        assertEquals(1, root.totalFiles(REMOVED));
        assertEquals(2, root.totalFiles(MODIFIED));
        assertEquals(3, root.totalFiles(UNCHANGED));
        assertEquals(7, root.totalFiles());
        assertTrue(root.hasChanges());
        FolderNode docs = t.folderAt("docs");
        assertEquals(1, docs.totalFiles(ADDED));
        assertEquals(1, docs.totalFiles(UNCHANGED));
        assertFalse(t.folderAt("docs").folder("new").totalFiles(UNCHANGED) > 0);
        assertEquals(9 + 1, docs.totalSize(EnumSet.of(ADDED, UNCHANGED)));
        assertEquals(7, t.folderAt("old").totalSize(EnumSet.of(REMOVED)), "removed files count with their old size");
    }

    @Test
    void aFolderIsNewRemovedMixedOrUnchanged() {
        List<String[]> first = List.of(
                row("gone/a.txt", "1", T1, H1),
                row("gone/deep/b.txt", "1", T1, H1),
                row("same/c.txt", "1", T1, H1),
                row("edited/d.txt", "1", T1, H1),
                row("mixed/e.txt", "1", T1, H1),
                row("mixed/kept.txt", "1", T1, H1));
        List<String[]> second = List.of(
                row("new/a.txt", "1", T1, H1),
                row("new/deep/b.txt", "1", T1, H1),
                row("same/c.txt", "1", T1, H1),
                row("edited/d.txt", "2", T2, H2),
                row("mixed/kept.txt", "1", T1, H1),
                row("mixed/f.txt", "1", T1, H1));

        CatalogTree t = CatalogTree.compare("1", first, "2", second, ModifiedCriterion.HASH);

        assertEquals(ADDED, t.folderAt("new").status(), "every file below it is new");
        assertEquals(ADDED, t.folderAt("new/deep").status());
        assertEquals(REMOVED, t.folderAt("gone").status(), "every file below it is gone");
        assertEquals(UNCHANGED, t.folderAt("same").status());
        assertEquals(MODIFIED, t.folderAt("edited").status(), "changed files, but the folder is in both");
        assertEquals(MODIFIED, t.folderAt("mixed").status(), "a removed, an added and an unchanged file");
        assertEquals(MODIFIED, t.root().status());
        assertNull(CatalogTree.of("1", first).folderAt("gone").status(), "no status outside a comparison");
    }

    @Test
    void foldersKeepTheNewestTimeOfEachSidePerStatus() {
        String t3 = "2024-09-01T00:00:00Z";
        List<String[]> first = List.of(
                row("d/same.txt", "1", T1, H1),
                row("d/gone.txt", "1", T2, H1),
                row("d/sub/touched.txt", "1", T1, H1));
        List<String[]> second = List.of(
                row("d/same.txt", "1", T1, H1),
                row("d/sub/touched.txt", "1", t3, H1),   // newer time, same hash
                row("d/new.txt", "1", T2, H2));

        CatalogTree t = CatalogTree.compare("1", first, "2", second, ModifiedCriterion.HASH);
        FolderNode d = t.folderAt("d");

        assertEquals(Instant.parse(T2), d.latestModified(null, false));
        assertEquals(Instant.parse(t3), d.latestModified(null, true), "from the sub-folder");
        assertEquals(Instant.parse(t3), d.latestModified(), "the newest side");
        // Only the shown files count, like the sizes.
        assertEquals(Instant.parse(T1), d.latestModified(EnumSet.of(UNCHANGED), false));
        assertEquals(Instant.parse(T2), d.latestModified(EnumSet.of(ADDED), true));
        assertNull(d.latestModified(EnumSet.of(REMOVED), true), "a removed file has no second side");
        assertNull(d.latestModified(EnumSet.of(MODIFIED), true), "by hash, touched.txt is unchanged");
        assertNull(d.latestModified(EnumSet.noneOf(DiffStatus.class), true));

        // By size and time touched.txt is modified: the folder times follow its new status.
        t.setCriterion(ModifiedCriterion.SIZE_AND_TIME);
        assertEquals(Instant.parse(t3), d.latestModified(EnumSet.of(MODIFIED), true));
        assertEquals(Instant.parse(T1), d.latestModified(EnumSet.of(UNCHANGED), true));
    }

    @Test
    void visibilityFollowsTheShownStatuses() {
        CatalogTree t = CatalogTree.compare("1", FIRST, "2", SECOND, ModifiedCriterion.HASH);
        FolderNode root = t.root();
        Function<Set<DiffStatus>, List<String>> folders =
                shown -> root.visibleFolders(shown).stream().map(FolderNode::name).toList();
        Function<Set<DiffStatus>, List<String>> files =
                shown -> root.visibleFiles(shown).stream().map(FileEntry::name).toList();

        assertEquals(List.of("docs", "old"), folders.apply(null));
        assertEquals(List.of("old"), folders.apply(EnumSet.of(REMOVED)));
        assertEquals(List.of("docs"), folders.apply(EnumSet.of(ADDED)));
        assertEquals(List.of(), folders.apply(EnumSet.of(MODIFIED)));
        assertEquals(List.of("content.txt", "grown.txt"), files.apply(EnumSet.of(MODIFIED)));
        assertEquals(List.of("same.txt", "touched.txt"), files.apply(EnumSet.of(UNCHANGED)));
        assertEquals(List.of(), files.apply(EnumSet.noneOf(DiffStatus.class)));
        assertFalse(t.folderAt("docs/new").isVisible(EnumSet.of(REMOVED, MODIFIED, UNCHANGED)));
        assertTrue(t.folderAt("docs/new").isVisible(EnumSet.of(ADDED)));
        assertEquals(4, root.totalFiles(EnumSet.of(ADDED, REMOVED, MODIFIED)));
    }

    @Test
    void removedFilesKeepTheFirstRowAndAddedTheSecond() {
        CatalogTree t = CatalogTree.compare("1", FIRST, "2", SECOND, ModifiedCriterion.HASH);
        FileEntry gone = t.folderAt("old").files().get(0);
        FileEntry added = t.folderAt("docs/new").files().get(0);
        FileEntry grown = t.root().files().stream().filter(f -> f.name().equals("grown.txt")).findFirst().orElseThrow();

        assertNull(gone.second());
        assertSame(gone.first(), gone.current());
        assertNull(added.first());
        assertSame(added.second(), added.current());
        assertEquals(3L, grown.first().size());
        assertEquals(4L, grown.second().size());
        assertEquals(4L, grown.current().size());
    }

    // ---------------------------------------------------------------- base folders

    private static final CatalogSource OLD = CatalogSource.of("old.csv", List.of(
            row("Photos/2024/a.jpg", "1", T1, H1),
            row("Photos/2024/b.jpg", "2", T1, H1),
            row("Photos/top.jpg", "3", T1, H1),
            row("Other/x.txt", "4", T1, H1),
            row("PhotosBackup/y.jpg", "5", T1, H1)));
    private static final CatalogSource NEW = CatalogSource.of("new.csv", List.of(
            row("Media/Pictures/2024/a.jpg", "1", T1, H1),
            row("Media/Pictures/2024/c.jpg", "6", T1, H2),
            row("Media/Pictures/top.jpg", "3", T1, H2),
            row("Media/Music/z.mp3", "7", T1, H1)));

    @Test
    void baseFoldersCompareOnlyTheFilesBelowThemByRelativePath() {
        CatalogTree t = CatalogTree.compare(OLD, "Photos", NEW, "/Media/Pictures/", ModifiedCriterion.HASH);

        assertEquals(Map.of("2024/a.jpg", UNCHANGED, "2024/b.jpg", REMOVED, "2024/c.jpg", ADDED,
                "top.jpg", MODIFIED), statuses(t));
        assertEquals("Photos", t.firstBase());
        assertEquals("Media/Pictures", t.secondBase());
        assertEquals("old.csv:/Photos ↔ new.csv:/Media/Pictures", t.root().name());
        assertEquals("old.csv", t.firstName());
        assertNotNull(t.folderAt("2024"));
        assertNull(t.folderAt("Photos"), "the base folder itself is the root");
    }

    @Test
    void aBaseFolderOnOneSideOnly() {
        CatalogTree t = CatalogTree.compare(OLD, "", NEW, "Media/Pictures", ModifiedCriterion.HASH);

        Map<String, DiffStatus> s = statuses(t);
        assertEquals(REMOVED, s.get("Photos/2024/a.jpg"));
        assertEquals(ADDED, s.get("2024/a.jpg"));
        assertEquals(5 + 3, s.size());
        assertEquals("old.csv ↔ new.csv:/Media/Pictures", t.root().name());
    }

    @Test
    void aBaseFolderIsMatchedIgnoringCaseWhenNotFoundExactly() {
        CatalogTree t = CatalogTree.compare(OLD, "photos", NEW, "media/pictures", ModifiedCriterion.HASH);

        assertEquals("Photos", t.firstBase(), "the catalog's spelling");
        assertEquals("Media/Pictures", t.secondBase());
        assertEquals(4, t.files().size());
    }

    @Test
    void aBaseFolderNotInTheCatalogIsRefused() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> CatalogTree.compare(OLD, "Photos/2023", NEW, "", ModifiedCriterion.HASH));
        assertTrue(e.getMessage().contains("/Photos/2023") && e.getMessage().contains("old.csv"), e.getMessage());
        // A file is not a folder, and a name that only starts like a folder's is not it either.
        assertThrows(IllegalArgumentException.class,
                () -> CatalogTree.compare(OLD, "Other/x.txt", NEW, "", ModifiedCriterion.HASH));
        assertThrows(IllegalArgumentException.class,
                () -> CatalogTree.compare(OLD, "Photo", NEW, "", ModifiedCriterion.HASH));
    }

    @Test
    void rebaseKeepsTheCatalogsAndTheCriterion() {
        CatalogTree whole = CatalogTree.compare(OLD, "", NEW, "", ModifiedCriterion.SIZE_AND_TIME);

        CatalogTree rebased = whole.rebase("Photos", "Media/Pictures");

        assertSame(OLD, rebased.firstSource());
        assertSame(NEW, rebased.secondSource());
        assertEquals(ModifiedCriterion.SIZE_AND_TIME, rebased.criterion());
        assertEquals(UNCHANGED, statuses(rebased).get("top.jpg"), "same size and time");
        assertEquals(9, whole.rebase("", "").files().size());
    }

    @Test
    void normalizeBaseAcceptsSlashesAndBackslashes() {
        assertEquals("", CatalogTree.normalizeBase(null));
        assertEquals("", CatalogTree.normalizeBase(" / "));
        assertEquals("Photos/2024", CatalogTree.normalizeBase("/Photos/2024/"));
        assertEquals("Photos/2024", CatalogTree.normalizeBase("\\Photos\\2024"));
    }

    @Test
    void sourceFoldersCountFilesWithoutKeepingThem() {
        CatalogTree folders = NEW.folders();

        assertSame(folders, NEW.folders(), "built once");
        assertTrue(NEW.hasFolders());
        assertEquals(4, folders.root().totalFiles());
        assertEquals(17, folders.root().totalSize());
        assertEquals(3, folders.folderAt("Media/Pictures").totalFiles());
        assertEquals(2, folders.folderAt("Media/Pictures/2024").totalFiles());
        assertTrue(folders.files().isEmpty());
        assertEquals(List.of("Media"), folders.root().folders().stream().map(FolderNode::name).toList());
    }

    @Test
    void sideSizesAreTheBytesOfEachCatalog() {
        CatalogTree t = CatalogTree.compare("1.csv", FIRST, "2.csv", SECOND, ModifiedCriterion.HASH);
        FolderNode root = t.root();

        assertEquals(20L, root.sideSize(null, false));
        assertEquals(23L, root.sideSize(null, true));
        assertEquals(7L, t.folderAt("old").sideSize(null, false));
        assertNull(t.folderAt("old").sideSize(null, true), "a removed folder has no second side");
        assertNull(t.folderAt("docs/new").sideSize(null, false), "an added folder has no first side");
        assertEquals(9L, t.folderAt("docs/new").sideSize(null, true));
        assertNull(root.sideSize(EnumSet.of(ADDED), false), "only added files shown: none in the first");
        assertEquals(9L, root.sideSize(EnumSet.of(ADDED), true));
        assertEquals(7L, root.sideSize(EnumSet.of(MODIFIED), true), "content.txt and grown.txt, by hash");
    }

    @Test
    void setCriterionIsOnlyForComparisons() {
        CatalogTree single = CatalogTree.of("c", FIRST);

        assertThrows(IllegalStateException.class, () -> single.setCriterion(ModifiedCriterion.HASH));
    }
}
