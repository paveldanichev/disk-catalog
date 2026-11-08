package com.pd.diskcatalog.ui;

import com.pd.diskcatalog.model.DiffStatus;

import javax.swing.Icon;
import javax.swing.UIManager;
import javax.swing.filechooser.FileSystemView;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Component;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Arc2D;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * The icons of the explorer: the system's file icon for each extension (taken from an empty
 * temporary file of that extension, since the catalogued files are usually not on this computer),
 * the folder icon, and the badges that mark the change of a file in a comparison.
 */
final class Icons {

    static final Color ADDED = new Color(0x2E7D32);
    static final Color REMOVED = new Color(0xC62828);
    static final Color MODIFIED = new Color(0xE65100);
    static final Color UNCHANGED = new Color(0x757575);

    private static final Pattern SIMPLE_EXTENSION = Pattern.compile("[A-Za-z0-9_\\-]{1,16}");
    private static final int MAX_EXTENSIONS = 400;

    private static final Map<String, Icon> BY_EXTENSION = new HashMap<>();
    private static final Map<Icon, Map<DiffStatus, Icon>> BADGED = new HashMap<>();
    private static final Map<DiffStatus, Icon> STATUS = new EnumMap<>(DiffStatus.class);
    private static Path iconDir;
    private static Icon folder;
    private static final Map<DiffStatus, Icon> FOLDER_BY_STATUS = new EnumMap<>(DiffStatus.class);
    private static Icon file;

    private Icons() {
    }

    static Color color(DiffStatus status) {
        return switch (status) {
            case ADDED -> ADDED;
            case REMOVED -> REMOVED;
            case MODIFIED -> MODIFIED;
            case UNCHANGED -> UNCHANGED;
        };
    }

    static String symbol(DiffStatus status) {
        return switch (status) {
            case ADDED -> "+";
            case REMOVED -> "−";
            case MODIFIED -> "~";
            case UNCHANGED -> "=";
        };
    }

    static Icon folder() {
        if (folder == null) {
            Icon icon = null;
            try {
                icon = FileSystemView.getFileSystemView().getSystemIcon(iconDir().toFile());
            } catch (RuntimeException | IOException ignored) {
                // fall back to the look and feel's icon
            }
            folder = icon != null ? icon : UIManager.getIcon("FileView.directoryIcon");
        }
        return folder;
    }

    /**
     * The folder icon for a folder's status in a comparison: a green dot for a new folder (ADDED),
     * a red dot for a removed one, a half green, half red dot for a mix of changes (MODIFIED),
     * none otherwise.
     */
    static Icon folder(DiffStatus status) {
        if (status == null || status == DiffStatus.UNCHANGED) return folder();
        return FOLDER_BY_STATUS.computeIfAbsent(status, s -> switch (s) {
            case ADDED -> new BadgeIcon(folder(), ADDED, (Color) null);
            case REMOVED -> new BadgeIcon(folder(), REMOVED, (Color) null);
            default -> new BadgeIcon(folder(), ADDED, REMOVED);
        });
    }

    /** What the folder's dot means, for tooltips; empty when it has none. */
    static String folderStatusText(DiffStatus status) {
        if (status == null) return "";
        return switch (status) {
            case ADDED -> "New folder: only in the second catalog";
            case REMOVED -> "Removed folder: only in the first catalog";
            case MODIFIED -> "Mixed changes inside";
            case UNCHANGED -> "No changes inside";
        };
    }

    /** The system icon of files with this extension, or the generic file icon. */
    static Icon file(String extension) {
        String key = extension.toLowerCase(java.util.Locale.ROOT);
        Icon icon = BY_EXTENSION.get(key);
        if (icon != null) return icon;
        if (!key.isEmpty() && SIMPLE_EXTENSION.matcher(key).matches() && BY_EXTENSION.size() < MAX_EXTENSIONS) {
            try {
                Path f = iconDir().resolve("file." + key);
                if (!Files.exists(f)) {
                    Files.createFile(f);
                    f.toFile().deleteOnExit();
                }
                icon = FileSystemView.getFileSystemView().getSystemIcon(f.toFile());
            } catch (RuntimeException | IOException ignored) {
                icon = null;
            }
        }
        if (icon == null) icon = genericFile();
        BY_EXTENSION.put(key, icon);
        return icon;
    }

    /** base with the badge of status in its lower right corner; base itself for null or UNCHANGED. */
    static Icon withBadge(Icon base, DiffStatus status) {
        if (status == null || status == DiffStatus.UNCHANGED) return base;
        return BADGED.computeIfAbsent(base, b -> new EnumMap<>(DiffStatus.class))
                .computeIfAbsent(status, s -> new BadgeIcon(base, color(s), s));
    }

    /** A round 14x14 icon showing the status' symbol, for buttons and legends. */
    static Icon status(DiffStatus status) {
        return STATUS.computeIfAbsent(status, StatusIcon::new);
    }

