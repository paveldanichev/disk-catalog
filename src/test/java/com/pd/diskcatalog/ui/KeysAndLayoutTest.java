package com.pd.diskcatalog.ui;

import org.junit.jupiter.api.Test;

import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.JSplitPane;
import javax.swing.JTable;
import javax.swing.KeyStroke;
import java.awt.Dimension;
import java.awt.event.KeyEvent;

import static org.junit.jupiter.api.Assertions.*;

/** Tests of the F8 shortcut's key maps and of the toolbar's {@link WrapLayout}. */
class KeysAndLayoutTest {

    @Test
    void tablesAndSplitPanesLeaveF8ToTheMenu() {
        KeyStroke f8 = KeyStroke.getKeyStroke(KeyEvent.VK_F8, 0);
        MainFrame.freeF8();
        JTable table = new JTable();
        JSplitPane split = new JSplitPane();
        assertNull(table.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).get(f8), "focusHeader");
        assertNull(split.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).get(f8), "startResize");
        assertNotNull(table.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)
                .get(KeyStroke.getKeyStroke(KeyEvent.VK_DOWN, 0)), "the other keys stay");
    }

    @Test
    void wrapLayoutAddsRowsWhenTheParentIsTooNarrow() {
        JPanel parent = new JPanel(null);
        JPanel bar = new JPanel(new WrapLayout());
        parent.add(bar);
        for (int i = 0; i < 3; i++) {
            JPanel button = new JPanel();
            button.setPreferredSize(new Dimension(100, 20));
            bar.add(button);
        }
        parent.setSize(400, 100);
        assertEquals(20, bar.getPreferredSize().height, "one row");
        parent.setSize(250, 100);
        assertEquals(40, bar.getPreferredSize().height, "two rows");
        parent.setSize(90, 100);
        assertEquals(60, bar.getPreferredSize().height, "one each");
        assertEquals(0, bar.getMinimumSize().width);
    }
}
