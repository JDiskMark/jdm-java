package org.metricus.jdm.ui;

import jakarta.persistence.EntityManager;
import java.io.File;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;
import javax.swing.SwingWorker;

import org.metricus.jdm.App;
import static org.metricus.jdm.App.msg;
import org.metricus.jdm.core.BenchmarkRunner;
import org.metricus.jdm.core.DriveChecker;
import org.metricus.jdm.model.Batch;
import org.metricus.jdm.model.BatchConfig;
import org.metricus.jdm.model.BatchEvent;
import org.metricus.jdm.model.BatchResult;
import org.metricus.jdm.model.BatchRun;
import org.metricus.jdm.model.BenchmarkProfile;
import org.metricus.jdm.model.Sample;
import org.metricus.jdm.model.Benchmark;
import org.metricus.jdm.model.EM;
import org.metricus.jdm.os.SleepInhibitor;
import org.metricus.jdm.util.Util;
import org.metricus.jdm.util.LockedTestData;

public class BatchWorker extends SwingWorker<BatchResult, BatchEvent> {
    private static final Logger LOG = Logger.getLogger(BatchWorker.class.getName());

    private final BatchConfig config;
    private final File originalLocationDir;
    private final File originalDataDir;
    /** Answer given once before the batch for drives with the Direct I/O lock (#268); null skips them. */
    private volatile BenchmarkRunner.DirectLockChoice directLockChoice = null;
    // benchmarks of this batch that were saved to the database; worker thread only
    private final Set<Benchmark> savedBenchmarks = Collections.newSetFromMap(new IdentityHashMap<>());

    public BatchWorker(BatchConfig config) {
        this.config = config;
        this.originalLocationDir = App.locationDir;
        this.originalDataDir = App.dataDir;
    }

    public void setDirectLockChoice(BenchmarkRunner.DirectLockChoice choice) {
        this.directLockChoice = choice;
    }

    @Override
    protected BatchResult doInBackground() throws Exception {
        // #291 hold the sleep inhibitor across the whole batch, including cooldowns;
        // per-run holds in BenchmarkRunner nest inside this one
        try (SleepInhibitor ignored = SleepInhibitor.acquire()) {
            return runBatch();
        }
    }

    private BatchResult runBatch() throws Exception {
        UUID batchId = UUID.randomUUID();
        Batch batch = new Batch(batchId, App.systemId, config.cooldownSeconds(), config.totalRuns());
        batch.recordStartTime();
        BatchResult batchResult = new BatchResult(config.profiles(), batch);
        List<File> drives = config.drives();
        List<BenchmarkProfile> profiles = config.profiles();
        int totalRuns = config.totalRuns();
        int runIndex = 0;
        // Track when each drive last finished a benchmark (for smart cooldown)
        java.util.Map<File, Long> driveLastFinish = new java.util.HashMap<>();

        // Profile-first: run each profile across all drives before the next profile.
        // Drives cool naturally while other drives are benchmarked.
        for (int p = 0; p < profiles.size() && !isCancelled(); p++) {
            BenchmarkProfile profile = profiles.get(p);

            for (int d = 0; d < drives.size() && !isCancelled(); d++) {
                File drive = drives.get(d);
                File resolved = DriveChecker.resolveLocationForRoot(drive);
                String driveModel = Util.getDriveModel(resolved != null ? resolved : drive);
                if (driveModel == null || driveModel.isBlank()) driveModel = drive.getAbsolutePath();

                // Smart cooldown: only wait if this drive hasn't cooled long enough
                if (config.cooldownSeconds() > 0 && driveLastFinish.containsKey(drive)) {
                    long elapsed = (System.currentTimeMillis() - driveLastFinish.get(drive)) / 1000;
                    int remaining = config.cooldownSeconds() - (int) elapsed;
                    if (remaining > 0 && !isCancelled()) {
                        publish(new BatchEvent.CooldownStarted(runIndex, remaining));
                        for (int s = remaining; s > 0 && !isCancelled(); s--) {
                            publish(new BatchEvent.CooldownTick(s));
                            Thread.sleep(1000);
                        }
                    }
                }

                publish(new BatchEvent.RunStarted(runIndex, totalRuns,
                        drive.getAbsolutePath(), driveModel, profile));
                msg("Batch: " + driveModel + " — " + profile.getName()
                        + " (" + (runIndex + 1) + "/" + totalRuns + ")");

                LocalDateTime runStart = LocalDateTime.now();
                BatchResult.RunResult result = runSingle(runIndex, batchId, drive, driveModel, profile, false);

                if (!result.isSuccess() && !isCancelled()) {
                    publish(new BatchEvent.RunRetrying(runIndex, result.errorMessage(), profile));
                    msg("Batch: retrying " + driveModel + " — " + profile.getName());
                    result = runSingle(runIndex, batchId, drive, driveModel, profile, true);
                }

                driveLastFinish.put(drive, System.currentTimeMillis());
                batchResult.addResult(result);
                BatchRun batchRun = new BatchRun(runIndex, drive.getAbsolutePath(), driveModel, profile,
                        result.status(), result.errorMessage(), runStart, LocalDateTime.now(),
                        result.benchmark());
                if (result.benchmark() != null && savedBenchmarks.contains(result.benchmark())) {
                    batchRun.setBenchmarkId(result.benchmark().getId());
                }
                batch.addRun(batchRun);

                if (result.isSuccess()) {
                    publish(new BatchEvent.RunCompleted(runIndex, result.benchmark(), profile));
                    msg("Batch: completed " + driveModel + " — " + profile.getName());
                } else {
                    publish(new BatchEvent.RunSkipped(runIndex, result.errorMessage(), profile));
                    msg("Batch: skipped " + driveModel + " — " + profile.getName()
                            + " — " + result.errorMessage());
                }

                runIndex++;
            }
        }

        batchResult.recordEndTime();
        batch.recordEndTime();
        batch.setCancelled(isCancelled());
        if (App.autoSave) {
            saveBatch(batch);
        }

        if (isCancelled()) {
            publish(new BatchEvent.BatchCancelled(batchResult));
        } else {
            if (App.sharePortal) {
                PortalSync.uploadCompleted(batchResult.getSuccessfulResults().stream()
                        .map(BatchResult.RunResult::benchmark)
                        .toList());
                PortalSync.uploadBatch(batch, false);
            }
            publish(new BatchEvent.BatchCompleted(batchResult));
        }
        return batchResult;
    }

