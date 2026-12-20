package com.pd.diskcatalog.ui;

import com.pd.diskcatalog.core.FolderToCsv;
import com.pd.diskcatalog.model.CatalogSource;
import com.pd.diskcatalog.model.CatalogTree;
import com.pd.diskcatalog.model.DiffStatus;
import com.pd.diskcatalog.model.ModifiedCriterion;
import com.pd.diskcatalog.model.NameSearch;
import com.pd.diskcatalog.model.SizeRanking;

import javax.swing.AbstractAction;
import javax.swing.Action;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.ButtonGroup;
import javax.swing.ButtonModel;
import javax.swing.Icon;
import javax.swing.InputMap;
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
import javax.swing.JSplitPane;
import javax.swing.JTabbedPane;
import javax.swing.JToggleButton;
import javax.swing.JToolBar;
import javax.swing.KeyStroke;
import javax.swing.SwingConstants;
import javax.swing.SwingWorker;
import javax.swing.TransferHandler;
import javax.swing.UIManager;
import javax.swing.WindowConstants;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Image;
import java.awt.RenderingHints;
import java.awt.Toolkit;
import java.awt.datatransfer.DataFlavor;
import java.awt.event.ActionEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.prefs.Preferences;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * The Disk Catalog window. Every catalog and every comparison opens in a tab of its own, with an
 * Explorer-like view (folder tree on the left, "Details" table in the center). The toolbar, the
 * menus and the status bar are shared and act on the selected tab; a comparison tab keeps its own
 * choice of shown changes, criterion and base folders.
 */
public final class MainFrame extends JFrame {

    private static final String APP_NAME = "Disk Catalog";
    private static final String PREF_OPEN_DIR = "open.dir";
    private static final String EMPTY_HINT =
            "Open a catalog (Ctrl+O), create one (Ctrl+N), or compare two catalogs (Ctrl+D). You can also drop CSV files or a folder here.";
    private static final int MAX_TAB_TITLE = 40;
    private static final String EMPTY_CARD = "empty";
    private static final String TABS_CARD = "tabs";

    private final Preferences prefs = Preferences.userNodeForPackage(MainFrame.class);

    // ---------------------------------------------------------------- state
    private boolean updatingCriterion;
    private boolean updatingToggles;
    private boolean busy;

    // ---------------------------------------------------------------- components
    private final JTabbedPane tabs = new JTabbedPane(JTabbedPane.TOP, JTabbedPane.SCROLL_TAB_LAYOUT);
    private final CardLayout cards = new CardLayout();
    private final JPanel center = new JPanel(cards);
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
    private static final Icon COMPARE_ICON = new CompareIcon();

    // ---------------------------------------------------------------- actions
    private final Action openAction = action("Open Catalog…", "Open a catalog CSV in a new tab",
            KeyStroke.getKeyStroke(KeyEvent.VK_O, InputEvent.CTRL_DOWN_MASK), UIManager.getIcon("Tree.openIcon"),
            e -> chooseAndOpen());
    private final Action createAction = action("Create Catalog…", "Catalog a folder tree into a CSV file",
            KeyStroke.getKeyStroke(KeyEvent.VK_N, InputEvent.CTRL_DOWN_MASK), UIManager.getIcon("FileView.hardDriveIcon"),
            e -> createCatalog());
    private final Action compareAction = action("Compare Catalogs…", "Compare two catalog CSV files in a new tab",
            KeyStroke.getKeyStroke(KeyEvent.VK_D, InputEvent.CTRL_DOWN_MASK), COMPARE_ICON,
            e -> compare(null, null));
    private final Action closeAction = action("Close Tab", "Close the selected tab",
            KeyStroke.getKeyStroke(KeyEvent.VK_W, InputEvent.CTRL_DOWN_MASK), null, e -> closeTab(active()));
    private final Action closeAllAction = action("Close All Tabs", null,
            KeyStroke.getKeyStroke(KeyEvent.VK_W, InputEvent.CTRL_DOWN_MASK | InputEvent.SHIFT_DOWN_MASK), null,
            e -> closeAllTabs(null));
    private final Action findAction = action("Find…", "Find files and folders by name in the selected tab (Ctrl+F)",
            KeyStroke.getKeyStroke(KeyEvent.VK_F, InputEvent.CTRL_DOWN_MASK), new SearchIcon(), e -> showFind());
    private final Action resultsAction = action("Search Results", "Show or hide the search results (F7)",
            KeyStroke.getKeyStroke(KeyEvent.VK_F7, 0), null, e -> showResults(!this.resultsShown));
    private final Action exitAction = action("Exit", null, null, null, e -> dispose());
    private final Action backAction = action("Back", "Back (Alt+Left)",
            KeyStroke.getKeyStroke(KeyEvent.VK_LEFT, InputEvent.ALT_DOWN_MASK), new ArrowIcon(ArrowIcon.LEFT),
            e -> view().goBack());
    private final Action forwardAction = action("Forward", "Forward (Alt+Right)",
            KeyStroke.getKeyStroke(KeyEvent.VK_RIGHT, InputEvent.ALT_DOWN_MASK), new ArrowIcon(ArrowIcon.RIGHT),
            e -> view().goForward());
    private final Action upAction = action("Up", "Up to the parent folder (Alt+Up)",
            KeyStroke.getKeyStroke(KeyEvent.VK_UP, InputEvent.ALT_DOWN_MASK), new ArrowIcon(ArrowIcon.UP),
            e -> view().goUp());
    private final Action aboutAction = action("About Disk Catalog", null, null, null, e -> showAbout());

