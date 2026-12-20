package com.pd.diskcatalog.ui;

import java.awt.Component;
import java.awt.GraphicsConfiguration;
import java.awt.GraphicsDevice;
import java.awt.GraphicsEnvironment;
import java.awt.Insets;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.Toolkit;
import java.awt.Window;

/** Places windows so that they are whole on a screen, clear of the taskbar. */
final class Screens {

    private Screens() {
    }

    /**
     * Centres w over owner, like {@link Window#setLocationRelativeTo}, then moves it onto the
     * usable part of the screen it is on, so that a window near the edge of the screen does not
     * put the dialog's buttons under the taskbar.
     */
    static void placeRelativeTo(Window w, Component owner) {
        w.setLocationRelativeTo(owner);
        keepOnScreen(w);
    }

    /** Moves w, keeping its size, into the usable area of the screen most of it is on. */
    static void keepOnScreen(Window w) {
        Rectangle area = usableArea(w.getBounds());
        if (area == null) return;
        w.setLocation(fit(w.getBounds(), area));
    }

    /** Where r goes to lie inside area: moved as little as possible, its top left kept when too big. */
    static Point fit(Rectangle r, Rectangle area) {
        int x = Math.max(area.x, Math.min(r.x, area.x + area.width - r.width));
        int y = Math.max(area.y, Math.min(r.y, area.y + area.height - r.height));
        return new Point(x, y);
    }

    /** The screen area without the taskbar of the screen that r overlaps most; null when headless. */
    private static Rectangle usableArea(Rectangle r) {
        if (GraphicsEnvironment.isHeadless()) return null;
        GraphicsConfiguration best = null;
        long bestOverlap = -1;
        for (GraphicsDevice d : GraphicsEnvironment.getLocalGraphicsEnvironment().getScreenDevices()) {
            GraphicsConfiguration gc = d.getDefaultConfiguration();
            Rectangle i = gc.getBounds().intersection(r);
            long overlap = i.isEmpty() ? 0 : (long) i.width * i.height;
            if (overlap > bestOverlap) {
                bestOverlap = overlap;
                best = gc;
            }
        }
        if (best == null) return null;
        Rectangle b = best.getBounds();
        Insets in = Toolkit.getDefaultToolkit().getScreenInsets(best);
        return new Rectangle(b.x + in.left, b.y + in.top, b.width - in.left - in.right, b.height - in.top - in.bottom);
    }
}
