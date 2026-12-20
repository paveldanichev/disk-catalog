package com.pd.diskcatalog.ui;

import com.pd.diskcatalog.core.FolderToCsv;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.JScrollPane;
import javax.swing.JTextPane;
import javax.swing.KeyStroke;
import javax.swing.SwingWorker;
import javax.swing.Timer;
import javax.swing.text.BadLocationException;
import javax.swing.text.Element;
import javax.swing.text.SimpleAttributeSet;
import javax.swing.text.StyleConstants;
import javax.swing.text.StyledDocument;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.Window;
import java.awt.event.KeyEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Consumer;

/**
 * Runs a {@link CatalogJob} with {@link FolderToCsv} on a background thread and shows its
 * progress and console output. The listener only stores the latest numbers; a timer shows them
 * ten times a second, so even millions of tiny files do not flood the event thread.
 */
final class CatalogProgressDialog extends JDialog {

    private static final int MAX_LOG_LINES = 5000;
    private static final Color ERROR_COLOR = new Color(0xB00020);

    private final CatalogJob job;
    private final Consumer<Path> openCatalog;

    private final JLabel phaseLabel = new JLabel("Starting…");
    private final JProgressBar progressBar = new JProgressBar(0, 1000);
    private final JLabel countLabel = new JLabel(" ");
    private final JLabel fileLabel = new JLabel(" ");
    private final JLabel timeLabel = new JLabel(" ");
    private final JTextPane log = new JTextPane();
    /** Cancel while running, Close once finished: the way out stays at the same place. */
    private final JButton cancelButton = new JButton("Cancel");
    private final JButton openButton = new JButton("Open Catalog");

    private final ConcurrentLinkedQueue<LogLine> pendingLog = new ConcurrentLinkedQueue<>();
    private final ProgressListener listener = new ProgressListener();
    private final Timer timer;
    private final long startNanos = System.nanoTime();
    private volatile String lastDoneLine;
    private final List<String> errorLines = new ArrayList<>();
    private int logLines;
    private boolean finished;

    private record LogLine(String text, boolean error) {
    }

    /** What FolderToCsv last reported; written on the worker thread, read by the timer. */
    private static final class ProgressListener implements FolderToCsv.Listener {
        volatile boolean cancelled;
        volatile boolean started;
        volatile int scanned;
        volatile String scanFolder = "";
        volatile int total;
        volatile int number;
        volatile long bytesDone;
        volatile long bytesTotal;
        volatile String path = "";
        volatile long fileDone;
        volatile long fileSize;
        volatile boolean hashingFile;

        @Override
        public void scanning(int filesFound, String folder) {
            scanned = filesFound;
            scanFolder = folder;
        }

        @Override
        public void started(int files, long bytesToProcess) {
            total = files;
            bytesTotal = bytesToProcess;
            started = true;
        }

        @Override
        public void hashing(int number, int total, long bytesDone, long bytesTotal, String path,
                            long fileBytesDone, long fileSize) {
            this.number = number - 1; // still working on it
            this.bytesDone = bytesDone;
            this.path = path;
            this.fileDone = fileBytesDone;
            this.fileSize = fileSize;
            this.hashingFile = true;
        }

        @Override
        public void fileDone(int number, int total, long bytesDone, long bytesTotal, String path) {
            this.number = number;
            this.bytesDone = bytesDone;
            this.path = path;
            this.hashingFile = false;
        }

        @Override
        public boolean isCancelled() {
            return cancelled;
        }
    }

    /** Splits what FolderToCsv prints into lines for the log. */
    private final class LineStream extends OutputStream {
        private final ByteArrayOutputStream line = new ByteArrayOutputStream();
        private final boolean error;

        LineStream(boolean error) {
            this.error = error;
        }

        @Override
        public synchronized void write(int b) {
            if (b == '\n') {
                flushLine();
            } else {
                line.write(b);
            }
        }

