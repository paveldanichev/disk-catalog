package com.pd.diskcatalog.ui;

import com.pd.diskcatalog.model.CatalogTree;
import com.pd.diskcatalog.model.DiffStatus;
import com.pd.diskcatalog.model.FileEntry;
import com.pd.diskcatalog.model.FileInfo;
import com.pd.diskcatalog.model.FolderNode;
import com.pd.diskcatalog.model.NameSearch;

import javax.swing.AbstractAction;
import javax.swing.Action;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.JToolBar;
import javax.swing.JTree;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
import javax.swing.SwingConstants;
import javax.swing.TransferHandler;
import javax.swing.UIManager;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.TableCellRenderer;
import javax.swing.table.TableColumn;
import javax.swing.tree.DefaultTreeCellRenderer;
import javax.swing.tree.TreePath;
import javax.swing.tree.TreeSelectionModel;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.EnumSet;
import java.util.Enumeration;
import java.util.List;
import java.util.Set;

/**
 * One tab of the window: an Explorer-like view of a catalog or of a comparison, with its own
 * address bar, folder tree, details table, history and shown changes. Without a catalog it is the
 * empty explorer, showing a hint.
 */
final class CatalogTab extends JPanel {

    /** What the window needs to hear from a tab. */
    interface Host {
        /** The tab's folder, selection or history changed. */
        void tabUpdated(CatalogTab tab);

        /** A short message for the status bar, e.g. that a typed folder does not exist. */
        void message(CatalogTab tab, String text);
    }

    private final Host host;
    private CatalogTree catalog;
    /** The CSV files shown: one for a catalog, the first and second for a comparison. */
    private List<Path> sources = List.of();
    /** The changes shown in a comparison; null for a single catalog (everything is shown). */
    private Set<DiffStatus> shown;
    private FolderNode current;
    private final Deque<FolderNode> back = new ArrayDeque<>();
    private final Deque<FolderNode> forward = new ArrayDeque<>();
    private boolean navigating;

    private FolderTreeModel treeModel = new FolderTreeModel();
    private final JTree tree = new JTree(treeModel);
    private final DetailsTableModel tableModel = new DetailsTableModel();
    private final HintTable table = new HintTable(tableModel);
    private final JTextField addressField = new JTextField();
    private final Action upAction;
    private static final String DETAILS_CARD = "details";
    private static final String TREEMAP_CARD = "treemap";
    private final java.awt.CardLayout viewCards = new java.awt.CardLayout();
    private final JPanel viewPanel = new JPanel(viewCards);
    private final TreemapPanel treemap = new TreemapPanel(new TreemapPanel.Navigator() {
        @Override
        public void open(FolderNode folder) {
            navigateTo(folder, true);
        }

        @Override
        public void showInDetails(FolderNode folder, FileEntry file) {
            setTreemapShown(false);
            if (file != null) {
                revealFile(file);
            } else if (folder != null) {
                if (folder.parent() != null) navigateTo(folder.parent(), true);
                selectRow(folder);
                table.requestFocusInWindow();
            }
        }

        @Override
        public void selected(Object item) {
            selectingFromMap = true;
            try {
                if (item != null && tableModel.indexOf(item) >= 0) selectRow(item);
                else table.clearSelection();
            } finally {
                selectingFromMap = false;
            }
        }
    });
    private boolean treemapShown;
    /** Whether the table's selection is being set from the treemap (which already marks the item). */
    private boolean selectingFromMap;

    CatalogTab(Host host, Action backAction, Action forwardAction, Action upAction, String emptyHint) {
        super(new BorderLayout());
        this.host = host;
        this.upAction = upAction;
        add(createAddressBar(List.of(backAction, forwardAction, upAction)), BorderLayout.NORTH);
        add(createCenter(), BorderLayout.CENTER);
        table.setHint(emptyHint);
        addressField.setEnabled(false);
    }

    // ================================================================ layout

