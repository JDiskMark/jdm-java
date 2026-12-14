package org.metricus.jdm.os;

import org.metricus.jdm.App;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Unit tests for SleepInhibitor reference counting and the disabled path. */
class SleepInhibitorTest {

    private final boolean savedPreventSleep = App.preventSleep;

    @AfterEach
    void restore() {
        App.preventSleep = savedPreventSleep;
    }

    @Test
    void disabled_returnsInertHandle() {
        App.preventSleep = false;
        try (SleepInhibitor ignored = SleepInhibitor.acquire()) {
            assertEquals(0, SleepInhibitor.holders());
        }
        assertEquals(0, SleepInhibitor.holders());
    }

    @Test
    void enabled_countsHoldersAndReleasesOnLastClose() {
        // exercises the real platform path; unsupported environments fall back to a no-op
        App.preventSleep = true;
        SleepInhibitor first = SleepInhibitor.acquire();
        SleepInhibitor second = SleepInhibitor.acquire();
        assertEquals(2, SleepInhibitor.holders());
        first.close();
        assertEquals(1, SleepInhibitor.holders());
        second.close();
        assertEquals(0, SleepInhibitor.holders());
    }

    @Test
    void close_isIdempotent() {
        App.preventSleep = true;
        SleepInhibitor handle = SleepInhibitor.acquire();
        handle.close();
        handle.close();
        assertEquals(0, SleepInhibitor.holders());
    }
}
