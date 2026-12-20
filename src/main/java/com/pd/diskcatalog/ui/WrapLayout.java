package com.pd.diskcatalog.ui;

import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Insets;

/**
 * A left-aligned {@link FlowLayout} whose preferred size has as many rows as the components need
 * at the width the container gets, so a toolbar too narrow for one row grows a second one rather
 * than cutting off its last buttons. The width is the parent's (the toolbar spans the window), as
 * the parent asks for the preferred height before it gives the toolbar its new width.
 */
final class WrapLayout extends FlowLayout {

    WrapLayout() {
        super(LEFT, 0, 0);
    }

    @Override
    public Dimension preferredLayoutSize(Container target) {
        return layoutSize(target, true);
    }

    @Override
    public Dimension minimumLayoutSize(Container target) {
        Dimension d = layoutSize(target, false);
        d.width = 0; // any width will do: the components wrap
        return d;
    }

    private Dimension layoutSize(Container target, boolean preferred) {
        synchronized (target.getTreeLock()) {
            int available = availableWidth(target);
            Insets insets = target.getInsets();
            int maxRow = available - insets.left - insets.right - 2 * getHgap();
            int width = 0;
            int height = 0;
            int rowWidth = 0;
            int rowHeight = 0;
            for (Component c : target.getComponents()) {
                if (!c.isVisible()) continue;
                Dimension d = preferred ? c.getPreferredSize() : c.getMinimumSize();
                if (rowWidth > 0 && rowWidth + getHgap() + d.width > maxRow) {
                    width = Math.max(width, rowWidth);
                    height += rowHeight + getVgap();
                    rowWidth = 0;
                    rowHeight = 0;
                }
                if (rowWidth > 0) rowWidth += getHgap();
                rowWidth += d.width;
                rowHeight = Math.max(rowHeight, d.height);
            }
            width = Math.max(width, rowWidth);
            height += rowHeight;
            return new Dimension(width + insets.left + insets.right + 2 * getHgap(),
                    height + insets.top + insets.bottom + 2 * getVgap());
        }
    }

    /** The width the container is laid out in: its parent's, or unbounded before it has one. */
    private static int availableWidth(Container target) {
        Container parent = target.getParent();
        if (parent != null && parent.getWidth() > 0) {
            Insets pi = parent.getInsets();
            return parent.getWidth() - pi.left - pi.right;
        }
        return target.getWidth() > 0 ? target.getWidth() : Integer.MAX_VALUE;
    }
}