    /** Tabs report here; only the selected tab updates the status bar and the actions. */
    private final CatalogTab.Host host = new CatalogTab.Host() {
        @Override
        public void tabUpdated(CatalogTab tab) {
            if (tab != view()) return;
            if (transientStatus) updateCatalogStatus(); // a message about the step before
            updateNavActions();
            updateTreemapToggle();
            folderStatus.setText(tab.folderStatusText());
        }

        @Override
        public void message(CatalogTab tab, String text) {
            if (tab == view()) showTransientStatus(text);
        }
    };
    private final TransferHandler dropHandler = createDropHandler();
    /** The explorer shown, empty, when no tab is open. */
    private final CatalogTab emptyView = new CatalogTab(host, backAction, forwardAction, upAction, EMPTY_HINT);
    private final SearchResultsPane resultsPane = new SearchResultsPane(this::reveal, () -> showResults(false));
    private final LargestItemsPane largestPane = new LargestItemsPane(this::reveal, this::rankCurrentFolder,
            () -> showLargest(false));
    private final JSplitPane mainSplit = new JSplitPane(JSplitPane.VERTICAL_SPLIT);
    /** Below the tabs: the search results, the largest items, or both side by side. */
    private final JPanel bottom = new JPanel(new BorderLayout());
    private final JSplitPane bottomSplit = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT);
    private boolean resultsShown;
    private boolean largestShown;
    /** Where the divider above the bottom panes was when they were last hidden; 0 before. */
    private int bottomDivider;
    /** Whether the Largest Items pane is shown; shared by the toolbar button and the menu item. */
    private final JToggleButton.ToggleButtonModel largestModel = new JToggleButton.ToggleButtonModel();
    private final JToggleButton largestButton = new JToggleButton("Largest Items", new BarsIcon());
    private final JCheckBoxMenuItem largestItem = new JCheckBoxMenuItem("Largest Items", new BarsIcon());
    private boolean updatingLargest;
    private boolean bottomSplitPlaced;
    private FindDialog findDialog;
    /** Whether the selected tab shows the treemap; shared by the toolbar button and the menu item. */
    private final JToggleButton.ToggleButtonModel treemapModel = new JToggleButton.ToggleButtonModel();
    private final JToggleButton treemapButton = new JToggleButton("Treemap", new TreemapIcon());
    private final JCheckBoxMenuItem treemapItem = new JCheckBoxMenuItem("Treemap", new TreemapIcon());
    private boolean updatingTreemap;
    /** Whether the status bar shows a message about one step, to be replaced at the next one. */
    private boolean transientStatus;

    public MainFrame() {
        super(APP_NAME);
        freeF8();
        setDefaultCloseOperation(WindowConstants.EXIT_ON_CLOSE);
        setIconImages(List.of(appIcon(16), appIcon(32), appIcon(48)));

        for (DiffStatus s : DiffStatus.values()) {
            JToggleButton.ToggleButtonModel m = new JToggleButton.ToggleButtonModel();
            m.setSelected(s != DiffStatus.UNCHANGED);
            m.addItemListener(e -> {
                if (!updatingToggles) applyFilter();
            });
            toggleModels.put(s, m);
        }
        treemapModel.addItemListener(e -> {
            CatalogTab tab = active();
            if (!updatingTreemap && tab != null) tab.setTreemapShown(treemapModel.isSelected());
        });
        treemapButton.setModel(treemapModel);
        treemapButton.setFocusable(false);
        treemapButton.setToolTipText("Show the folder as a treemap, where the largest files are the largest"
                + " areas (Ctrl+T)");
        treemapItem.setModel(treemapModel);
        treemapItem.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_T, InputEvent.CTRL_DOWN_MASK));
        largestModel.addItemListener(e -> {
            if (updatingLargest) return;
            if (largestModel.isSelected()) rankCurrentFolder();
            else showLargest(false);
        });
        largestButton.setModel(largestModel);
        largestButton.setFocusable(false);
        largestButton.setToolTipText("Show or hide the largest files and folders below the current folder (F8)");
        largestItem.setModel(largestModel);
        largestItem.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_F8, 0));

        setJMenuBar(createMenuBar());
        getContentPane().add(createToolBar(), BorderLayout.NORTH);
        getContentPane().add(createMainSplit(), BorderLayout.CENTER);
        getContentPane().add(createStatusBar(), BorderLayout.SOUTH);

        setTransferHandler(dropHandler);
        criterionBox.addActionListener(e -> {
            if (!updatingCriterion) setCriterion((ModifiedCriterion) criterionBox.getSelectedItem());
        });

        tabSelected();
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
        file.add(closeAllAction);
        file.addSeparator();
        file.add(exitAction);
        bar.add(file);

        JMenu catalogMenu = new JMenu("Catalog");
        catalogMenu.setMnemonic('C');
        catalogMenu.add(createAction);
        bar.add(catalogMenu);

        JMenu search = new JMenu("Search");
        search.setMnemonic('S');
        search.add(findAction);
        search.add(resultsAction);
        bar.add(search);

        JMenu view = new JMenu("View");
        view.setMnemonic('V');
        view.add(backAction);
        view.add(forwardAction);
        view.add(upAction);
        view.addSeparator();
        view.add(treemapItem);
        view.add(largestItem);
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

    /**
     * Frees F8 for the Largest Items toggle. Swing's tables take F8 to move the focus to their
     * header, and its split panes to start resizing with the arrow keys; both bindings are looked
     * up before the menu shortcuts, so F8 would never reach the menu. Those rarely used keys are
     * dropped from the look and feel's key maps, which every table and split pane shares.
     */
    static void freeF8() {
        KeyStroke f8 = KeyStroke.getKeyStroke(KeyEvent.VK_F8, 0);
        for (Object key : new ArrayList<>(UIManager.getLookAndFeelDefaults().keySet())) {
            if (key instanceof String name && name.contains("InputMap") && UIManager.get(name) instanceof InputMap map) {
                map.remove(f8);
            }
        }
    }

    /** The diff toggles in the order they are shown. */
    private static List<DiffStatus> toggleOrder() {
        return List.of(DiffStatus.REMOVED, DiffStatus.ADDED, DiffStatus.MODIFIED, DiffStatus.UNCHANGED);
    }

    private JToolBar createToolBar() {
        JToolBar bar = new JToolBar();
        bar.setFloatable(false);
        bar.setLayout(new WrapLayout()); // a second row when the window is too narrow for one
        bar.setRollover(true);
        bar.add(toolButton(openAction));
        bar.add(toolButton(createAction));
        bar.add(toolButton(compareAction));
        bar.addSeparator();
        bar.add(toolButton(findAction));
        bar.add(largestButton);
        bar.add(treemapButton);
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

    private static JButton toolButton(Action a) {
        JButton b = new JButton(a);
        b.setFocusable(false);
        b.setHorizontalTextPosition(SwingConstants.RIGHT);
        return b;
    }

    /** The tab strip, or the empty explorer while no tab is open. */
    private JPanel createCenter() {
        emptyView.setDropHandler(dropHandler);
        tabs.setTransferHandler(dropHandler);
        tabs.setFocusable(false);
        tabs.addChangeListener(e -> tabSelected());
        tabs.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getButton() != MouseEvent.BUTTON2) return;
                int i = tabs.indexAtLocation(e.getX(), e.getY());
                if (i >= 0) closeTab((CatalogTab) tabs.getComponentAt(i)); // middle click, as in Notepad++
            }

            @Override
            public void mousePressed(MouseEvent e) {
                maybeTabPopup(e);
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                maybeTabPopup(e);
            }
        });
        center.add(emptyView, EMPTY_CARD);
        center.add(tabs, TABS_CARD);
        return center;
    }

    /**
     * The tabs above the bottom panes (search results, largest items), which are hidden until a
     * search or a ranking is made.
     */
    private JSplitPane createMainSplit() {
        mainSplit.setTopComponent(createCenter());
        mainSplit.setBottomComponent(bottom);
        mainSplit.setResizeWeight(1);
        mainSplit.setContinuousLayout(true);
        mainSplit.setBorder(BorderFactory.createEmptyBorder());
        mainSplit.setDividerSize(6);
        bottomSplit.setResizeWeight(0.5);
        bottomSplit.setContinuousLayout(true);
        bottomSplit.setBorder(BorderFactory.createEmptyBorder());
        bottomSplit.setDividerSize(6);
        bottom.setVisible(false);
        // A smaller window takes the height from the bottom panes too once the tabs are down to
        // this, rather than squeezing the explorer to nothing. Both fit in the smallest window.
        center.setMinimumSize(new Dimension(0, 160));
        bottom.setMinimumSize(new Dimension(0, 80));
        resultsPane.setTransferHandler(dropHandler);
        largestPane.setTransferHandler(dropHandler);
        return mainSplit;
    }

    /** Puts the bottom panes that are shown below the tabs, side by side when both are. */
    private void updateBottom() {
        bottom.removeAll();
        if (resultsShown && largestShown) {
            bottomSplit.setLeftComponent(resultsPane);
            bottomSplit.setRightComponent(largestPane);
            bottom.add(bottomSplit, BorderLayout.CENTER);
        } else if (resultsShown) {
            bottom.add(resultsPane, BorderLayout.CENTER);
        } else if (largestShown) {
            bottom.add(largestPane, BorderLayout.CENTER);
        }
        boolean any = resultsShown || largestShown;
        boolean wasShown = bottom.isVisible();
        // A hidden bottom pane leaves the divider at the very bottom: remember where it was, and
        // put it back when a pane is shown again, else that pane would get no height.
        if (wasShown && !any) bottomDivider = mainSplit.getDividerLocation();
        bottom.setVisible(any);
        if (any && !wasShown) {
            int height = mainSplit.getHeight();
            int location = bottomDivider > 0 ? bottomDivider : height - 260;
            mainSplit.setDividerLocation(Math.max(150, Math.min(location, height - 120)));
        }
        mainSplit.revalidate();
        bottom.revalidate();
        bottom.repaint();
        if (resultsShown && largestShown && !bottomSplitPlaced) {
            bottomSplitPlaced = true;
            java.awt.EventQueue.invokeLater(() -> bottomSplit.setDividerLocation(0.4));
        }
    }

    private void maybeTabPopup(MouseEvent e) {
        if (!e.isPopupTrigger()) return;
        int i = tabs.indexAtLocation(e.getX(), e.getY());
        if (i < 0) return;
        CatalogTab tab = (CatalogTab) tabs.getComponentAt(i);
        JPopupMenu menu = new JPopupMenu();
        JMenuItem close = new JMenuItem("Close");
        close.addActionListener(ev -> closeTab(tab));
        JMenuItem others = new JMenuItem("Close Others");
        others.setEnabled(tabs.getTabCount() > 1);
        others.addActionListener(ev -> closeAllTabs(tab));
        JMenuItem all = new JMenuItem("Close All");
        all.addActionListener(ev -> closeAllTabs(null));
        menu.add(close);
        menu.add(others);
        menu.add(all);
        menu.show(tabs, e.getX(), e.getY());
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

    // ================================================================ tabs

    /** The selected tab, or null when none is open. */
    private CatalogTab active() {
        return (CatalogTab) tabs.getSelectedComponent();
    }

    /** The selected tab, or the empty explorer. */
    private CatalogTab view() {
        CatalogTab tab = active();
        return tab != null ? tab : emptyView;
    }

    /** The selected tab's catalog or comparison, or null. */
    private CatalogTree catalog() {
        CatalogTab tab = active();
        return tab == null ? null : tab.catalog();
    }

    /** Brings the toolbar, menus, title and status bar in line with the selected tab. */
    private void tabSelected() {
        closeUnreadableDialog();
        CatalogTab tab = active();
        cards.show(center, tab == null ? EMPTY_CARD : TABS_CARD);
        CatalogTree cat = catalog();
        boolean cmp = cat != null && cat.isComparison();
        if (cmp) {
            updatingToggles = true;
            try {
                for (DiffStatus s : DiffStatus.values()) toggleModels.get(s).setSelected(tab.shown().contains(s));
            } finally {
                updatingToggles = false;
            }
            updatingCriterion = true;
            try {
                criterionBox.setSelectedItem(cat.criterion());
                criterionItems.get(cat.criterion()).setSelected(true);
            } finally {
                updatingCriterion = false;
            }
        }
        for (JComponent c : diffControls) c.setEnabled(cmp);
        findAction.setEnabled(tab != null);
        largestButton.setEnabled(tab != null);
        largestItem.setEnabled(tab != null);
        updateTreemapToggle();
        updateCloseActions();
        setTitle(cat == null ? APP_NAME : cat.root().name() + " — " + APP_NAME);
        updateBaseButtons();
        updateToggleCounts();
        updateCatalogStatus();
        updateNavActions();
        folderStatus.setText(view().folderStatusText());
    }

    private void updateCloseActions() {
        closeAction.setEnabled(!busy && active() != null);
        closeAllAction.setEnabled(!busy && tabs.getTabCount() > 0);
    }

    /** Shows a loaded catalog or comparison in target, or in a new tab when target is null. */
    private void showCatalog(CatalogTree tree, List<Path> sources, CatalogTab target) {
        CatalogTab tab = target;
        boolean reranked = false;
        if (tab == null) {
            CatalogTab created = new CatalogTab(host, backAction, forwardAction, upAction, "");
            created.setDropHandler(dropHandler);
            created.setCatalog(tree, sources, shownToggles());
            tabs.addTab(null, created);
            tabs.setTabComponentAt(tabs.getTabCount() - 1, new TabHeader(() -> closeTab(created)));
            tab = created;
        } else {
            resultsPane.forget(tab); // its hits belong to the catalog read before
            reranked = largestPane.forget(tab);
            Set<DiffStatus> shown = tab.shown();
            tab.setCatalog(tree, sources, shown != null ? shown : shownToggles());
        }
        updateTabHeader(tab);
        if (tabs.getSelectedComponent() == tab) tabSelected();
        else tabs.setSelectedComponent(tab); // tabSelected() follows
        if (reranked) largestFollow(); // the largest items of the catalog read again
        tab.focusTable();
        if (!tree.warnings().isEmpty()) {
            List<String> w = tree.warnings();
            String text = String.join("\n", w.subList(0, Math.min(10, w.size())))
                    + (w.size() > 10 ? "\n… and " + (w.size() - 10) + " more" : "");
            JOptionPane.showMessageDialog(this, text, APP_NAME, JOptionPane.WARNING_MESSAGE);
        }
    }

    /** The tab's icon, short title and tooltip with the full CSV paths and base folders. */
    private void updateTabHeader(CatalogTab tab) {
        int i = tabs.indexOfComponent(tab);
        if (i < 0) return;
        CatalogTree cat = tab.catalog();
        String title = cat.root().name();
        if (title.length() > MAX_TAB_TITLE) title = title.substring(0, MAX_TAB_TITLE - 1) + "…";
        // The icons of the Compare and Create Catalog buttons.
        Icon icon = cat.isComparison() ? COMPARE_ICON : (Icon) createAction.getValue(Action.SMALL_ICON);
        ((TabHeader) tabs.getTabComponentAt(i)).set(icon, title);
        StringBuilder tip = new StringBuilder("<html>");
        List<Path> sources = tab.sources();
        if (cat.isComparison() && sources.size() == 2) {
            tip.append("<b>Comparison</b><br>1st: ").append(escape(sources.get(0).toString()))
                    .append(baseText(cat.firstBase())).append("<br>2nd: ")
                    .append(escape(sources.get(1).toString())).append(baseText(cat.secondBase()));
        } else if (!sources.isEmpty()) {
            tip.append(escape(sources.get(0).toString()));
        } else {
            tip.append(escape(cat.root().name()));
        }
        tabs.setToolTipTextAt(i, tip.append("</html>").toString());
    }

    private static String baseText(String base) {
        return base.isEmpty() ? "" : "<br>&nbsp;&nbsp;&nbsp;&nbsp;base folder: /" + escape(base);
    }

    /** Closes a tab and frees its catalog. */
    private void closeTab(CatalogTab tab) {
        if (tab == null) return;
        int i = tabs.indexOfComponent(tab);
        if (i < 0) return;
        tabs.removeTabAt(i);
        resultsPane.forget(tab);
        boolean ranked = largestPane.forget(tab);
        tab.release();
        tabSelected();
        if (ranked) largestFollow();
    }

    /** Closes every tab but keep (all of them when keep is null). */
    private void closeAllTabs(CatalogTab keep) {
        boolean ranked = false;
        for (int i = tabs.getTabCount() - 1; i >= 0; i--) {
            CatalogTab tab = (CatalogTab) tabs.getComponentAt(i);
            if (tab == keep) continue;
            tabs.removeTabAt(i);
            resultsPane.forget(tab);
            ranked |= largestPane.forget(tab);
            tab.release();
        }
        tabSelected();
        if (ranked) largestFollow();
    }

    /** The open tab of a single catalog read from csv, or null. */
    private CatalogTab tabOf(Path csv) {
        for (int i = 0; i < tabs.getTabCount(); i++) {
            CatalogTab tab = (CatalogTab) tabs.getComponentAt(i);
            if (!tab.isComparison() && tab.sources().equals(List.of(csv))) return tab;
        }
        return null;
    }

    // ================================================================ opening

    private void chooseAndOpen() {
        JFileChooser fc = new JFileChooser(prefs.get(PREF_OPEN_DIR, System.getProperty("user.home")));
        fc.setDialogTitle("Open Catalog");
        fc.setFileFilter(new FileNameExtensionFilter("CSV files (*.csv)", "csv"));
        if (fc.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;
        File f = fc.getSelectedFile();
        if (f.getParent() != null) prefs.put(PREF_OPEN_DIR, f.getParent());
        openCatalog(f.toPath());
    }

    /**
     * Loads a catalog CSV in the background and shows it in a new tab. A CSV that is already open
     * is read again into its tab, so a catalog just re-created shows its new content.
     */
    public void openCatalog(Path csv) {
        Path path = csv.toAbsolutePath().normalize();
        load("Loading " + path.getFileName() + "…", () -> CatalogTree.load(path), List.of(path), tabOf(path), true);
    }

    private void compare(Path first, Path second) {
        CompareDialog.Choice c = CompareDialog.show(this, prefs, first, second);
        if (c == null) return;
        load("Comparing " + c.first().getFileName() + " and " + c.second().getFileName() + "…",
                () -> CatalogTree.compare(
                        c.firstSource() != null ? c.firstSource() : CatalogSource.load(c.first()), c.firstBase(),
                        c.secondSource() != null ? c.secondSource() : CatalogSource.load(c.second()), c.secondBase(),
                        c.criterion()),
                List.of(c.first(), c.second()), null, true);
    }

    /** Loads two catalog CSVs in the background and shows their comparison, as a whole, in a new tab. */
    public void compareCatalogs(Path first, Path second, ModifiedCriterion criterion) {
        compareCatalogs(first, "", second, "", criterion);
    }

    /**
     * Loads two catalog CSVs in the background and shows, in a new tab, the comparison of the
     * files below a base folder of each ("" for the whole catalog).
     */
    public void compareCatalogs(Path first, String firstBase, Path second, String secondBase,
                                ModifiedCriterion criterion) {
        Path a = first.toAbsolutePath().normalize();
        Path b = second.toAbsolutePath().normalize();
        load("Comparing " + a.getFileName() + " and " + b.getFileName() + "…",
                () -> CatalogTree.compare(CatalogSource.load(a), firstBase, CatalogSource.load(b), secondBase,
                        criterion),
                List.of(a, b), null, true);
    }

    private void createCatalog() {
        createCatalog(null);
    }

    /** Asks how to catalog a folder (the one given, else the last one used), then runs it. */
    private void createCatalog(Path root) {
        CatalogJob job = CreateCatalogDialog.show(this, prefs, root);
        if (job == null) return;
        CatalogProgressDialog.run(this, job, this::openCatalog);
    }

    /**
     * Loads in the background, then shows the result in target, or in a new tab when target is
     * null. When target is closed meanwhile, the result opens in a new tab if orNewTab, else it is
     * dropped.
     */
    private void load(String message, Callable<CatalogTree> loader, List<Path> sources, CatalogTab target,
                      boolean orNewTab) {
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
                    CatalogTree tree = get();
                    boolean targetOpen = target != null && tabs.indexOfComponent(target) >= 0;
                    if (target != null && !targetOpen && !orNewTab) return;
                    showCatalog(tree, sources, targetOpen ? target : null);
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
                        text = "Not enough memory to load the catalog. Close some tabs, or start the program with a"
                                + " larger heap, e.g.\njava -Xmx4g -jar disk-catalog-1.0.jar";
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
        for (Action a : List.of(openAction, compareAction, createAction)) a.setEnabled(!busy);
        updateCloseActions();
    }

    // ================================================================ comparison controls

    /** The changes the toolbar toggles show. */
    private Set<DiffStatus> shownToggles() {
        Set<DiffStatus> set = EnumSet.noneOf(DiffStatus.class);
        for (DiffStatus s : DiffStatus.values()) if (toggleModels.get(s).isSelected()) set.add(s);
        return set;
    }

    /** Applies the toggles to the selected comparison. */
    private void applyFilter() {
        CatalogTab tab = active();
        if (tab == null || !tab.isComparison()) return;
        tab.setShown(shownToggles());
        largestPane.rerank(tab); // its items follow the changes shown
        updateCatalogStatus();
    }

    private void setCriterion(ModifiedCriterion criterion) {
        if (criterion == null) return;
        criterionItems.get(criterion).setSelected(true);
        CatalogTab tab = active();
        CatalogTree cat = catalog();
        if (cat == null || !cat.isComparison() || cat.criterion() == criterion) return;
        setCursor(Cursor.getPredefinedCursor(Cursor.WAIT_CURSOR));
        try {
            cat.setCriterion(criterion);
            updateToggleCounts();
            tab.refilter();
            largestPane.rerank(tab);
            updateCatalogStatus();
        } finally {
            setCursor(Cursor.getDefaultCursor());
        }
    }

    private void updateToggleCounts() {
        CatalogTree cat = catalog();
        for (DiffStatus s : DiffStatus.values()) {
            String text = s.label();
            if (cat != null && cat.isComparison()) {
                text += " (" + Formats.count(cat.root().totalFiles(s)) + ")";
            }
            JToggleButton b = toggleButtons.get(s);
            if (b != null) b.setText(text);
            JCheckBoxMenuItem item = toggleItems.get(s);
            if (item != null) item.setText(text);
        }
    }

    /** Shows the selected comparison's base folders on the toolbar buttons. */
    private void updateBaseButtons() {
        CatalogTree cat = catalog();
        boolean cmp = cat != null && cat.isComparison();
        for (int side = 0; side < 2; side++) {
            JButton b = baseButtons[side];
            if (b == null) continue;
            String base = !cmp ? "" : side == 0 ? cat.firstBase() : cat.secondBase();
            String name = !cmp ? (side == 0 ? "first catalog" : "second catalog")
                    : side == 0 ? cat.firstName() : cat.secondName();
            String shown = "/" + base;
            if (shown.length() > 24) shown = "…" + shown.substring(shown.length() - 23);
            b.setText((side == 0 ? "1st: " : "2nd: ") + shown + " ▾");
            b.setToolTipText("<html>Base folder of " + escape(name) + ": <b>/" + escape(base) + "</b>"
                    + (base.isEmpty() ? " (whole catalog)" : "")
                    + "<br>Only the files below it are compared. Click to choose another folder.</html>");
        }
    }

    /** Lets the user choose another base folder for one side of the selected comparison, then compares again. */
    private void chooseBase(boolean second) {
        CatalogTab tab = active();
        CatalogTree cmp = catalog();
        if (busy || cmp == null || !cmp.isComparison() || cmp.firstSource() == null) return;
        CatalogSource source = second ? cmp.secondSource() : cmp.firstSource();
        String current = second ? cmp.secondBase() : cmp.firstBase();
        Component anchor = baseButtons[second ? 1 : 0];
        FolderPickerDialog.pick(anchor, second ? "Second catalog's base folder" : "First catalog's base folder",
                () -> source, current, (s, base) -> {
                    if (base.equals(current) || tab.catalog() != cmp) return;
                    String first = second ? cmp.firstBase() : base;
                    String other = second ? base : cmp.secondBase();
                    load("Comparing below the new base folder…", () -> cmp.rebase(first, other), tab.sources(),
                            tab, false);
                });
    }

    // ================================================================ search

    private void showFind() {
        if (active() == null) return;
        if (findDialog == null) findDialog = new FindDialog(this, prefs, this::findAll);
        findDialog.open(null);
    }

    /**
     * Find All: lists the matching names of the selected tab in the search results pane and
     * returns what the Find dialog says about it.
     *
     * @throws IllegalArgumentException with the message to show when the search cannot be made
     */
    private String findAll(FindDialog.Query query) {
        CatalogTab tab = active();
        if (tab == null || tab.catalog() == null) {
            throw new IllegalArgumentException("Open a catalog or a comparison to search in.");
        }
        Pattern pattern;
        try {
            pattern = NameSearch.pattern(query.text(), query.ignoreCase(), query.regex());
        } catch (PatternSyntaxException e) {
            throw new IllegalArgumentException("Invalid regex: " + e.getDescription()
                    + (e.getIndex() >= 0 ? " at position " + (e.getIndex() + 1) : ""));
        }
        NameSearch.Result result;
        Cursor wait = Cursor.getPredefinedCursor(Cursor.WAIT_CURSOR);
        setCursor(wait);
        if (findDialog != null) findDialog.setCursor(wait);
        try {
            result = NameSearch.find(tab.catalog().root(), tab.shown(), pattern);
        } finally {
            setCursor(busy ? wait : Cursor.getDefaultCursor());
            if (findDialog != null) findDialog.setCursor(Cursor.getDefaultCursor());
        }
        resultsPane.add(new SearchResultsPane.Search(query, tab, tab.catalog(), result));
        showResults(true);
        if (result.count() == 0) {
            return tab.isComparison() ? "No name matches among the changes shown." : "No file or folder name matches.";
        }
        return Formats.plural(result.count(), "hit", "hits") + " in " + tab.catalog().root().name()
                + (result.truncated() ? " (only the first " + Formats.count(result.count()) + " are listed)" : "");
    }

    private void showResults(boolean show) {
        resultsShown = show;
        updateBottom();
        if (!show) view().focusTable();
    }

    private void showLargest(boolean show) {
        largestShown = show;
        updatingLargest = true;
        try {
            largestModel.setSelected(show); // the toggle follows the pane's ×, too
        } finally {
            updatingLargest = false;
        }
        updateBottom();
        if (!show) view().focusTable();
    }

    /**
     * Lists the largest files and folders below the current folder of the selected tab, and shows
     * them (the toggle, or the pane's Current Folder button).
     */
    private void rankCurrentFolder() {
        CatalogTab tab = active();
        if (tab == null || tab.catalog() == null || tab.currentFolder() == null) {
            showLargest(largestShown);
            return;
        }
        Cursor wait = Cursor.getPredefinedCursor(Cursor.WAIT_CURSOR);
        setCursor(wait);
        try {
            var result = SizeRanking.of(tab.currentFolder(), tab.shown(), largestPane.limit());
            largestPane.show(new LargestItemsPane.Ranking(tab, tab.catalog(),
                    tab.shown() == null ? null : EnumSet.copyOf(tab.shown()), result));
        } finally {
            setCursor(busy ? wait : Cursor.getDefaultCursor());
        }
        showLargest(true);
    }

    /**
     * After the tab of the largest items was closed or read again: lists those of the selected
     * tab's folder instead, or hides the pane when no tab is left.
     */
    private void largestFollow() {
        if (!largestShown) return;
        if (active() != null) rankCurrentFolder();
        else showLargest(false);
    }

    /** Shows a search hit in the explorer of the tab it was found in. */
    private void reveal(CatalogTab tab, NameSearch.Hit hit) {
        if (tabs.indexOfComponent(tab) < 0) return;
        if (tabs.getSelectedComponent() != tab) tabs.setSelectedComponent(tab);
        if (!tab.reveal(hit)) {
            Toolkit.getDefaultToolkit().beep();
            showTransientStatus("\"" + hit.name() + "\" is not shown with the changes chosen in the toolbar");
        }
    }

    // ================================================================ status bar

    /** Brings the Treemap toggle in line with the selected tab. */
    private void updateTreemapToggle() {
        CatalogTab tab = active();
        updatingTreemap = true;
        try {
            treemapModel.setSelected(tab != null && tab.isTreemapShown());
        } finally {
            updatingTreemap = false;
        }
        treemapButton.setEnabled(tab != null);
        treemapItem.setEnabled(tab != null);
    }

    private void updateNavActions() {
        CatalogTab v = view();
        backAction.setEnabled(v.canGoBack());
        forwardAction.setEnabled(v.canGoForward());
        upAction.setEnabled(v.canGoUp());
    }

    /** A message in the status bar until the next step in the tab (navigating, selecting). */
    private void showTransientStatus(String text) {
        unreadableLink.setVisible(false);
        catalogStatus.setText(text);
        transientStatus = true;
    }

    private void updateCatalogStatus() {
        transientStatus = false;
        unreadableLink.setVisible(false);
        CatalogTree catalog = catalog();
        if (catalog == null) {
            catalogStatus.setText("No catalog open");
            return;
        }
        var root = catalog.root();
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

    /** Opens (or brings to front) the list of the selected catalog's files that could not be read. */
    private void showUnreadableFiles() {
        CatalogTab tab = active();
        CatalogTree catalog = catalog();
        if (catalog == null || catalog.isComparison() || catalog.unreadableCount() == 0) return;
        if (unreadableDialog == null || !unreadableDialog.isDisplayable()) {
            unreadableDialog = new UnreadableFilesDialog(this, catalog.firstName(), catalog.unreadableFiles(),
                    tab::revealFile);
        }
        unreadableDialog.setVisible(true);
        unreadableDialog.toFront();
    }

    private void closeUnreadableDialog() {
        if (unreadableDialog != null) unreadableDialog.dispose();
        unreadableDialog = null;
    }

    private static String hex(Color c) {
        return String.format("#%02X%02X%02X", c.getRed(), c.getGreen(), c.getBlue());
    }

    // ================================================================ drag and drop, about

    /** Dropping one CSV opens it in a tab, two compares them, and a folder offers to catalog it. */
    private TransferHandler createDropHandler() {
        return new TransferHandler() {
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
                    boolean folders = files.stream().anyMatch(File::isDirectory);
                    if (files.size() == 1 && folders) {
                        // A folder: offer to catalog it.
                        java.awt.EventQueue.invokeLater(() -> createCatalog(files.get(0).toPath()));
                    } else if (files.isEmpty() || files.size() > 2 || folders) {
                        java.awt.EventQueue.invokeLater(() -> JOptionPane.showMessageDialog(MainFrame.this,
                                "Drop one catalog CSV to open it, two to compare them, or one folder to create a"
                                        + " catalog of it.", APP_NAME, JOptionPane.INFORMATION_MESSAGE));
                        return false;
                    } else if (files.size() == 1) {
                        openCatalog(files.get(0).toPath());
                    } else if (files.size() == 2) {
                        List<File> sorted = new ArrayList<>(files);
                        sorted.sort(java.util.Comparator.comparingLong(File::lastModified));
                        java.awt.EventQueue.invokeLater(() -> compare(sorted.get(0).toPath(), sorted.get(1).toPath()));
                    }
                    return true;
                } catch (Exception e) {
                    return false;
                }
            }
        };
    }

    private void showAbout() {
        JOptionPane.showMessageDialog(this,
                "<html><b>Disk Catalog 1.0</b><br><br>"
                        + FolderToCsv.DESCRIPTION + "<br>"
                        + "Browse a catalog like Explorer, or compare two catalogs to see what was<br>"
                        + "added, removed or modified. Every catalog and comparison opens in a tab.<br><br>"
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

    private static String escape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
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

    // ================================================================ painted icons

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

    /** A magnifying glass: the Find icon. */
    private static final class SearchIcon implements Icon {
        @Override
        public void paintIcon(Component c, Graphics g, int x, int y) {
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.translate(x, y);
                boolean enabled = c == null || c.isEnabled();
                g2.setColor(enabled ? new Color(0xE3F2FD) : new Color(0xF5F5F5));
                g2.fillOval(2, 2, 9, 9);
                g2.setColor(enabled ? new Color(0x1565C0) : new Color(0xB0BEC5));
                g2.setStroke(new java.awt.BasicStroke(1.7f));
                g2.drawOval(2, 2, 9, 9);
                g2.setStroke(new java.awt.BasicStroke(2.6f, java.awt.BasicStroke.CAP_ROUND, java.awt.BasicStroke.JOIN_ROUND));
                g2.drawLine(10, 10, 14, 14);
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

    /** Nested coloured rectangles: the Treemap icon. */
    private static final class TreemapIcon implements Icon {
        @Override
        public void paintIcon(Component c, Graphics g, int x, int y) {
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.translate(x, y);
                boolean enabled = c == null || c.isEnabled();
                int[][] rects = {{1, 2, 8, 12}, {9, 2, 6, 7}, {9, 9, 3, 5}, {12, 9, 3, 5}};
                Color[] colors = {new Color(0x66BB6A), new Color(0xEF5350), new Color(0x42A5F5), new Color(0xFFB74D)};
                for (int i = 0; i < rects.length; i++) {
                    int[] r = rects[i];
                    g2.setColor(enabled ? colors[i] : new Color(0xCFD8DC));
                    g2.fillRect(r[0], r[1], r[2], r[3]);
                    g2.setColor(enabled ? new Color(0x37474F) : new Color(0xB0BEC5));
                    g2.drawRect(r[0], r[1], r[2] - 1, r[3] - 1);
                }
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

    /** Horizontal bars, longest first: the Largest Items icon. */
    private static final class BarsIcon implements Icon {
        @Override
        public void paintIcon(Component c, Graphics g, int x, int y) {
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.translate(x, y);
                boolean enabled = c == null || c.isEnabled();
                int[] lengths = {13, 9, 6};
                Color[] colors = {new Color(0xE57373), new Color(0xFFB74D), new Color(0x64B5F6)};
                for (int i = 0; i < lengths.length; i++) {
                    g2.setColor(enabled ? colors[i] : new Color(0xCFD8DC));
                    g2.fillRect(1, 2 + i * 5, lengths[i], 3);
                }
                g2.setColor(enabled ? new Color(0x546E7A) : new Color(0xB0BEC5));
                g2.drawLine(0, 1, 0, 14);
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
