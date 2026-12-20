package com.pd.diskcatalog.ui;

import com.pd.diskcatalog.model.DiffStatus;
import com.pd.diskcatalog.model.FileEntry;
import com.pd.diskcatalog.model.FolderNode;
import com.pd.diskcatalog.model.Treemap;

import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.Icon;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.KeyStroke;
import javax.swing.SwingWorker;
import javax.swing.Timer;
import javax.swing.ToolTipManager;
import javax.swing.UIManager;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.GradientPaint;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.awt.event.ActionEvent;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.HierarchyEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A folder drawn as a treemap: every file below it is a rectangle with an area proportional to
 * its size, nested in the rectangles of its folders, so the largest files and folders are the
 * largest areas. Files are coloured by kind (images, video, …), or by change in a comparison.
 * Rectangles too small to see are left out, so the layout stays fast for millions of files; it is
 * made in the background whenever the folder, the shown changes or the size change.
 */
final class TreemapPanel extends JPanel {

    /** What the treemap asks of its tab. */
    interface Navigator {
        /** Shows the folder (in the treemap). */
        void open(FolderNode folder);

        /** Switches to the Details view with the folder or the file selected. */
        void showInDetails(FolderNode folder, FileEntry file);

        /** An item was clicked: a FolderNode, a FileEntry, or null. */
        void selected(Object item);
    }

    private static final int HEADER = 15;
    /** A folder smaller than this (in either direction) is drawn without its content. */
    private static final int MIN_NESTED = 8;
    /** Items whose area would be under this many square pixels are not laid out one by one. */
    private static final double MIN_AREA = 2;
    private static final Color BACKGROUND = new Color(0xECEFF1);
    private static final Color FRAME = new Color(0x78909C);
    private static final Color HEADER_TEXT = new Color(0x263238);
    private static final Color SELECTION = new Color(0x1565C0);
    private static final Color[] FOLDER_FILLS = {
            new Color(0xCFD8DC), new Color(0xD7DEE2), new Color(0xDFE5E8), new Color(0xE7ECEE)};

    /** A drawn rectangle: a folder (with its name in a header when it fits) or a file. */
    private record Tile(int x, int y, int w, int h, FolderNode folder, FileEntry file, int depth, boolean header) {

        boolean contains(int px, int py) {
            return px >= x && py >= y && px < x + w && py < y + h;
        }

        Object item() {
            return folder != null ? folder : file;
        }

        long size(Set<DiffStatus> shown) {
            return folder != null ? folder.totalSize(shown) : file.current().sizeOrZero();
        }
    }

    /** A finished layout: the tiles in drawing order (parents first), its image and its legend. */
    private record Layout(FolderNode folder, int width, int height, double scale, List<Tile> tiles,
                          BufferedImage image, long total, Map<FileKinds.Kind, Long> kinds,
                          Map<DiffStatus, Long> statuses) {
    }

    private final Navigator navigator;
    private final MapView view = new MapView();
    private final JPanel legend = new JPanel(new FlowLayout(FlowLayout.LEFT, 12, 3));
    private final AtomicInteger generation = new AtomicInteger();
    private final Timer resizeTimer;

    private FolderNode folder;
    private Set<DiffStatus> shown;
    private boolean comparison;
    private Layout layout;
    private boolean dirty;
    private boolean computing;
    private Tile hover;
    private Object selected;

    TreemapPanel(Navigator navigator) {
        super(new BorderLayout());
        this.navigator = navigator;
        resizeTimer = new Timer(150, e -> relayout());
        resizeTimer.setRepeats(false);
        legend.setBorder(BorderFactory.createMatteBorder(1, 0, 0, 0, UIManager.getColor("Separator.foreground")));
        // A FlowLayout asks for its whole row as its minimum width, which would squeeze the folder
        // tree; a legend that does not fit is cut on the right instead.
        legend.setMinimumSize(new java.awt.Dimension(0, 0));
        setMinimumSize(new java.awt.Dimension(50, 50));
        add(view, BorderLayout.CENTER);
        add(legend, BorderLayout.SOUTH);
        view.addComponentListener(new ComponentAdapter() {
            @Override
            public void componentResized(ComponentEvent e) {
                resizeTimer.restart();
            }
        });
        view.addHierarchyListener(e -> {
            if ((e.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) != 0 && view.isShowing() && dirty) relayout();
        });
    }

