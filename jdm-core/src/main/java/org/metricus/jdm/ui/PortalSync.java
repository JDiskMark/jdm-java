package org.metricus.jdm.ui;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import javax.swing.SwingUtilities;

import org.hibernate.Hibernate;
import org.metricus.jdm.App;
import org.metricus.jdm.model.Batch;
import org.metricus.jdm.model.BatchRun;
import org.metricus.jdm.model.Benchmark;
import org.metricus.jdm.util.Portal;

/**
 * Portal uploads with sync tracking (#303). Uploads run one at a time on a
 * background thread; a run is marked synced only after the portal accepts it,
 * so a failed upload stays local only and can be retried.
 *
 * <p>The portal deduplicates on the run's UUID, sent as {@code _id}
 * (jdm-web#104), so a retry after a timeout, crash or portal switch is safe.
 * The client still avoids needless re-sends: checking and reserving a run is
 * atomic, and the reservation is held until the run is marked uploaded (or
 * released when the upload fails).
 */
public final class PortalSync {

    private static final ExecutorService UPLOADER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "jdm-portal-upload");
        t.setDaemon(true);
        return t;
    });

    // queued or uploading; guarded by the PortalSync class lock, as is the upload marker
    private static final Set<Benchmark> IN_FLIGHT = Collections.newSetFromMap(new IdentityHashMap<>());

    /** Runs reserved for upload, and the counts of runs that were skipped. */
    record Reservation(List<Benchmark> reserved, int alreadyUploaded, int inProgress) {}

    /**
     * A reserved run. {@code loadCopy} when its lazy operations are not loaded:
     * the upload thread then loads its own detached copy instead of touching the
     * shared EntityManager (or blocking the EDT) to load them.
     */
    record Upload(Benchmark run, boolean loadCopy) {}

    private PortalSync() {}

    /** Automatic upload of completed runs when sharing is enabled. */
    public static void uploadCompleted(List<Benchmark> benchmarks) {
        String uploadUrl = Portal.getUploadUrl();
        submit(plan(reserve(benchmarks, Portal.hostOf(uploadUrl)).reserved()), uploadUrl, false);
    }

    // runs on the calling thread; checking whether a lazy collection is loaded does not query
    static List<Upload> plan(List<Benchmark> reserved) {
        return reserved.stream()
                .map(b -> new Upload(b, b.getId() != null && !b.hasUploadOnlyId()
                        && !Hibernate.isInitialized(b.getOperations())))
                .toList();
    }

    /**
     * User-requested upload. Runs already uploaded to the current portal, or
     * already queued, are skipped with a message.
     */
    public static void uploadOnDemand(List<Benchmark> benchmarks) {
        if (benchmarks.isEmpty()) {
            App.msg("No benchmark selected to upload.");
            return;
        }
        String uploadUrl = Portal.getUploadUrl();
        String host = Portal.hostOf(uploadUrl);
        Reservation r = reserve(benchmarks, host);
        String skipped = skippedText(r, host);
        if (r.reserved().isEmpty()) {
            App.msg("No upload needed: " + skipped + ".");
            return;
        }
        if (!skipped.isEmpty()) {
            App.msg("Skipping " + skipped + ".");
        }
        App.msg("Uploading " + r.reserved().size() + " benchmark(s) to " + host + "...");
        submit(plan(r.reserved()), uploadUrl, true);
    }

    private static String skippedText(Reservation r, String host) {
        List<String> parts = new ArrayList<>(2);
        if (r.alreadyUploaded() > 0) {
            parts.add(r.alreadyUploaded() + " benchmark(s) already uploaded to " + host);
        }
        if (r.inProgress() > 0) {
            parts.add(r.inProgress() + " benchmark(s) already uploading");
        }
        return String.join(", ", parts);
    }

    /** Atomically filters out uploaded and queued runs and reserves the rest. */
    static synchronized Reservation reserve(List<Benchmark> benchmarks, String host) {
        List<Benchmark> reserved = new ArrayList<>();
        int uploaded = 0;
        int inProgress = 0;
        for (Benchmark b : benchmarks) {
            if (b.isUploadedTo(host)) {
                uploaded++;
            } else if (IN_FLIGHT.add(b)) {
                b.ensureUploadId();
                reserved.add(b);
            } else {
                inProgress++;
            }
        }
        return new Reservation(reserved, uploaded, inProgress);
    }

    static synchronized void release(Benchmark b) {
        IN_FLIGHT.remove(b);
    }

    /** Label and enabled state of an upload menu item. */
    public record MenuState(String label, boolean enabled) {}

    /**
     * Upload menu item for the right-clicked runs against the active portal:
     * a disabled status line when there is nothing left to upload (#303).
     */
    public static MenuState menuState(List<Benchmark> runs, boolean batch) {
        return menuState(runs, batch, Portal.getUploadHost());
    }

    static synchronized MenuState menuState(List<Benchmark> runs, boolean batch, String host) {
        int uploaded = 0;
        int uploading = 0;
        for (Benchmark b : runs) {
            if (b.isUploadedTo(host)) {
                uploaded++;
            } else if (IN_FLIGHT.contains(b)) {
                uploading++;
            }
        }
        int remaining = runs.size() - uploaded - uploading;
        if (runs.isEmpty()) {
            return new MenuState(batch ? "Upload Batch to Community Portal" : "Upload to Community Portal", false);
        }
        if (remaining == 0) {
            if (uploading > 0) return new MenuState("Uploading\u2026", false);
            return new MenuState(batch ? "All runs uploaded to " + host : "Uploaded to " + host, false);
        }
        if (!batch) return new MenuState("Upload to Community Portal", true);
        if (remaining == runs.size()) return new MenuState("Upload Batch to Community Portal", true);
        return new MenuState("Upload " + remaining + " remaining run" + (remaining == 1 ? "" : "s"), true);
    }

    private static synchronized void markUploadedAndRelease(Benchmark b, String host, LocalDateTime when) {
        b.setUploaded(host, when);
        IN_FLIGHT.remove(b);
    }

    private static void submit(List<Upload> uploads, String uploadUrl, boolean summarize) {
        if (uploads.isEmpty()) return;
        String host = Portal.hostOf(uploadUrl);
        UPLOADER.execute(() -> {
            int uploaded = 0;
            for (Upload u : uploads) {
                Benchmark b = u.run();
                boolean accepted = false;
                try {
                    Benchmark payload = u.loadCopy() ? Benchmark.findWithOperations(b.getId()) : b;
                    if (payload == null) {
                        App.err("Benchmark " + b.getId() + " could not be loaded for upload.");
                    } else {
                        accepted = Portal.upload(payload, uploadUrl);
                    }
                } catch (RuntimeException ex) {
                    App.err("Portal upload error: " + ex.getMessage(), ex);
                }
                if (!accepted) {
                    release(b);
                    continue;
                }
                uploaded++;
                LocalDateTime now = LocalDateTime.now();
                persistMarker(b, host, now);
                // the portal accepted the run, so it is marked uploaded even when the
                // marker could not be saved; set on the EDT, which owns the entities
                SwingUtilities.invokeLater(() -> {
                    markUploadedAndRelease(b, host, now);
                    refreshViews();
                });
            }
            if (summarize) {
                App.msg("Portal upload finished: " + uploaded + " of " + uploads.size()
                        + " benchmark(s) uploaded.");
            }
        });
    }

    // runs on the upload thread; Benchmark.markUploaded uses its own EntityManager
    private static void persistMarker(Benchmark b, String host, LocalDateTime when) {
        if (b.getId() == null || b.hasUploadOnlyId()) return; // no database row (auto save off)
        try {
            Benchmark.markUploaded(b.getId(), host, when);
        } catch (RuntimeException ex) {
            App.err("Benchmark " + b.getId() + " was uploaded to " + host
                    + " but its sync status could not be saved; it will show as local only"
                    + " after restart. Uploading it again is safe, the portal keeps one copy.", ex);
        }
    }

    // batch reports queued or uploading (#43); guarded by the PortalSync class lock
    private static final Set<Batch> BATCHES_IN_FLIGHT = Collections.newSetFromMap(new IdentityHashMap<>());

    /**
     * Upload menu item for a batch: its runs first, then the batch report
     * (#43) once every run is uploaded.
     */
    public static synchronized MenuState batchMenuState(Batch batch, List<Benchmark> runs) {
        String host = Portal.getUploadHost();
        if (!runs.isEmpty()) {
            MenuState runState = menuState(runs, true, host);
            // runs left to upload, or runs still uploading
            if (runState.enabled() || runs.stream().anyMatch(IN_FLIGHT::contains)) return runState;
        }
        if (BATCHES_IN_FLIGHT.contains(batch)) return new MenuState("Uploading\u2026", false);
        if (batch.isUploadedTo(host)) return new MenuState("Batch uploaded to " + host, false);
        return new MenuState("Upload Batch Report to Community Portal", true);
    }

    /** User-requested batch upload: remaining runs, then the batch report. */
    public static void uploadBatchOnDemand(Batch batch, List<Benchmark> runs) {
        String host = Portal.getUploadHost();
        if (runs.stream().anyMatch(b -> !b.isUploadedTo(host))) {
            uploadOnDemand(runs);
        }
        uploadBatch(batch, true);
    }

    /**
     * Queues the batch report (#43) after any runs already queued, so the
     * portal receives the runs it references first. Skipped when the report
     * was already uploaded to the active portal or is queued.
     */
    public static void uploadBatch(Batch batch, boolean onDemand) {
        if (batch == null) return;
        String uploadUrl = Portal.getBatchUploadUrl();
        String host = Portal.getUploadHost();
        synchronized (PortalSync.class) {
            if (batch.isUploadedTo(host)) {
                if (onDemand) App.msg("Batch report already uploaded to " + host + ".");
                return;
            }
            if (!BATCHES_IN_FLIGHT.add(batch)) {
                if (onDemand) App.msg("Batch report is already uploading.");
                return;
            }
            // runs that were never saved get their upload id now, so the report can reference them
            for (BatchRun run : batch.getRuns()) {
                if (run.getBenchmark() != null) run.getBenchmark().ensureUploadId();
            }
        }
        UPLOADER.execute(() -> {
            boolean accepted = false;
            try {
                accepted = Portal.uploadBatch(batch, uploadUrl);
            } catch (RuntimeException ex) {
                App.err("Portal batch upload error: " + ex.getMessage(), ex);
            }
            if (!accepted) {
                releaseBatch(batch);
                return;
            }
            LocalDateTime now = LocalDateTime.now();
            if (batch.isSaved()) {
                try {
                    Batch.markUploaded(batch.getId(), host, now);
                } catch (RuntimeException ex) {
                    App.err("Batch report was uploaded to " + host
                            + " but its sync status could not be saved.", ex);
                }
            }
            SwingUtilities.invokeLater(() -> {
                markBatchUploadedAndRelease(batch, host, now);
                refreshViews();
            });
        });
    }

    static synchronized void releaseBatch(Batch batch) {
        BATCHES_IN_FLIGHT.remove(batch);
    }

    private static synchronized void markBatchUploadedAndRelease(Batch batch, String host, LocalDateTime when) {
        batch.setUploaded(host, when);
        BATCHES_IN_FLIGHT.remove(batch);
    }

    private static void refreshViews() {
        if (Gui.runPanel != null) Gui.runPanel.refreshSyncStatus();
        if (Gui.batchReportsPanel != null) Gui.batchReportsPanel.refreshSyncStatus();
    }
}
