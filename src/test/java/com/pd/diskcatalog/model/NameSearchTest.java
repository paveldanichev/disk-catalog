package com.pd.diskcatalog.model;

import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.List;
import java.util.regex.PatternSyntaxException;

import static com.pd.diskcatalog.model.CatalogTreeTest.row;
import static org.junit.jupiter.api.Assertions.*;

/** Tests of {@link NameSearch}. */
class NameSearchTest {

    private static final String H1 = "1".repeat(64);
    private static final String H2 = "2".repeat(64);
    private static final String T = "2024-01-01T00:00:00Z";

    private static final CatalogTree CATALOG = CatalogTree.of("Photos_catalog.csv", List.of(
            row("readme.TXT", "1", T, H1),
            row("photos/2024/beach.jpg", "10", T, H1),
            row("photos/2024/Photo-1.JPG", "20", T, H1),
            row("photos/old/notes.txt", "5", T, H1),
            row("docs/photos.txt", "3", T, H1)));

    private static List<String> paths(NameSearch.Result r) {
        return r.hits().stream().map(NameSearch.Hit::path).toList();
    }

    @Test
    void findsFoldersAndFilesWhoseNameContainsTheText() {
        NameSearch.Result r = NameSearch.find(CATALOG.root(), null, NameSearch.pattern("photo", false, false));
        // Each folder, then its files, then its sub-folders; the root (named after the CSV) is not a hit.
        assertEquals(List.of("docs/photos.txt", "photos"), paths(r));
        assertEquals(1, r.folders());
        assertEquals(1, r.files());
        assertFalse(r.truncated());
        NameSearch.Hit folder = r.hits().get(1);
        assertTrue(folder.isFolder());
        assertSame(CATALOG.folderAt("photos"), folder.folder());
        NameSearch.Hit file = r.hits().get(0);
        assertFalse(file.isFolder());
        assertEquals(0, file.start());
        assertEquals(5, file.end());
    }

    @Test
    void ignoresCaseOnlyWhenAsked() {
        NameSearch.Result r = NameSearch.find(CATALOG.root(), null, NameSearch.pattern("PHOTO", true, false));
        assertEquals(List.of("docs/photos.txt", "photos", "photos/2024/Photo-1.JPG"), paths(r));
        assertEquals(List.of(), paths(NameSearch.find(CATALOG.root(), null, NameSearch.pattern("PHOTO", false, false))));
    }

    @Test
    void plainTextIsNotARegularExpression() {
        assertEquals(List.of(), paths(NameSearch.find(CATALOG.root(), null, NameSearch.pattern(".*", false, false))));
        NameSearch.Result r = NameSearch.find(CATALOG.root(), null, NameSearch.pattern("-1.", false, false));
        assertEquals(List.of("photos/2024/Photo-1.JPG"), paths(r));
    }

    @Test
    void regexMatchesAnywhereInTheName() {
        NameSearch.Result r = NameSearch.find(CATALOG.root(), null, NameSearch.pattern("\\.(jpg|txt)$", true, true));
        assertEquals(List.of("readme.TXT", "docs/photos.txt", "photos/2024/beach.jpg", "photos/2024/Photo-1.JPG",
                "photos/old/notes.txt"), paths(r));
        NameSearch.Hit hit = r.hits().get(2);
        assertEquals(".jpg", hit.name().substring(hit.start(), hit.end()));
        assertEquals(List.of("photos/2024"), paths(NameSearch.find(CATALOG.root(), null,
                NameSearch.pattern("^\\d{4}$", false, true))));
    }

    @Test
    void anInvalidRegexIsReported() {
        assertThrows(PatternSyntaxException.class, () -> NameSearch.pattern("(jpg", false, true));
        assertDoesNotThrow(() -> NameSearch.pattern("(jpg", false, false));
    }

    @Test
    void stopsAtTheLimit() {
        NameSearch.Result r = NameSearch.find(CATALOG.root(), null, NameSearch.pattern("t", false, false), 2);
        assertEquals(2, r.count());
        assertTrue(r.truncated());
    }

    @Test
    void aComparisonIsSearchedWithTheShownChangesOnly() {
        CatalogTree cmp = CatalogTree.compare("1.csv", List.of(
                        row("keep/same.txt", "1", T, H1),
                        row("keep/changed.txt", "1", T, H1),
                        row("gone/old.txt", "1", T, H1)),
                "2.csv", List.of(
                        row("keep/same.txt", "1", T, H1),
                        row("keep/changed.txt", "2", T, H2),
                        row("new/added.txt", "1", T, H1)),
                ModifiedCriterion.HASH);
        var txt = NameSearch.pattern(".txt", false, false);
        assertEquals(List.of("gone/old.txt", "keep/same.txt", "keep/changed.txt", "new/added.txt"),
                paths(NameSearch.find(cmp.root(), null, txt)));
        assertEquals(List.of("keep/changed.txt", "new/added.txt"),
                paths(NameSearch.find(cmp.root(), EnumSet.of(DiffStatus.ADDED, DiffStatus.MODIFIED), txt)));
        // A folder with nothing shown below it is not a hit either.
        var folders = NameSearch.pattern("^(gone|keep|new)$", false, true);
        assertEquals(List.of("keep", "new"),
                paths(NameSearch.find(cmp.root(), EnumSet.of(DiffStatus.ADDED, DiffStatus.MODIFIED), folders)));
    }
}
