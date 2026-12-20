package com.pd.diskcatalog.ui;

import com.pd.diskcatalog.core.FolderToCsv;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.ButtonGroup;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JRadioButton;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.UIManager;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.filechooser.FileNameExtensionFilter;
import javax.swing.filechooser.FileSystemView;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.Window;
import java.awt.event.KeyEvent;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.EnumMap;
import java.util.Map;
import java.util.prefs.Preferences;

/** Asks for the folder to catalog, the CSV to write and the mode. */
final class CreateCatalogDialog extends JDialog {

    private static final String PREF_ROOT = "create.root";

    private final Preferences prefs;
    private final JTextField rootField = new JTextField(36);
    private final JTextField csvField = new JTextField(36);
    /** The CSV path last proposed for the folder; replaced while the user keeps it. */
    private String suggestedCsv = "";
    private Path documents;
    private final Map<CatalogJob.Mode, JRadioButton> modeButtons = new EnumMap<>(CatalogJob.Mode.class);
    private CatalogJob result;

    private CreateCatalogDialog(Window owner, Preferences prefs) {
        super(owner, "Create Catalog", ModalityType.APPLICATION_MODAL);
        this.prefs = prefs;
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);

        JPanel form = new JPanel(new GridBagLayout());
        form.setBorder(BorderFactory.createEmptyBorder(12, 12, 6, 12));
        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(4, 4, 4, 4);
        c.anchor = GridBagConstraints.WEST;

        c.gridx = 0;
        c.gridy = 0;
        form.add(new JLabel("Folder to catalog:"), c);
        c.gridx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.weightx = 1;
        form.add(rootField, c);
        c.gridx = 2;
        c.fill = GridBagConstraints.NONE;
        c.weightx = 0;
        JButton browseRoot = new JButton("Browse\u2026");
        browseRoot.addActionListener(e -> chooseRoot());
        form.add(browseRoot, c);

        c.gridx = 0;
        c.gridy = 1;
        form.add(new JLabel("Catalog CSV file:"), c);
        c.gridx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.weightx = 1;
        form.add(csvField, c);
        c.gridx = 2;
        c.fill = GridBagConstraints.NONE;
        c.weightx = 0;
        JButton browseCsv = new JButton("Browse\u2026");
        browseCsv.addActionListener(e -> chooseCsv());
        form.add(browseCsv, c);

