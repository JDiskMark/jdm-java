package org.metricus.jdm.ui;

import java.io.File;
import java.util.List;
import java.util.stream.Collectors;
import javax.swing.BorderFactory;
import javax.swing.JOptionPane;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.UIManager;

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
     * Warns before a batch starts that some runs won't have enough space and
     * will be skipped (#300). Shows nothing when every run fits.
     *
     * @param shortfalls drives with runs that won't fit, from
     *                   {@link DriveChecker#checkBatchSpace}
     * @param totalRuns  the number of runs in the batch
     * @return true to start the batch, false to go back
     */
    public static boolean confirmBatchSpace(List<DriveChecker.SpaceShortfall> shortfalls, int totalRuns) {
        if (shortfalls.isEmpty()) return true;
        int skipped = shortfalls.stream().mapToInt(s -> s.profiles().size()).sum();
        App.warn("Not enough disk space for " + skipped + " of " + totalRuns + " batch runs: "
                + shortfalls.stream()
                        .map(s -> s.location().getAbsolutePath() + " (" + s.profiles().stream()
                                .map(n -> n.profile().getName())
                                .collect(Collectors.joining(", ")) + ")")
                        .collect(Collectors.joining("; ")));

        String details = batchSpaceDetails(shortfalls);
        if (skipped >= totalRuns) {
            JOptionPane.showMessageDialog(Gui.mainFrame,
                    batchSpaceMessage("None of the selected runs have enough disk space:", details),
                    "Not Enough Disk Space", JOptionPane.WARNING_MESSAGE);
            return false;
        }
        Object[] options = { "Start Anyway", "Cancel" };
        int choice = JOptionPane.showOptionDialog(Gui.mainFrame,
                batchSpaceMessage(skipped + " of " + totalRuns
                        + " runs don't have enough disk space and will be skipped:", details),
                "Not Enough Disk Space", JOptionPane.DEFAULT_OPTION, JOptionPane.WARNING_MESSAGE,
                null, options, options[1]);
        return choice == 0;
    }

    private static final String BATCH_SPACE_ADVICE = """
            Free up space, deselect these profiles, or use the Flash Drive or
            Portable SSD suite. Sizes include a 10% safety margin.""";

    // longer lists scroll, so the dialog and its buttons stay on screen
    private static final int MAX_DETAIL_ROWS = 15;

    /** Dialog content: a heading, the per-drive details, then the advice. */
    private static Object[] batchSpaceMessage(String heading, String details) {
        JTextArea text = new JTextArea(details.stripTrailing());
        text.setEditable(false);
        text.setOpaque(false);
        text.setFont(UIManager.getFont("Label.font"));
        int rows = (int) details.lines().count();
        text.setRows(Math.min(rows, MAX_DETAIL_ROWS));
        JScrollPane scroll = new JScrollPane(text);
        scroll.setOpaque(false);
        scroll.getViewport().setOpaque(false);
        if (rows <= MAX_DETAIL_ROWS) {
            scroll.setBorder(BorderFactory.createEmptyBorder());
        }
        return new Object[] { heading, scroll, BATCH_SPACE_ADVICE };
    }

    /** One block per drive: available space, the runs that won't fit, locked data. */
    static String batchSpaceDetails(List<DriveChecker.SpaceShortfall> shortfalls) {
        StringBuilder sb = new StringBuilder();
        for (DriveChecker.SpaceShortfall s : shortfalls) {
            sb.append(s.location().getAbsolutePath())
              .append("  (").append(formatBytes(s.availableBytes())).append(" available)\n");
            for (DriveChecker.ProfileNeed need : s.profiles()) {
                sb.append("    ").append(need.profile().getName())
                  .append(" needs ").append(formatBytes(need.requiredBytes())).append('\n');
            }
            if (s.lockedBytes() > 0) {
                sb.append("    Restarting JDiskMark frees ").append(formatBytes(s.lockedBytes()))
                  .append(" of locked Direct I/O test data\n");
            }
        }
        return sb.toString();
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
