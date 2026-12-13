package org.metricus.jdm.ui;

import java.io.File;
import javax.swing.JOptionPane;

import org.metricus.jdm.App;
import org.metricus.jdm.core.DriveChecker;
import org.metricus.jdm.util.LockedTestData;

import static org.metricus.jdm.core.DriveChecker.formatBytes;

/**
 * Dialogs for failed {@link DriveChecker} checks. Must be called on the EDT.
 */
public final class DriveCheckDialogs {

    private DriveCheckDialogs() {}

    /**
     * Shows the dialog for a failed check; does nothing if the check passed.
     * @param result the check result
     */
    public static void show(DriveChecker.Result result) {
        if (result.ok()) return;
        switch (result.problem()) {
            case NO_LOCATION ->
                    JOptionPane.showMessageDialog(Gui.mainFrame, result.message(),
                            "Target location access error", JOptionPane.ERROR_MESSAGE);
            case NO_ACCESS ->
                    JOptionPane.showMessageDialog(Gui.mainFrame, result.message(),
                            "Permissions Do Not Allow Benchmarking", JOptionPane.ERROR_MESSAGE);
            case INSUFFICIENT_SPACE ->
                    JOptionPane.showMessageDialog(Gui.mainFrame, result.message(),
                            "Insufficient disk space", JOptionPane.WARNING_MESSAGE);
            case SPACE_HELD_BY_LOCKED_DATA ->
                    offerRestartForLockedData(result.location(),
                            formatBytes(result.requiredBytes()),
                            formatBytes(result.availableBytes()));
            case FILE_TOO_LARGE ->
                    JOptionPane.showMessageDialog(Gui.mainFrame, result.message(),
                            "File size limit", JOptionPane.WARNING_MESSAGE);
        }
    }

    /**
     * Offers to restart JDiskMark when a drive is out of space only because of
     * Direct I/O test data Java keeps locked until exit (#268). Must be called
     * on the EDT while no benchmark is running.
     */
    public static void offerRestartForLockedData(File location, String required, String available) {
        String message = """
                There isn't enough free space on %s for this benchmark.
                    Required : %s
                    Available: %s
                    Locked   : %s of earlier Direct I/O test data

                Because of a bug in Java (JDK), Direct I/O test files on FAT32 and
                exFAT drives stay locked until JDiskMark closes, so their space
                can't be freed while it is running.
                Details: https://github.com/JDiskMark/jdm-java/issues/260

                Restart JDiskMark to remove the locked test data and free the space.
                Your settings and saved results are kept.
                """.formatted(location, required, available, LockedTestData.describe(location));
        Object[] options = { "Restart JDiskMark", "Cancel" };
        int result = JOptionPane.showOptionDialog(Gui.mainFrame, message, "Locked Test Data Is Using Space",
                JOptionPane.DEFAULT_OPTION, JOptionPane.WARNING_MESSAGE, null, options, options[0]);
        if (result == 0) {
            App.restart();
        }
    }
}
