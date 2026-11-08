package com.pd.diskcatalog.ui;

import com.pd.diskcatalog.core.FolderToCsv;
import com.pd.diskcatalog.model.CatalogSource;
import com.pd.diskcatalog.model.CatalogTree;
import com.pd.diskcatalog.model.DiffStatus;
import com.pd.diskcatalog.model.FileEntry;
import com.pd.diskcatalog.model.FileInfo;
import com.pd.diskcatalog.model.FolderNode;
import com.pd.diskcatalog.model.ModifiedCriterion;

import javax.swing.AbstractAction;
import javax.swing.Action;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.ButtonGroup;
import javax.swing.ButtonModel;
import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JCheckBoxMenuItem;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JMenu;
import javax.swing.JMenuBar;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JProgressBar;
import javax.swing.JRadioButtonMenuItem;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.JToggleButton;
import javax.swing.JToolBar;
import javax.swing.JTree;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
import javax.swing.SwingConstants;
import javax.swing.SwingWorker;
import javax.swing.TransferHandler;
import javax.swing.UIManager;
import javax.swing.WindowConstants;
import javax.swing.filechooser.FileNameExtensionFilter;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.TableCellRenderer;
import javax.swing.table.TableColumn;
import javax.swing.tree.DefaultTreeCellRenderer;
import javax.swing.tree.TreePath;
import javax.swing.tree.TreeSelectionModel;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Image;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.Toolkit;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.StringSelection;
import java.awt.event.ActionEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Enumeration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.prefs.Preferences;

/**
 * The Disk Catalog window: an Explorer-like view of a catalog (folder tree on the left, "Details"
 * table in the center), a toolbar and menus for opening, creating and comparing catalogs, and
 * the toggles that choose which changes a comparison shows.
 */
public final class MainFrame extends JFrame {

    private static final String APP_NAME = "Disk Catalog";
    private static final String PREF_OPEN_DIR = "open.dir";
    private static final String EMPTY_HINT =
            "Open a catalog (Ctrl+O), create one (Ctrl+N), or compare two catalogs (Ctrl+D). You can also drop CSV files here.";

    private final Preferences prefs = Preferences.userNodeForPackage(MainFrame.class);

    // ---------------------------------------------------------------- state
    private CatalogTree catalog;
    private FolderNode current;
    private final Deque<FolderNode> back = new ArrayDeque<>();
    private final Deque<FolderNode> forward = new ArrayDeque<>();
    private boolean navigating;
    private boolean updatingCriterion;
    private boolean busy;

    // ---------------------------------------------------------------- components
    private FolderTreeModel treeModel = new FolderTreeModel();
    private final JTree tree = new JTree(treeModel);
    private final DetailsTableModel tableModel = new DetailsTableModel();
    private final HintTable table = new HintTable(tableModel);
    private final JTextField addressField = new JTextField();
    private final JLabel folderStatus = new JLabel(" ");
    private final JLabel catalogStatus = new JLabel(" ");
    /** "N could not be read", shown as a link that opens the list of those files. */
    private final JLabel unreadableLink = new JLabel();
    private UnreadableFilesDialog unreadableDialog;
    private final JProgressBar busyBar = new JProgressBar();
    private final Map<DiffStatus, ButtonModel> toggleModels = new EnumMap<>(DiffStatus.class);
    private final Map<DiffStatus, JToggleButton> toggleButtons = new EnumMap<>(DiffStatus.class);
    private final Map<DiffStatus, JCheckBoxMenuItem> toggleItems = new EnumMap<>(DiffStatus.class);
    private final JComboBox<ModifiedCriterion> criterionBox = new JComboBox<>(ModifiedCriterion.values());
    private final Map<ModifiedCriterion, JRadioButtonMenuItem> criterionItems = new EnumMap<>(ModifiedCriterion.class);
    private final List<JComponent> diffControls = new ArrayList<>();
    private final JButton[] baseButtons = new JButton[2];

