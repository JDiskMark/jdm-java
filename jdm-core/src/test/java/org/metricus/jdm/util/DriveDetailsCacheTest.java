package org.metricus.jdm.util;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Interface column text in the drive UI (#331). */
class DriveDetailsCacheTest {

    private static DriveDetailsCache.Details details(String busType, String version) {
        return new DriveDetailsCache.Details("Model", busType, version, "NTFS", "512 B", "C");
    }

    @Test
    void busDisplay_appendsTheNegotiatedLink() {
        assertEquals("NVMe PCIe 4.0 x4", details("NVMe", "PCIe 4.0 x4").busDisplay());
        assertEquals("USB 3.2 Gen 2", details("USB", "3.2 Gen 2").busDisplay());
    }

    @Test
    void busDisplay_doesNotRepeatTheBusName() {
        assertEquals("SATA 6Gb/s", details("SATA", "SATA 6Gb/s").busDisplay());
        assertEquals("SATA 3Gb/s", details("sata", "SATA 3Gb/s").busDisplay());
    }

    @Test
    void busDisplay_withoutVersionShowsTheBusOnly() {
        assertEquals("NVMe", details("NVMe", null).busDisplay());
        assertNull(details(null, null).busDisplay());
    }
}
