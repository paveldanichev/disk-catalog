package com.pd.diskcatalog.ui;

import javax.swing.BorderFactory;
import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;

/**
 * The title of a tab: its icon and name, and a small × button that closes it. The label has no
 * mouse listeners of its own, so clicks on it still select the tab and reach the tab strip's
 * middle-click and context menu handling.
 */
final class TabHeader extends JPanel {

    private final JLabel label = new JLabel();

    TabHeader(Runnable onClose) {
        super(new BorderLayout(6, 0));
        setOpaque(false);
        setBorder(BorderFactory.createEmptyBorder(1, 0, 0, 0));
        label.setIconTextGap(5);
        add(label, BorderLayout.CENTER);
        add(new CloseButton("Close (Ctrl+W)", onClose), BorderLayout.EAST);
    }

    void set(Icon icon, String title) {
        label.setIcon(icon);
        label.setText(title);
    }

    String title() {
        return label.getText();
    }

    /** A flat ×: grey, and white on red while the mouse is over it. */
    static final class CloseButton extends JButton {
        private static final Color HOVER = new Color(0xE81123);

        CloseButton(String tooltip, Runnable onClose) {
            setPreferredSize(new Dimension(16, 16));
            setContentAreaFilled(false);
            setBorderPainted(false);
            setFocusPainted(false);
            setFocusable(false);
            setRolloverEnabled(true);
            setToolTipText(tooltip);
            addActionListener(e -> onClose.run());
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                boolean hover = getModel().isRollover();
                if (hover) {
                    g2.setColor(getModel().isPressed() ? HOVER.darker() : HOVER);
                    g2.fillRoundRect(1, 1, getWidth() - 2, getHeight() - 2, 4, 4);
                }
                g2.setColor(hover ? Color.WHITE : new Color(0x6E6E6E));
                g2.setStroke(new BasicStroke(1.6f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                int cx = getWidth() / 2;
                int cy = getHeight() / 2;
                int r = 3;
                g2.drawLine(cx - r, cy - r, cx + r, cy + r);
                g2.drawLine(cx - r, cy + r, cx + r, cy - r);
            } finally {
                g2.dispose();
            }
        }
    }
}
