package com.pd.diskcatalog.ui;

import com.pd.diskcatalog.model.CatalogTree;
import org.junit.jupiter.api.Test;

import javax.swing.AbstractAction;
import javax.swing.JTable;
import javax.swing.SwingUtilities;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.event.ActionEvent;
import java.awt.image.BufferedImage;
import java.lang.reflect.Field;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** Tests of how the Details table of a {@link CatalogTab} is painted. */
class CatalogTabRenderTest {

    private static final String T = "2024-01-01T00:00:00Z";
    private static final String H = "1".repeat(64);

    private static String[] row(String path, String size) {
        String name = path.substring(path.lastIndexOf('/') + 1);
        int dot = name.lastIndexOf('.');
        return new String[]{path, name, dot <= 0 ? "" : name.substring(dot + 1), size, T, H};
    }

    private static AbstractAction noAction() {
        return new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
            }
        };
    }

    @Test
    void selectedRowKeepsItsBackgroundAfterShareBarsArePainted() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            CatalogTab.Host host = new CatalogTab.Host() {
                @Override
                public void tabUpdated(CatalogTab tab) {
                }

                @Override
                public void message(CatalogTab tab, String text) {
                }
            };
            CatalogTab tab = new CatalogTab(host, noAction(), noAction(), noAction(), "");
            tab.setCatalog(CatalogTree.of("c.csv", List.of(
                    row("a/x.bin", "100"), row("b/y.bin", "300"), row("c/z.bin", "600"))), List.of(Path.of("c.csv")),
                    Set.of());
            JTable table = table(tab);
            table.setSize(table.getPreferredSize().width, table.getRowHeight() * 3);
            table.doLayout();
            table.setRowSelectionInterval(1, 1);

            // Twice: the first paint renders the share bars of the unselected rows first.
            BufferedImage img = new BufferedImage(table.getWidth(), table.getHeight(), BufferedImage.TYPE_INT_RGB);
            for (int i = 0; i < 2; i++) {
                Graphics2D g = img.createGraphics();
                table.paint(g);
                g.dispose();
            }
            Rectangle name = table.getCellRect(1, 0, false);
            Color pixel = new Color(img.getRGB(name.x + name.width - 3, name.y + name.height / 2));
            assertEquals(table.getSelectionBackground(), pixel, "the selected row's Name cell background");
            Rectangle unselected = table.getCellRect(0, 0, false);
            assertEquals(table.getBackground(), new Color(img.getRGB(unselected.x + unselected.width - 3,
                    unselected.y + unselected.height / 2)));
        });
    }

    private static JTable table(CatalogTab tab) {
        try {
            Field f = CatalogTab.class.getDeclaredField("table");
            f.setAccessible(true);
            return (JTable) f.get(tab);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }
}