    private static Icon genericFile() {
        if (file == null) {
            Icon icon = null;
            try {
                Path f = iconDir().resolve("file");
                if (!Files.exists(f)) {
                    Files.createFile(f);
                    f.toFile().deleteOnExit();
                }
                icon = FileSystemView.getFileSystemView().getSystemIcon(f.toFile());
            } catch (RuntimeException | IOException ignored) {
                // fall back to the look and feel's icon
            }
            file = icon != null ? icon : UIManager.getIcon("FileView.fileIcon");
        }
        return file;
    }

    private static Path iconDir() throws IOException {
        if (iconDir == null) {
            iconDir = Files.createTempDirectory("disk-catalog-icons");
            File dir = iconDir.toFile();
            dir.deleteOnExit(); // registered first, so it runs after the files in it are deleted
        }
        return iconDir;
    }

    /**
     * An icon with a small round badge in the lower right corner: a file's status symbol, or a
     * plain dot for a folder, split into a left and a right colour when it has two.
     */
    private static final class BadgeIcon implements Icon {
        private final Icon base;
        private final Color color;
        private final Color rightColor;
        private final DiffStatus status;

        BadgeIcon(Icon base, Color color, DiffStatus status) {
            this.base = base;
            this.color = color;
            this.rightColor = null;
            this.status = status;
        }

        /** A folder dot: leftColor alone when rightColor is null, else split into two halves. */
        BadgeIcon(Icon base, Color leftColor, Color rightColor) {
            this.base = base;
            this.color = leftColor;
            this.rightColor = rightColor;
            this.status = null;
        }

        @Override
        public void paintIcon(Component c, Graphics g, int x, int y) {
            base.paintIcon(c, g, x, y);
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                int w = getIconWidth();
                int h = getIconHeight();
                if (status == null) {
                    int d = 7;
                    int bx = x + w - d;
                    int by = y + h - d;
                    g2.setColor(Color.WHITE);
                    g2.fillOval(bx - 1, by - 1, d + 2, d + 2);
                    g2.setColor(color);
                    if (rightColor == null) {
                        g2.fillOval(bx, by, d, d);
                    } else {
                        g2.fill(new Arc2D.Float(bx, by, d, d, 90, 180, Arc2D.PIE));
                        g2.setColor(rightColor);
                        g2.fill(new Arc2D.Float(bx, by, d, d, 270, 180, Arc2D.PIE));
                    }
                    return;
                }
                int d = 10;
                int bx = x + w - d;
                int by = y + h - d;
                g2.setColor(Color.WHITE);
                g2.fillOval(bx - 1, by - 1, d + 2, d + 2);
                g2.setColor(color);
                g2.fillOval(bx, by, d, d);
                drawSymbol(g2, status, bx, by, d);
            } finally {
                g2.dispose();
            }
        }

        @Override
        public int getIconWidth() {
            return Math.max(16, base.getIconWidth());
        }

        @Override
        public int getIconHeight() {
            return Math.max(16, base.getIconHeight());
        }
    }

    /** The white symbol of status inside a filled circle at (x, y) of diameter d. */
    private static void drawSymbol(Graphics2D g2, DiffStatus status, int x, int y, int d) {
        g2.setColor(Color.WHITE);
        g2.setStroke(new BasicStroke(Math.max(1.4f, d / 7f), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        float cx = x + d / 2f;
        float cy = y + d / 2f;
        float r = d * 0.26f;
        switch (status) {
            case ADDED -> {
                g2.draw(new java.awt.geom.Line2D.Float(cx - r, cy, cx + r, cy));
                g2.draw(new java.awt.geom.Line2D.Float(cx, cy - r, cx, cy + r));
            }
            case REMOVED -> g2.draw(new java.awt.geom.Line2D.Float(cx - r, cy, cx + r, cy));
            case MODIFIED -> {
                java.awt.geom.Path2D.Float p = new java.awt.geom.Path2D.Float();
                p.moveTo(cx - r * 1.2f, cy + r * 0.3f);
                p.quadTo(cx - r * 0.6f, cy - r * 0.9f, cx, cy);
                p.quadTo(cx + r * 0.6f, cy + r * 0.9f, cx + r * 1.2f, cy - r * 0.3f);
                g2.draw(p);
            }
            case UNCHANGED -> {
                g2.draw(new java.awt.geom.Line2D.Float(cx - r, cy - r * 0.45f, cx + r, cy - r * 0.45f));
                g2.draw(new java.awt.geom.Line2D.Float(cx - r, cy + r * 0.45f, cx + r, cy + r * 0.45f));
            }
        }
    }

    private static final class StatusIcon implements Icon {
        private final DiffStatus status;

        StatusIcon(DiffStatus status) {
            this.status = status;
        }

        @Override
        public void paintIcon(Component c, Graphics g, int x, int y) {
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setColor(color(status));
                g2.fillOval(x, y, 14, 14);
                drawSymbol(g2, status, x, y, 14);
            } finally {
                g2.dispose();
            }
        }

        @Override
        public int getIconWidth() {
            return 14;
        }

        @Override
        public int getIconHeight() {
            return 14;
        }
    }
}