    // ---------------------------------------------------------------- actions
    private final Action openAction = action("Open Catalog…", "Open a catalog CSV and browse it",
            KeyStroke.getKeyStroke(KeyEvent.VK_O, InputEvent.CTRL_DOWN_MASK), UIManager.getIcon("Tree.openIcon"),
            e -> chooseAndOpen());
    private final Action createAction = action("Create Catalog…", "Catalog a folder tree into a CSV file",
            KeyStroke.getKeyStroke(KeyEvent.VK_N, InputEvent.CTRL_DOWN_MASK), UIManager.getIcon("FileView.hardDriveIcon"),
            e -> createCatalog());
    private final Action compareAction = action("Compare Catalogs…", "Compare two catalog CSV files",
            KeyStroke.getKeyStroke(KeyEvent.VK_D, InputEvent.CTRL_DOWN_MASK), new CompareIcon(),
            e -> compare(null, null));
    private final Action closeAction = action("Close", "Close the catalog",
            KeyStroke.getKeyStroke(KeyEvent.VK_W, InputEvent.CTRL_DOWN_MASK), null, e -> closeCatalog());
    private final Action exitAction = action("Exit", null, null, null, e -> dispose());
    private final Action backAction = action("Back", "Back (Alt+Left)",
            KeyStroke.getKeyStroke(KeyEvent.VK_LEFT, InputEvent.ALT_DOWN_MASK), new ArrowIcon(ArrowIcon.LEFT),
            e -> goBack());
    private final Action forwardAction = action("Forward", "Forward (Alt+Right)",
            KeyStroke.getKeyStroke(KeyEvent.VK_RIGHT, InputEvent.ALT_DOWN_MASK), new ArrowIcon(ArrowIcon.RIGHT),
            e -> goForward());
    private final Action upAction = action("Up", "Up to the parent folder (Alt+Up)",
            KeyStroke.getKeyStroke(KeyEvent.VK_UP, InputEvent.ALT_DOWN_MASK), new ArrowIcon(ArrowIcon.UP),
            e -> goUp());
    private final Action aboutAction = action("About Disk Catalog", null, null, null, e -> showAbout());

    public MainFrame() {
        super(APP_NAME);
        setDefaultCloseOperation(WindowConstants.EXIT_ON_CLOSE);
        setIconImages(List.of(appIcon(16), appIcon(32), appIcon(48)));

        for (DiffStatus s : DiffStatus.values()) {
            JToggleButton.ToggleButtonModel m = new JToggleButton.ToggleButtonModel();
            m.setSelected(s != DiffStatus.UNCHANGED);
            m.addItemListener(e -> applyFilter());
            toggleModels.put(s, m);
        }

        setJMenuBar(createMenuBar());
        JPanel north = new JPanel(new BorderLayout());
        north.add(createToolBar(), BorderLayout.NORTH);
        north.add(createAddressBar(), BorderLayout.SOUTH);
        getContentPane().add(north, BorderLayout.NORTH);
        getContentPane().add(createCenter(), BorderLayout.CENTER);
        getContentPane().add(createStatusBar(), BorderLayout.SOUTH);

        installDropSupport();
        criterionBox.addActionListener(e -> {
            if (!updatingCriterion) setCriterion((ModifiedCriterion) criterionBox.getSelectedItem());
        });

        showEmpty();
        setSize(1280, 780);
        setMinimumSize(new Dimension(720, 420));
        setLocationRelativeTo(null);
    }

    // ================================================================ layout

    private JMenuBar createMenuBar() {
        JMenuBar bar = new JMenuBar();

        JMenu file = new JMenu("File");
        file.setMnemonic('F');
        file.add(openAction);
        file.add(compareAction);
        file.addSeparator();
        file.add(closeAction);
        file.addSeparator();
        file.add(exitAction);
        bar.add(file);

        JMenu catalogMenu = new JMenu("Catalog");
        catalogMenu.setMnemonic('C');
        catalogMenu.add(createAction);
        bar.add(catalogMenu);

        JMenu view = new JMenu("View");
        view.setMnemonic('V');
        view.add(backAction);
        view.add(forwardAction);
        view.add(upAction);
        view.addSeparator();
        JLabel showLabel = new JLabel("  Comparison shows:");
        showLabel.setFont(showLabel.getFont().deriveFont(Font.BOLD));
        view.add(showLabel);
        for (DiffStatus s : toggleOrder()) {
            JCheckBoxMenuItem item = new JCheckBoxMenuItem(s.label(), Icons.status(s));
            item.setModel(toggleModels.get(s));
            toggleItems.put(s, item);
            diffControls.add(item);
            view.add(item);
        }
        view.addSeparator();
        JLabel byLabel = new JLabel("  Modified according to:");
        byLabel.setFont(byLabel.getFont().deriveFont(Font.BOLD));
        view.add(byLabel);
        ButtonGroup group = new ButtonGroup();
        for (ModifiedCriterion c : ModifiedCriterion.values()) {
            JRadioButtonMenuItem item = new JRadioButtonMenuItem(c.label());
            item.addActionListener(e -> criterionBox.setSelectedItem(c));
            group.add(item);
            criterionItems.put(c, item);
            diffControls.add(item);
            view.add(item);
        }
        criterionItems.get(ModifiedCriterion.HASH).setSelected(true);
        view.addSeparator();
        for (int side = 0; side < 2; side++) {
            int s = side;
            JMenuItem item = new JMenuItem(side == 0 ? "Base Folder of First Catalog…"
                    : "Base Folder of Second Catalog…", Icons.folder());
            item.addActionListener(e -> chooseBase(s == 1));
            diffControls.add(item);
            view.add(item);
        }
        bar.add(view);

        JMenu help = new JMenu("Help");
        help.setMnemonic('H');
        help.add(aboutAction);
        bar.add(help);
        return bar;
    }

