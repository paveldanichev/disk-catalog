package com.pd.diskcatalog.ui;

import com.pd.diskcatalog.model.CatalogTree;
import com.pd.diskcatalog.model.DiffStatus;
import com.pd.diskcatalog.model.NameSearch;

import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.Icon;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.JTree;
import javax.swing.KeyStroke;
import javax.swing.ToolTipManager;
import javax.swing.UIManager;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.TreeCellRenderer;
import javax.swing.tree.DefaultTreeModel;
import javax.swing.tree.TreePath;
import javax.swing.tree.TreeSelectionModel;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Font;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.List;

/**
 * The Search results pane at the bottom of the window, after Notepad++'s: every Find All adds a
 * search, newest first, with its hits below it. Clicking a hit (or Enter) shows it in the
 * explorer of the tab that was searched.
 */
final class SearchResultsPane extends JPanel {

    /** Shows a hit in the explorer of the tab it was found in. */
    interface Navigator {
        void reveal(CatalogTab tab, NameSearch.Hit hit);
    }

    /** One Find All: what was searched, in which tab, and what was found. */
    record Search(FindDialog.Query query, CatalogTab tab, CatalogTree catalog, NameSearch.Result result) {
    }

    private static final Color MATCH = new Color(0xB71C1C);
    private static final Color SEARCH_BACKGROUND = new Color(0xD5E7F7);

    private final DefaultMutableTreeNode root = new DefaultMutableTreeNode();
    private final DefaultTreeModel model = new DefaultTreeModel(root);
    private final JTree tree = new JTree(model);
    private final JLabel title = new JLabel("Search results");
    private final Navigator navigator;

