package com.pd.diskcatalog.ui;

import com.pd.diskcatalog.model.CatalogTree;
import com.pd.diskcatalog.model.DiffStatus;
import com.pd.diskcatalog.model.NameSearch;
import com.pd.diskcatalog.model.SizeRanking;

import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTable;
import javax.swing.JViewport;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
import javax.swing.UIManager;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * The "Largest items" pane at the bottom of the window: the largest files and the largest folders
 * below a folder of a tab, at any depth, each with its share of that folder as a bar. Clicking an
 * item (or Enter) shows it in the explorer of the tab.
 */
final class LargestItemsPane extends JPanel {

    /** The choices of how many items of each kind are listed. */
    private static final Integer[] LIMITS = {100, 1_000, 10_000};
    private static final Color DIM = new Color(0x78909C);

    /** One ranking: of which tab and catalog, and what it found. */
    record Ranking(CatalogTab tab, CatalogTree catalog, Set<DiffStatus> shown, SizeRanking.Result result) {
    }

    private final SearchResultsPane.Navigator navigator;
    private final JLabel title = new JLabel("Largest items");
    private final JLabel subtitle = new JLabel();
    private final JComboBox<Integer> limitBox = new JComboBox<>(LIMITS);
    private final ItemsModel filesModel = new ItemsModel(false);
    private final ItemsModel foldersModel = new ItemsModel(true);
    private final JTable filesTable = new ItemsTable(filesModel);
    private final JTable foldersTable = new ItemsTable(foldersModel);
    private final JLabel filesLabel = new JLabel("Files");
    private final JLabel foldersLabel = new JLabel("Folders");
    private final JSplitPane split;
    private boolean splitPlaced;
    private Ranking ranking;

