package org.metricus.jdm.ui;

import java.time.LocalDateTime;
import java.util.List;

import org.metricus.jdm.model.Benchmark;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Duplicate-upload protection in PortalSync (#303). No network or database. */
class PortalSyncTest {

    private static final String HOST = "test.jdiskmark.net";

    @Test
    void reserve_isAtomicAndCountsSkippedRuns() {
        Benchmark fresh = new Benchmark();
        Benchmark uploaded = new Benchmark();
        uploaded.setUploaded(HOST, LocalDateTime.now());
        try {
            PortalSync.Reservation first = PortalSync.reserve(List.of(fresh, uploaded), HOST);
            assertEquals(List.of(fresh), first.reserved());
            assertEquals(1, first.alreadyUploaded());
            assertEquals(0, first.inProgress());

            // a second request while the first is queued must not reserve it again
            PortalSync.Reservation second = PortalSync.reserve(List.of(fresh), HOST);
            assertTrue(second.reserved().isEmpty());
            assertEquals(1, second.inProgress());
            assertEquals(0, second.alreadyUploaded());
        } finally {
            PortalSync.release(fresh);
        }
    }

    @Test
    void release_allowsRetryAfterFailedUpload() {
        Benchmark b = new Benchmark();
        try {
            assertEquals(1, PortalSync.reserve(List.of(b), HOST).reserved().size());
            PortalSync.release(b);
            assertEquals(1, PortalSync.reserve(List.of(b), HOST).reserved().size());
        } finally {
            PortalSync.release(b);
        }
    }

    @Test
    void reserve_givesUnsavedRunsAStableId() {
        Benchmark unsaved = new Benchmark();
        try {
            PortalSync.reserve(List.of(unsaved), HOST);
            assertNotNull(unsaved.getId());
            assertTrue(unsaved.hasUploadOnlyId(), "unsaved run must not be written to the database");
            java.util.UUID id = unsaved.getId();
            PortalSync.release(unsaved);
            PortalSync.reserve(List.of(unsaved), HOST);
            assertEquals(id, unsaved.getId());
        } finally {
            PortalSync.release(unsaved);
        }
    }

    @Test
    void reserve_keepsTheIdOfASavedRun() {
        Benchmark saved = new Benchmark();
        java.util.UUID id = java.util.UUID.randomUUID();
        saved.setId(id);
        try {
            PortalSync.reserve(List.of(saved), HOST);
            assertEquals(id, saved.getId());
            assertFalse(saved.hasUploadOnlyId());
        } finally {
            PortalSync.release(saved);
        }
    }

    @Test
    void plan_usesInMemoryRunsAsTheyAre() {
        Benchmark saved = new Benchmark();
        saved.setId(java.util.UUID.randomUUID());
        Benchmark unsaved = new Benchmark();
        unsaved.ensureUploadId();
        // operations held in memory (not a lazy collection) need no separate load
        for (PortalSync.Upload u : PortalSync.plan(List.of(saved, unsaved))) {
            assertFalse(u.loadCopy());
        }
    }

    @Test
    void menuState_benchmark_showsStatusWhenNothingToUpload() {
        Benchmark local = new Benchmark();
        Benchmark uploaded = new Benchmark();
        uploaded.setUploaded(HOST, LocalDateTime.now());

        assertEquals(new PortalSync.MenuState("Upload to Community Portal", true),
                PortalSync.menuState(List.of(local), false, HOST));
        assertEquals(new PortalSync.MenuState("Uploaded to " + HOST, false),
                PortalSync.menuState(List.of(uploaded), false, HOST));
        try {
            PortalSync.reserve(List.of(local), HOST);
            assertEquals(new PortalSync.MenuState("Uploading\u2026", false),
                    PortalSync.menuState(List.of(local), false, HOST));
        } finally {
            PortalSync.release(local);
        }
    }

    @Test
    void menuState_batch_countsRemainingRuns() {
        Benchmark a = new Benchmark();
        Benchmark b = new Benchmark();
        Benchmark done = new Benchmark();
        done.setUploaded(HOST, LocalDateTime.now());

        assertEquals(new PortalSync.MenuState("Upload Batch to Community Portal", true),
                PortalSync.menuState(List.of(a, b), true, HOST));
        assertEquals(new PortalSync.MenuState("Upload 2 remaining runs", true),
                PortalSync.menuState(List.of(a, b, done), true, HOST));
        assertEquals(new PortalSync.MenuState("Upload 1 remaining run", true),
                PortalSync.menuState(List.of(a, done), true, HOST));
        assertEquals(new PortalSync.MenuState("All runs uploaded to " + HOST, false),
                PortalSync.menuState(List.of(done), true, HOST));
        try {
            PortalSync.reserve(List.of(a), HOST);
            assertEquals(new PortalSync.MenuState("Uploading\u2026", false),
                    PortalSync.menuState(List.of(a, done), true, HOST));
        } finally {
            PortalSync.release(a);
        }
    }

    @Test
    void reserve_sameRunTwiceInOneRequest_reservesOnce() {
        Benchmark b = new Benchmark();
        try {
            PortalSync.Reservation r = PortalSync.reserve(List.of(b, b), HOST);
            assertEquals(1, r.reserved().size());
        } finally {
            PortalSync.release(b);
        }
    }
}