    /** Saves the batch and its runs (#43); a failure leaves the batch in memory only. */
    private static void saveBatch(Batch batch) {
        EntityManager em = EM.getEntityManager();
        try {
            em.getTransaction().begin();
            em.persist(batch);
            em.getTransaction().commit();
        } catch (Exception e) {
            LOG.log(Level.SEVERE, "Failed to save batch to DB", e);
            if (em.getTransaction().isActive()) em.getTransaction().rollback();
            App.err("The batch report could not be saved; it is not listed in Batch Reports.");
        }
    }

    private static void applyProfileToApp(BenchmarkProfile profile, File driveLocation) {
        App.loadProfile(profile);
        File resolved = DriveChecker.resolveLocationForRoot(driveLocation);
        if (resolved == null) {
            // the resolver uses File.canWrite(); trust the probe and use the root when it passes
            DriveChecker.Result access = DriveChecker.validateTargetDirectory(driveLocation);
            if (!access.ok()) {
                throw new IllegalStateException(
                        access.message().lines().findFirst().orElse("") + " (" + driveLocation + ")");
            }
            resolved = driveLocation;
        }
        App.locationDir = resolved;
        App.dataDir = new File(resolved.getAbsolutePath() + File.separator + App.DATADIRNAME);
    }

    private BatchResult.RunResult runSingle(int runIndex, UUID batchId, File drive, String driveModel,
                                             BenchmarkProfile profile, boolean isRetry) {
        BenchmarkRunner bRunner = null;
        try {
            applyProfileToApp(profile, drive);
            LockedTestData.awaitStartupCleanup();
            // earlier Direct I/O test data on this drive is locked until exit; use a fresh folder (#268)
            if (LockedTestData.hasLocked(App.locationDir)) {
                App.dataDir = LockedTestData.nextRunDir(App.locationDir);
            }

            if (BenchmarkRunner.previousWorkersRunning()) {
                String err = "Threads of the previous benchmark are still running";
                App.err(err);
                return new BatchResult.RunResult(drive, driveModel, profile, null,
                        isRetry ? BatchResult.DriveStatus.RETRIED_THEN_SKIPPED
                                : BatchResult.DriveStatus.SKIPPED,
                        err);
            }

            File dataDir = App.dataDir;
            String cleanupFailure = Util.deleteDirectoryReason(dataDir);
            if (cleanupFailure != null) {
                String err = "Unable to delete existing test data: " + cleanupFailure;
                App.err(err);
                return new BatchResult.RunResult(drive, driveModel, profile, null,
                        isRetry ? BatchResult.DriveStatus.RETRIED_THEN_SKIPPED
                                : BatchResult.DriveStatus.SKIPPED,
                        err);
            }
            String dirFailure = Util.prepareDirectory(dataDir);
            if (dirFailure != null) {
                String err = "Unable to create test data folder: " + dirFailure;
                App.err(err);
                return new BatchResult.RunResult(drive, driveModel, profile, null,
                        isRetry ? BatchResult.DriveStatus.RETRIED_THEN_SKIPPED
                                : BatchResult.DriveStatus.SKIPPED,
                        err);
            }

            DriveChecker.Result access = DriveChecker.validateTargetDirectory(App.locationDir);
            if (!access.ok()) {
                return new BatchResult.RunResult(drive, driveModel, profile, null,
                        isRetry ? BatchResult.DriveStatus.RETRIED_THEN_SKIPPED
                                : BatchResult.DriveStatus.SKIPPED,
                        access.message().lines().findFirst().orElse("Target directory validation failed"));
            }

            if (!DriveChecker.checkDiskSpace(App.locationDir).ok()) {
                String held = LockedTestData.describe(App.locationDir);
                return new BatchResult.RunResult(drive, driveModel, profile, null,
                        isRetry ? BatchResult.DriveStatus.RETRIED_THEN_SKIPPED
                                : BatchResult.DriveStatus.SKIPPED,
                        held == null ? "Insufficient disk space"
                                : "Insufficient disk space: locked Direct I/O test data (" + held
                                        + ") is freed when JDiskMark restarts");
            }

            if (!DriveChecker.checkMaxFileSize(App.locationDir).ok()) {
                return new BatchResult.RunResult(drive, driveModel, profile, null,
                        isRetry ? BatchResult.DriveStatus.RETRIED_THEN_SKIPPED
                                : BatchResult.DriveStatus.SKIPPED,
                        "Sample size exceeds the file system's maximum file size");
            }

            App.nextSampleNumber = 1;
            App.resetTestData();

            final int idx = runIndex;
            BenchmarkRunner.BenchmarkListener listener = new BenchmarkRunner.BenchmarkListener() {
                @Override public void onSampleComplete(Sample sample) {}

                @Override
                public void onProgressUpdate(long completed, long total) {
                    publish(new BatchEvent.RunProgress(idx, (int) completed));
                }

                @Override
                public boolean isCancelled() {
                    return BatchWorker.this.isCancelled();
                }

                @Override
                public boolean attemptCacheDrop() {
                    return Gui.dropCache();
                }

                @Override
                public BenchmarkRunner.DirectLockChoice onDirectIoLocked(String location, String fileSystem) {
                    BenchmarkRunner.DirectLockChoice choice = directLockChoice;
                    return choice != null ? choice : App.directLockChoice;
                }
            };

            bRunner = new BenchmarkRunner(listener, App.getConfig());
            Benchmark benchmark = bRunner.execute();
            benchmark.recordEndTime();
            benchmark.setBatchId(batchId);

            boolean saved = false;
            if (App.autoSave) {
                EntityManager em = EM.getEntityManager();
                try {
                    em.getTransaction().begin();
                    em.persist(benchmark);
                    em.getTransaction().commit();
                    saved = true;
                    savedBenchmarks.add(benchmark);
                } catch (Exception e) {
                    LOG.log(Level.SEVERE, "Failed to save batch benchmark to DB", e);
                    if (em.getTransaction().isActive()) em.getTransaction().rollback();
                }
            }

            final Benchmark finalBenchmark = benchmark;
            final boolean savedRun = saved;
            javax.swing.SwingUtilities.invokeLater(() -> App.addCompletedRun(finalBenchmark, savedRun));

            return new BatchResult.RunResult(drive, driveModel, profile, benchmark,
                    isRetry ? BatchResult.DriveStatus.RETRIED_THEN_COMPLETED
                            : BatchResult.DriveStatus.COMPLETED,
                    null);

        } catch (Exception e) {
            LOG.log(Level.WARNING, "Batch benchmark failed for " + drive + " / " + profile.getName(), e);
            String err = (e.getMessage() == null || e.getMessage().isBlank()) ? e.toString() : e.getMessage();
            return new BatchResult.RunResult(drive, driveModel, profile, null,
                    isRetry ? BatchResult.DriveStatus.RETRIED_THEN_SKIPPED
                            : BatchResult.DriveStatus.SKIPPED,
                    err);
        } finally {
            if (BenchmarkRunner.previousWorkersRunning()
                    || (bRunner != null && !bRunner.isCleanupSafe())) {
                App.err("Test data in " + App.dataDir + " was kept because benchmark threads were "
                        + "still running; it is removed at the start of the next run.");
            } else if (App.dataDir != null && App.dataDir.exists()) {
                boolean lockKept = bRunner != null && bRunner.isDirectLockKept();
                long bytes = lockKept ? LockedTestData.sizeOf(App.dataDir) : 0;
                String failure = Util.deleteDirectoryReason(App.dataDir);
                if (failure != null) {
                    Util.removeDirectoryAfterExit(App.dataDir);
                    if (lockKept) {
                        LOG.log(Level.INFO, "Test data delete failed under the Direct I/O lock: {0}", failure);
                        LockedTestData.register(App.locationDir, App.dataDir, bytes);
                    } else {
                        App.err("Unable to delete test data: " + failure);
                    }
                }
            }
        }
    }

    @Override
    protected void process(List<BatchEvent> events) {
        for (BatchEvent event : events) {
            if (eventListener != null) eventListener.onEvent(event);
        }
    }

    @Override
    protected void done() {
        App.locationDir = originalLocationDir;
        App.dataDir = originalDataDir;
        App.batchRunning = false;
        if (Gui.mainFrame != null) {
            Gui.mainFrame.adjustSensitivity();
        }
        // Refresh the batch reports bottom tab
        if (Gui.batchReportsPanel != null) {
            Gui.batchReportsPanel.refresh();
        }
    }

    @FunctionalInterface
    public interface EventListener {
        void onEvent(BatchEvent event);
    }

    private EventListener eventListener;

    public void setEventListener(EventListener listener) {
        this.eventListener = listener;
    }
}
