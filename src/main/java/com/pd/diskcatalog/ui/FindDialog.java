package com.pd.diskcatalog.ui;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.UIManager;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.event.KeyEvent;
import java.util.function.Function;
import java.util.prefs.Preferences;

/**
 * The Find dialog, after Notepad++'s: a "Find what" box with the recent searches, the options, and
 * Find All, which lists every file and folder of the selected tab whose name matches in the
 * Search results pane. It is not modal, so it can stay open while the results are looked at.
 */
final class FindDialog extends JDialog {

    /** What to look for. */
    record Query(String text, boolean ignoreCase, boolean regex) {
    }

    private static final String PREF_IGNORE_CASE = "find.ignoreCase";
    private static final String PREF_REGEX = "find.regex";
    private static final int HISTORY = 15;
    private static final Color ERROR = new Color(0xC62828);

    private final Preferences prefs;
    /** Runs the search and returns the message to show under the options, or throws with an error. */
    private final Function<Query, String> findAll;
    private final JComboBox<String> what = new JComboBox<>();
    private final JCheckBox ignoreCase = new JCheckBox("Case insensitive");
    private final JCheckBox regex = new JCheckBox("Regex");
    private final JButton findAllButton = new JButton("Find All");
    private final JLabel message = new JLabel(" ");
    private boolean placed;

    FindDialog(JFrame owner, Preferences prefs, Function<Query, String> findAll) {
        super(owner, "Find", false);
        this.prefs = prefs;
        this.findAll = findAll;
        setDefaultCloseOperation(HIDE_ON_CLOSE);

        what.setEditable(true);
        what.setPrototypeDisplayValue("x".repeat(40));
        ignoreCase.setSelected(prefs.getBoolean(PREF_IGNORE_CASE, true));
        ignoreCase.setMnemonic('i');
        ignoreCase.setToolTipText("Match upper and lower case letters alike");
        regex.setSelected(prefs.getBoolean(PREF_REGEX, false));
        regex.setMnemonic('r');
        regex.setToolTipText("<html>Find what is a Java regular expression, e.g. <tt>\\.(jpe?g|png)$</tt></html>");
        ignoreCase.addActionListener(e -> prefs.putBoolean(PREF_IGNORE_CASE, ignoreCase.isSelected()));
        regex.addActionListener(e -> prefs.putBoolean(PREF_REGEX, regex.isSelected()));
        editor().getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                textChanged();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                textChanged();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                textChanged();
            }
        });
        findAllButton.addActionListener(e -> find());
        findAllButton.setToolTipText("List every matching file and folder name of the selected tab");
        JButton close = new JButton("Close");
        close.addActionListener(e -> setVisible(false));

        JPanel form = new JPanel(new GridBagLayout());
        form.setBorder(BorderFactory.createEmptyBorder(12, 12, 8, 12));
        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(0, 0, 6, 8);
        c.anchor = GridBagConstraints.WEST;
        JLabel label = new JLabel("Find what:");
        label.setDisplayedMnemonic('w');
        label.setLabelFor(what);
        form.add(label, c);
        c.gridx = 1;
        c.weightx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        form.add(what, c);
        c.gridx = 2;
        c.weightx = 0;
        c.insets = new Insets(0, 4, 6, 0);
        form.add(findAllButton, c);
        c.gridx = 1;
        c.gridy = 1;
        c.fill = GridBagConstraints.NONE;
        c.insets = new Insets(0, 0, 0, 8);
        form.add(ignoreCase, c);
        c.gridx = 2;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.insets = new Insets(0, 4, 0, 0);
        form.add(close, c);
        c.gridx = 1;
        c.gridy = 2;
        c.fill = GridBagConstraints.NONE;
        c.insets = new Insets(0, 0, 0, 8);
        form.add(regex, c);
        JLabel scope = new JLabel("Searches the names of the files and folders of the selected tab.");
        scope.setForeground(UIManager.getColor("Label.disabledForeground"));
        c.gridx = 0;
        c.gridy = 3;
        c.gridwidth = 3;
        c.insets = new Insets(10, 0, 0, 0);
        form.add(scope, c);

        message.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(1, 0, 0, 0, UIManager.getColor("Separator.foreground")),
                BorderFactory.createEmptyBorder(4, 12, 5, 12)));
        getContentPane().add(form, BorderLayout.CENTER);
        getContentPane().add(message, BorderLayout.SOUTH);
        getRootPane().setDefaultButton(findAllButton);
        getRootPane().registerKeyboardAction(e -> setVisible(false), KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
                JComponent.WHEN_IN_FOCUSED_WINDOW);
        textChanged();
        pack();
        setResizable(false);
    }

    /** Shows the dialog with the find text selected, ready to type over. */
    void open(String initialText) {
        if (initialText != null && !initialText.isEmpty()) editor().setText(initialText);
        if (!placed) {
            placeNearTopRight();
            placed = true;
        }
        setVisible(true);
        toFront();
        editor().selectAll();
        editor().requestFocusInWindow();
    }

    private JTextField editor() {
        return (JTextField) what.getEditor().getEditorComponent();
    }

    private void textChanged() {
        findAllButton.setEnabled(!editor().getText().isEmpty());
    }

    private void find() {
        String text = editor().getText();
        if (text.isEmpty()) return;
        remember(text);
        try {
            setMessage(findAll.apply(new Query(text, ignoreCase.isSelected(), regex.isSelected())), false);
        } catch (IllegalArgumentException e) {
            setMessage(e.getMessage(), true);
            editor().requestFocusInWindow();
        }
    }

    /** Puts text first in the recent searches. */
    private void remember(String text) {
        for (int i = what.getItemCount() - 1; i >= 0; i--) if (what.getItemAt(i).equals(text)) what.removeItemAt(i);
        what.insertItemAt(text, 0);
        while (what.getItemCount() > HISTORY) what.removeItemAt(what.getItemCount() - 1);
        what.setSelectedIndex(0);
    }

    private void setMessage(String text, boolean error) {
        message.setForeground(error ? ERROR : UIManager.getColor("Label.foreground"));
        message.setText(text == null || text.isEmpty() ? " " : text);
        message.setToolTipText(error ? text : null);
        int width = getWidth();
        pack();
        if (getWidth() < width) setSize(width, getHeight());
    }

    /** Over the upper right of the window, where it hides the least of the explorer. */
    private void placeNearTopRight() {
        Rectangle owner = getOwner().getBounds();
        int x = owner.x + owner.width - getWidth() - 40;
        int y = owner.y + 110;
        setLocation(new Point(Math.max(owner.x, x), y));
        Screens.keepOnScreen(this);
    }
}