    /** The diff toggles in the order they are shown. */
    private static List<DiffStatus> toggleOrder() {
        return List.of(DiffStatus.REMOVED, DiffStatus.ADDED, DiffStatus.MODIFIED, DiffStatus.UNCHANGED);
    }

    private JToolBar createToolBar() {
        JToolBar bar = new JToolBar();
        bar.setFloatable(false);
        bar.setRollover(true);
        bar.add(toolButton(openAction));
        bar.add(toolButton(createAction));
        bar.add(toolButton(compareAction));
        bar.addSeparator(new Dimension(18, 0));

        JLabel show = new JLabel("Show: ");
        diffControls.add(show);
        bar.add(show);
        for (DiffStatus s : toggleOrder()) {
            JToggleButton b = new JToggleButton(s.label(), Icons.status(s));
            b.setModel(toggleModels.get(s));
            b.setFocusable(false);
            b.setToolTipText("Show " + s.label().toLowerCase() + " files");
            toggleButtons.put(s, b);
            diffControls.add(b);
            bar.add(b);
            bar.add(Box.createHorizontalStrut(2));
        }
        bar.addSeparator(new Dimension(12, 0));
        JLabel by = new JLabel("Modified by: ");
        diffControls.add(by);
        bar.add(by);
        criterionBox.setMaximumSize(criterionBox.getPreferredSize());
        criterionBox.setFocusable(false);
        criterionBox.setToolTipText("How a file present in both catalogs is recognised as modified");
        diffControls.add(criterionBox);
        bar.add(criterionBox);
        bar.addSeparator(new Dimension(12, 0));
        JLabel base = new JLabel("Base folders: ");
        diffControls.add(base);
        bar.add(base);
        for (int side = 0; side < 2; side++) {
            int s = side;
            JButton b = new JButton(Icons.folder());
            b.setFocusable(false);
            b.addActionListener(e -> chooseBase(s == 1));
            baseButtons[side] = b;
            diffControls.add(b);
            bar.add(b);
            bar.add(Box.createHorizontalStrut(2));
        }
        updateBaseButtons();
        bar.add(Box.createHorizontalGlue());
        return bar;
    }

    /** Shows the comparison's base folders on the toolbar buttons. */
    private void updateBaseButtons() {
        boolean cmp = catalog != null && catalog.isComparison();
        for (int side = 0; side < 2; side++) {
            JButton b = baseButtons[side];
            if (b == null) continue;
            String base = !cmp ? "" : side == 0 ? catalog.firstBase() : catalog.secondBase();
            String name = !cmp ? (side == 0 ? "first catalog" : "second catalog")
                    : side == 0 ? catalog.firstName() : catalog.secondName();
            String shown = "/" + base;
            if (shown.length() > 24) shown = "…" + shown.substring(shown.length() - 23);
            b.setText((side == 0 ? "1st: " : "2nd: ") + shown + " ▾");
            b.setToolTipText("<html>Base folder of " + escape(name) + ": <b>/" + escape(base) + "</b>"
                    + (base.isEmpty() ? " (whole catalog)" : "")
                    + "<br>Only the files below it are compared. Click to choose another folder.</html>");
        }
    }

    /** Lets the user choose another base folder for one side of the comparison, then compares again. */
    private void chooseBase(boolean second) {
        if (busy || catalog == null || !catalog.isComparison() || catalog.firstSource() == null) return;
        CatalogTree cmp = catalog;
        CatalogSource source = second ? cmp.secondSource() : cmp.firstSource();
        String current = second ? cmp.secondBase() : cmp.firstBase();
        Component anchor = baseButtons[second ? 1 : 0];
        FolderPickerDialog.pick(anchor, second ? "Second catalog's base folder" : "First catalog's base folder",
                () -> source, current, (s, base) -> {
                    if (base.equals(current) || catalog != cmp) return;
                    String first = second ? cmp.firstBase() : base;
                    String other = second ? base : cmp.secondBase();
                    load("Comparing below the new base folder…", () -> cmp.rebase(first, other));
                });
    }