        @Override
        public synchronized void write(byte[] b, int off, int len) {
            for (int i = off; i < off + len; i++) write(b[i]);
        }

        @Override
        public synchronized void close() {
            if (line.size() > 0) flushLine();
        }

        private void flushLine() {
            String text = line.toString(StandardCharsets.UTF_8);
            line.reset();
            if (text.endsWith("\r")) text = text.substring(0, text.length() - 1);
            if (!error && text.startsWith("Done.")) lastDoneLine = text;
            pendingLog.add(new LogLine(text, error));
        }
    }

    private CatalogProgressDialog(Window owner, CatalogJob job, Consumer<Path> openCatalog) {
        super(owner, "Creating Catalog — " + job.mode().label, ModalityType.APPLICATION_MODAL);
        this.job = job;
        this.openCatalog = openCatalog;
        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);

        JPanel top = new JPanel(new GridBagLayout());
        top.setBorder(BorderFactory.createEmptyBorder(12, 12, 6, 12));
        GridBagConstraints c = new GridBagConstraints();
        c.gridx = 0;
        c.gridy = GridBagConstraints.RELATIVE;
        c.anchor = GridBagConstraints.WEST;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.weightx = 1;
        c.insets = new Insets(2, 0, 2, 0);
        top.add(new JLabel("<html><b>Folder:</b> " + escape(job.root().toString()) + "</html>"), c);
        top.add(new JLabel("<html><b>Catalog:</b> " + escape(job.csv().toString()) + "</html>"), c);
        c.insets = new Insets(10, 0, 2, 0);
        phaseLabel.setFont(phaseLabel.getFont().deriveFont(Font.BOLD));
        top.add(phaseLabel, c);
        c.insets = new Insets(2, 0, 2, 0);
        progressBar.setStringPainted(true);
        progressBar.setPreferredSize(new Dimension(560, 22));
        top.add(progressBar, c);
        top.add(countLabel, c);
        top.add(fileLabel, c);
        top.add(timeLabel, c);

