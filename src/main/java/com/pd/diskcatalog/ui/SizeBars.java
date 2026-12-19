package com.pd.diskcatalog.ui;

import javax.swing.JComponent;
import javax.swing.JLabel;
import java.awt.Color;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.util.Locale;

/**
 * The horizontal bars that show which share of a folder an item takes, as in TreeSize: blue for a
 * small share, orange from a quarter, red from a half, so the largest items stand out.
 */
final class SizeBars {

    /** The longest share text, for the room kept right of a bar. */
    static final String WIDEST_TEXT = "100.0 %";

    private static final Color SMALL = new Color(0x64B5F6);
    private static final Color LARGE = new Color(0xFFB74D);
    private static final Color HUGE = new Color(0xE57373);
    private static final Color TRACK = new Color(0xECEFF1);
    private static final Color BORDER = new Color(0x90A4AE);

    private SizeBars() {
    }

    /** The bar colour of a share between 0 and 1. */
    static Color color(double share) {
        if (share >= 0.5) return HUGE;
        if (share >= 0.25) return LARGE;
        return SMALL;
    }

    /** "42.1 %", "<0.1 %" for a tiny share, "0 %" for none. */
    static String percent(double share) {
        if (share <= 0) return "0 %";
        if (share < 0.001) return "<0.1 %";
        return String.format(Locale.ROOT, "%.1f %%", Math.min(1, share) * 100);
    }

    /**
     * Paints the background of a table cell renderer with a bar for share, leaving room for the
     * right-aligned percentage; the caller then paints the text without the background.
     */
    static void paintCell(Graphics2D g, JComponent cell, double share) {
        g.setColor(cell.getBackground());
        g.fillRect(0, 0, cell.getWidth(), cell.getHeight());
        int textRoom = g.getFontMetrics(cell.getFont()).stringWidth(WIDEST_TEXT) + 14;
        int h = Math.min(12, cell.getHeight() - 6);
        paint(g, 6, (cell.getHeight() - h) / 2, cell.getWidth() - 6 - textRoom, h, share);
    }

    /**
     * Paints a table cell renderer label as its background, a bar for share, then its text and
     * icon. The label's look and feel paints the text without the background, so the renderer's
     * opaque flag is left alone: DefaultTableCellRenderer reports itself as not opaque for unselected
     * rows, and turning that into its flag would leave every later row, selected ones too, without
     * a background.
     */
    static void paintLabelWithBar(Graphics g, JLabel cell, double share) {
        Graphics2D g2 = (Graphics2D) g.create();
        try {
            paintCell(g2, cell, share);
            cell.getUI().paint(g2, cell);
        } finally {
            g2.dispose();
        }
    }

    /** Paints a bar for share (0..1) into the rectangle: a light track, filled up to the share. */
    static void paint(Graphics2D g, int x, int y, int w, int h, double share) {
        if (w <= 2 || h <= 2) return;
        g.setColor(TRACK);
        g.fillRect(x, y, w, h);
        int filled = (int) Math.round(Math.max(0, Math.min(1, share)) * (w - 2));
        if (share > 0 && filled == 0) filled = 1; // every non-empty item shows something
        if (filled > 0) {
            g.setColor(color(share));
            g.fillRect(x + 1, y + 1, filled, h - 2);
        }
        g.setColor(BORDER);
        g.drawRect(x, y, w - 1, h - 1);
    }
}
