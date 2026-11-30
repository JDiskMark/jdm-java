package org.metricus.jdm.ui;

import java.io.File;
import java.io.IOException;
import java.util.logging.Level;
import java.util.logging.Logger;
import javax.swing.JFileChooser;
import javax.swing.JOptionPane;
import javax.swing.filechooser.FileNameExtensionFilter;
import org.metricus.jdm.util.Exporter;
import org.metricus.jdm.util.Exporter.ExportFormat;
import org.metricus.jdm.model.Benchmark;
import org.metricus.jdm.os.UtilOs;

/**
 * GUI export flow: save file chooser, error dialogs and the "Export Complete"
 * prompt. Writing is done by {@link Exporter}. Must be called on the EDT.
 */
public final class ExportDialogs {

    private static final Logger LOG = Logger.getLogger(ExportDialogs.class.getName());

    private ExportDialogs() {}

    /**
     * Asks for a destination file and exports the benchmark in the given format.
     * @param benchmark the benchmark to export, or {@code null} to show an error
     * @param format the export format
     */
    public static void exportBenchmark(Benchmark benchmark, ExportFormat format) {

        if (benchmark == null) {
            JOptionPane.showMessageDialog(Gui.mainFrame, 
                    "No benchmark data available to export.", 
                    "Export Error", JOptionPane.ERROR_MESSAGE);
            return;
        }

        String ext = format.getExtension();
        JFileChooser fileChooser = new JFileChooser(Exporter.defaultExportDir());
        fileChooser.setDialogTitle("Export Benchmark");
        fileChooser.setSelectedFile(new File(Exporter.defaultFileName(benchmark, format)));

        FileNameExtensionFilter filter = 
                new FileNameExtensionFilter(format.name() + " Benchmark Files (*." + ext + ")", ext);
        fileChooser.setFileFilter(filter);
        fileChooser.setAcceptAllFileFilterUsed(false); // Force format

        if (fileChooser.showSaveDialog(Gui.mainFrame) != JFileChooser.APPROVE_OPTION) {
            return;
        }

        File fileToSave = Exporter.withExtension(fileChooser.getSelectedFile(), format);
        try {
            Exporter.writeBenchmark(benchmark, fileToSave, format);
            offerOpenFolder(fileToSave);
        } catch (IOException e) {
            LOG.log(Level.SEVERE, "error while writing export file", e);
            JOptionPane.showMessageDialog(Gui.mainFrame, 
                    "error while writing " + fileToSave.getAbsolutePath() + ". " + e.getMessage(), 
                    "Export IO Error", JOptionPane.ERROR_MESSAGE);
        }
    }

    /**
     * Tells the user the export succeeded and offers to show the file in the
     * native file manager.
     * @param fileSaved the exported file
     */
    public static void offerOpenFolder(File fileSaved) {
        Object[] options = {"Open Folder", "Done"};
        int selection = JOptionPane.showOptionDialog(
            Gui.mainFrame,
            "Benchmark exported successfully to:\n" + fileSaved.getName(),
            "Export Complete",
            JOptionPane.YES_NO_OPTION,
            JOptionPane.INFORMATION_MESSAGE,
            null,
            options,
            options[1]
        );

        if (selection == JOptionPane.YES_OPTION) {
            try {
                UtilOs.revealInFileManager(fileSaved);
            } catch (IOException ex) {
                LOG.log(Level.SEVERE, "Could not open folder", ex);
            }
        }
    }
}