        log.setEditable(false);
        log.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        JScrollPane logScroll = new JScrollPane(log);
        logScroll.setBorder(BorderFactory.createTitledBorder("Output"));
        logScroll.setPreferredSize(new Dimension(760, 280));
        JPanel center = new JPanel(new BorderLayout());
        center.setBorder(BorderFactory.createEmptyBorder(0, 12, 0, 12));
        center.add(logScroll);

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        buttons.setBorder(BorderFactory.createEmptyBorder(4, 8, 8, 8));
        openButton.setVisible(false);
        buttons.add(openButton);
        buttons.add(cancelButton);
        cancelButton.addActionListener(e -> {
            if (finished) dispose();
            else askCancel();
        });
        openButton.addActionListener(e -> {
            dispose();
            openCatalog.accept(job.csv());
        });
        getRootPane().registerKeyboardAction(e -> cancelButton.doClick(),
                KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                if (finished) dispose();
                else askCancel();
            }
        });

        getContentPane().add(top, BorderLayout.NORTH);
        getContentPane().add(center, BorderLayout.CENTER);
        getContentPane().add(buttons, BorderLayout.SOUTH);
        pack();
        Screens.placeRelativeTo(this, owner);

        timer = new Timer(100, e -> refresh());
    }

    /** Runs the job, showing this modal dialog until the user closes it. */
    static void run(Window owner, CatalogJob job, Consumer<Path> openCatalog) {
        CatalogProgressDialog d = new CatalogProgressDialog(owner, job, openCatalog);
        d.start();
        d.setVisible(true);
    }

    private void start() {
        timer.start();
        new SwingWorker<Integer, Void>() {
            @Override
            protected Integer doInBackground() {
                LineStream outStream = new LineStream(false);
                LineStream errStream = new LineStream(true);
                try (PrintStream out = new PrintStream(outStream, true, StandardCharsets.UTF_8);
                     PrintStream err = new PrintStream(errStream, true, StandardCharsets.UTF_8)) {
                    return FolderToCsv.run(job.args(), out, err, FolderToCsv.defaultProgressIntervalNanos(),
                            listener);
                } catch (RuntimeException e) {
                    pendingLog.add(new LogLine("Unexpected error: " + e, true));
                    return 1;
                }
            }

            @Override
            protected void done() {
                int code;
                try {
                    code = get();
                } catch (Exception e) {
                    pendingLog.add(new LogLine("Unexpected error: " + e, true));
                    code = 1;
                }
                finish(code);
            }
        }.execute();
    }

    private void askCancel() {
        if (finished || listener.cancelled) return;
        String what = switch (job.mode()) {
            case RETRY -> "The catalog CSV will be left as it was.";
            case CONTINUE -> "Run Continue again later to pick up where it stopped.";
            default -> "The CSV keeps the rows written so far; run Continue later to complete it.";
        };
        int answer = JOptionPane.showConfirmDialog(this, "Stop creating the catalog?\n" + what, "Cancel",
                JOptionPane.YES_NO_OPTION, JOptionPane.QUESTION_MESSAGE);
        // The run may have ended while the question was open: then there is nothing left to stop.
        if (answer == JOptionPane.YES_OPTION && !finished) {
            listener.cancelled = true;
            cancelButton.setEnabled(false);
            phaseLabel.setText("Cancelling…");
        }
    }

    /** Shows the latest progress and the pending log lines. */
    private void refresh() {
        drainLog();
        if (finished) return;
        ProgressListener l = listener;
        Duration elapsed = Duration.ofNanos(System.nanoTime() - startNanos);
        if (!l.started) {
            if (!l.cancelled) phaseLabel.setText("Scanning folders…");
            progressBar.setIndeterminate(true);
            progressBar.setString(Formats.plural(l.scanned, "file", "files") + " found");
            countLabel.setText(" ");
            fileLabel.setText(l.scanFolder.isEmpty() ? " " : "In: " + l.scanFolder);
            timeLabel.setText("Elapsed: " + Formats.duration(elapsed));
            return;
        }
        progressBar.setIndeterminate(false);
        if (!l.cancelled) {
            phaseLabel.setText(job.mode() == CatalogJob.Mode.NO_HASH ? "Listing files…"
                    : job.mode() == CatalogJob.Mode.RETRY ? "Retrying rows with missing data…" : "Hashing files…");
        }
        int total = l.total;
        double fraction;
        String counts = Formats.count(l.number) + " / " + Formats.plural(total, "file", "files");
        if (l.bytesTotal > 0) {
            // Hashing: the time goes by the bytes read.
            fraction = Math.min(1.0, (double) l.bytesDone / l.bytesTotal);
            counts += "   •   " + Formats.size(l.bytesDone) + " of " + Formats.size(l.bytesTotal);
        } else {
            // No bytes to read (--nohash, retry, nothing left to hash): the time goes by the files.
            fraction = total == 0 ? 1.0 : Math.min(1.0, (double) l.number / total);
        }
        progressBar.setValue((int) Math.round(fraction * 1000));
        progressBar.setString(String.format(java.util.Locale.ROOT, "%.1f%%", fraction * 100));
        countLabel.setText(counts);
        String file = l.path.isEmpty() ? " " : l.path;
        if (l.hashingFile && l.fileSize > 0) {
            file += "  (" + Formats.size(l.fileDone) + " of " + Formats.size(l.fileSize) + ")";
        }
        fileLabel.setText(file);
        String time = "Elapsed: " + Formats.duration(elapsed);
        if (fraction > 0.01 && fraction < 1 && elapsed.toSeconds() >= 5) {
            long remaining = (long) (elapsed.toNanos() * (1 - fraction) / fraction);
            time += "   •   Remaining: about " + Formats.duration(Duration.ofNanos(remaining));
        }
        timeLabel.setText(time);
    }

    private void drainLog() {
        if (pendingLog.isEmpty()) return;
        ArrayDeque<LogLine> batch = new ArrayDeque<>();
        for (LogLine line; (line = pendingLog.poll()) != null; ) {
            batch.add(line);
            if (line.error()) errorLines.add(line.text());
            if (batch.size() > MAX_LOG_LINES) batch.removeFirst();
        }
        StyledDocument doc = log.getStyledDocument();
        SimpleAttributeSet normal = new SimpleAttributeSet();
        SimpleAttributeSet error = new SimpleAttributeSet();
        StyleConstants.setForeground(error, ERROR_COLOR);
        try {
            // Consecutive lines of the same kind are inserted at once: much faster than line by line.
            StringBuilder run = new StringBuilder();
            boolean runError = false;
            for (LogLine line : batch) {
                if (!run.isEmpty() && line.error() != runError) {
                    doc.insertString(doc.getLength(), run.toString(), runError ? error : normal);
                    run.setLength(0);
                }
                runError = line.error();
                run.append(line.text()).append('\n');
            }
            if (!run.isEmpty()) doc.insertString(doc.getLength(), run.toString(), runError ? error : normal);
            logLines += batch.size();
            if (logLines > MAX_LOG_LINES) {
                Element root = doc.getDefaultRootElement();
                int drop = Math.min(logLines - MAX_LOG_LINES, root.getElementCount() - 1);
                if (drop > 0) {
                    doc.remove(0, root.getElement(drop - 1).getEndOffset());
                    logLines -= drop;
                }
            }
        } catch (BadLocationException ignored) {
            // cannot happen: offsets come from the document
        }
        log.setCaretPosition(doc.getLength());
    }

    private void finish(int code) {
        drainLog();
        timer.stop();
        finished = true;
        Duration elapsed = Duration.ofNanos(System.nanoTime() - startNanos);
        progressBar.setIndeterminate(false);
        String detail = lastDoneLine != null ? lastDoneLine.substring("Done. ".length()) : "";
        switch (code) {
            case 0 -> {
                phaseLabel.setText("Catalog created.");
                phaseLabel.setForeground(Icons.ADDED);
                progressBar.setValue(1000);
                progressBar.setString("100%");
            }
            case 1 -> {
                phaseLabel.setText("Finished, but some files or folders could not be read.");
                phaseLabel.setForeground(Icons.MODIFIED);
                progressBar.setValue(1000);
                progressBar.setString("100%");
                detail += (detail.isEmpty() ? "" : "  ") + "Rows without data can be completed later with Retry.";
            }
            case FolderToCsv.CANCELLED -> {
                phaseLabel.setText("Cancelled.");
                phaseLabel.setForeground(Icons.MODIFIED);
                detail = switch (job.mode()) {
                    case RETRY -> "The catalog CSV was left as it was.";
                    case CONTINUE -> "Run Continue again to pick up where it stopped.";
                    default -> "The CSV holds the rows written so far; run Continue to complete it.";
                };
            }
            default -> {
                phaseLabel.setText("Could not start.");
                phaseLabel.setForeground(Icons.REMOVED);
                detail = errorLines.isEmpty() ? "" : errorLines.get(0);
            }
        }
        countLabel.setText(detail.isEmpty() ? " " : detail);
        fileLabel.setText(" ");
        timeLabel.setText("Elapsed: " + Formats.duration(elapsed));
        cancelButton.setText("Close");
        cancelButton.setToolTipText("Close this window");
        cancelButton.setEnabled(true); // it was disabled while cancelling
        boolean canOpen = code != 2 && Files.isRegularFile(job.csv());
        openButton.setVisible(canOpen);
        openButton.setToolTipText("Close this window and open the catalog in the explorer");
        getRootPane().setDefaultButton(canOpen ? openButton : cancelButton);
        (canOpen ? openButton : cancelButton).requestFocusInWindow();
    }

    private static String escape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