    /** Shows a folder (nothing for null); in a comparison only the files with a shown change. */
    void setFolder(FolderNode folder, Set<DiffStatus> shown, boolean comparison) {
        if (folder != this.folder) selected = null;
        this.folder = folder;
        this.shown = shown == null ? null : EnumSet.copyOf(shown);
        this.comparison = comparison;
        hover = null;
        relayout();
    }

    /** Forgets the folder, e.g. when the tab is closed. */
    void clear() {
        generation.incrementAndGet();
        folder = null;
        layout = null;
        hover = null;
        selected = null;
        legend.removeAll();
        view.repaint();
    }

    /** Marks an item as selected, e.g. a file shown from the search results. */
    void highlight(Object item) {
        selected = item;
        view.repaint();
    }

    /** Lets a key work in the treemap, e.g. Backspace for Up. */
    void bindKey(KeyStroke key, String name, javax.swing.Action action) {
        view.getInputMap(JComponent.WHEN_FOCUSED).put(key, name);
        view.getActionMap().put(name, action);
    }

    /** Moves the keyboard focus to the treemap. */
    void focusMap() {
        view.requestFocusInWindow();
    }

    // ================================================================ layout

    /** Lays out again in the background, or later when the treemap is not on screen. */
    private void relayout() {
        if (folder == null) {
            clear();
            return;
        }
        int w = view.getWidth();
        int h = view.getHeight();
        if (!view.isShowing() || w <= 0 || h <= 0) {
            dirty = true;
            return;
        }
        dirty = false;
        int gen = generation.incrementAndGet();
        FolderNode f = folder;
        Set<DiffStatus> s = shown;
        boolean cmp = comparison;
        double scale = view.getGraphicsConfiguration() == null ? 1
                : view.getGraphicsConfiguration().getDefaultTransform().getScaleX();
        Font base = view.getFont() != null ? view.getFont() : UIManager.getFont("Label.font");
        Font font = base.deriveFont(Font.PLAIN, 11f);
        computing = true;
        view.repaint();
        new SwingWorker<Layout, Void>() {
            @Override
            protected Layout doInBackground() {
                return build(f, s, cmp, w, h, scale, font, () -> generation.get() != gen);
            }

            @Override
            protected void done() {
                if (generation.get() != gen) return;
                computing = false;
                try {
                    layout = get();
                    hover = null;
                    updateLegend();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } catch (ExecutionException e) {
                    if (!(e.getCause() instanceof CancellationException)) {
                        layout = null;
                        legend.removeAll();
                        legend.add(new JLabel("Cannot draw the treemap: " + e.getCause()));
                        legend.revalidate();
                    }
                }
                view.repaint();
            }
        }.execute();
    }

    /** Whether a newer layout was asked for, so this one can stop. */
    private interface Stale {
        boolean get();
    }

    private static Layout build(FolderNode root, Set<DiffStatus> shown, boolean cmp, int w, int h, double scale,
                                Font font, Stale stale) {
        List<Tile> tiles = new ArrayList<>();
        layoutChildren(root, shown, 0, 0, w, h, 1, tiles, stale);
        Map<FileKinds.Kind, Long> kinds = new EnumMap<>(FileKinds.Kind.class);
        Map<DiffStatus, Long> statuses = new EnumMap<>(DiffStatus.class);
        if (cmp) {
            for (DiffStatus s : DiffStatus.values()) {
                if (shown == null || shown.contains(s)) statuses.put(s, root.totalSize(EnumSet.of(s)));
            }
        } else {
            sumKinds(root, shown, kinds, stale);
        }
        BufferedImage image = render(tiles, w, h, scale, cmp, font, stale);
        return new Layout(root, w, h, scale, List.copyOf(tiles), image, root.totalSize(shown), kinds, statuses);
    }

