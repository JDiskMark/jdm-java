package org.metricus.jdm.core;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.metricus.jdm.App;
import org.metricus.jdm.model.BenchmarkProfile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

/** Space estimates and the batch space pre-check (#300). No dialogs. */
class DriveCheckerTest {

    private static final long MB = App.MEGABYTE;
    private static final long GB = App.GIGABYTE;

    @Test
    void dataBytes_matchesProfileSizes() {
        // samples x blocks x block size, as listed in #300
        assertEquals(1600 * MB, DriveChecker.dataBytes(BenchmarkProfile.QUICK_TEST));
        assertEquals(25600 * MB, DriveChecker.dataBytes(BenchmarkProfile.MAX_THROUGHPUT));
        assertEquals(20480 * MB, DriveChecker.dataBytes(BenchmarkProfile.MEDIA_PLAYBACK));
        assertEquals(64000 * MB, DriveChecker.dataBytes(BenchmarkProfile.MAX_WRITE_STRESS));
    }

    @Test
    void withMargin_addsTenPercentButAtLeastTenMegabytes() {
        assertEquals(1100 * MB, DriveChecker.withMargin(1000 * MB));
        assertEquals(1 * MB + 10 * MB, DriveChecker.withMargin(1 * MB));
    }

    @Test
    void profilesThatDoNotFit_listsOnlyTheRunsThatAreTooBig() {
        List<BenchmarkProfile> profiles = List.of(BenchmarkProfile.QUICK_TEST,
                BenchmarkProfile.MAX_THROUGHPUT, BenchmarkProfile.LOW_LOAD_RANDOM_T1);

        List<DriveChecker.ProfileNeed> runsThatDoNotFit =
                DriveChecker.profilesThatDoNotFit(profiles, 4 * GB, false);

        assertEquals(1, runsThatDoNotFit.size());
        assertEquals(BenchmarkProfile.MAX_THROUGHPUT, runsThatDoNotFit.get(0).profile());
        assertEquals(DriveChecker.withMargin(25600 * MB), runsThatDoNotFit.get(0).requiredBytes());
    }

    @Test
    void profilesThatDoNotFit_emptyWhenEverythingFits() {
        assertTrue(DriveChecker.profilesThatDoNotFit(
                List.of(BenchmarkProfile.QUICK_TEST, BenchmarkProfile.PHOTO_LIBRARY), 4 * GB, false)
                .isEmpty());
    }

    @Test
    void profilesThatDoNotFit_lockedDataPilesUpRunAfterRun() {
        // two Quick Tests fit one at a time, but not when the first stays locked
        List<BenchmarkProfile> profiles = List.of(BenchmarkProfile.QUICK_TEST, BenchmarkProfile.QUICK_TEST);
        long available = 3 * GB;

        assertTrue(DriveChecker.profilesThatDoNotFit(profiles, available, false).isEmpty());

        List<DriveChecker.ProfileNeed> runsThatDoNotFit =
                DriveChecker.profilesThatDoNotFit(profiles, available, true);
        assertEquals(1, runsThatDoNotFit.size());
        assertEquals(DriveChecker.withMargin(1600 * MB) + 1600 * MB, runsThatDoNotFit.get(0).requiredBytes());
    }

    @Test
    void profilesThatDoNotFit_skippedRunLeavesNothingBehind() {
        // the too-big run in the middle is skipped, so the last run still fits
        List<BenchmarkProfile> profiles = List.of(BenchmarkProfile.QUICK_TEST,
                BenchmarkProfile.MAX_THROUGHPUT, BenchmarkProfile.PHOTO_LIBRARY);

        List<DriveChecker.ProfileNeed> runsThatDoNotFit =
                DriveChecker.profilesThatDoNotFit(profiles, 3 * GB, true);

        assertEquals(List.of(BenchmarkProfile.MAX_THROUGHPUT),
                runsThatDoNotFit.stream().map(DriveChecker.ProfileNeed::profile).toList());
    }

    @Test
    void reclaimableBytes_countsOldTestDataOnlyWhenTheRunDeletesIt(@TempDir Path location) throws IOException {
        Path dataDir = Files.createDirectories(location.resolve(App.DATADIRNAME));
        Files.write(dataDir.resolve("testdata.jdm"), new byte[64 * 1024]);
        File loc = location.toFile();

        assertEquals(64 * 1024, DriveChecker.reclaimableBytes(loc, true));
        assertEquals(0, DriveChecker.reclaimableBytes(loc, false));
    }

    @Test
    void checkBatchSpace_noShortfallWhenSmallRunsFit(@TempDir Path location) {
        // Random 4K (T1) writes ~38 MB, which fits on any test machine
        List<DriveChecker.SpaceShortfall> shortfalls = DriveChecker.checkBatchSpace(
                List.of(location.toFile()), List.of(BenchmarkProfile.LOW_LOAD_RANDOM_T1), d -> false);
        assertTrue(shortfalls.isEmpty());
    }

    @Test
    void usesDirectIo_matchesDefaultProfiles() {
        assertTrue(DriveChecker.usesDirectIo(BenchmarkProfile.QUICK_TEST));
    }
}