    /**
     * @param navigator shows an item in the explorer of its tab
     * @param rankCurrent ranks the current folder of the selected tab again (the Refresh button)
     * @param onClose hides the pane
     */
    LargestItemsPane(SearchResultsPane.Navigator navigator, Runnable rankCurrent, Runnable onClose) {
        super(new BorderLayout());
        this.navigator = navigator;

        JPanel header = new JPanel();
        header.setLayout(new BoxLayout(header, BoxLayout.X_AXIS));
        header.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(1, 0, 1, 0, UIManager.getColor("Separator.foreground")),
                BorderFactory.createEmptyBorder(2, 8, 2, 4)));
        title.setFont(title.getFont().deriveFont(Font.BOLD));
        subtitle.setForeground(DIM);
        limitBox.setSelectedItem(LIMITS[0]);
        limitBox.setFocusable(false);
        limitBox.setMaximumSize(limitBox.getPreferredSize());
        limitBox.setToolTipText("How many files and folders are listed");
        limitBox.setRenderer(new DefaultListRenderer());
        limitBox.addActionListener(e -> rerank());
        JButton refresh = new JButton("Current Folder");
        refresh.setFocusable(false);
        refresh.setMargin(new java.awt.Insets(1, 6, 1, 6));
        refresh.setToolTipText("List the largest items below the folder shown in the selected tab");
        refresh.addActionListener(e -> rankCurrent.run());
        header.add(title);
        header.add(Box.createHorizontalStrut(8));
        header.add(subtitle);
        header.add(Box.createHorizontalGlue());
        header.add(new JLabel("Top "));
        header.add(limitBox);
        header.add(Box.createHorizontalStrut(6));
        header.add(refresh);
        header.add(Box.createHorizontalStrut(4));
        header.add(new TabHeader.CloseButton("Close the largest items (F8 shows them again)", onClose));

        split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, listPanel(filesLabel, filesTable),
                listPanel(foldersLabel, foldersTable));
        split.setResizeWeight(0.5);
        split.setContinuousLayout(true);
        split.setBorder(BorderFactory.createEmptyBorder());
        add(header, BorderLayout.NORTH);
        add(split, BorderLayout.CENTER);
    }

    private JPanel listPanel(JLabel label, JTable table) {
        ItemsModel model = (ItemsModel) table.getModel();
        table.setFillsViewportHeight(true);
        table.setShowGrid(false);
        table.setIntercellSpacing(new Dimension(0, 0));
        table.setRowHeight(Math.max(20, table.getRowHeight()));
        table.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
        table.getTableHeader().setReorderingAllowed(false);
        table.setDefaultRenderer(Object.class, new Renderer(model));
        sizeColumns(table, model);
        table.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getButton() != MouseEvent.BUTTON1 || e.isShiftDown() || e.isControlDown()) return;
                int r = table.rowAtPoint(e.getPoint());
                if (r >= 0) reveal(model.items.get(r));
            }

            @Override
            public void mousePressed(MouseEvent e) {
                maybePopup(e, table);
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                maybePopup(e, table);
            }
        });
        table.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)
                .put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "reveal");
        table.getActionMap().put("reveal", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                int r = table.getSelectedRow();
                if (r >= 0) reveal(model.items.get(r));
            }
        });
        label.setFont(label.getFont().deriveFont(Font.BOLD));
        label.setBorder(BorderFactory.createEmptyBorder(3, 8, 3, 8));
        JScrollPane scroll = new JScrollPane(table);
        scroll.setBorder(BorderFactory.createMatteBorder(1, 0, 0, 0, UIManager.getColor("Separator.foreground")));
        scroll.getViewport().setBackground(table.getBackground());
        JPanel p = new JPanel(new BorderLayout());
        p.add(label, BorderLayout.NORTH);
        p.add(scroll, BorderLayout.CENTER);
        return p;
    }

    /**
     * Gives the number columns the width their widest text needs, so they are never cut off; the
     * name and the folder take what is left, and a pane too narrow for all scrolls sideways.
     */
    private static void sizeColumns(JTable table, ItemsModel model) {
        FontMetrics fm = table.getFontMetrics(table.getFont());
        FontMetrics hfm = table.getFontMetrics(table.getTableHeader().getFont());
        int pad = 12 + 8; // the cell border on both sides, and some air
        for (int c = 0; c < model.getColumnCount(); c++) {
            javax.swing.table.TableColumn column = table.getColumnModel().getColumn(c);
            int header = hfm.stringWidth(model.getColumnName(c)) + pad;
            if (model.isNameColumn(c) || c == model.getColumnCount() - 1) {
                int pref = model.isNameColumn(c) ? 180 : 360;
                column.setMinWidth(Math.max(header, 90));
                column.setPreferredWidth(pref);
                continue;
            }
            String[] samples = switch (c) {
                case 0 -> new String[]{"10,000"};
                case 1 -> new String[]{"1023 bytes", "99.9 MB", "1023 MB"};
                case 2 -> new String[]{"100.0 %", "<0.1 %"};
                default -> new String[]{"9,999,999"}; // the file count of a folder
            };
            int text = 0;
            for (String s : samples) text = Math.max(text, fm.stringWidth(s));
            int width = Math.max(header, text + pad);
            if (model.isShareColumn(c)) {
                width = Math.max(width, 110); // room for the bar beside the number
                column.setMinWidth(width);
                column.setPreferredWidth(Math.max(width, 130));
                column.setMaxWidth(260);
            } else {
                column.setMinWidth(width);
                column.setPreferredWidth(width);
                column.setMaxWidth(width + 40);
            }
        }
    }

    /** How many files and how many folders to list. */
    int limit() {
        return (Integer) limitBox.getSelectedItem();
    }

    /** Shows a ranking in place of the one before. */
    void show(Ranking ranking) {
        this.ranking = ranking;
        SizeRanking.Result r = ranking.result();
        filesModel.set(r, ranking.shown());
        foldersModel.set(r, ranking.shown());
        title.setText("Largest items below /" + r.start().path());
        subtitle.setText("in " + ranking.catalog().root().name() + " — " + Formats.size(r.total())
                + (ranking.shown() != null ? " of the changes shown" : ""));
        if (r.files().isEmpty() && r.folders().isEmpty()) {
            subtitle.setText(subtitle.getText() + " — no file below has a size");
        }
        filesLabel.setText("Files (" + Formats.count(r.files().size()) + ")");
        foldersLabel.setText("Folders (" + Formats.count(r.folders().size()) + ")");
        if (!splitPlaced && getWidth() > 0) {
            split.setDividerLocation(0.5);
            splitPlaced = true;
        }
        filesTable.scrollRectToVisible(new java.awt.Rectangle(0, 0, 1, 1));
        foldersTable.scrollRectToVisible(new java.awt.Rectangle(0, 0, 1, 1));
    }

    /**
     * Drops the ranking of a tab that was closed or whose catalog was read again; true when it
     * was that tab's.
     */
    boolean forget(CatalogTab tab) {
        if (ranking == null || ranking.tab() != tab) return false;
        ranking = null;
        filesModel.set(null, null);
        foldersModel.set(null, null);
        title.setText("Largest items");
        subtitle.setText("");
        filesLabel.setText("Files");
        foldersLabel.setText("Folders");
        return true;
    }

    /**
     * Ranks the same folder again when the ranking is of tab, with the changes the tab shows now
     * (after the toolbar toggles or the "Modified by" criterion changed).
     */
    void rerank(CatalogTab tab) {
        if (ranking == null || ranking.tab() != tab) return;
        Set<DiffStatus> shown = tab.shown();
        ranking = new Ranking(tab, ranking.catalog(), shown == null ? null : java.util.EnumSet.copyOf(shown),
                ranking.result());
        rerank();
    }

    /** Ranks the same folder again, e.g. for another limit. */
    private void rerank() {
        if (ranking == null || ranking.tab().catalog() != ranking.catalog()) return;
        setCursor(Cursor.getPredefinedCursor(Cursor.WAIT_CURSOR));
        try {
            SizeRanking.Result r = SizeRanking.of(ranking.result().start(), ranking.shown(), limit());
            show(new Ranking(ranking.tab(), ranking.catalog(), ranking.shown(), r));
        } finally {
            setCursor(Cursor.getDefaultCursor());
        }
    }

    private void reveal(SizeRanking.Item item) {
        if (ranking == null) return;
        navigator.reveal(ranking.tab(), new NameSearch.Hit(item.folder(), item.file(), 0, 0));
    }

    private void maybePopup(MouseEvent e, JTable table) {
        if (!e.isPopupTrigger()) return;
        int r = table.rowAtPoint(e.getPoint());
        if (r < 0) return;
        if (!table.isRowSelected(r)) table.setRowSelectionInterval(r, r);
        ItemsModel model = (ItemsModel) table.getModel();
        SizeRanking.Item item = model.items.get(r);
        JPopupMenu menu = new JPopupMenu();
        JMenuItem show = new JMenuItem("Show in Explorer");
        show.setFont(show.getFont().deriveFont(Font.BOLD));
        show.addActionListener(ev -> reveal(item));
        menu.add(show);
        menu.addSeparator();
        menu.add(copyItem("Copy name", table, SizeRanking.Item::name));
        menu.add(copyItem("Copy path", table, SizeRanking.Item::path));
        menu.show(table, e.getX(), e.getY());
    }

    private static JMenuItem copyItem(String text, JTable table, java.util.function.Function<SizeRanking.Item, String> f) {
        JMenuItem item = new JMenuItem(text);
        item.addActionListener(e -> {
            ItemsModel model = (ItemsModel) table.getModel();
            List<String> lines = new ArrayList<>();
            for (int r : table.getSelectedRows()) lines.add(f.apply(model.items.get(r)));
            Toolkit.getDefaultToolkit().getSystemClipboard()
                    .setContents(new StringSelection(String.join(System.lineSeparator(), lines)), null);
        });
        return item;
    }

    // ================================================================ table

    /**
     * Fills the width of its pane, unless the pane is narrower than the columns need: then it
     * keeps that width and scrolls sideways, rather than cutting the sizes off.
     */
    private static final class ItemsTable extends JTable {
        ItemsTable(ItemsModel model) {
            super(model);
            setAutoResizeMode(AUTO_RESIZE_SUBSEQUENT_COLUMNS);
        }

        @Override
        public boolean getScrollableTracksViewportWidth() {
            if (!(getParent() instanceof JViewport viewport)) return true;
            int needed = 0;
            for (int c = 0; c < getColumnCount(); c++) needed += getColumnModel().getColumn(c).getMinWidth();
            return viewport.getWidth() >= needed;
        }
    }

    /** The ranked files or folders: rank, size, share, (file count,) name and the folder it is in. */
    private static final class ItemsModel extends AbstractTableModel {
        final boolean folders;
        List<SizeRanking.Item> items = List.of();
        SizeRanking.Result result;
        Set<DiffStatus> shown;

        ItemsModel(boolean folders) {
            this.folders = folders;
        }

        void set(SizeRanking.Result result, Set<DiffStatus> shown) {
            this.result = result;
            this.shown = shown;
            items = result == null ? List.of() : folders ? result.folders() : result.files();
            fireTableDataChanged();
        }

        double share(int row) {
            return result == null ? 0 : result.share(items.get(row));
        }

        @Override
        public int getRowCount() {
            return items.size();
        }

        @Override
        public int getColumnCount() {
            return folders ? 6 : 5;
        }

        @Override
        public String getColumnName(int column) {
            if (folders && column == 3) return "Files";
            return switch (folders && column > 3 ? column - 1 : column) {
                case 0 -> "#";
                case 1 -> "Size";
                case 2 -> "% of folder";
                case 3 -> "Name";
                default -> "In folder";
            };
        }

        @Override
        public Object getValueAt(int row, int column) {
            SizeRanking.Item item = items.get(row);
            if (folders && column == 3) return Formats.count(item.folder().totalFiles(shown));
            return switch (folders && column > 3 ? column - 1 : column) {
                case 0 -> Formats.count(row + 1);
                case 1 -> Formats.size(item.size());
                case 2 -> SizeBars.percent(share(row));
                case 3 -> item.name();
                default -> {
                    String path = item.path();
                    yield "/" + path.substring(0, path.length() - item.name().length());
                }
            };
        }

        /** The share and name columns, by model index. */
        boolean isShareColumn(int column) {
            return column == 2;
        }

        boolean isNameColumn(int column) {
            return column == (folders ? 4 : 3);
        }

        boolean isRightAligned(int column) {
            return column <= 2 || (folders && column == 3);
        }
    }

    private static final class DefaultListRenderer extends javax.swing.DefaultListCellRenderer {
        @Override
        public Component getListCellRendererComponent(javax.swing.JList<?> list, Object value, int index,
                                                      boolean isSelected, boolean cellHasFocus) {
            super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
            if (value instanceof Integer n) setText(Formats.count(n));
            return this;
        }
    }

    /** Icons, the share bar, dimmed folder paths and tooltips. */
    private final class Renderer extends DefaultTableCellRenderer {
        private final ItemsModel model;
        private double bar = -1;

        Renderer(ItemsModel model) {
            this.model = model;
        }

        @Override
        public Component getTableCellRendererComponent(JTable t, Object value, boolean isSelected, boolean hasFocus,
                                                       int row, int column) {
            super.getTableCellRendererComponent(t, value, isSelected, false, row, column);
            int c = t.convertColumnIndexToModel(column);
            SizeRanking.Item item = model.items.get(row);
            boolean cmp = ranking != null && ranking.catalog().isComparison();
            setBorder(BorderFactory.createEmptyBorder(0, 6, 0, 6));
            setHorizontalAlignment(model.isRightAligned(c) ? RIGHT : LEFT);
            setIcon(null);
            setToolTipText(null);
            bar = model.isShareColumn(c) ? model.share(row) : -1;
            Color fg = isSelected ? t.getSelectionForeground() : t.getForeground();
            if (model.isNameColumn(c)) {
                if (item.isFolder()) {
                    setIcon(Icons.folder(cmp ? item.folder().status() : null));
                } else {
                    var icon = Icons.file(item.file().extension());
                    setIcon(cmp ? Icons.withBadge(icon, item.file().status()) : icon);
                }
                setToolTipText("/" + item.path() + " — click to show it in the explorer");
            } else if (c == 1) {
                setToolTipText(Formats.exactSize(item.size()));
            } else if (c == model.getColumnCount() - 1) {
                if (!isSelected) fg = DIM;
                setToolTipText(String.valueOf(value));
            } else if (c == 0 && !isSelected) {
                fg = DIM;
            }
            setForeground(fg);
            return this;
        }

        @Override
        protected void paintComponent(Graphics g) {
            if (bar < 0) {
                super.paintComponent(g);
                return;
            }
            SizeBars.paintLabelWithBar(g, this, bar);
        }
    }
}