    private JPanel createAddressBar(List<Action> navActions) {
        JToolBar nav = new JToolBar();
        nav.setFloatable(false);
        nav.setRollover(true);
        for (Action a : navActions) {
            JButton b = new JButton(a);
            b.setHideActionText(true);
            b.setFocusable(false);
            nav.add(b);
        }
        addressField.setToolTipText("Folder path inside the catalog; type a path and press Enter to go there");
        addressField.addActionListener(e -> goToTypedPath());
        addressField.registerKeyboardAction(e -> updateAddress(), KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
                JComponent.WHEN_FOCUSED);
        JPanel p = new JPanel(new BorderLayout(4, 0));
        p.setBorder(BorderFactory.createEmptyBorder(2, 4, 4, 6));
        p.add(nav, BorderLayout.WEST);
        p.add(addressField, BorderLayout.CENTER);
        return p;
    }

    private JSplitPane createCenter() {
        tree.setRootVisible(true);
        tree.setShowsRootHandles(true);
        tree.getSelectionModel().setSelectionMode(TreeSelectionModel.SINGLE_TREE_SELECTION);
        tree.setCellRenderer(new FolderRenderer());
        tree.setRowHeight(0);
        javax.swing.ToolTipManager.sharedInstance().registerComponent(tree);
        tree.addTreeSelectionListener(e -> {
            if (navigating) return;
            TreePath p = e.getNewLeadSelectionPath();
            if (p != null) navigateTo((FolderNode) p.getLastPathComponent(), true);
        });
        tree.getInputMap().put(KeyStroke.getKeyStroke(KeyEvent.VK_BACK_SPACE, 0), "up");
        tree.getActionMap().put("up", upAction);

        table.setFillsViewportHeight(true);
        table.setShowGrid(false);
        table.setIntercellSpacing(new Dimension(0, 0));
        table.setRowHeight(Math.max(20, table.getRowHeight()));
        table.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
        table.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
        table.setDefaultRenderer(Object.class, new DetailsRenderer());
        table.getTableHeader().setDefaultRenderer(new SortHeaderRenderer(table.getTableHeader().getDefaultRenderer()));
        table.getTableHeader().addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getButton() != MouseEvent.BUTTON1) return;
                int view = table.columnAtPoint(e.getPoint());
                if (view < 0) return;
                Object selected = selectedRow();
                tableModel.sortBy(table.convertColumnIndexToModel(view));
                selectRow(selected);
                table.getTableHeader().repaint();
            }
        });
        table.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getButton() == MouseEvent.BUTTON1 && e.getClickCount() == 2) openSelectedRow();
            }

            @Override
            public void mousePressed(MouseEvent e) {
                maybePopup(e);
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                maybePopup(e);
            }
        });
        table.getSelectionModel().addListSelectionListener(e -> {
            if (e.getValueIsAdjusting()) return;
            // The treemap marks what is selected here; not while it is the one selecting.
            if (!selectingFromMap) treemap.highlight(selectedRow());
            host.tabUpdated(this);
        });
        table.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)
                .put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "openRow");
        table.getActionMap().put("openRow", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                openSelectedRow();
            }
        });
        table.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)
                .put(KeyStroke.getKeyStroke(KeyEvent.VK_BACK_SPACE, 0), "up");
        table.getActionMap().put("up", upAction);
        applyColumnWidths();

        JScrollPane treeScroll = new JScrollPane(tree);
        treeScroll.setBorder(BorderFactory.createEmptyBorder());
        JScrollPane tableScroll = new JScrollPane(table);
        tableScroll.setBorder(BorderFactory.createEmptyBorder());
        tableScroll.getViewport().setBackground(table.getBackground());
        treemap.bindKey(KeyStroke.getKeyStroke(KeyEvent.VK_BACK_SPACE, 0), "up", upAction);
        viewPanel.add(tableScroll, DETAILS_CARD);
        viewPanel.add(treemap, TREEMAP_CARD);
        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, treeScroll, viewPanel);
        split.setDividerLocation(300);
        split.setResizeWeight(0.2);
        split.setContinuousLayout(true);
        split.setBorder(BorderFactory.createMatteBorder(1, 0, 1, 0, UIManager.getColor("Separator.foreground")));
        return split;
    }

    private void applyColumnWidths() {
        List<DetailsTableModel.Column> cols = tableModel.columns();
        for (int i = 0; i < cols.size() && i < table.getColumnModel().getColumnCount(); i++) {
            TableColumn tc = table.getColumnModel().getColumn(i);
            tc.setPreferredWidth(cols.get(tc.getModelIndex()).width);
        }
    }

    /** Lets CSV files dropped on the tree or the table be opened. */
    void setDropHandler(TransferHandler handler) {
        tree.setTransferHandler(handler);
        table.setTransferHandler(handler);
        setTransferHandler(handler);
    }

    // ================================================================ catalog

    CatalogTree catalog() {
        return catalog;
    }

    /** The CSV files shown: one for a catalog, the first and the second for a comparison. */
    List<Path> sources() {
        return sources;
    }

    boolean isComparison() {
        return catalog != null && catalog.isComparison();
    }

    /** The changes shown in a comparison; null for a single catalog. */
    Set<DiffStatus> shown() {
        return shown;
    }

    /**
     * Shows a catalog or comparison from its root, with a fresh history. shownChanges is used for
     * a comparison only.
     */
    void setCatalog(CatalogTree tree, List<Path> sources, Set<DiffStatus> shownChanges) {
        catalog = tree;
        this.sources = List.copyOf(sources);
        boolean cmp = tree.isComparison();
        if (cmp) {
            shown = EnumSet.noneOf(DiffStatus.class);
            shown.addAll(shownChanges);
        } else {
            shown = null;
        }
        back.clear();
        forward.clear();
        current = null;
        tableModel.setColumns(cmp ? DetailsTableModel.COMPARE_COLUMNS : DetailsTableModel.BROWSE_COLUMNS);
        applyColumnWidths();
        treeModel = new FolderTreeModel();
        treeModel.setRoot(tree.root(), shown);
        this.tree.setModel(treeModel);
        updateHint();
        navigateTo(tree.root(), false);
        this.tree.expandRow(0);
    }

    /** Drops the catalog so its memory can be freed once the tab is closed. */
    void release() {
        catalog = null;
        current = null;
        back.clear();
        forward.clear();
        treeModel = new FolderTreeModel();
        tree.setModel(treeModel);
        tableModel.setFolder(null, null);
        treemap.clear();
    }

    /** Whether the treemap is shown in place of the Details table. */
    boolean isTreemapShown() {
        return treemapShown;
    }

    /** Shows the treemap or the Details table on the right. */
    void setTreemapShown(boolean show) {
        if (show == treemapShown) return;
        treemapShown = show;
        viewCards.show(viewPanel, show ? TREEMAP_CARD : DETAILS_CARD);
        focusTable();
        host.tabUpdated(this);
    }

    /** Shows only the given changes of the comparison, keeping expanded folders and the selection. */
    void setShown(Set<DiffStatus> changes) {
        if (!isComparison()) return;
        shown = EnumSet.noneOf(DiffStatus.class);
        shown.addAll(changes);
        refilter();
    }

    /** Rebuilds the tree and the table after the files' statuses or the shown changes changed. */
    void refilter() {
        if (!isComparison()) return;
        List<FolderNode> expanded = new ArrayList<>();
        TreePath rootPath = new TreePath(catalog.root());
        Enumeration<TreePath> e = tree.getExpandedDescendants(rootPath);
        if (e != null) while (e.hasMoreElements()) expanded.add((FolderNode) e.nextElement().getLastPathComponent());
        navigating = true;
        try {
            treeModel.setShown(shown);
            tree.expandPath(rootPath);
            for (FolderNode n : expanded) if (isShownWithAncestors(n)) tree.expandPath(FolderTreeModel.pathOf(n));
        } finally {
            navigating = false;
        }
        navigateTo(current, false);
    }

    // ================================================================ navigation

    boolean canGoBack() {
        return !back.isEmpty();
    }

    boolean canGoForward() {
        return !forward.isEmpty();
    }

    boolean canGoUp() {
        return current != null && !current.isRoot();
    }

    /** The folder shown, or null without a catalog. */
    FolderNode currentFolder() {
        return current;
    }

    private boolean isShownWithAncestors(FolderNode node) {
        for (FolderNode n = node; n != null; n = n.parent()) if (!treeModel.isShown(n)) return false;
        return true;
    }

    /** Shows folder (or its nearest shown ancestor) in the tree and the table. */
    void navigateTo(FolderNode folder, boolean recordHistory) {
        if (catalog == null || folder == null) return;
        FolderNode target = folder;
        while (!isShownWithAncestors(target)) target = target.parent();
        if (recordHistory && current != null && current != target) {
            back.push(current);
            forward.clear();
        }
        boolean sameFolder = current == target;
        current = target;
        navigating = true;
        try {
            TreePath path = FolderTreeModel.pathOf(target);
            tree.setSelectionPath(path);
            tree.scrollPathToVisible(path);
        } finally {
            navigating = false;
        }
        Object selected = sameFolder ? selectedRow() : null;
        tableModel.setFolder(target, shown);
        treemap.setFolder(target, shown, isComparison());
        updateHint();
        if (selected != null) selectRow(selected);
        else if (tableModel.getRowCount() > 0) table.scrollRectToVisible(new Rectangle(0, 0, 1, 1));
        updateAddress();
        host.tabUpdated(this);
    }

    /**
     * What the empty table says: in a comparison, that nothing differs at all, or how many files
     * of the folder the toolbar toggles hide.
     */
    private void updateHint() {
        if (catalog == null || current == null) return;
        if (!isComparison()) {
            table.setHint("This folder is empty.");
            return;
        }
        FolderNode root = catalog.root();
        int hidden = current.totalFiles() - current.totalFiles(shown);
        if (!root.hasChanges() && root.totalFiles() > 0) {
            table.setHint("The two catalogs are the same: all " + Formats.plural(root.totalFiles(), "file is",
                    "files are") + " unchanged. Turn on Unchanged in the toolbar to see them.");
        } else if (hidden > 0) {
            table.setHint("Nothing in this folder has the changes chosen in the toolbar ("
                    + Formats.plural(hidden, "file", "files") + " hidden).");
        } else {
            table.setHint("Nothing in this folder has the changes chosen in the toolbar.");
        }
    }

    void goBack() {
        if (back.isEmpty()) return;
        forward.push(current);
        navigateTo(back.pop(), false);
    }

    void goForward() {
        if (forward.isEmpty()) return;
        back.push(current);
        navigateTo(forward.pop(), false);
    }

    void goUp() {
        if (current == null || current.isRoot()) return;
        FolderNode child = current;
        navigateTo(current.parent(), true);
        selectRow(child);
    }

    /** Goes to the folder of a file and selects it in the table. */
    void revealFile(FileEntry file) {
        navigateTo(file.folder(), true);
        selectRow(file);
        treemap.highlight(file);
        focusTable();
    }

    /**
     * Shows a search hit: goes into a folder, or to a file's folder with the file selected. The
     * keyboard focus stays where it is, so the next hit can be clicked. False when the hit is not
     * shown with the changes chosen now.
     */
    boolean reveal(NameSearch.Hit hit) {
        if (catalog == null) return false;
        if (hit.isFolder()) {
            if (!isShownWithAncestors(hit.folder())) return false;
            navigateTo(hit.folder(), true);
        } else {
            FileEntry file = hit.file();
            if (shown != null && (file.status() == null || !shown.contains(file.status()))) return false;
            if (!isShownWithAncestors(file.folder())) return false;
            navigateTo(file.folder(), true);
            selectRow(file);
            treemap.highlight(file);
        }
        return true;
    }

    private void goToTypedPath() {
        if (catalog == null) return;
        String text = addressField.getText().trim().replace('\\', '/');
        while (text.startsWith("/")) text = text.substring(1);
        FolderNode node = catalog.folderAt(text);
        if (node == null || !isShownWithAncestors(node)) {
            Toolkit.getDefaultToolkit().beep();
            host.message(this, "No such folder in the catalog: " + text);
            return;
        }
        navigateTo(node, true);
        focusTable(); // the treemap when it is shown
    }

    private void updateAddress() {
        addressField.setEnabled(catalog != null);
        addressField.setText(current == null ? "" : "/" + current.path());
    }

    private void openSelectedRow() {
        Object row = selectedRow();
        if (row instanceof FolderNode f) navigateTo(f, true);
    }

    private Object selectedRow() {
        int r = table.getSelectedRow();
        return r < 0 ? null : tableModel.rowAt(r);
    }

    private void selectRow(Object value) {
        if (value == null) return;
        int r = tableModel.indexOf(value);
        if (r < 0) return;
        table.setRowSelectionInterval(r, r);
        table.scrollRectToVisible(table.getCellRect(r, 0, true));
    }

    /** Moves the keyboard focus to the table, e.g. when the tab is selected. */
    void focusTable() {
        if (treemapShown) treemap.focusMap();
        else table.requestFocusInWindow();
    }

    // ================================================================ status

    /** "7 items (6 folders, 1 file) • 328 MB in total • 2 selected, 4 KB"; blank without a folder. */
    String folderStatusText() {
        if (current == null) return " ";
        int folders = 0;
        int files = 0;
        long bytes = 0;
        for (int i = 0; i < tableModel.getRowCount(); i++) {
            Object row = tableModel.rowAt(i);
            if (row instanceof FolderNode f) {
                folders++;
                bytes += f.totalSize(shown);
            } else {
                files++;
                bytes += ((FileEntry) row).current().sizeOrZero();
            }
        }
        StringBuilder sb = new StringBuilder();
        sb.append(Formats.plural(folders + files, "item", "items"));
        if (folders > 0 && files > 0) {
            sb.append(" (").append(Formats.plural(folders, "folder", "folders")).append(", ")
                    .append(Formats.plural(files, "file", "files")).append(')');
        }
        sb.append("   •   ").append(Formats.size(bytes)).append(" in total");
        int[] selected = table.getSelectedRows();
        if (selected.length > 0) {
            long selBytes = 0;
            for (int r : selected) {
                Object row = tableModel.rowAt(r);
                selBytes += row instanceof FolderNode f ? f.totalSize(shown) : ((FileEntry) row).current().sizeOrZero();
            }
            sb.append("   •   ").append(Formats.count(selected.length)).append(" selected, ")
                    .append(Formats.size(selBytes));
        }
        return sb.toString();
    }

    // ================================================================ popup

    private void maybePopup(MouseEvent e) {
        if (!e.isPopupTrigger()) return;
        int r = table.rowAtPoint(e.getPoint());
        if (r < 0) return;
        if (!table.isRowSelected(r)) table.setRowSelectionInterval(r, r);
        Object row = tableModel.rowAt(r);
        JPopupMenu menu = new JPopupMenu();
        if (row instanceof FolderNode f) {
            JMenuItem open = new JMenuItem("Open");
            open.setFont(open.getFont().deriveFont(Font.BOLD));
            open.addActionListener(ev -> navigateTo(f, true));
            menu.add(open);
            menu.addSeparator();
        }
        menu.add(copyItem("Copy name", () -> joinSelected(DetailsTableModel::name)));
        menu.add(copyItem("Copy path", () -> joinSelected(o -> o instanceof FolderNode f ? f.path()
                : ((FileEntry) o).path())));
        if (row instanceof FileEntry) {
            menu.add(copyItem("Copy SHA-256", () -> joinSelected(o -> o instanceof FileEntry fe
                    ? fe.current().sha256() : null)));
        }
        menu.show(table, e.getX(), e.getY());
    }

    private JMenuItem copyItem(String text, java.util.function.Supplier<String> value) {
        JMenuItem item = new JMenuItem(text);
        item.addActionListener(e -> Toolkit.getDefaultToolkit().getSystemClipboard()
                .setContents(new StringSelection(value.get()), null));
        return item;
    }

    private String joinSelected(java.util.function.Function<Object, String> f) {
        List<String> parts = new ArrayList<>();
        for (int r : table.getSelectedRows()) {
            String s = f.apply(tableModel.rowAt(r));
            if (s != null && !s.isEmpty()) parts.add(s);
        }
        return String.join(System.lineSeparator(), parts);
    }

    private static String escape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    // ================================================================ renderers

    /** A table that paints a hint when it has no rows. */
    private static final class HintTable extends JTable {
        private String hint = "";

        HintTable(DetailsTableModel model) {
            super(model);
        }

        void setHint(String hint) {
            this.hint = hint;
            repaint();
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            if (getRowCount() > 0 || hint.isEmpty()) return;
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
                g2.setColor(UIManager.getColor("Label.disabledForeground"));
                g2.setFont(getFont());
                Rectangle visible = getVisibleRect();
                int w = g2.getFontMetrics().stringWidth(hint);
                int x = visible.x + Math.max(10, (visible.width - w) / 2);
                g2.drawString(hint, x, visible.y + 40);
            } finally {
                g2.dispose();
            }
        }
    }

    /** Folder icons and names in the tree, with a dot for the folder's change in a comparison. */
    private final class FolderRenderer extends DefaultTreeCellRenderer {
        @Override
        public Component getTreeCellRendererComponent(JTree t, Object value, boolean sel, boolean expanded,
                                                      boolean leaf, int row, boolean hasFocus) {
            super.getTreeCellRendererComponent(t, value, sel, expanded, leaf, row, hasFocus);
            if (value instanceof FolderNode f) {
                DiffStatus status = isComparison() ? f.status() : null;
                setIcon(Icons.folder(status));
                setText(f.name());
                String text = Icons.folderStatusText(status);
                long size = f.totalSize(shown);
                String tip = Formats.size(size);
                if (f.parent() != null) {
                    long parentSize = f.parent().totalSize(shown);
                    tip += ", " + SizeBars.percent(parentSize <= 0 ? 0 : (double) size / parentSize)
                            + " of " + f.parent().name();
                }
                if (!text.isEmpty() && status != DiffStatus.UNCHANGED) tip += " — " + text;
                setToolTipText(tip);
            }
            return this;
        }
    }

    /** Icons, colours, alignment and tooltips of the Details table. */
    private final class DetailsRenderer extends DefaultTableCellRenderer {
        private final Font monospaced = new Font(Font.MONOSPACED, Font.PLAIN, 12);
        /** The share drawn as a bar in the "% of folder" column; negative for no bar. */
        private double bar = -1;

        @Override
        public Component getTableCellRendererComponent(JTable t, Object value, boolean isSelected, boolean hasFocus,
                                                       int row, int column) {
            super.getTableCellRendererComponent(t, value, isSelected, false, row, column);
            Object item = tableModel.rowAt(row);
            DetailsTableModel.Column c = tableModel.columns().get(t.convertColumnIndexToModel(column));
            boolean cmp = isComparison();
            setIcon(null);
            setToolTipText(null);
            bar = -1;
            if (c == DetailsTableModel.Column.SHARE) {
                bar = tableModel.share(item);
                FolderNode in = tableModel.folder();
                setToolTipText(Formats.size(tableModel.size(item)) + " of " + Formats.size(in.totalSize(shown))
                        + " in /" + in.path());
            }
            setHorizontalAlignment(c.isRightAligned() ? RIGHT : LEFT);
            setFont(c == DetailsTableModel.Column.SHA256 || c == DetailsTableModel.Column.SHA256_1
                    || c == DetailsTableModel.Column.SHA256_2 ? monospaced : t.getFont());
            setBorder(BorderFactory.createEmptyBorder(0, 6, 0, 6));
            Color fg = isSelected ? t.getSelectionForeground() : t.getForeground();

            if (item instanceof FolderNode f) {
                if (c == DetailsTableModel.Column.NAME) {
                    DiffStatus status = cmp ? f.status() : null;
                    setIcon(Icons.folder(status));
                    String text = Icons.folderStatusText(status);
                    setToolTipText("/" + f.path() + (text.isEmpty() ? "" : " — " + text));
                }
                if (c == DetailsTableModel.Column.SIZE) setToolTipText(Formats.exactSize(f.totalSize(shown)));
                if (value instanceof String str && !str.isEmpty() && (c == DetailsTableModel.Column.MODIFIED
                        || c == DetailsTableModel.Column.MODIFIED_1 || c == DetailsTableModel.Column.MODIFIED_2)) {
                    setToolTipText("Newest modification of the files in this folder");
                }
            } else {
                FileEntry e = (FileEntry) item;
                DiffStatus s = e.status();
                switch (c) {
                    case NAME -> {
                        setIcon(cmp ? Icons.withBadge(Icons.file(e.extension()), s) : Icons.file(e.extension()));
                        setToolTipText(fileTooltip(e));
                    }
                    case CHANGE -> {
                        if (s != null) {
                            setIcon(Icons.status(s));
                            if (!isSelected) fg = Icons.color(s);
                        }
                    }
                    case SIZE, SIZE_1, SIZE_2 -> {
                        FileInfo info = c == DetailsTableModel.Column.SIZE ? e.current()
                                : c == DetailsTableModel.Column.SIZE_1 ? e.first() : e.second();
                        if (info != null && info.size() != null) setToolTipText(Formats.exactSize(info.size()));
                    }
                    case MODIFIED, MODIFIED_1, MODIFIED_2 -> {
                        FileInfo info = c == DetailsTableModel.Column.MODIFIED ? e.current()
                                : c == DetailsTableModel.Column.MODIFIED_1 ? e.first() : e.second();
                        if (info != null && !info.modifiedText().isEmpty()) setToolTipText(info.modifiedText() + " (UTC)");
                    }
                    default -> {
                        if (value instanceof String str && !str.isEmpty()) setToolTipText(str);
                    }
                }
                if (!isSelected && c != DetailsTableModel.Column.CHANGE) {
                    if (s == DiffStatus.REMOVED || !e.current().isReadable()) fg = UIManager.getColor("Label.disabledForeground");
                    else if (cmp && s != null && s != DiffStatus.UNCHANGED && changedColumn(e, c)) fg = Icons.color(s);
                }
            }
            setForeground(fg);
            return this;
        }

        /** Paints the share bar, if any, left of the right-aligned percentage. */
        @Override
        protected void paintComponent(Graphics g) {
            if (bar < 0) {
                super.paintComponent(g);
                return;
            }
            SizeBars.paintLabelWithBar(g, this, bar);
        }

        /** Whether c shows a value that differs between the two catalogs. */
        private boolean changedColumn(FileEntry e, DetailsTableModel.Column c) {
            if (e.first() == null || e.second() == null) return false;
            return switch (c) {
                case SIZE_2 -> !e.first().sizeText().equals(e.second().sizeText());
                case MODIFIED_2 -> !e.first().modifiedText().equals(e.second().modifiedText());
                case SHA256_2 -> !e.first().sha256().equals(e.second().sha256());
                default -> false;
            };
        }

        private String fileTooltip(FileEntry e) {
            StringBuilder sb = new StringBuilder("<html>").append(escape(e.path()));
            if (e.status() != null) sb.append("<br><b>").append(e.status().label()).append("</b>");
            if (!e.current().isReadable()) sb.append("<br><i>Could not be read when the catalog was made</i>");
            if (isComparison()) {
                appendSide(sb, "1st", e.first());
                appendSide(sb, "2nd", e.second());
            } else if (e.current().hasHash()) {
                sb.append("<br><tt>").append(e.current().sha256()).append("</tt>");
            }
            return sb.append("</html>").toString();
        }

        private void appendSide(StringBuilder sb, String label, FileInfo info) {
            sb.append("<br>").append(label).append(": ");
            if (info == null) {
                sb.append("—");
                return;
            }
            sb.append(info.size() == null ? "?" : Formats.exactSize(info.size())).append(", ")
                    .append(info.modified() == null ? "?" : Formats.dateTime(info.modified()));
            if (info.hasHash()) sb.append("<br>&nbsp;&nbsp;<tt>").append(info.sha256()).append("</tt>");
        }
    }

    /** Adds the sort arrow of the model's sort column to the system header renderer. */
    private final class SortHeaderRenderer implements TableCellRenderer {
        private final TableCellRenderer base;

        SortHeaderRenderer(TableCellRenderer base) {
            this.base = base;
        }

        @Override
        public Component getTableCellRendererComponent(JTable t, Object value, boolean isSelected, boolean hasFocus,
                                                       int row, int column) {
            Object text = value;
            if (t.convertColumnIndexToModel(column) == tableModel.sortColumn()) {
                text = value + (tableModel.isAscending() ? "  ▴" : "  ▾");
            }
            Component comp = base.getTableCellRendererComponent(t, text, isSelected, hasFocus, row, column);
            if (comp instanceof JLabel l) {
                int model = t.convertColumnIndexToModel(column);
                l.setHorizontalAlignment(tableModel.columns().get(model).isRightAligned()
                        ? SwingConstants.RIGHT : SwingConstants.LEFT);
            }
            return comp;
        }
    }
}
