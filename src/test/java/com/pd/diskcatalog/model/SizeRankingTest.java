package com.pd.diskcatalog.model;

import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.List;

import static com.pd.diskcatalog.model.CatalogTreeTest.row;
import static org.junit.jupiter.api.Assertions.*;

/** Tests of {@link SizeRanking}. */
class SizeRankingTest {

    private static final String H1 = "1".repeat(64);
    private static final String H2 = "2".repeat(64);
    private static final String T = "2024-01-01T00:00:00Z";

    private static final CatalogTree CATALOG = CatalogTree.of("c.csv", List.of(
            row("readme.txt", "1", T, H1),
            row("empty.txt", "0", T, H1),
            row("broken.bin", "", "", ""),
            row("video/2024/trip/a.mp4", "500", T, H1),
            row("video/2024/trip/b.mp4", "300", T, H1),
            row("photos/x.jpg", "100", T, H1),
            row("photos/y.jpg", "100", T, H1),
            row("photos/raw/z.cr2", "250", T, H1),
            row("docs/old/empty/nothing.txt", "0", T, H1)));

    private static List<String> paths(List<SizeRanking.Item> items) {
        return items.stream().map(SizeRanking.Item::path).toList();
    }

    @Test
    void ranksFilesLargestFirstWithTiesInPathOrderAndNoEmptyFiles() {
        SizeRanking.Result r = SizeRanking.of(CATALOG.root(), null, 100);
        assertEquals(List.of("video/2024/trip/a.mp4", "video/2024/trip/b.mp4", "photos/raw/z.cr2",
                "photos/x.jpg", "photos/y.jpg", "readme.txt"), paths(r.files()));
        assertEquals(1251, r.total());
        assertEquals(500.0 / 1251, r.share(r.files().get(0)), 1e-12);
    }

    @Test
    void ranksFoldersSkippingThoseWhoseBytesAreAllInOneSubFolder() {
        SizeRanking.Result r = SizeRanking.of(CATALOG.root(), null, 100);
        // video and video/2024 hold nothing but video/2024/trip; docs holds nothing at all.
        assertEquals(List.of("video/2024/trip", "photos", "photos/raw"), paths(r.folders()));
        assertTrue(r.folders().get(0).isFolder());
        assertEquals(800, r.folders().get(0).size());
    }

    @Test
    void keepsOnlyTheLimit() {
        SizeRanking.Result r = SizeRanking.of(CATALOG.root(), null, 2);
        assertEquals(List.of("video/2024/trip/a.mp4", "video/2024/trip/b.mp4"), paths(r.files()));
        assertEquals(List.of("video/2024/trip", "photos"), paths(r.folders()));
        assertEquals(List.of(), SizeRanking.of(CATALOG.root(), null, 0).files());
    }

    @Test
    void ranksBelowAFolderOnly() {
        SizeRanking.Result r = SizeRanking.of(CATALOG.folderAt("photos"), null, 100);
        assertEquals(List.of("photos/raw/z.cr2", "photos/x.jpg", "photos/y.jpg"), paths(r.files()));
        assertEquals(List.of("photos/raw"), paths(r.folders())); // not photos itself
        assertEquals(450, r.total());
    }

    @Test
    void inAComparisonRanksOnlyTheShownChanges() {
        CatalogTree cmp = CatalogTree.compare("1.csv", List.of(
                        row("keep/a.bin", "1000", T, H1),
                        row("gone/b.bin", "900", T, H1),
                        row("edit/c.bin", "10", T, H1)),
                "2.csv", List.of(
                        row("keep/a.bin", "1000", T, H1),
                        row("new/d.bin", "50", T, H2),
                        row("edit/c.bin", "20", T, H2)),
                ModifiedCriterion.HASH);
        SizeRanking.Result r = SizeRanking.of(cmp.root(), EnumSet.of(DiffStatus.ADDED, DiffStatus.MODIFIED), 100);
        assertEquals(List.of("new/d.bin", "edit/c.bin"), paths(r.files()));
        assertEquals(20, r.files().get(1).size()); // the newer side
        assertEquals(List.of("new", "edit"), paths(r.folders()));
        assertEquals(70, r.total());
    }
}
