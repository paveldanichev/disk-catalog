package com.pd.diskcatalog.ui;

import com.pd.diskcatalog.model.CatalogTree;
import com.pd.diskcatalog.model.DiffStatus;
import com.pd.diskcatalog.model.ModifiedCriterion;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Tests of the size share and size sorting of {@link DetailsTableModel}. */
class DetailsTableModelTest {

    private static final String T = "2024-01-01T00:00:00Z";
    private static final String H = "1".repeat(64);

    private static String[] row(String path, String size) {
        String name = path.substring(path.lastIndexOf('/') + 1);
        int dot = name.lastIndexOf('.');
        return new String[]{path, name, dot <= 0 ? "" : name.substring(dot + 1), size, T, H};
    }

    private static final CatalogTree CATALOG = CatalogTree.of("c.csv", List.of(
            row("big.iso", "600"),
            row("small.txt", "50"),
            row("unknown.bin", ""),
            row("photos/a.jpg", "200"),
            row("docs/b.pdf", "150")));

    private static List<String> names(DetailsTableModel m) {
        List<String> list = new ArrayList<>();
        for (int i = 0; i < m.getRowCount(); i++) list.add(DetailsTableModel.name(m.rowAt(i)));
        return list;
    }

    private static int column(DetailsTableModel m, DetailsTableModel.Column c) {
        return m.columns().indexOf(c);
    }

    @Test
    void sharesAreOfTheShownFolder() {
        DetailsTableModel m = new DetailsTableModel();
        m.setFolder(CATALOG.root(), null);
        assertEquals(0.6, m.share(m.rowAt(m.indexOf(CATALOG.root().files().get(0)))), 1e-9);
        assertEquals(0.2, m.share(CATALOG.folderAt("photos")), 1e-9);
        int share = column(m, DetailsTableModel.Column.SHARE);
        assertEquals("60.0 %", m.getValueAt(m.indexOf(CATALOG.root().files().get(0)), share));
    }

    @Test
    void byNameFoldersStayOnTop() {
        DetailsTableModel m = new DetailsTableModel();
        m.setFolder(CATALOG.root(), null);
        assertEquals(List.of("docs", "photos", "big.iso", "small.txt", "unknown.bin"), names(m));
    }

    @Test
    void bySizeLargestFirstWithFoldersAndFilesTogetherAndUnknownLast() {
        DetailsTableModel m = new DetailsTableModel();
        m.setFolder(CATALOG.root(), null);
        m.sortBy(column(m, DetailsTableModel.Column.SIZE));
        assertFalse(m.isAscending());
        assertEquals(List.of("big.iso", "photos", "docs", "small.txt", "unknown.bin"), names(m));
        m.sortBy(column(m, DetailsTableModel.Column.SIZE));
        assertEquals(List.of("small.txt", "docs", "photos", "big.iso", "unknown.bin"), names(m));
    }

    @Test
    void byShareLikeBySize() {
        DetailsTableModel m = new DetailsTableModel();
        m.setFolder(CATALOG.root(), null);
        m.sortBy(column(m, DetailsTableModel.Column.SHARE));
        assertEquals(List.of("big.iso", "photos", "docs", "small.txt", "unknown.bin"), names(m));
        m.sortBy(column(m, DetailsTableModel.Column.SHARE));
        assertEquals(List.of("small.txt", "docs", "photos", "big.iso", "unknown.bin"), names(m), "unknown last");
    }

    @Test
    void anUnreadableFileHasNoShare() {
        DetailsTableModel m = new DetailsTableModel();
        m.setFolder(CATALOG.root(), null);
        int share = column(m, DetailsTableModel.Column.SHARE);
        assertEquals("", m.getValueAt(names(m).indexOf("unknown.bin"), share), "blank, like its Size");
        assertEquals("5.0 %", m.getValueAt(names(m).indexOf("small.txt"), share));
    }

    private static String[] row(String path, String size, String hash) {
        String[] r = row(path, size);
        r[5] = hash;
        return r;
    }

    /** keep/ is in both, gone/ only in the first catalog, new/ only in the second. */
    private static final CatalogTree COMPARISON = CatalogTree.compare(
            "1.csv", List.of(row("keep/a.bin", "100", H), row("gone/x.bin", "500", H), row("root.bin", "50", H)),
            "2.csv", List.of(row("keep/a.bin", "100", H), row("new/y.bin", "300", H),
                    row("root.bin", "900", "2".repeat(64))),
            ModifiedCriterion.HASH);

    @Test
    void inAComparisonEachSizeColumnSortsFoldersByThatCatalog() {
        DetailsTableModel m = new DetailsTableModel();
        m.setColumns(DetailsTableModel.COMPARE_COLUMNS);
        m.setFolder(COMPARISON.root(), EnumSet.allOf(DiffStatus.class));

        m.sortBy(column(m, DetailsTableModel.Column.SIZE_1));
        assertEquals(List.of("gone", "keep", "root.bin", "new"), names(m), "new/ is not in the first: last");
        m.sortBy(column(m, DetailsTableModel.Column.SIZE_2));
        assertEquals(List.of("root.bin", "new", "keep", "gone"), names(m), "gone/ is not in the second: last");

        int size1 = column(m, DetailsTableModel.Column.SIZE_1);
        int size2 = column(m, DetailsTableModel.Column.SIZE_2);
        assertEquals("100 bytes", m.getValueAt(names(m).indexOf("keep"), size1));
        assertEquals("", m.getValueAt(names(m).indexOf("new"), size1));
        assertEquals("300 bytes", m.getValueAt(names(m).indexOf("new"), size2));
        assertEquals("", m.getValueAt(names(m).indexOf("gone"), size2));
    }
}