    /** Lays out the folders and files directly in folder into the rectangle, then nests into the folders. */
    private static void layoutChildren(FolderNode folder, Set<DiffStatus> shown, int x, int y, int w, int h,
                                       int depth, List<Tile> tiles, Stale stale) {
        if (stale.get()) throw new CancellationException();
        List<Tile> children = new ArrayList<>();
        List<Object> items = new ArrayList<>();
        List<Long> sizes = new ArrayList<>();
        for (FolderNode sub : folder.visibleFolders(shown)) {
            long s = sub.totalSize(shown);
            if (s > 0) {
                items.add(sub);
                sizes.add(s);
            }
        }
        for (FileEntry f : folder.visibleFiles(shown)) {
            long s = f.current().sizeOrZero();
            if (s > 0) {
                items.add(f);
                sizes.add(s);
            }
        }
        int n = items.size();
        if (n == 0) return;
        Integer[] order = new Integer[n];
        double total = 0;
        for (int i = 0; i < n; i++) {
            order[i] = i;
            total += sizes.get(i);
        }
        java.util.Arrays.sort(order, Comparator.comparingLong((Integer i) -> sizes.get(i)).reversed());
        double pxPerByte = (double) w * h / total;
        int kept = 0;
        long rest = 0;
        for (int i = 0; i < n; i++) {
            long s = sizes.get(order[i]);
            if (kept == i && s * pxPerByte >= MIN_AREA) kept++;
            else rest += s;
        }
        long[] laid = new long[kept + (rest > 0 ? 1 : 0)];
        for (int i = 0; i < kept; i++) laid[i] = sizes.get(order[i]);
        if (rest > 0) laid[kept] = rest; // the many small items: the folder's background shows there
        Treemap.Rect[] rects = Treemap.squarify(laid, laid.length, x, y, w, h);
        for (int i = 0; i < kept; i++) {
            Treemap.Rect r = rects[i];
            int x0 = (int) Math.round(r.x());
            int y0 = (int) Math.round(r.y());
            int tw = (int) Math.round(r.x() + r.w()) - x0;
            int th = (int) Math.round(r.y() + r.h()) - y0;
            if (tw < 1 || th < 1) continue;
            Object item = items.get(order[i]);
            if (item instanceof FileEntry f) {
                tiles.add(new Tile(x0, y0, tw, th, null, f, depth, false));
            } else {
                FolderNode sub = (FolderNode) item;
                boolean nested = tw >= MIN_NESTED && th >= MIN_NESTED;
                boolean header = nested && tw >= 50 && th >= HEADER + 14;
                tiles.add(new Tile(x0, y0, tw, th, sub, null, depth, header));
                if (nested) {
                    int top = header ? HEADER : 1;
                    layoutChildren(sub, shown, x0 + 1, y0 + top, tw - 2, th - top - 1, depth + 1, tiles, stale);
                }
            }
        }
    }

    private static void sumKinds(FolderNode folder, Set<DiffStatus> shown, Map<FileKinds.Kind, Long> kinds, Stale stale) {
        if (stale.get()) throw new CancellationException();
        for (FileEntry f : folder.visibleFiles(shown)) {
            long s = f.current().sizeOrZero();
            if (s > 0) kinds.merge(FileKinds.of(f.extension()), s, Long::sum);
        }
        for (FolderNode sub : folder.visibleFolders(shown)) sumKinds(sub, shown, kinds, stale);
    }

