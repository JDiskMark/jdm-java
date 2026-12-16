package org.metricus.jdm.ui;

import java.time.LocalDateTime;
import java.util.List;

import org.metricus.jdm.model.Benchmark;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Unit tests for portal sync state (#303). Headless-safe, no network or database. */
class SyncStatusRendererTest {

    private static final String TEST_HOST = "test.jdiskmark.net";
    private static final String PROD_HOST = "www.jdiskmark.net";

    private static Benchmark uploadedTo(String host) {
        Benchmark b = new Benchmark();
        b.setUploaded(host, LocalDateTime.now());
        return b;
    }

    @Test
    void benchmark_isLocalUntilUploadedToActiveHost() {
        Benchmark local = new Benchmark();
        assertFalse(local.isUploadedTo(TEST_HOST));
        assertEquals(SyncStatusIcon.State.LOCAL, SyncStatusRenderer.stateOf(local, TEST_HOST));

        Benchmark uploaded = uploadedTo(TEST_HOST);
        assertTrue(uploaded.isUploadedTo("TEST.jdiskmark.net"));
        assertEquals(SyncStatusIcon.State.SYNCED, SyncStatusRenderer.stateOf(uploaded, TEST_HOST));
        // uploaded to another host only counts as local for the active one
        assertEquals(SyncStatusIcon.State.LOCAL, SyncStatusRenderer.stateOf(uploaded, PROD_HOST));
    }

    @Test
    void batch_isSyncedPartialOrLocal() {
        assertEquals(SyncStatusIcon.State.SYNCED, SyncStatusRenderer.stateOf(
                List.of(uploadedTo(TEST_HOST), uploadedTo(TEST_HOST)), TEST_HOST));
        assertEquals(SyncStatusIcon.State.PARTIAL, SyncStatusRenderer.stateOf(
                List.of(uploadedTo(TEST_HOST), new Benchmark()), TEST_HOST));
        assertEquals(SyncStatusIcon.State.LOCAL, SyncStatusRenderer.stateOf(
                List.of(new Benchmark(), uploadedTo(PROD_HOST)), TEST_HOST));
    }

    @Test
    void unknownOrEmptyValue_hasNoState() {
        assertNull(SyncStatusRenderer.stateOf(null, TEST_HOST));
        assertNull(SyncStatusRenderer.stateOf(List.of(), TEST_HOST));
        assertNull(SyncStatusRenderer.stateOf("text", TEST_HOST));
    }
}
