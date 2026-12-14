package org.metricus.jdm.ui;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.logging.Level;
import java.util.logging.Logger;
import javax.swing.SwingUtilities;

import org.metricus.jdm.App;
import org.metricus.jdm.model.Benchmark;
import org.metricus.jdm.util.Portal;

/**
 * Portal uploads with sync tracking (#303). Uploads run one at a time on a
 * background thread; a run is marked synced only after the portal accepts it,
 * so a failed upload stays local only and can be retried.
 */
public final class PortalSync {

    private static final Logger LOG = Logger.getLogger(PortalSync.class.getName());

    private static final ExecutorService UPLOADER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "jdm-portal-upload");
        t.setDaemon(true);
        return t;
    });

    // queued or uploading, so repeated clicks cannot upload the same run twice
    private static final Set<Benchmark> IN_FLIGHT =
            Collections.synchronizedSet(Collections.newSetFromMap(new IdentityHashMap<>()));

    private PortalSync() {}

    /** Automatic upload of completed runs when sharing is enabled. */
    public static void uploadCompleted(List<Benchmark> benchmarks) {
        submit(pending(benchmarks, Portal.getUploadHost()), false);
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
        String host = Portal.getUploadHost();
        List<Benchmark> pending = pending(benchmarks, host);
        int skipped = benchmarks.size() - pending.size();
        if (pending.isEmpty()) {
            App.msg(benchmarks.size() == 1
                    ? "Benchmark already uploaded to " + host + ", no upload needed."
                    : "All " + benchmarks.size() + " benchmarks already uploaded to " + host
                            + ", no upload needed.");
            return;
        }
        if (skipped > 0) {
            App.msg("Skipping " + skipped + " benchmark(s) already uploaded to " + host + ".");
        }
        App.msg("Uploading " + pending.size() + " benchmark(s) to " + host + "...");
        submit(pending, true);
    }

    private static List<Benchmark> pending(List<Benchmark> benchmarks, String host) {
        return benchmarks.stream()
                .filter(b -> !b.isUploadedTo(host) && !IN_FLIGHT.contains(b))
                .toList();
    }

    private static void submit(List<Benchmark> benchmarks, boolean summarize) {
        if (benchmarks.isEmpty()) return;
        IN_FLIGHT.addAll(benchmarks);
        UPLOADER.execute(() -> {
            int uploaded = 0;
            for (Benchmark b : benchmarks) {
                try {
                    String host = Portal.getUploadHost();
                    if (Portal.upload(b)) {
                        uploaded++;
                        SwingUtilities.invokeLater(() -> markUploaded(b, host));
                    }
                } catch (RuntimeException ex) {
                    App.err("Portal upload error: " + ex.getMessage(), ex);
                } finally {
                    IN_FLIGHT.remove(b);
                }
            }
            if (summarize) {
                App.msg("Portal upload finished: " + uploaded + " of " + benchmarks.size()
                        + " benchmark(s) uploaded.");
            }
        });
    }

    // EDT only: the shared EntityManager is not thread safe
    private static void markUploaded(Benchmark b, String host) {
        LocalDateTime now = LocalDateTime.now();
        b.setUploaded(host, now);
        if (b.getId() != null) {
            try {
                Benchmark.markUploaded(b.getId(), host, now);
            } catch (RuntimeException ex) {
                LOG.log(Level.WARNING, "Failed to save upload status for benchmark " + b.getId(), ex);
            }
        }
        if (Gui.runPanel != null) Gui.runPanel.refreshSyncStatus();
        if (Gui.batchReportsPanel != null) Gui.batchReportsPanel.refreshSyncStatus();
    }
}