    private static BufferedImage render(List<Tile> tiles, int w, int h, double scale, boolean cmp, Font font,
                                        Stale stale) {
        BufferedImage img = new BufferedImage(Math.max(1, (int) Math.ceil(w * scale)),
                Math.max(1, (int) Math.ceil(h * scale)), BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        try {
            g.scale(scale, scale);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setColor(BACKGROUND);
            g.fillRect(0, 0, w, h);
            g.setFont(font);
            FontMetrics fm = g.getFontMetrics();
            Font bold = font.deriveFont(Font.BOLD);
            FontMetrics bfm = g.getFontMetrics(bold);
            int count = 0;
            for (Tile t : tiles) {
                if ((++count & 0xFFF) == 0 && stale.get()) throw new CancellationException();
                if (t.folder() != null) paintFolder(g, t, bold, bfm);
                else paintFile(g, t, cmp, fm);
            }
        } finally {
            g.dispose();
        }
        return img;
    }

    private static void paintFolder(Graphics2D g, Tile t, Font bold, FontMetrics fm) {
        g.setColor(FOLDER_FILLS[Math.min(t.depth() - 1, FOLDER_FILLS.length - 1)]);
        g.fillRect(t.x(), t.y(), t.w(), t.h());
        g.setColor(FRAME);
        g.drawRect(t.x(), t.y(), t.w() - 1, t.h() - 1);
        if (!t.header()) return;
        Shape clip = g.getClip();
        g.clipRect(t.x() + 2, t.y() + 1, t.w() - 4, HEADER - 1);
        g.setFont(bold);
        g.setColor(HEADER_TEXT);
        int baseline = t.y() + 1 + (HEADER - 1 - fm.getHeight()) / 2 + fm.getAscent();
        g.drawString(t.folder().name(), t.x() + 4, baseline);
        g.setClip(clip);
    }

    private static void paintFile(Graphics2D g, Tile t, boolean cmp, FontMetrics fm) {
        Color base = cmp ? statusFill(t.file().status()) : FileKinds.of(t.file().extension()).color;
        if (t.w() >= 4 && t.h() >= 4) {
            // A soft cushion: light at the top left, darker at the bottom right.
            g.setPaint(new GradientPaint(t.x(), t.y(), blend(base, Color.WHITE, 0.45f),
                    t.x() + t.w(), t.y() + t.h(), blend(base, Color.BLACK, 0.25f)));
            g.fillRect(t.x(), t.y(), t.w(), t.h());
            g.setColor(blend(base, Color.BLACK, 0.45f));
            g.drawRect(t.x(), t.y(), t.w() - 1, t.h() - 1);
        } else {
            g.setColor(base);
            g.fillRect(t.x(), t.y(), t.w(), t.h());
        }
        if (t.w() >= 46 && t.h() >= fm.getHeight() + 2) {
            Shape clip = g.getClip();
            g.clipRect(t.x() + 2, t.y() + 1, t.w() - 4, t.h() - 2);
            g.setColor(new Color(0x212121));
            g.setFont(fm.getFont());
            g.drawString(t.file().name(), t.x() + 3, t.y() + 1 + fm.getAscent());
            g.setClip(clip);
        }
    }

    /** A light fill of a change's colour. */
    private static Color statusFill(DiffStatus s) {
        return s == null ? FileKinds.Kind.OTHER.color : blend(Icons.color(s), Color.WHITE, 0.3f);
    }

    private static Color blend(Color a, Color b, float t) {
        return new Color(Math.round(a.getRed() + (b.getRed() - a.getRed()) * t),
                Math.round(a.getGreen() + (b.getGreen() - a.getGreen()) * t),
                Math.round(a.getBlue() + (b.getBlue() - a.getBlue()) * t));
    }

    // ================================================================ legend

    private void updateLegend() {
        legend.removeAll();
        Layout l = layout;
        if (l == null) return;
        long total = l.total();
        if (comparison) {
            for (Map.Entry<DiffStatus, Long> e : l.statuses().entrySet()) {
                if (e.getValue() <= 0) continue;
                legend.add(legendLabel(statusFill(e.getKey()), e.getKey().label(), e.getValue(), total));
            }
        } else {
            l.kinds().entrySet().stream()
                    .sorted(Map.Entry.<FileKinds.Kind, Long>comparingByValue().reversed())
                    .forEach(e -> legend.add(legendLabel(e.getKey().color, e.getKey().label, e.getValue(), total)));
        }
        JLabel hint = new JLabel("Double-click a folder to open it, a file to open its folder; arrow keys select; right-click for more");
        hint.setForeground(UIManager.getColor("Label.disabledForeground"));
        legend.add(hint);
        legend.revalidate();
        legend.repaint();
    }

    private static JLabel legendLabel(Color color, String text, long size, long total) {
        JLabel l = new JLabel(text + "  " + Formats.size(size) + " (" + SizeBars.percent(total <= 0 ? 0
                : (double) size / total) + ")", new Swatch(color), JLabel.LEFT);
        l.setIconTextGap(5);
        return l;
    }

    private record Swatch(Color color) implements Icon {
        @Override
        public void paintIcon(Component c, Graphics g, int x, int y) {
            g.setColor(color);
            g.fillRect(x, y + 1, 12, 12);
            g.setColor(blend(color, Color.BLACK, 0.4f));
            g.drawRect(x, y + 1, 11, 11);
        }

        @Override
        public int getIconWidth() {
            return 12;
        }

        @Override
        public int getIconHeight() {
            return 14;
        }
    }

    // ================================================================ interaction

    /** The deepest tile at a point of the current layout, or null. */
    private Tile tileAt(int x, int y) {
        Layout l = layout;
        if (l == null || l.folder() != folder) return null;
        List<Tile> tiles = l.tiles();
        for (int i = tiles.size() - 1; i >= 0; i--) if (tiles.get(i).contains(x, y)) return tiles.get(i);
        return null;
    }

    private Tile tileOf(Object item) {
        Layout l = layout;
        if (item == null || l == null) return null;
        for (Tile t : l.tiles()) if (t.item() == item) return t;
        return null;
    }

    /**
     * Where opening an item goes, the same for a double click, Enter and the context menu: a folder
     * itself, or the folder a file is in. Null when that is the folder shown already.
     */
    private FolderNode openTarget(Object item) {
        FolderNode target = item instanceof FolderNode f ? f : item instanceof FileEntry e ? e.folder() : null;
        return target == folder ? null : target;
    }

    /** Opens a folder, or the folder of a file with the file selected. */
    private void openItem(Object item) {
        FolderNode target = openTarget(item);
        if (target != null) navigator.open(target);
        if (item instanceof FileEntry file) {
            selected = file;
            navigator.selected(file);
            view.repaint();
        }
    }

    private void select(Tile t) {
        selected = t == null ? null : t.item();
        navigator.selected(selected);
        view.repaint();
    }

    /**
     * Moves the selection with an arrow key (dx, dy) to the nearest tile on that side in the same
     * folder; with nothing selected yet, to the largest tile.
     */
    private void moveSelection(int dx, int dy) {
        Layout l = layout;
        if (l == null || l.folder() != folder || l.tiles().isEmpty()) return;
        Tile from = tileOf(selected);
        if (from == null) {
            select(l.tiles().get(0)); // laid out largest first
            return;
        }
        FolderNode parent = parentOf(from);
        int fx = from.x() + from.w() / 2;
        int fy = from.y() + from.h() / 2;
        Tile best = null;
        long bestScore = Long.MAX_VALUE;
        for (Tile t : l.tiles()) {
            if (t == from || t.depth() != from.depth() || parentOf(t) != parent) continue;
            int cx = t.x() + t.w() / 2;
            int cy = t.y() + t.h() / 2;
            if ((dx != 0 ? (cx - fx) * dx : (cy - fy) * dy) <= 0) continue; // not on that side
            int along = dx > 0 ? t.x() - (from.x() + from.w()) : dx < 0 ? from.x() - (t.x() + t.w())
                    : dy > 0 ? t.y() - (from.y() + from.h()) : from.y() - (t.y() + t.h());
            int gap = dx != 0
                    ? Math.max(t.y(), from.y()) - Math.min(t.y() + t.h(), from.y() + from.h())
                    : Math.max(t.x(), from.x()) - Math.min(t.x() + t.w(), from.x() + from.w());
            long score = (Math.max(0, along) + 2L * Math.max(0, gap)) * 100_000L
                    + Math.abs(cx - fx) + Math.abs(cy - fy);
            if (score < bestScore) {
                bestScore = score;
                best = t;
            }
        }
        if (best != null) select(best);
    }

    private static FolderNode parentOf(Tile t) {
        return t.folder() != null ? t.folder().parent() : t.file().folder();
    }

    private String tooltip(Tile t) {
        long size = t.size(shown);
        long total = folder.totalSize(shown);
        StringBuilder sb = new StringBuilder("<html><b>").append(escape(t.folder() != null ? t.folder().name()
                : t.file().name())).append("</b><br>/").append(escape(t.folder() != null ? t.folder().path()
                : t.file().path()));
        sb.append("<br>").append(Formats.size(size)).append(" (").append(Formats.exactSize(size)).append("), ")
                .append(SizeBars.percent(total <= 0 ? 0 : (double) size / total)).append(" of /")
                .append(escape(folder.path()));
        if (t.folder() != null) {
            sb.append("<br>").append(Formats.plural(t.folder().totalFiles(shown), "file", "files"));
        } else if (comparison && t.file().status() != null) {
            sb.append("<br>").append(t.file().status().label());
        } else {
            sb.append("<br>").append(FileKinds.of(t.file().extension()).label);
        }
        FolderNode target = openTarget(t.item());
        if (target != null) {
            sb.append("<br><i>Double-click to open ").append(t.folder() != null ? "it" : escape(target.name()))
                    .append("</i>");
        }
        return sb.append("</html>").toString();
    }

    private static String escape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private void maybePopup(MouseEvent e) {
        if (!e.isPopupTrigger()) return;
        Tile t = tileAt(e.getX(), e.getY());
        if (t == null) return;
        select(t);
        JPopupMenu menu = new JPopupMenu();
        FolderNode target = openTarget(t.item());
        if (target != null) {
            JMenuItem open = new JMenuItem("Open /" + target.path());
            open.setFont(open.getFont().deriveFont(Font.BOLD));
            open.addActionListener(ev -> openItem(t.item()));
            menu.add(open);
        }
        JMenuItem details = new JMenuItem("Show in Details");
        details.addActionListener(ev -> navigator.showInDetails(t.folder(), t.file()));
        menu.add(details);
        menu.addSeparator();
        String name = t.folder() != null ? t.folder().name() : t.file().name();
        String path = t.folder() != null ? t.folder().path() : t.file().path();
        menu.add(copyItem("Copy name", name));
        menu.add(copyItem("Copy path", path));
        menu.show(view, e.getX(), e.getY());
    }

    private static JMenuItem copyItem(String text, String value) {
        JMenuItem item = new JMenuItem(text);
        item.addActionListener(e -> Toolkit.getDefaultToolkit().getSystemClipboard()
                .setContents(new StringSelection(value), null));
        return item;
    }

    /** The drawing area: the layout's image, the hovered and the selected tile. */
    private final class MapView extends JComponent {

        MapView() {
            setFocusable(true);
            setOpaque(true);
            ToolTipManager.sharedInstance().registerComponent(this);
            MouseAdapter mouse = new MouseAdapter() {
                @Override
                public void mouseMoved(MouseEvent e) {
                    Tile t = tileAt(e.getX(), e.getY());
                    if (t != hover) {
                        hover = t;
                        repaint();
                    }
                }

                @Override
                public void mouseExited(MouseEvent e) {
                    if (hover != null) {
                        hover = null;
                        repaint();
                    }
                }

                @Override
                public void mouseClicked(MouseEvent e) {
                    if (e.getButton() != MouseEvent.BUTTON1) return;
                    requestFocusInWindow();
                    Tile t = tileAt(e.getX(), e.getY());
                    if (e.getClickCount() == 1) {
                        select(t);
                    } else if (e.getClickCount() == 2 && t != null) {
                        openItem(t.item());
                    }
                }

                @Override
                public void mousePressed(MouseEvent e) {
                    maybePopup(e);
                }

                @Override
                public void mouseReleased(MouseEvent e) {
                    maybePopup(e);
                }
            };
            addMouseListener(mouse);
            addMouseMotionListener(mouse);
            getInputMap(WHEN_FOCUSED).put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "open");
            getActionMap().put("open", new AbstractAction() {
                @Override
                public void actionPerformed(ActionEvent e) {
                    openItem(selected);
                }
            });
            bindArrow(KeyEvent.VK_LEFT, -1, 0);
            bindArrow(KeyEvent.VK_RIGHT, 1, 0);
            bindArrow(KeyEvent.VK_UP, 0, -1);
            bindArrow(KeyEvent.VK_DOWN, 0, 1);
        }

        private void bindArrow(int key, int dx, int dy) {
            String name = "move" + dx + "," + dy;
            getInputMap(WHEN_FOCUSED).put(KeyStroke.getKeyStroke(key, 0), name);
            getActionMap().put(name, new AbstractAction() {
                @Override
                public void actionPerformed(ActionEvent e) {
                    moveSelection(dx, dy);
                }
            });
        }

        @Override
        public String getToolTipText(MouseEvent e) {
            Tile t = tileAt(e.getX(), e.getY());
            return t == null ? null : tooltip(t);
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.setColor(BACKGROUND);
                g2.fillRect(0, 0, getWidth(), getHeight());
                Layout l = layout;
                boolean current = l != null && l.folder() == folder;
                if (l != null && current) {
                    g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                    g2.drawImage(l.image(), 0, 0, l.width(), l.height(), null);
                }
                if (current && l.width() == getWidth() && l.height() == getHeight()) {
                    paintOutline(g2, tileOf(selected), SELECTION, 3);
                    if (hover != null) paintOutline(g2, hover, Color.WHITE, 2);
                }
                String message = null;
                if (computing && !current) message = "Drawing the treemap…";
                else if (folder != null && !computing && current && l.tiles().isEmpty()) {
                    message = "Nothing to draw: no file below this folder has a size.";
                }
                if (message != null) {
                    g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
                    g2.setColor(UIManager.getColor("Label.disabledForeground"));
                    g2.setFont(getFont());
                    int w = g2.getFontMetrics().stringWidth(message);
                    g2.drawString(message, Math.max(10, (getWidth() - w) / 2), 40);
                }
            } finally {
                g2.dispose();
            }
        }

        private void paintOutline(Graphics2D g2, Tile t, Color color, int width) {
            if (t == null) return;
            g2.setColor(Color.BLACK);
            g2.drawRect(t.x(), t.y(), t.w() - 1, t.h() - 1);
            g2.setColor(color);
            for (int i = 1; i < width && t.w() > 2 * i && t.h() > 2 * i; i++) {
                g2.drawRect(t.x() + i, t.y() + i, t.w() - 1 - 2 * i, t.h() - 1 - 2 * i);
            }
        }
    }
}
