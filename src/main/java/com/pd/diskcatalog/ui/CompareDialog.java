package com.pd.diskcatalog.ui;

import com.pd.diskcatalog.model.CatalogSource;
import com.pd.diskcatalog.core.FolderToCsv;
import com.pd.diskcatalog.model.CatalogTree;
import com.pd.diskcatalog.model.ModifiedCriterion;

import javax.swing.BorderFactory;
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
import javax.swing.SwingWorker;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.BorderLayout;
import java.awt.Cursor;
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
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.prefs.Preferences;

/**
 * Asks for the two catalogs to compare, optionally a base folder in each (only the files below it
 * are compared), and how a modified file is recognised.
 */
final class CompareDialog extends JDialog {

    /**
     * The dialog's answer. The bases are '/'-separated without a leading '/', "" for the whole
     * catalog. A source is the catalog already read while choosing its base folder, or null.
     */
    record Choice(Path first, Path second, ModifiedCriterion criterion, String firstBase, String secondBase,
                  CatalogSource firstSource, CatalogSource secondSource) {
    }

    private static final String PREF_DIR = "compare.dir";
    private static final String PREF_CRITERION = "compare.criterion";

    /** The widgets of one catalog, and the catalog once read. */
    private final class Side {
        final String prefKey;
        final String title;
        final JTextField fileField = new JTextField(40);
        final JTextField baseField = new JTextField(40);
        final JButton chooseBase = new JButton("Choose…");
        CatalogSource source;
        Path sourcePath;
        /** The catalog file the base folder was chosen or typed for. */
        String baseFor = "";

        Side(String prefKey, String title) {
            this.prefKey = prefKey;
            this.title = title;
            // A base folder belongs to its catalog: typing another file drops it.
            baseField.getDocument().addDocumentListener(onChange(() -> baseFor = fileField.getText().trim()));
            fileField.getDocument().addDocumentListener(onChange(() -> {
                if (!baseField.getText().isBlank() && !fileField.getText().trim().equals(baseFor)) {
                    baseField.setText("");
                }
            }));
            baseField.setToolTipText("Optional: a folder of this catalog, e.g. /Photos/2024. Only the files below it "
                    + "are compared. Empty compares the whole catalog.");
            chooseBase.setToolTipText("Read the catalog and choose one of its folders");
            chooseBase.addActionListener(e -> chooseBase(this));
        }

        /** The catalog read for the current file, or null. */
        CatalogSource sourceFor(Path path) {
            return source != null && path.equals(sourcePath) ? source : null;
        }
    }

    private final Preferences prefs;
    private final Side firstSide = new Side("compare.first", "First catalog's base folder");
    private final Side secondSide = new Side("compare.second", "Second catalog's base folder");
    private final JRadioButton byHash = new JRadioButton(
            "<html><b>Path + hash</b> — modified when the SHA-256 differs<br>"
                    + "<font size=-1>Rows without a hash (catalogs made without hashes) are compared by size "
                    + "and time instead.</font></html>");
    private final JRadioButton bySizeTime = new JRadioButton(
            "<html><b>Path + size + modification time</b> — modified when either differs<br>"
                    + "<font size=-1>Works with catalogs made without hashes.</font></html>");
    private Choice result;
    private final JButton ok = new JButton("Compare");
    /** Whether the base folders are being checked against their catalogs. */
    private boolean checking;

    private CompareDialog(Window owner, Preferences prefs, Path first, Path second) {
        super(owner, "Compare Catalogs", ModalityType.APPLICATION_MODAL);
        this.prefs = prefs;
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);

        JPanel form = new JPanel(new GridBagLayout());
        form.setBorder(BorderFactory.createEmptyBorder(12, 12, 6, 12));
        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(4, 4, 4, 4);
        c.anchor = GridBagConstraints.WEST;
        addSide(form, c, 0, "First (older) catalog:", firstSide);
        addSide(form, c, 2, "Second (newer) catalog:", secondSide);

