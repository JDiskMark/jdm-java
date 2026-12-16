package org.metricus.jdm.ui;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import javax.swing.SwingUtilities;

import org.metricus.jdm.App;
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

    private PortalSync() {}

    /** Automatic upload of completed runs when sharing is enabled. */
    public static void uploadCompleted(List<Benchmark> benchmarks) {
        String uploadUrl = Portal.getUploadUrl();
        submit(reserve(benchmarks, Portal.hostOf(uploadUrl)).reserved(), uploadUrl, false);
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
        submit(r.reserved(), uploadUrl, true);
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
                // runs not saved to the database have no id; the portal needs a
                // stable one to recognize a retry
                if (b.getId() == null) {
                    b.setId(UUID.randomUUID());
                }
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

    private static synchronized void markUploadedAndRelease(Benchmark b, String host, LocalDateTime when) {
        b.setUploaded(host, when);
        IN_FLIGHT.remove(b);
    }

    private static void submit(List<Benchmark> benchmarks, String uploadUrl, boolean summarize) {
        if (benchmarks.isEmpty()) return;
        String host = Portal.hostOf(uploadUrl);
        UPLOADER.execute(() -> {
            int uploaded = 0;
            for (Benchmark b : benchmarks) {
                boolean accepted = false;
                try {
                    accepted = Portal.upload(b, uploadUrl);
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
                // marker could not be saved
                markUploadedAndRelease(b, host, now);
                SwingUtilities.invokeLater(PortalSync::refreshViews);
            }
            if (summarize) {
                App.msg("Portal upload finished: " + uploaded + " of " + benchmarks.size()
                        + " benchmark(s) uploaded.");
            }
        });
    }

    // runs on the upload thread; Benchmark.markUploaded uses its own EntityManager
    private static void persistMarker(Benchmark b, String host, LocalDateTime when) {
        if (b.getId() == null) return; // not saved to the database (auto save off)
        try {
            Benchmark.markUploaded(b.getId(), host, when);
        } catch (RuntimeException ex) {
            App.err("Benchmark " + b.getId() + " was uploaded to " + host
                    + " but its sync status could not be saved; it will show as local only"
                    + " after restart. Uploading it again is safe, the portal keeps one copy.", ex);
        }
    }

    private static void refreshViews() {
        if (Gui.runPanel != null) Gui.runPanel.refreshSyncStatus();
        if (Gui.batchReportsPanel != null) Gui.batchReportsPanel.refreshSyncStatus();
    }
}
