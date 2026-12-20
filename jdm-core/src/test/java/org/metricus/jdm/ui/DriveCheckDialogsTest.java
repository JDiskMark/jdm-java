package org.metricus.jdm.ui;

import java.io.File;
import java.util.List;

import org.metricus.jdm.App;
import org.metricus.jdm.core.DriveChecker;
import org.metricus.jdm.model.BenchmarkProfile;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.metricus.jdm.core.DriveChecker.formatBytes;

/** Text of the batch space warning (#300). Headless-safe, shows no dialog. */
class DriveCheckDialogsTest {

    @Test
    void batchSpaceDetails_listsDriveRunsAndLockedData() {
        File drive = new File("E:\\");
        DriveChecker.SpaceShortfall shortfall = new DriveChecker.SpaceShortfall(drive, drive,
                14 * App.GIGABYTE, 2 * App.GIGABYTE,
                List.of(new DriveChecker.ProfileNeed(BenchmarkProfile.MAX_THROUGHPUT, 28 * App.GIGABYTE)));

        String text = DriveCheckDialogs.batchSpaceDetails(List.of(shortfall));

        // formatBytes follows the default locale (14,0 GB in German), so build the expected text with it
        assertTrue(text.contains(drive.getAbsolutePath() + "  (" + formatBytes(14 * App.GIGABYTE) + " available)"), text);
        assertTrue(text.contains("Max Throughput needs " + formatBytes(28 * App.GIGABYTE)), text);
        assertTrue(text.contains("Restarting JDiskMark frees " + formatBytes(2 * App.GIGABYTE)), text);
    }

    @Test
    void batchSpaceDetails_omitsLockedLineWhenNothingIsLocked() {
        File drive = new File("E:\\");
        DriveChecker.SpaceShortfall shortfall = new DriveChecker.SpaceShortfall(drive, drive,
                App.GIGABYTE, 0,
                List.of(new DriveChecker.ProfileNeed(BenchmarkProfile.QUICK_TEST, 2 * App.GIGABYTE)));

        assertFalse(DriveCheckDialogs.batchSpaceDetails(List.of(shortfall)).contains("Restarting"));
    }

    @Test
    void confirmBatchSpace_startsWithoutAskingWhenEverythingFits() {
        assertTrue(DriveCheckDialogs.confirmBatchSpace(List.of(), 4));
    }
}
