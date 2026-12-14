package org.metricus.jdm.os;

import java.util.ArrayList;
import java.util.List;

import org.metricus.jdm.App;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Unit tests for SleepInhibitor reference counting and the disabled path. */
class SleepInhibitorTest {

    private final boolean savedPreventSleep = App.preventSleep;
    // closed after each test so a failed assertion cannot leak holders or the OS inhibitor
    private final List<SleepInhibitor> acquired = new ArrayList<>();

    @AfterEach
    void restore() {
        acquired.forEach(SleepInhibitor::close);
        App.preventSleep = savedPreventSleep;
    }

    private SleepInhibitor acquire() {
        SleepInhibitor handle = SleepInhibitor.acquire();
        acquired.add(handle);
        return handle;
    }

    @Test
    void disabled_returnsInertHandle() {
        App.preventSleep = false;
        try (SleepInhibitor ignored = acquire()) {
            assertEquals(0, SleepInhibitor.holders());
        }
        assertEquals(0, SleepInhibitor.holders());
    }

    @Test
    void enabled_countsHoldersAndReleasesOnLastClose() {
        // exercises the real platform path; unsupported environments fall back to a no-op
        App.preventSleep = true;
        SleepInhibitor first = acquire();
        SleepInhibitor second = acquire();
        assertEquals(2, SleepInhibitor.holders());
        first.close();
        assertEquals(1, SleepInhibitor.holders());
        second.close();
        assertEquals(0, SleepInhibitor.holders());
    }

    @Test
    void close_isIdempotent() {
        App.preventSleep = true;
        SleepInhibitor handle = acquire();
        handle.close();
        handle.close();
        assertEquals(0, SleepInhibitor.holders());
    }
}