        JPanel modes = new JPanel();
        modes.setLayout(new BoxLayout(modes, BoxLayout.Y_AXIS));
        modes.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createTitledBorder("Mode"), BorderFactory.createEmptyBorder(2, 6, 6, 6)));
        ButtonGroup group = new ButtonGroup();
        for (CatalogJob.Mode mode : CatalogJob.Mode.values()) {
            JRadioButton b = new JRadioButton(mode.label);
            b.setAlignmentX(LEFT_ALIGNMENT);
            group.add(b);
            modeButtons.put(mode, b);
            modes.add(b);
            JLabel text = description(mode.description);
            text.setAlignmentX(LEFT_ALIGNMENT);
            modes.add(text);
            modes.add(Box.createVerticalStrut(4));
        }
        modeButtons.get(CatalogJob.Mode.FULL).setSelected(true);
        c.gridx = 0;
        c.gridy = 2;
        c.gridwidth = 3;
        c.fill = GridBagConstraints.BOTH;
        c.weightx = 1;
        c.weighty = 1;
        form.add(modes, c);

        JButton start = new JButton("Start");
        start.addActionListener(e -> onStart());
        JButton cancel = new JButton("Cancel");
        cancel.addActionListener(e -> dispose());
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        buttons.setBorder(BorderFactory.createEmptyBorder(0, 12, 8, 8));
        buttons.add(start);
        buttons.add(cancel);
        getRootPane().setDefaultButton(start);
        getRootPane().registerKeyboardAction(e -> dispose(), KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
                JComponent.WHEN_IN_FOCUSED_WINDOW);

        getContentPane().add(form, BorderLayout.CENTER);
        getContentPane().add(buttons, BorderLayout.SOUTH);

        rootField.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                suggestCsv();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                suggestCsv();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                suggestCsv();
            }
        });
        rootField.setText(prefs.get(PREF_ROOT, ""));
        pack();
        setMinimumSize(new Dimension(Math.max(getWidth(), 620), getHeight()));
        Screens.placeRelativeTo(this, owner);
    }

    /**
     * Shows the dialog, with the folder to catalog filled in when given (else the last one used);
     * returns the chosen job, or null if cancelled.
     */
    static CatalogJob show(Window owner, Preferences prefs, Path root) {
        CreateCatalogDialog d = new CreateCatalogDialog(owner, prefs);
        if (root != null) d.rootField.setText(root.toAbsolutePath().toString());
        d.setVisible(true);
        return d.result;
    }

    /** A wrapped grey description; an HTML label with a fixed width gets its height right when packed. */
    private static JLabel description(String text) {
        JLabel l = new JLabel("<html><div style='width:430px'>" + text + "</div></html>");
        l.setForeground(UIManager.getColor("Label.disabledForeground"));
        l.setBorder(BorderFactory.createEmptyBorder(0, 24, 0, 0));
        return l;
    }

    private CatalogJob.Mode selectedMode() {
        for (Map.Entry<CatalogJob.Mode, JRadioButton> e : modeButtons.entrySet()) {
            if (e.getValue().isSelected()) return e.getKey();
        }
        return CatalogJob.Mode.FULL;
    }

    private void chooseRoot() {
        JFileChooser fc = new JFileChooser(rootField.getText().isBlank() ? null : rootField.getText());
        fc.setDialogTitle("Folder to catalog");
        fc.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        if (fc.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;
        rootField.setText(fc.getSelectedFile().getAbsolutePath());
    }

    /**
     * Proposes the CSV for the folder typed or chosen, unless the user picked a CSV of their own:
     * the field is then neither empty nor the last proposal.
     */
    private void suggestCsv() {
        String current = csvField.getText().trim();
        if (!current.isEmpty() && !current.equals(suggestedCsv)) return;
        String root = rootField.getText().trim();
        String csv = "";
        if (!root.isEmpty()) {
            try {
                if (documents == null) documents = documentsFolder();
                csv = documents.resolve(defaultCsvName(Path.of(root).normalize())).toString();
            } catch (InvalidPathException e) {
                // keep the field empty until the folder is a valid path
            }
        }
        suggestedCsv = csv;
        csvField.setText(csv);
    }

    /** "Photos_catalog.csv" for C:\Photos, "C_catalog.csv" for the whole drive C:\. */
    static String defaultCsvName(Path root) {
        Path leaf = root.getFileName();
        String name = leaf != null ? leaf.toString() : root.toString().replaceAll("[\\\\/:]", "");
        if (name.isBlank()) name = "disk";
        return name + "_catalog.csv";
    }

    /** The user's Documents folder, or the current working folder if there is none. */
    static Path documentsFolder() {
        File docs = null;
        try {
            if (System.getProperty("os.name", "").startsWith("Windows")) {
                // The shell's Documents folder, also when it was moved (e.g. to OneDrive).
                docs = FileSystemView.getFileSystemView().getDefaultDirectory();
            }
        } catch (RuntimeException ignored) {
            // fall back to the usual location
        }
        if (docs == null || !docs.isDirectory()) docs = new File(System.getProperty("user.home"), "Documents");
        return docs.isDirectory() ? docs.toPath().toAbsolutePath() : Path.of("").toAbsolutePath();
    }

    private void chooseCsv() {
        File current = csvField.getText().isBlank() ? null : new File(csvField.getText());
        JFileChooser fc = new JFileChooser(current != null ? current.getParentFile() : documentsFolder().toFile());
        if (current != null) fc.setSelectedFile(current);
        fc.setFileFilter(new FileNameExtensionFilter("CSV files (*.csv)", "csv"));
        boolean existing = selectedMode().needsExistingCsv();
        fc.setDialogTitle(existing ? "Existing catalog CSV" : "Catalog CSV to write");
        int r = existing ? fc.showOpenDialog(this) : fc.showSaveDialog(this);
        if (r != JFileChooser.APPROVE_OPTION) return;
        File f = fc.getSelectedFile();
        if (!existing && !f.getName().contains(".") && !f.exists()) f = new File(f.getPath() + ".csv");
        csvField.setText(f.getAbsolutePath());
    }

    private void onStart() {
        Path root;
        Path csv;
        try {
            if (rootField.getText().isBlank()) {
                error("Choose the folder to catalog.");
                return;
            }
            if (csvField.getText().isBlank()) {
                error("Choose the catalog CSV file.");
                return;
            }
            root = Path.of(rootField.getText().trim()).toAbsolutePath().normalize();
            csv = Path.of(csvField.getText().trim()).toAbsolutePath().normalize();
        } catch (InvalidPathException e) {
            error("Invalid path: " + e.getMessage());
            return;
        }
        if (!Files.isDirectory(root)) {
            error("The folder does not exist or is not a folder:\n" + root);
            return;
        }
        if (Files.isDirectory(csv)) {
            error("The catalog CSV path is a folder:\n" + csv);
            return;
        }
        CatalogJob.Mode mode = selectedMode();
        switch (mode) {
            case CONTINUE -> {
                if (!Files.isRegularFile(csv) && !Files.isRegularFile(FolderToCsv.previousCsvPath(csv))) {
                    error("Continue mode needs the catalog CSV of an earlier run, which does not exist:\n" + csv);
                    return;
                }
            }
            case RETRY -> {
                if (!Files.isRegularFile(csv)) {
                    error("Retry mode needs an existing catalog CSV, which does not exist:\n" + csv);
                    return;
                }
            }
            default -> {
                if (Files.exists(csv) && JOptionPane.showConfirmDialog(this,
                        "The file already exists and will be replaced:\n" + csv + "\n\nReplace it?",
                        "Create Catalog", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE)
                        != JOptionPane.YES_OPTION) {
                    return;
                }
            }
        }
        prefs.put(PREF_ROOT, root.toString());
        result = new CatalogJob(root, csv, mode);
        dispose();
    }

    private void error(String message) {
        JOptionPane.showMessageDialog(this, message, "Create Catalog", JOptionPane.ERROR_MESSAGE);
    }
}
