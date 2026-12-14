package org.metricus.jdm.model;

import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Unit tests for BenchmarkSuite (#299). */
class BenchmarkSuiteTest {

    @Test
    void houseParty_containsEveryDefaultProfile() {
        assertEquals(List.of(BenchmarkProfile.getDefaults()),
                BenchmarkSuite.HOUSE_PARTY_PROTOCOL.getProfiles());
    }

    @Test
    void custom_hasNoProfiles() {
        assertTrue(BenchmarkSuite.CUSTOM.getProfiles().isEmpty());
    }

    @Test
    void match_findsSuiteRegardlessOfOrder() {
        List<BenchmarkProfile> reversed = new java.util.ArrayList<>(BenchmarkSuite.CONTENT_CREATOR.getProfiles());
        java.util.Collections.reverse(reversed);
        assertEquals(BenchmarkSuite.CONTENT_CREATOR, BenchmarkSuite.match(reversed));
        assertEquals(BenchmarkSuite.BASELINE, BenchmarkSuite.match(BenchmarkSuite.BASELINE.getProfiles()));
    }

    @Test
    void usbSuites_excludeLargeWriteAndT32Profiles() {
        for (BenchmarkSuite s : List.of(BenchmarkSuite.FLASH_DRIVE, BenchmarkSuite.PORTABLE_SSD)) {
            List<BenchmarkProfile> p = s.getProfiles();
            assertFalse(p.contains(BenchmarkProfile.MAX_THROUGHPUT), s.getName());
            assertFalse(p.contains(BenchmarkProfile.MAX_WRITE_STRESS), s.getName());
            assertFalse(p.contains(BenchmarkProfile.VIDEO_EXPORTING), s.getName());
            assertFalse(p.contains(BenchmarkProfile.HIGH_LOAD_RANDOM_T32), s.getName());
        }
    }

    @Test
    void flashDrive_excludesLargeReadPrepProfiles() {
        List<BenchmarkProfile> p = BenchmarkSuite.FLASH_DRIVE.getProfiles();
        assertEquals(List.of(BenchmarkProfile.QUICK_TEST, BenchmarkProfile.LOW_LOAD_RANDOM_T1), p);
    }

    @Test
    void namedSuites_haveDistinctProfileSets() {
        // match() returns the first suite with an equal set, so duplicates would hide a suite
        for (BenchmarkSuite s : BenchmarkSuite.values()) {
            if (s == BenchmarkSuite.CUSTOM) continue;
            assertEquals(s, BenchmarkSuite.match(s.getProfiles()));
        }
    }

    @Test
    void match_returnsCustomForPartialOrEmptySelection() {
        assertEquals(BenchmarkSuite.CUSTOM, BenchmarkSuite.match(List.of(BenchmarkProfile.QUICK_TEST)));
        assertEquals(BenchmarkSuite.CUSTOM, BenchmarkSuite.match(List.of()));
    }
}
