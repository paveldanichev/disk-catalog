package com.pd.diskcatalog;

import com.pd.diskcatalog.core.FolderToCsv;
import com.pd.diskcatalog.ui.MainFrame;

import javax.swing.SwingUtilities;
import javax.swing.UIManager;

/**
 * Starts Disk Catalog. Without arguments the GUI opens; with arguments the program is the
 * {@link FolderToCsv} command-line tool:
 * <pre>
 *   java -jar disk-catalog-1.0.jar                                      (GUI)
 *   java -jar disk-catalog-1.0.jar [-c|--continue] [-r|--retry] [--nohash] &lt;rootFolder&gt; &lt;outputCsv&gt;
 * </pre>
 */
public final class DiskCatalogApp {

    private DiskCatalogApp() {
    }

    public static void main(String[] args) {
        if (args.length > 0) {
            FolderToCsv.main(args);
            return;
        }
        SwingUtilities.invokeLater(() -> {
            try {
                UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
            } catch (ReflectiveOperationException | javax.swing.UnsupportedLookAndFeelException e) {
                // keep the default look and feel
            }
            new MainFrame().setVisible(true);
        });
    }
}
