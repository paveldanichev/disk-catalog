package com.pd.diskcatalog.ui;

import com.pd.diskcatalog.model.FileEntry;

import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.DefaultListCellRenderer;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Toolkit;
import java.awt.Window;
import java.awt.datatransfer.StringSelection;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.List;
import java.util.function.Consumer;

/**
 * Lists the files of a catalog that could not be read when it was made. It is not modal, so the
 * user can keep it open and jump to each file in the explorer.
 */
final class UnreadableFilesDialog extends JDialog {

    private final JList<FileEntry> list;
    private final Consumer<FileEntry> reveal;

    UnreadableFilesDialog(Window owner, String catalogName, List<FileEntry> files, Consumer<FileEntry> reveal) {
        super(owner, "Files That Could Not Be Read — " + catalogName, ModalityType.MODELESS);
        this.reveal = reveal;
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);

        JLabel header = new JLabel("<html>" + Formats.plural(files.size(), "file", "files")
                + " could not be read when the catalog was made, so " + (files.size() == 1 ? "its" : "their")
                + " size, date and hash are missing.<br>Paths are relative to the catalogued folder. "
                + "Run <b>Create Catalog → Retry</b>&nbsp;on the same folder to complete them.</html>");
        header.setBorder(BorderFactory.createEmptyBorder(10, 12, 8, 12));

        list = new JList<>(files.toArray(FileEntry[]::new));
        list.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
        list.setCellRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> l, Object value, int index, boolean isSelected,
                                                          boolean cellHasFocus) {
                super.getListCellRendererComponent(l, value, index, isSelected, cellHasFocus);
                FileEntry e = (FileEntry) value;
                setText("/" + e.path());
                setIcon(Icons.file(e.extension()));
                return this;
            }
        });
        list.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getButton() == MouseEvent.BUTTON1 && e.getClickCount() == 2) showSelected();
            }
        });
        list.getInputMap().put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "reveal");
        list.getActionMap().put("reveal", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                showSelected();
            }
        });
        if (!files.isEmpty()) list.setSelectedIndex(0);
        JScrollPane scroll = new JScrollPane(list);
        scroll.setPreferredSize(new Dimension(640, 320));
        JPanel center = new JPanel(new BorderLayout());
        center.setBorder(BorderFactory.createEmptyBorder(0, 12, 0, 12));
        center.add(scroll);

        JButton show = new JButton("Show in Folder");
        show.setToolTipText("Go to the selected file in the explorer (double-click or Enter)");
        show.addActionListener(e -> showSelected());
        JButton copy = new JButton("Copy Paths");
        copy.setToolTipText("Copy the selected paths, or all of them when none is selected");
        copy.addActionListener(e -> copyPaths());
        JButton close = new JButton("Close");
        close.addActionListener(e -> dispose());
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        buttons.setBorder(BorderFactory.createEmptyBorder(4, 8, 8, 8));
        buttons.add(show);
        buttons.add(copy);
        buttons.add(close);
        getRootPane().setDefaultButton(show);
        getRootPane().registerKeyboardAction(e -> dispose(), KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
                JComponent.WHEN_IN_FOCUSED_WINDOW);

        getContentPane().add(header, BorderLayout.NORTH);
        getContentPane().add(center, BorderLayout.CENTER);
        getContentPane().add(buttons, BorderLayout.SOUTH);
        pack();
        Screens.placeRelativeTo(this, owner);
    }

    private void showSelected() {
        FileEntry e = list.getSelectedValue();
        if (e != null) reveal.accept(e);
    }

    private void copyPaths() {
        List<FileEntry> chosen = list.getSelectedValuesList();
        if (chosen.isEmpty()) {
            chosen = new java.util.ArrayList<>();
            for (int i = 0; i < list.getModel().getSize(); i++) chosen.add(list.getModel().getElementAt(i));
        }
        StringBuilder sb = new StringBuilder();
        for (FileEntry e : chosen) sb.append(e.path()).append(System.lineSeparator());
        Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(sb.toString()), null);
    }
}