        JPanel criteria = new JPanel();
        criteria.setLayout(new BoxLayout(criteria, BoxLayout.Y_AXIS));
        criteria.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createTitledBorder("A file in both catalogs is modified when"),
                BorderFactory.createEmptyBorder(2, 6, 6, 6)));
        ButtonGroup group = new ButtonGroup();
        group.add(byHash);
        group.add(bySizeTime);
        criteria.add(byHash);
        criteria.add(bySizeTime);
        c.gridx = 0;
        c.gridy = 4;
        c.gridwidth = 3;
        c.fill = GridBagConstraints.BOTH;
        c.weightx = 1;
        c.insets = new Insets(10, 4, 4, 4);
        form.add(criteria, c);
        c.gridy = 5;
        c.insets = new Insets(4, 4, 4, 4);
        JLabel hint = new JLabel("<html><font size=-1>The criterion and the base folders can also be changed later "
                + "in the toolbar.</font></html>");
        form.add(hint, c);

        ok.addActionListener(e -> onOk());
        JButton cancel = new JButton("Cancel");
        cancel.addActionListener(e -> dispose());
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        buttons.setBorder(BorderFactory.createEmptyBorder(0, 12, 8, 8));
        buttons.add(ok);
        buttons.add(cancel);
        getRootPane().setDefaultButton(ok);
        getRootPane().registerKeyboardAction(e -> dispose(), KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
                JComponent.WHEN_IN_FOCUSED_WINDOW);

        getContentPane().add(form, BorderLayout.CENTER);
        getContentPane().add(buttons, BorderLayout.SOUTH);

        prefill(firstSide, first);
        prefill(secondSide, second);
        ModifiedCriterion saved = ModifiedCriterion.HASH;
        try {
            saved = ModifiedCriterion.valueOf(prefs.get(PREF_CRITERION, saved.name()));
        } catch (IllegalArgumentException ignored) {
            // keep the default
        }
        (saved == ModifiedCriterion.HASH ? byHash : bySizeTime).setSelected(true);
        pack();
        Screens.placeRelativeTo(this, owner);
    }

    /** Shows the dialog, with the files prefilled when given; returns null if cancelled. */
    static Choice show(Window owner, Preferences prefs, Path first, Path second) {
        CompareDialog d = new CompareDialog(owner, prefs, first, second);
        d.setVisible(true);
        return d.result;
    }

    /** The given file, or the last one used; its base folder is restored only for the same file. */
    private void prefill(Side side, Path given) {
        String savedFile = prefs.get(side.prefKey, "");
        String file = given != null ? given.toString() : savedFile;
        side.fileField.setText(file);
        if (!file.isEmpty() && file.equals(savedFile)) {
            side.baseField.setText(displayBase(prefs.get(side.prefKey + "Base", "")));
        }
    }

    private void addSide(JPanel form, GridBagConstraints c, int row, String label, Side side) {
        c.gridx = 0;
        c.gridy = row;
        c.gridwidth = 1;
        c.fill = GridBagConstraints.NONE;
        c.weightx = 0;
        form.add(new JLabel(label), c);
        c.gridx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.weightx = 1;
        form.add(side.fileField, c);
        c.gridx = 2;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.weightx = 0;
        JButton browse = new JButton("Browse…");
        browse.addActionListener(e -> chooseFile(side));
        form.add(browse, c);

        c.gridx = 0;
        c.gridy = row + 1;
        c.fill = GridBagConstraints.NONE;
        JLabel baseLabel = new JLabel("Base folder (optional):", Icons.folder(), JLabel.LEADING);
        baseLabel.setBorder(BorderFactory.createEmptyBorder(0, 16, 0, 0));
        form.add(baseLabel, c);
        c.gridx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.weightx = 1;
        form.add(side.baseField, c);
        c.gridx = 2;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.weightx = 0;
        form.add(side.chooseBase, c);
    }

    private void chooseFile(Side side) {
        String text = side.fileField.getText().trim();
        File start = !text.isEmpty() ? new File(text).getParentFile()
                : new File(prefs.get(PREF_DIR, System.getProperty("user.home")));
        JFileChooser fc = new JFileChooser(start);
        fc.setFileFilter(new FileNameExtensionFilter("CSV files (*.csv)", "csv"));
        if (fc.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;
        String chosen = fc.getSelectedFile().getAbsolutePath();
        if (!chosen.equals(text)) side.baseField.setText(""); // a base folder belongs to its catalog
        side.fileField.setText(chosen);
        if (fc.getSelectedFile().getParent() != null) prefs.put(PREF_DIR, fc.getSelectedFile().getParent());
    }

    private void chooseBase(Side side) {
        Path path = existingFile(side, "Choose the catalog CSV first.");
        if (path == null) return;
        CatalogSource cached = side.sourceFor(path);
        FolderPickerDialog.pick(side.chooseBase, side.title,
                () -> cached != null ? cached : CatalogSource.load(path),
                side.baseField.getText(), (source, base) -> {
                    side.source = source;
                    side.sourcePath = path;
                    side.baseField.setText(displayBase(base));
                });
    }

    /** "/Photos/2024" for "Photos/2024"; "" for the whole catalog. */
    static String displayBase(String base) {
        String b = CatalogTree.normalizeBase(base);
        return b.isEmpty() ? "" : "/" + b;
    }

    private Path existingFile(Side side, String missing) {
        String text = side.fileField.getText().trim();
        Path path;
        try {
            path = Path.of(text).toAbsolutePath();
        } catch (InvalidPathException e) {
            error("Invalid path: " + e.getMessage());
            return null;
        }
        if (text.isEmpty() || !Files.isRegularFile(path)) {
            error(missing);
            return null;
        }
        return path;
    }

    private void onOk() {
        if (checking) return;
        Path first = existingFile(firstSide, "Choose the first catalog CSV (it must exist).");
        if (first == null) return;
        Path second = existingFile(secondSide, "Choose the second catalog CSV (it must exist).");
        if (second == null) return;
        String firstBase = CatalogTree.normalizeBase(firstSide.baseField.getText());
        String secondBase = CatalogTree.normalizeBase(secondSide.baseField.getText());
        if (firstBase.isEmpty() && secondBase.isEmpty()) {
            finish(first, second, firstBase, secondBase);
        } else {
            checkBases(first, second, firstBase, secondBase);
        }
    }

    /**
     * Reads the catalogs that have a base folder (in the background, unless read already) and
     * checks that the folder is in them, so that a wrong one is reported here, with the dialog
     * still open, rather than after it closed. The catalogs read go on to the comparison.
     */
    private void checkBases(Path first, Path second, String firstBase, String secondBase) {
        List<Side> sides = new ArrayList<>();
        List<Path> paths = new ArrayList<>();
        List<String> bases = new ArrayList<>();
        if (!firstBase.isEmpty()) {
            sides.add(firstSide);
            paths.add(first);
            bases.add(firstBase);
        }
        if (!secondBase.isEmpty()) {
            sides.add(secondSide);
            paths.add(second);
            bases.add(secondBase);
        }
        List<CatalogSource> cached = new ArrayList<>();
        for (int i = 0; i < sides.size(); i++) cached.add(sides.get(i).sourceFor(paths.get(i)));
        setChecking(true);
        new SwingWorker<List<CatalogSource>, Void>() {
            @Override
            protected List<CatalogSource> doInBackground() throws Exception {
                List<CatalogSource> sources = new ArrayList<>();
                for (int i = 0; i < paths.size(); i++) {
                    CatalogSource s = cached.get(i) != null ? cached.get(i) : CatalogSource.load(paths.get(i));
                    s.folders(); // built here, not on the event thread
                    sources.add(s);
                }
                return sources;
            }

            @Override
            protected void done() {
                if (!isDisplayable()) return; // cancelled meanwhile
                setChecking(false);
                List<CatalogSource> sources;
                try {
                    sources = get();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                } catch (ExecutionException e) {
                    Throwable c = e.getCause();
                    error(c instanceof FolderToCsv.NotAListingException ? c.getMessage() : "Cannot read the catalog:\n" + c);
                    return;
                }
                for (int i = 0; i < sides.size(); i++) {
                    Side side = sides.get(i);
                    side.source = sources.get(i);
                    side.sourcePath = paths.get(i);
                    if (sources.get(i).folders().folderAt(bases.get(i)) == null) {
                        error("The folder /" + bases.get(i) + " is not in the catalog " + sources.get(i).name()
                                + ".\nChoose another base folder, or clear it to compare the whole catalog.");
                        side.baseField.requestFocusInWindow();
                        side.baseField.selectAll();
                        return;
                    }
                }
                finish(first, second, firstBase, secondBase);
            }
        }.execute();
    }

    private void setChecking(boolean checking) {
        this.checking = checking;
        ok.setEnabled(!checking);
        setCursor(checking ? Cursor.getPredefinedCursor(Cursor.WAIT_CURSOR) : Cursor.getDefaultCursor());
    }

    /** Remembers the choices for next time and closes with them. */
    private void finish(Path first, Path second, String firstBase, String secondBase) {
        ModifiedCriterion criterion = byHash.isSelected() ? ModifiedCriterion.HASH : ModifiedCriterion.SIZE_AND_TIME;
        prefs.put(firstSide.prefKey, first.toString());
        prefs.put(firstSide.prefKey + "Base", firstBase);
        prefs.put(secondSide.prefKey, second.toString());
        prefs.put(secondSide.prefKey + "Base", secondBase);
        prefs.put(PREF_CRITERION, criterion.name());
        result = new Choice(first, second, criterion, firstBase, secondBase,
                firstSide.sourceFor(first), secondSide.sourceFor(second));
        dispose();
    }

    private static DocumentListener onChange(Runnable r) {
        return new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                r.run();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                r.run();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                r.run();
            }
        };
    }

    private void error(String message) {
        JOptionPane.showMessageDialog(this, message, "Compare Catalogs", JOptionPane.ERROR_MESSAGE);
    }
}