    SearchResultsPane(Navigator navigator, Runnable onClose) {
        super(new BorderLayout());
        this.navigator = navigator;
        tree.setRootVisible(false);
        tree.setShowsRootHandles(true);
        tree.setLargeModel(true);
        tree.setRowHeight(20);
        tree.setToggleClickCount(0); // a click on a search expands it with its handle, not by double clicks
        tree.getSelectionModel().setSelectionMode(TreeSelectionModel.DISCONTIGUOUS_TREE_SELECTION);
        tree.setCellRenderer(new Renderer());
        ToolTipManager.sharedInstance().registerComponent(tree);
        tree.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getButton() != MouseEvent.BUTTON1 || e.isShiftDown() || e.isControlDown()) return;
                TreePath path = tree.getPathForLocation(e.getX(), e.getY());
                if (path == null) return;
                if (path.getLastPathComponent() instanceof HitNode) reveal(path);
                else if (e.getClickCount() == 2) toggle(path);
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
        tree.getInputMap().put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "reveal");
        tree.getActionMap().put("reveal", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                TreePath path = tree.getLeadSelectionPath();
                if (path == null) return;
                if (path.getLastPathComponent() instanceof HitNode) reveal(path);
                else toggle(path);
            }
        });
        tree.getInputMap().put(KeyStroke.getKeyStroke(KeyEvent.VK_DELETE, 0), "remove");
        tree.getActionMap().put("remove", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                removeSelectedSearches();
            }
        });

        JPanel header = new JPanel(new BorderLayout());
        header.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(1, 0, 1, 0, UIManager.getColor("Separator.foreground")),
                BorderFactory.createEmptyBorder(2, 8, 2, 4)));
        title.setFont(title.getFont().deriveFont(Font.BOLD));
        header.add(title, BorderLayout.CENTER);
        header.add(new TabHeader.CloseButton("Close the search results (F7)", onClose), BorderLayout.EAST);
        JScrollPane scroll = new JScrollPane(tree);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        add(header, BorderLayout.NORTH);
        add(scroll, BorderLayout.CENTER);
    }

    /** Adds a search at the top, expanded, and collapses the earlier ones, as Notepad++ does. */
    void add(Search search) {
        for (int i = 0; i < root.getChildCount(); i++) {
            tree.collapsePath(new TreePath(new Object[]{root, root.getChildAt(i)}));
        }
        SearchNode node = new SearchNode(search);
        for (NameSearch.Hit hit : search.result().hits()) node.add(new HitNode(hit));
        model.insertNodeInto(node, root, 0);
        TreePath path = new TreePath(new Object[]{root, node});
        tree.expandPath(path);
        tree.setSelectionPath(path);
        tree.scrollRowToVisible(0);
        updateTitle();
    }

    /** Drops the searches of a tab that was closed or whose catalog was read again. */
    void forget(CatalogTab tab) {
        for (int i = root.getChildCount() - 1; i >= 0; i--) {
            if (((SearchNode) root.getChildAt(i)).search.tab() == tab) model.removeNodeFromParent((SearchNode) root.getChildAt(i));
        }
        updateTitle();
    }

    void clear() {
        root.removeAllChildren();
        model.reload();
        updateTitle();
    }

    /** Moves the keyboard focus to the results. */
    void focusResults() {
        tree.requestFocusInWindow();
    }

    private void updateTitle() {
        int searches = root.getChildCount();
        title.setText(searches == 0 ? "Search results"
                : "Search results – " + Formats.plural(searches, "search", "searches"));
    }

    private void toggle(TreePath path) {
        if (tree.isExpanded(path)) tree.collapsePath(path);
        else tree.expandPath(path);
    }

    private void reveal(TreePath path) {
        HitNode hit = (HitNode) path.getLastPathComponent();
        SearchNode search = (SearchNode) hit.getParent();
        navigator.reveal(search.search.tab(), hit.hit);
    }

    private void removeSelectedSearches() {
        TreePath[] paths = tree.getSelectionPaths();
        if (paths == null) return;
        List<SearchNode> searches = new ArrayList<>();
        for (TreePath p : paths) {
            Object n = p.getLastPathComponent();
            SearchNode s = n instanceof SearchNode sn ? sn : (SearchNode) ((HitNode) n).getParent();
            if (!searches.contains(s)) searches.add(s);
        }
        for (SearchNode s : searches) model.removeNodeFromParent(s);
        updateTitle();
    }

    private void maybePopup(MouseEvent e) {
        if (!e.isPopupTrigger()) return;
        TreePath path = tree.getPathForLocation(e.getX(), e.getY());
        if (path != null && !tree.isPathSelected(path)) tree.setSelectionPath(path);
        JPopupMenu menu = new JPopupMenu();
        boolean any = tree.getSelectionCount() > 0;
        boolean hitSelected = any && selectedHits().size() > 0;
        if (path != null && path.getLastPathComponent() instanceof HitNode) {
            JMenuItem show = new JMenuItem("Show in Explorer");
            show.setFont(show.getFont().deriveFont(Font.BOLD));
            show.addActionListener(ev -> reveal(path));
            menu.add(show);
            menu.addSeparator();
        }
        menu.add(item("Copy name", hitSelected, () -> copy(false)));
        menu.add(item("Copy path", hitSelected, () -> copy(true)));
        menu.addSeparator();
        menu.add(item("Remove search", any, this::removeSelectedSearches));
        menu.add(item("Clear all", root.getChildCount() > 0, this::clear));
        menu.show(tree, e.getX(), e.getY());
    }

    private static JMenuItem item(String text, boolean enabled, Runnable action) {
        JMenuItem item = new JMenuItem(text);
        item.setEnabled(enabled);
        item.addActionListener(e -> action.run());
        return item;
    }

    /** The selected hits; a selected search stands for all of its hits. */
    private List<NameSearch.Hit> selectedHits() {
        List<NameSearch.Hit> hits = new ArrayList<>();
        TreePath[] paths = tree.getSelectionPaths();
        if (paths == null) return hits;
        for (TreePath p : paths) {
            Object n = p.getLastPathComponent();
            if (n instanceof HitNode h) hits.add(h.hit);
            else if (n instanceof SearchNode s) hits.addAll(s.search.result().hits());
        }
        return hits;
    }

    private void copy(boolean path) {
        List<String> lines = new ArrayList<>();
        for (NameSearch.Hit h : selectedHits()) lines.add(path ? h.path() : h.name());
        Toolkit.getDefaultToolkit().getSystemClipboard()
                .setContents(new StringSelection(String.join(System.lineSeparator(), lines)), null);
    }

    // ================================================================ nodes

    private static final class SearchNode extends DefaultMutableTreeNode {
        final Search search;

        SearchNode(Search search) {
            this.search = search;
        }
    }

    private static final class HitNode extends DefaultMutableTreeNode {
        final NameSearch.Hit hit;

        HitNode(NameSearch.Hit hit) {
            this.hit = hit;
        }

        @Override
        public boolean isLeaf() {
            return true;
        }
    }

    // ================================================================ rendering

    /** A run of text of a result line, in its colour, bold or not. */
    record Segment(String text, Color color, boolean bold) {
    }

    private static final Color DIM = new Color(0x78909C);
    private static final Color OPTIONS = new Color(0x607D8B);
    private static final Color WARNING = new Color(0xC62828);

    /** The line of a search: Search "jpg" (12 hits: 2 folders, 10 files) in Photos_catalog.csv [regex]. */
    static List<Segment> searchSegments(Search s) {
        NameSearch.Result r = s.result();
        StringBuilder counts = new StringBuilder(" (").append(Formats.plural(r.count(), "hit", "hits"));
        if (r.count() > 0) {
            counts.append(": ").append(Formats.plural(r.folders(), "folder", "folders")).append(", ")
                    .append(Formats.plural(r.files(), "file", "files"));
        }
        counts.append(") in ").append(s.catalog().root().name());
        List<Segment> list = new ArrayList<>();
        list.add(new Segment("Search \"" + s.query().text() + "\"", null, true));
        list.add(new Segment(counts.toString(), null, false));
        List<String> options = new ArrayList<>();
        if (s.query().ignoreCase()) options.add("case insensitive");
        if (s.query().regex()) options.add("regex");
        if (!options.isEmpty()) list.add(new Segment("   [" + String.join(", ", options) + "]", OPTIONS, false));
        if (r.truncated()) {
            list.add(new Segment("   only the first " + Formats.count(r.count()) + " are listed", WARNING, false));
        }
        return list;
    }

    /** The line of a hit: the folder it is in, dimmed, then its name with the match in bold red. */
    static List<Segment> hitSegments(NameSearch.Hit hit) {
        String name = hit.name();
        String path = hit.path();
        String parent = path.substring(0, path.length() - name.length());
        List<Segment> list = new ArrayList<>();
        list.add(new Segment("/" + parent, DIM, false));
        list.add(new Segment(name.substring(0, hit.start()), null, false));
        list.add(new Segment(name.substring(hit.start(), hit.end()), MATCH, true));
        list.add(new Segment(name.substring(hit.end()), null, false));
        if (hit.isFolder()) list.add(new Segment("/", DIM, false));
        return list;
    }

    /**
     * Paints a result line as runs of plain and bold text. Swing's HTML labels leave gaps around
     * bold runs, and are slow to lay out for long lists.
     */
    private final class Renderer extends JComponent implements TreeCellRenderer {
        private static final int GAP = 4;
        private Icon icon;
        private List<Segment> segments = List.of();
        private boolean selected;
        private boolean focused;
        private boolean searchLine;
        private Font plain;
        private Font bold;

        @Override
        public Component getTreeCellRendererComponent(JTree t, Object value, boolean sel, boolean expanded,
                                                      boolean leaf, int row, boolean hasFocus) {
            if (plain != t.getFont()) {
                plain = t.getFont();
                bold = plain.deriveFont(Font.BOLD);
            }
            selected = sel;
            setForeground(t.getForeground());
            focused = hasFocus;
            searchLine = value instanceof SearchNode;
            icon = null;
            setToolTipText(null);
            if (value instanceof SearchNode s) {
                segments = searchSegments(s.search);
                if (s.search.catalog().isComparison()) {
                    setToolTipText("Searched in the comparison, among the changes shown at that time");
                }
            } else if (value instanceof HitNode h) {
                NameSearch.Hit hit = h.hit;
                boolean cmp = ((SearchNode) h.getParent()).search.catalog().isComparison();
                if (hit.isFolder()) {
                    icon = Icons.folder(cmp ? hit.folder().status() : null);
                } else {
                    DiffStatus s = hit.file().status();
                    icon = cmp ? Icons.withBadge(Icons.file(hit.file().extension()), s) : Icons.file(hit.file().extension());
                }
                segments = hitSegments(hit);
                setToolTipText("Click to show it in the explorer");
            } else {
                segments = List.of();
            }
            return this;
        }

        @Override
        public Dimension getPreferredSize() {
            int w = 2;
            if (icon != null) w += icon.getIconWidth() + GAP;
            for (Segment s : segments) w += getFontMetrics(s.bold() ? bold : plain).stringWidth(s.text());
            return new Dimension(w + 4, 20);
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                Object aa = Toolkit.getDefaultToolkit().getDesktopProperty("awt.font.desktophints");
                if (aa instanceof java.util.Map<?, ?> hints) g2.addRenderingHints(hints);
                int textX = icon != null ? 2 + icon.getIconWidth() + GAP - 2 : 0;
                Color background = selected ? UIManager.getColor("Tree.selectionBackground")
                        : searchLine ? SEARCH_BACKGROUND : null;
                if (background != null) {
                    g2.setColor(background);
                    g2.fillRect(textX, 0, getWidth() - textX, getHeight());
                }
                if (focused && selected) {
                    g2.setColor(UIManager.getColor("Tree.selectionBorderColor") != null
                            ? UIManager.getColor("Tree.selectionBorderColor") : background.darker());
                    g2.drawRect(textX, 0, getWidth() - textX - 1, getHeight() - 1);
                }
                int x = 2;
                if (icon != null) {
                    icon.paintIcon(this, g2, x, (getHeight() - icon.getIconHeight()) / 2);
                    x += icon.getIconWidth() + GAP;
                }
                Color text = selected ? UIManager.getColor("Tree.selectionForeground") : getForeground();
                for (Segment s : segments) {
                    g2.setFont(s.bold() ? bold : plain);
                    var fm = g2.getFontMetrics();
                    g2.setColor(selected || s.color() == null ? text : s.color());
                    g2.drawString(s.text(), x, (getHeight() - fm.getHeight()) / 2 + fm.getAscent());
                    x += fm.stringWidth(s.text());
                }
            } finally {
                g2.dispose();
            }
        }
    }
}
