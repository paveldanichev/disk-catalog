package com.pd.diskcatalog.ui;

import com.pd.diskcatalog.model.CatalogTree;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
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
        // The unreadable file counts as 0 bytes for its share.
        assertEquals(List.of("big.iso", "photos", "docs", "small.txt", "unknown.bin"), names(m));
    }
}
