package com.pd.diskcatalog.ui;

import com.pd.diskcatalog.core.FolderToCsv;
import com.pd.diskcatalog.model.CatalogSource;
import com.pd.diskcatalog.model.CatalogTree;
import com.pd.diskcatalog.model.FolderNode;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTree;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.tree.DefaultTreeCellRenderer;
import javax.swing.tree.TreePath;
import javax.swing.tree.TreeSelectionModel;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Window;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.function.BiConsumer;

/** Lets the user choose a folder of a catalog as the base folder of a comparison. */
final class FolderPickerDialog extends JDialog {

    private final JTree tree;
    private final JLabel pathLabel = new JLabel(" ");
    private String result;

    private FolderPickerDialog(Window owner, String title, CatalogTree folders, String currentBase) {
        super(owner, title, ModalityType.APPLICATION_MODAL);
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);

        FolderTreeModel model = new FolderTreeModel();
        model.setRoot(folders.root(), null);
        tree = new JTree(model);
        tree.getSelectionModel().setSelectionMode(TreeSelectionModel.SINGLE_TREE_SELECTION);
        tree.setRowHeight(0);
        tree.setCellRenderer(new DefaultTreeCellRenderer() {
            @Override
            public Component getTreeCellRendererComponent(JTree t, Object value, boolean sel, boolean expanded,
                                                          boolean leaf, int row, boolean hasFocus) {
                super.getTreeCellRendererComponent(t, value, sel, expanded, leaf, row, hasFocus);
                FolderNode f = (FolderNode) value;
                setIcon(Icons.folder());
                String files = Formats.plural(f.totalFiles(), "file", "files") + ", " + Formats.size(f.totalSize());
                setText(f.isRoot() ? f.name() + "  (whole catalog: " + files + ")" : f.name() + "  (" + files + ")");
                return this;
            }
        });
        tree.addTreeSelectionListener(e -> {
            FolderNode f = selected();
            pathLabel.setText(f == null ? " " : f.isRoot() ? "Whole catalog" : "/" + f.path());
        });
        tree.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getButton() == MouseEvent.BUTTON1 && e.getClickCount() == 2
                        && tree.getPathForLocation(e.getX(), e.getY()) != null && tree.getModel().isLeaf(selected())) {
                    accept();
                }
            }
        });

        FolderNode start = folders.folderAt(currentBase);
        if (start == null) start = folders.root();
        TreePath path = FolderTreeModel.pathOf(start);
        tree.expandRow(0);
        tree.setSelectionPath(path);
        tree.scrollPathToVisible(path);

        JLabel header = new JLabel("<html>Only the files below the chosen folder are compared, with paths relative "
                + "to it.<br>Choose the top folder to compare the whole catalog.</html>");
        header.setBorder(BorderFactory.createEmptyBorder(10, 12, 8, 12));
        JScrollPane scroll = new JScrollPane(tree);
        scroll.setPreferredSize(new Dimension(480, 380));
        JPanel center = new JPanel(new BorderLayout(0, 6));
        center.setBorder(BorderFactory.createEmptyBorder(0, 12, 0, 12));
        center.add(scroll, BorderLayout.CENTER);
        center.add(pathLabel, BorderLayout.SOUTH);

        JButton ok = new JButton("OK");
        ok.addActionListener(e -> accept());
        JButton cancel = new JButton("Cancel");
        cancel.addActionListener(e -> dispose());
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        buttons.setBorder(BorderFactory.createEmptyBorder(4, 8, 8, 8));
        buttons.add(ok);
        buttons.add(cancel);
        getRootPane().setDefaultButton(ok);
        getRootPane().registerKeyboardAction(e -> dispose(), KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
                JComponent.WHEN_IN_FOCUSED_WINDOW);

        getContentPane().add(header, BorderLayout.NORTH);
        getContentPane().add(center, BorderLayout.CENTER);
        getContentPane().add(buttons, BorderLayout.SOUTH);
        pack();
        Screens.placeRelativeTo(this, owner);
    }

    private FolderNode selected() {
        TreePath p = tree.getSelectionPath();
        return p == null ? null : (FolderNode) p.getLastPathComponent();
    }

    private void accept() {
        FolderNode f = selected();
        if (f == null) return;
        result = f.path();
        dispose();
    }

    /** Shows the folders of a catalog; returns the chosen base ("" for the whole catalog), or null if cancelled. */
    static String show(Window owner, String title, CatalogTree folders, String currentBase) {
        FolderPickerDialog d = new FolderPickerDialog(owner, title, folders, currentBase);
        d.setVisible(true);
        return d.result;
    }

    /**
     * Gets the catalog (reading it in the background when needed), then shows its folders. When the
     * user chooses one, chosen gets the catalog and the base folder; on cancel nothing happens.
     */
    static void pick(Component parent, String title, Callable<CatalogSource> source, String currentBase,
                     BiConsumer<CatalogSource, String> chosen) {
        Window owner = parent instanceof Window w ? w : SwingUtilities.getWindowAncestor(parent);
        owner.setCursor(Cursor.getPredefinedCursor(Cursor.WAIT_CURSOR));
        parent.setEnabled(false);
        new SwingWorker<CatalogSource, Void>() {
            @Override
            protected CatalogSource doInBackground() throws Exception {
                CatalogSource s = source.call();
                s.folders();
                return s;
            }

            @Override
            protected void done() {
                owner.setCursor(Cursor.getDefaultCursor());
                parent.setEnabled(true);
                // The dialog that asked may have been closed while the catalog was read.
                if (!owner.isDisplayable() || !parent.isShowing()) return;
                CatalogSource s;
                try {
                    s = get();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                } catch (ExecutionException e) {
                    Throwable c = e.getCause();
                    String text = c instanceof FolderToCsv.NotAListingException ? c.getMessage()
                            : "Cannot read the catalog:\n" + c;
                    JOptionPane.showMessageDialog(owner, text, title, JOptionPane.ERROR_MESSAGE);
                    return;
                }
                String base = show(owner, title + " — " + s.name(), s.folders(),
                        CatalogTree.normalizeBase(currentBase));
                if (base != null) chosen.accept(s, base);
            }
        }.execute();
    }
}