    private static JButton toolButton(Action a) {
        JButton b = new JButton(a);
        b.setFocusable(false);
        b.setHorizontalTextPosition(SwingConstants.RIGHT);
        return b;
    }

    private JPanel createAddressBar() {
        JToolBar nav = new JToolBar();
        nav.setFloatable(false);
        nav.setRollover(true);
        for (Action a : List.of(backAction, forwardAction, upAction)) {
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
            if (!e.getValueIsAdjusting()) updateFolderStatus();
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
        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, treeScroll, tableScroll);
        split.setDividerLocation(300);
        split.setResizeWeight(0.2);
        split.setContinuousLayout(true);
        split.setBorder(BorderFactory.createMatteBorder(1, 0, 1, 0, UIManager.getColor("Separator.foreground")));
        return split;
    }

    private JPanel createStatusBar() {
        JPanel p = new JPanel(new BorderLayout(12, 0));
        p.setBorder(BorderFactory.createEmptyBorder(3, 8, 3, 8));
        busyBar.setIndeterminate(true);
        busyBar.setVisible(false);
        busyBar.setPreferredSize(new Dimension(120, 14));
        unreadableLink.setVisible(false);
        unreadableLink.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        unreadableLink.setToolTipText("Show the files that could not be read");
        unreadableLink.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getButton() == MouseEvent.BUTTON1) showUnreadableFiles();
            }
        });
        JPanel right = new JPanel();
        right.setLayout(new javax.swing.BoxLayout(right, javax.swing.BoxLayout.X_AXIS));
        right.add(catalogStatus);
        right.add(Box.createHorizontalStrut(6));
        right.add(unreadableLink);
        right.add(Box.createHorizontalStrut(8));
        right.add(busyBar);
        p.add(folderStatus, BorderLayout.WEST);
        p.add(right, BorderLayout.EAST);
        return p;
    }

    private void applyColumnWidths() {
        List<DetailsTableModel.Column> cols = tableModel.columns();
        for (int i = 0; i < cols.size() && i < table.getColumnModel().getColumnCount(); i++) {
            TableColumn tc = table.getColumnModel().getColumn(i);
            tc.setPreferredWidth(cols.get(tc.getModelIndex()).width);
        }
    }

    // ================================================================ opening and closing

    private void chooseAndOpen() {
        JFileChooser fc = new JFileChooser(prefs.get(PREF_OPEN_DIR, System.getProperty("user.home")));
        fc.setDialogTitle("Open Catalog");
        fc.setFileFilter(new FileNameExtensionFilter("CSV files (*.csv)", "csv"));
        if (fc.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;
        File f = fc.getSelectedFile();
        if (f.getParent() != null) prefs.put(PREF_OPEN_DIR, f.getParent());
        openCatalog(f.toPath());
    }

    /** Loads a catalog CSV in the background and shows it. */
    public void openCatalog(Path csv) {
        load("Loading " + csv.getFileName() + "…", () -> CatalogTree.load(csv));
    }

    private void compare(Path first, Path second) {
        CompareDialog.Choice c = CompareDialog.show(this, prefs, first, second);
        if (c == null) return;
        load("Comparing " + c.first().getFileName() + " and " + c.second().getFileName() + "…",
                () -> CatalogTree.compare(
                        c.firstSource() != null ? c.firstSource() : CatalogSource.load(c.first()), c.firstBase(),
                        c.secondSource() != null ? c.secondSource() : CatalogSource.load(c.second()), c.secondBase(),
                        c.criterion()));
    }

    /** Loads two catalog CSVs in the background and shows their comparison, as a whole. */
    public void compareCatalogs(Path first, Path second, ModifiedCriterion criterion) {
        compareCatalogs(first, "", second, "", criterion);
    }

    /**
     * Loads two catalog CSVs in the background and shows the comparison of the files below a base
     * folder of each ("" for the whole catalog).
     */
    public void compareCatalogs(Path first, String firstBase, Path second, String secondBase,
                                ModifiedCriterion criterion) {
        load("Comparing " + first.getFileName() + " and " + second.getFileName() + "…",
                () -> CatalogTree.compare(CatalogSource.load(first), firstBase, CatalogSource.load(second), secondBase,
                        criterion));
    }

    private void createCatalog() {
        CatalogJob job = CreateCatalogDialog.show(this, prefs);
        if (job == null) return;
        CatalogProgressDialog.run(this, job, this::openCatalog);
    }

    private void load(String message, Callable<CatalogTree> loader) {
        if (busy) return;
        setBusy(true, message);
        new SwingWorker<CatalogTree, Void>() {
            @Override
            protected CatalogTree doInBackground() throws Exception {
                return loader.call();
            }

            @Override
            protected void done() {
                setBusy(false, null);
                try {
                    setCatalog(get());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } catch (java.util.concurrent.ExecutionException e) {
                    Throwable cause = e.getCause();
                    String text;
                    if (cause instanceof FolderToCsv.NotAListingException) {
                        text = cause.getMessage();
                    } else if (cause instanceof IOException) {
                        text = "Cannot read the catalog:\n" + cause;
                    } else if (cause instanceof OutOfMemoryError) {
                        text = "Not enough memory to load the catalog. Start the program with a larger heap, e.g.\n"
                                + "java -Xmx4g -jar disk-catalog-1.0.jar";
                    } else if (cause instanceof IllegalArgumentException) {
                        text = cause.getMessage(); // a base folder that is not in its catalog
                    } else {
                        text = "Unexpected error:\n" + cause;
                    }
                    JOptionPane.showMessageDialog(MainFrame.this, text, APP_NAME, JOptionPane.ERROR_MESSAGE);
                }
            }
        }.execute();
    }

    private void setBusy(boolean busy, String message) {
        this.busy = busy;
        busyBar.setVisible(busy);
        if (busy) unreadableLink.setVisible(false);
        if (message != null) catalogStatus.setText(message);
        else updateCatalogStatus();
        setCursor(busy ? Cursor.getPredefinedCursor(Cursor.WAIT_CURSOR) : Cursor.getDefaultCursor());
        for (Action a : List.of(openAction, compareAction, createAction, closeAction)) a.setEnabled(!busy);
        if (!busy) closeAction.setEnabled(catalog != null);
    }

    private void setCatalog(CatalogTree tree) {
        closeUnreadableDialog();
        catalog = tree;
        back.clear();
        forward.clear();
        current = null;
        boolean cmp = tree.isComparison();
        if (cmp) {
            updatingCriterion = true;
            criterionBox.setSelectedItem(tree.criterion());
            criterionItems.get(tree.criterion()).setSelected(true);
            updatingCriterion = false;
        }
        for (JComponent c : diffControls) c.setEnabled(cmp);
        tableModel.setColumns(cmp ? DetailsTableModel.COMPARE_COLUMNS : DetailsTableModel.BROWSE_COLUMNS);
        applyColumnWidths();
        treeModel = new FolderTreeModel();
        treeModel.setRoot(tree.root(), shown());
        this.tree.setModel(treeModel);
        table.setHint(cmp ? "Nothing in this folder has the changes chosen in the toolbar." : "This folder is empty.");
        navigateTo(tree.root(), false);
        this.tree.expandRow(0);
        closeAction.setEnabled(true);
        setTitle(tree.root().name() + " — " + APP_NAME);
        updateBaseButtons();
        updateToggleCounts();
        updateCatalogStatus();
        if (!tree.warnings().isEmpty()) {
            List<String> w = tree.warnings();
            String text = String.join("\n", w.subList(0, Math.min(10, w.size())))
                    + (w.size() > 10 ? "\n… and " + (w.size() - 10) + " more" : "");
            JOptionPane.showMessageDialog(this, text, APP_NAME, JOptionPane.WARNING_MESSAGE);
        }
    }

    private void closeCatalog() {
        catalog = null;
        showEmpty();
    }

    private void showEmpty() {
        closeUnreadableDialog();
        unreadableLink.setVisible(false);
        catalog = null;
        current = null;
        back.clear();
        forward.clear();
        treeModel = new FolderTreeModel();
        tree.setModel(treeModel);
        tableModel.setColumns(DetailsTableModel.BROWSE_COLUMNS);
        applyColumnWidths();
        tableModel.setFolder(null, null);
        table.setHint(EMPTY_HINT);
        for (JComponent c : diffControls) c.setEnabled(false);
        updateToggleCounts();
        updateBaseButtons();
        closeAction.setEnabled(false);
        setTitle(APP_NAME);
        addressField.setText("");
        addressField.setEnabled(false);
        folderStatus.setText(" ");
        catalogStatus.setText("No catalog open");
        updateNavActions();
    }

    // ================================================================ comparison controls

    /** The statuses to show, or null when a single catalog is shown (everything is). */
    private Set<DiffStatus> shown() {
        if (catalog == null || !catalog.isComparison()) return null;
        Set<DiffStatus> set = EnumSet.noneOf(DiffStatus.class);
        for (DiffStatus s : DiffStatus.values()) if (toggleModels.get(s).isSelected()) set.add(s);
        return set;
    }

    /** Rebuilds the tree and table for the current toggles, keeping expanded folders and the selection. */
    private void applyFilter() {
        if (catalog == null || !catalog.isComparison()) return;
        List<FolderNode> expanded = new ArrayList<>();
        TreePath rootPath = new TreePath(catalog.root());
        Enumeration<TreePath> e = tree.getExpandedDescendants(rootPath);
        if (e != null) while (e.hasMoreElements()) expanded.add((FolderNode) e.nextElement().getLastPathComponent());
        navigating = true;
        try {
            treeModel.setShown(shown());
            tree.expandPath(rootPath);
            for (FolderNode n : expanded) if (isShownWithAncestors(n)) tree.expandPath(FolderTreeModel.pathOf(n));
        } finally {
            navigating = false;
        }
        navigateTo(current, false);
        updateCatalogStatus();
    }

    private void setCriterion(ModifiedCriterion criterion) {
        if (criterion == null) return;
        criterionItems.get(criterion).setSelected(true);
        if (catalog == null || !catalog.isComparison() || catalog.criterion() == criterion) return;
        setCursor(Cursor.getPredefinedCursor(Cursor.WAIT_CURSOR));
        try {
            catalog.setCriterion(criterion);
            updateToggleCounts();
            applyFilter();
        } finally {
            setCursor(Cursor.getDefaultCursor());
        }
    }

    private void updateToggleCounts() {
        for (DiffStatus s : DiffStatus.values()) {
            String text = s.label();
            if (catalog != null && catalog.isComparison()) {
                text += " (" + Formats.count(catalog.root().totalFiles(s)) + ")";
            }
            JToggleButton b = toggleButtons.get(s);
            if (b != null) b.setText(text);
            JCheckBoxMenuItem item = toggleItems.get(s);
            if (item != null) item.setText(text);
        }
    }

    // ================================================================ navigation

    private boolean isShownWithAncestors(FolderNode node) {
        for (FolderNode n = node; n != null; n = n.parent()) if (!treeModel.isShown(n)) return false;
        return true;
    }

    /** Shows folder (or its nearest shown ancestor) in the tree and the table. */
    private void navigateTo(FolderNode folder, boolean recordHistory) {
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
        tableModel.setFolder(target, shown());
        if (selected != null) selectRow(selected);
        else if (tableModel.getRowCount() > 0) table.scrollRectToVisible(new Rectangle(0, 0, 1, 1));
        updateAddress();
        updateFolderStatus();
        updateNavActions();
    }

    private void goBack() {
        if (back.isEmpty()) return;
        forward.push(current);
        navigateTo(back.pop(), false);
    }

    private void goForward() {
        if (forward.isEmpty()) return;
        back.push(current);
        navigateTo(forward.pop(), false);
    }

    private void goUp() {
        if (current == null || current.isRoot()) return;
        FolderNode child = current;
        navigateTo(current.parent(), true);
        selectRow(child);
    }

    private void goToTypedPath() {
        if (catalog == null) return;
        String text = addressField.getText().trim().replace('\\', '/');
        while (text.startsWith("/")) text = text.substring(1);
        FolderNode node = catalog.folderAt(text);
        if (node == null || !isShownWithAncestors(node)) {
            Toolkit.getDefaultToolkit().beep();
            catalogStatus.setText("No such folder in the catalog: " + text);
            return;
        }
        navigateTo(node, true);
        table.requestFocusInWindow();
    }

    private void updateAddress() {
        addressField.setEnabled(catalog != null);
        addressField.setText(current == null ? "" : "/" + current.path());
    }

    private void updateNavActions() {
        backAction.setEnabled(!back.isEmpty());
        forwardAction.setEnabled(!forward.isEmpty());
        upAction.setEnabled(current != null && !current.isRoot());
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

    // ================================================================ status bar

    private void updateFolderStatus() {
        if (current == null) {
            folderStatus.setText(" ");
            return;
        }
        Set<DiffStatus> shown = shown();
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
        folderStatus.setText(sb.toString());
    }

    private void updateCatalogStatus() {
        unreadableLink.setVisible(false);
        if (catalog == null) {
            catalogStatus.setText("No catalog open");
            return;
        }
        FolderNode root = catalog.root();
        StringBuilder sb = new StringBuilder("<html>");
        if (!catalog.isComparison()) {
            sb.append("Catalog: ").append(Formats.plural(root.totalFiles(), "file", "files")).append(" in ")
                    .append(Formats.plural(root.totalFolders(), "folder", "folders")).append(", ")
                    .append(Formats.size(root.totalSize()));
            if (catalog.unreadableCount() > 0) {
                sb.append("  •");
                unreadableLink.setText("<html><u><font color='#E65100'>"
                        + Formats.count(catalog.unreadableCount()) + " could not be read</font></u></html>");
                unreadableLink.setVisible(true);
            }
        } else {
            boolean first = true;
            for (DiffStatus s : toggleOrder()) {
                if (!first) sb.append(" &nbsp;•&nbsp; ");
                first = false;
                sb.append("<font color='").append(hex(Icons.color(s))).append("'>")
                        .append(Icons.symbol(s)).append(' ').append(Formats.count(root.totalFiles(s))).append(' ')
                        .append(s.label().toLowerCase()).append("</font>");
            }
            if (catalog.criterion() == ModifiedCriterion.HASH && catalog.fallbackCount() > 0) {
                sb.append(" &nbsp;•&nbsp; ").append(Formats.count(catalog.fallbackCount()))
                        .append(" compared by size/time (no hash)");
            }
        }
        sb.append("</html>");
        catalogStatus.setText(sb.toString());
    }

    /** Opens (or brings to front) the list of files that could not be read. */
    private void showUnreadableFiles() {
        if (catalog == null || catalog.isComparison() || catalog.unreadableCount() == 0) return;
        if (unreadableDialog == null || !unreadableDialog.isDisplayable()) {
            unreadableDialog = new UnreadableFilesDialog(this, catalog.firstName(), catalog.unreadableFiles(),
                    this::revealFile);
        }
        unreadableDialog.setVisible(true);
        unreadableDialog.toFront();
    }

    private void closeUnreadableDialog() {
        if (unreadableDialog != null) unreadableDialog.dispose();
        unreadableDialog = null;
    }

    /** Goes to the folder of a file and selects it in the table. */
    private void revealFile(FileEntry file) {
        navigateTo(file.folder(), true);
        selectRow(file);
        table.requestFocusInWindow();
    }

    private static String hex(Color c) {
        return String.format("#%02X%02X%02X", c.getRed(), c.getGreen(), c.getBlue());
    }

    // ================================================================ popup, drag and drop, about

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

    /** Dropping one CSV opens it; dropping two compares them. */
    private void installDropSupport() {
        TransferHandler handler = new TransferHandler() {
            @Override
            public boolean canImport(TransferSupport support) {
                return !busy && support.isDataFlavorSupported(DataFlavor.javaFileListFlavor);
            }

            @Override
            public boolean importData(TransferSupport support) {
                if (!canImport(support)) return false;
                try {
                    @SuppressWarnings("unchecked")
                    List<File> files = (List<File>) support.getTransferable().getTransferData(DataFlavor.javaFileListFlavor);
                    if (files.size() == 1) {
                        openCatalog(files.get(0).toPath());
                    } else if (files.size() == 2) {
                        List<File> sorted = new ArrayList<>(files);
                        sorted.sort(java.util.Comparator.comparingLong(File::lastModified));
                        java.awt.EventQueue.invokeLater(() -> compare(sorted.get(0).toPath(), sorted.get(1).toPath()));
                    } else {
                        return false;
                    }
                    return true;
                } catch (Exception e) {
                    return false;
                }
            }
        };
        setTransferHandler(handler);
        tree.setTransferHandler(handler);
        table.setTransferHandler(handler);
    }

    private void showAbout() {
        JOptionPane.showMessageDialog(this,
                "<html><b>Disk Catalog 1.0</b><br><br>"
                        + FolderToCsv.DESCRIPTION + "<br>"
                        + "Browse a catalog like Explorer, or compare two catalogs to see what was<br>"
                        + "added, removed or modified.<br><br>"
                        + "Command line (same options as the GUI):<br>"
                        + "<tt>java -jar disk-catalog-1.0.jar [-c|--continue] [-r|--retry] [--nohash]<br>"
                        + "&nbsp;&nbsp;&lt;rootFolder&gt; &lt;outputCsv&gt;</tt><br><br>"
                        + "Java " + System.getProperty("java.version") + "</html>",
                "About " + APP_NAME, JOptionPane.INFORMATION_MESSAGE, new ImageIconOf(appIcon(48)));
    }

    // ================================================================ helpers

    private static Action action(String name, String tooltip, KeyStroke key, Icon icon,
                                 java.util.function.Consumer<ActionEvent> body) {
        AbstractAction a = new AbstractAction(name, icon) {
            @Override
            public void actionPerformed(ActionEvent e) {
                body.accept(e);
            }
        };
        if (tooltip != null) a.putValue(Action.SHORT_DESCRIPTION, tooltip);
        if (key != null) a.putValue(Action.ACCELERATOR_KEY, key);
        return a;
    }

    /** A drive with a magnifier: the window icon. */
    private static Image appIcon(int size) {
        BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        float s = size / 32f;
        g.setColor(new Color(0x37474F));
        g.fillRoundRect(Math.round(2 * s), Math.round(9 * s), Math.round(26 * s), Math.round(14 * s),
                Math.round(5 * s), Math.round(5 * s));
        g.setColor(new Color(0x90A4AE));
        g.fillRoundRect(Math.round(4 * s), Math.round(11 * s), Math.round(22 * s), Math.round(10 * s),
                Math.round(3 * s), Math.round(3 * s));
        g.setColor(new Color(0x4CAF50));
        g.fillOval(Math.round(20 * s), Math.round(14 * s), Math.round(4 * s), Math.round(4 * s));
        g.setColor(new Color(0x1565C0));
        g.setStroke(new java.awt.BasicStroke(2.5f * s));
        g.drawOval(Math.round(15 * s), Math.round(17 * s), Math.round(10 * s), Math.round(10 * s));
        g.drawLine(Math.round(23.5f * s), Math.round(25.5f * s), Math.round(29 * s), Math.round(31 * s));
        g.dispose();
        return img;
    }

    private static final class ImageIconOf extends javax.swing.ImageIcon {
        ImageIconOf(Image image) {
            super(image);
        }
    }

    // ================================================================ renderers and painted icons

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
                boolean cmp = catalog != null && catalog.isComparison();
                DiffStatus status = cmp ? f.status() : null;
                setIcon(Icons.folder(status));
                setText(f.name());
                String text = Icons.folderStatusText(status);
                setToolTipText(text.isEmpty() || status == DiffStatus.UNCHANGED ? null : text);
            }
            return this;
        }
    }

    /** Icons, colours, alignment and tooltips of the Details table. */
    private final class DetailsRenderer extends DefaultTableCellRenderer {
        private final Font monospaced = new Font(Font.MONOSPACED, Font.PLAIN, 12);

        @Override
        public Component getTableCellRendererComponent(JTable t, Object value, boolean isSelected, boolean hasFocus,
                                                       int row, int column) {
            super.getTableCellRendererComponent(t, value, isSelected, false, row, column);
            Object item = tableModel.rowAt(row);
            DetailsTableModel.Column c = tableModel.columns().get(t.convertColumnIndexToModel(column));
            boolean cmp = catalog != null && catalog.isComparison();
            setIcon(null);
            setToolTipText(null);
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
                if (c == DetailsTableModel.Column.SIZE) setToolTipText(Formats.exactSize(f.totalSize(shown())));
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
            if (catalog != null && catalog.isComparison()) {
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

    private static String escape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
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

    /** Two overlapping documents: the Compare icon. */
    private static final class CompareIcon implements Icon {
        @Override
        public void paintIcon(Component c, Graphics g, int x, int y) {
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setColor(Color.WHITE);
                g2.fillRect(x + 1, y + 1, 9, 11);
                g2.setColor(Icons.REMOVED);
                g2.drawRect(x + 1, y + 1, 9, 11);
                g2.setColor(Color.WHITE);
                g2.fillRect(x + 6, y + 4, 9, 11);
                g2.setColor(Icons.ADDED);
                g2.drawRect(x + 6, y + 4, 9, 11);
                g2.drawLine(x + 8, y + 8, x + 13, y + 8);
                g2.drawLine(x + 8, y + 11, x + 13, y + 11);
            } finally {
                g2.dispose();
            }
        }

        @Override
        public int getIconWidth() {
            return 16;
        }

        @Override
        public int getIconHeight() {
            return 16;
        }
    }

    /** A simple arrow for Back, Forward and Up. */
    private static final class ArrowIcon implements Icon {
        static final int LEFT = 0;
        static final int RIGHT = 1;
        static final int UP = 2;
        private final int direction;

        ArrowIcon(int direction) {
            this.direction = direction;
        }

        @Override
        public void paintIcon(Component c, Graphics g, int x, int y) {
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setColor(c.isEnabled() ? new Color(0x37474F) : new Color(0xB0BEC5));
                g2.setStroke(new java.awt.BasicStroke(1.8f, java.awt.BasicStroke.CAP_ROUND, java.awt.BasicStroke.JOIN_ROUND));
                g2.translate(x + 8, y + 8);
                g2.rotate(switch (direction) {
                    case LEFT -> Math.PI;
                    case UP -> -Math.PI / 2;
                    default -> 0;
                });
                g2.drawLine(-5, 0, 5, 0);
                g2.drawLine(1, -4, 5, 0);
                g2.drawLine(1, 4, 5, 0);
            } finally {
                g2.dispose();
            }
        }

        @Override
        public int getIconWidth() {
            return 16;
        }

        @Override
        public int getIconHeight() {
            return 16;
        }
    }
}
