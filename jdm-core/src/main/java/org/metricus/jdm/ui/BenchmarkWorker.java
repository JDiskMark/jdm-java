package org.metricus.jdm.ui;

import jakarta.persistence.EntityManager;
import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.logging.Level;
import java.util.logging.Logger;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;

import org.metricus.jdm.App;
import org.metricus.jdm.core.BenchmarkRunner;
import org.metricus.jdm.model.RenderFrequencyMode;
import static org.metricus.jdm.App.msg;
import static org.metricus.jdm.App.dataDir;
import static org.metricus.jdm.model.Sample.Type.READ;
import static org.metricus.jdm.model.Sample.Type.WRITE;
import org.metricus.jdm.model.Sample;
import org.metricus.jdm.model.BenchmarkOperation;
import org.metricus.jdm.model.Benchmark;
import org.metricus.jdm.model.EM;
import org.metricus.jdm.util.Util;
import org.metricus.jdm.ui.Tabs;
import org.metricus.jdm.util.LockedTestData;

/**
 * Thread running the disk benchmarking. only one of these threads can run at
 * once.
 */
public class BenchmarkWorker extends SwingWorker<Benchmark, Sample> {
    private static final Logger LOG = Logger.getLogger(BenchmarkWorker.class.getName());
    /** Render mode snapshot — captured once when the worker is created. */
    private final RenderFrequencyMode renderMode = App.rmOption;

    // Buffers for non-PER_SAMPLE modes
    private final java.util.List<Sample> operationBuffer = new java.util.ArrayList<>();
    private final java.util.List<Sample> intervalBuffer  = new java.util.ArrayList<>();
    private long nextPublishTime = 0;
    /** Direct I/O was kept although it leaves the test files locked until exit (#257). */
    private volatile boolean directLockKept = false;
    /** Set when doInBackground() begins; a worker cancelled before that never runs it. */
    private volatile boolean started = false;

    BenchmarkRunner.BenchmarkListener listener = new BenchmarkRunner.BenchmarkListener() {
        @Override
        public void onSampleComplete(Sample s) {
            switch (renderMode) {
                case PER_SAMPLE -> publish(s);
                case PER_OPERATION -> {
                    synchronized (operationBuffer) { operationBuffer.add(s); }
                }
                case PER_100MS, PER_500MS, PER_1000MS -> {
                    long interval = renderMode.getIntervalMillis();
                    long now = System.currentTimeMillis();
                    synchronized (intervalBuffer) {
                        intervalBuffer.add(s);
                        if (now >= nextPublishTime) {
                            // flush all buffered samples
                            for (Sample buffered : intervalBuffer) { publish(buffered); }
                            intervalBuffer.clear();
                            nextPublishTime = now + interval;
                        }
                    }
                }
            }
        }

        @Override
        public void onProgressUpdate(long completed, long total) { setProgress((int) completed); }

        @Override
        public boolean isCancelled() { return BenchmarkWorker.this.isCancelled(); }

        @Override
        public boolean attemptCacheDrop() { return Gui.dropCache(); }

        @Override
        public BenchmarkRunner.DirectLockChoice onDirectIoLocked(String location, String fileSystem) {
            // asked once per drive per session; later runs use a fresh test folder (#268)
            if (LockedTestData.isKeepAccepted(location)) {
                return BenchmarkRunner.DirectLockChoice.KEEP;
            }
            BenchmarkRunner.DirectLockChoice choice = Gui.askDirectLockChoice(location, fileSystem);
            if (choice == BenchmarkRunner.DirectLockChoice.KEEP) {
                LockedTestData.acceptKeep(location);
            }
            return choice;
        }

        @Override
        public void onOperationComplete() {
            if (renderMode == RenderFrequencyMode.PER_OPERATION) {
                // Copy and clear the buffer under the lock, then render
                // synchronously on the EDT so I/O and graphing never overlap.
                List<Sample> toFlush;
                synchronized (operationBuffer) {
                    toFlush = new ArrayList<>(operationBuffer);
                    operationBuffer.clear();
                }
                try {
                    SwingUtilities.invokeAndWait(() -> {
                        for (Sample s : toFlush) {
                            switch (s.getType()) {
                                case WRITE -> Gui.addWriteSample(s);
                                case READ  -> Gui.addReadSample(s);
                            }
                        }
                    });
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } catch (InvocationTargetException e) {
                    LOG.log(Level.WARNING, "Chart update failed", e);
                }
            }
        }
    };

    @Override
    protected Benchmark doInBackground() throws Exception {
        started = true;
        // Clear amber stale-highlights from any previous run's setting changes.
        // The new baseline will be App.benchmark.config once this run completes.
        Gui.clearAllStaleHighlights();

        // --- Event: benchmark started ---
        String startedMsg = String.format(
                "Benchmark started — %s | %s | %d samples × %d blocks × %d KB | %d thread(s) | drive: %s",
                App.benchmarkType,
                App.activeProfile + (App.isProfileModified() ? "*" : ""),
                App.numOfSamples,
                App.numOfBlocks,
                App.blockSizeKb,
                App.numOfThreads,
                App.locationDir != null ? App.locationDir.getAbsolutePath() : "(none)");
        if (App.mode == App.Mode.GUI) {
            SwingUtilities.invokeLater(() -> msg(startedMsg));
        } else {
            msg(startedMsg);
        }

        if (App.verbose) {
            msg("*** starting new worker thread");
            msg("Running readTest " + App.hasReadOperation() + "   writeTest " + App.hasWriteOperation());
            msg("num samples: " + App.numOfSamples + ", num blks: " + App.numOfBlocks
                    + ", blk size (kb): " + App.blockSizeKb + ", blockSequence: "
                    + App.blockSequence);
        }

        Gui.updateLegendAndAxis();

        if (App.autoReset == true) {
            App.resetTestData();
            Gui.resetBenchmarkData();
            Gui.updateLegendAndAxis();
        }
        Gui.lockSampleAxis(App.numOfSamples);

        BenchmarkRunner bRunner = new BenchmarkRunner(listener, App.getConfig());
        try {
            return runAndRecord(bRunner);
        } finally {
            // on the benchmark thread, after all workers stopped; done() can run
            // earlier than this on cancel, so it must not delete the test data
            directLockKept = bRunner.isDirectLockKept();
            removeTestData(bRunner);
            if (isCancelled()) {
                // done() leaves the state busy on cancel until the workers stopped
                SwingUtilities.invokeLater(BenchmarkWorker::returnToIdle);
            }
        }
    }

    /** Re-enables the controls once the benchmark thread has finished. */
    private static void returnToIdle() {
        Gui.unlockSampleAxis();
        App.state = App.State.IDLE_STATE;
        Gui.mainFrame.adjustSensitivity();
    }

    /** Test data could not be deleted although Direct I/O was kept (#257). */
    private volatile boolean showLockNotice = false;

    // EDT only. The new row is selected once it is listed and done() has run:
    // done() is delivered after every pending process() batch, so reloading the
    // run into the chart cannot duplicate samples, and the listing callback may
    // run before or after done().
    private boolean listed = false;
    private boolean finished = false;

    private void selectNewRunWhenReady() {
        if (listed && finished && !App.archiveViewActive && Gui.runPanel != null) {
            Gui.runPanel.selectLastRow();
        }
    }

    private void removeTestData(BenchmarkRunner bRunner) {
        if (!App.autoRemoveData) return;
        if (!bRunner.isCleanupSafe()) {
            String msg = "Test data in " + dataDir + " was kept because benchmark threads were "
                    + "still running; it is removed at the start of the next run.";
            App.err(msg);
            return;
        }
        long bytes = directLockKept ? LockedTestData.sizeOf(dataDir) : 0;
        String failure = Util.deleteDirectoryReason(dataDir);
        if (failure != null) {
            Util.removeDirectoryAfterExit(dataDir);
            if (directLockKept) {
                LOG.log(Level.INFO, "Test data delete failed under the Direct I/O lock: {0}", failure);
                // expected with the JDK Direct I/O lock; explain it once per drive
                boolean first = LockedTestData.register(App.locationDir, dataDir, bytes);
                App.warn("Test data in " + dataDir + " stays locked until JDiskMark closes ("
                        + LockedTestData.describe(App.locationDir) + " held on this drive)");
                showLockNotice = first;
            } else {
                App.err("Unable to delete test data: " + failure);
            }
        }
    }

    private Benchmark runAndRecord(BenchmarkRunner bRunner) throws Exception {
        Benchmark benchmark = bRunner.execute();

        // Flush any samples still in the interval buffer for timed render modes.
        // PER_OPERATION is handled by onOperationComplete(); PER_SAMPLE needs no flush.
        if (renderMode == RenderFrequencyMode.PER_100MS
                || renderMode == RenderFrequencyMode.PER_500MS
                || renderMode == RenderFrequencyMode.PER_1000MS) {
            synchronized (intervalBuffer) {
                intervalBuffer.forEach(this::publish);
                intervalBuffer.clear();
            }
        }

        // --- Event: benchmark completed or cancelled ---
        final String completedMsg;
        if (isCancelled()) {
            completedMsg = "Benchmark cancelled.";
        } else {
            // Build a concise result line covering whichever operations ran.
            StringBuilder result = new StringBuilder("Benchmark completed");
            for (BenchmarkOperation op : benchmark.getOperations()) {
                switch (op.getIoMode()) {
                    case WRITE -> result.append(String.format(
                            " | Write avg=%.2f max=%.2f min=%.2f MB/s  IOPS=%d",
                            op.getBandwidth(), op.getMax(), op.getMin(), op.getIops()));
                    case READ -> result.append(String.format(
                            " | Read avg=%.2f max=%.2f min=%.2f MB/s  IOPS=%d",
                            op.getBandwidth(), op.getMax(), op.getMin(), op.getIops()));
                }
            }
            // Elapsed time
            if (benchmark.getStartTime() != null && benchmark.getEndTime() != null) {
                long elapsedSec = java.time.Duration.between(benchmark.getStartTime(), benchmark.getEndTime()).getSeconds();
                result.append(String.format(" | duration=%ds", elapsedSec));
            }
            completedMsg = result.toString();
        }
        if (App.mode == App.Mode.GUI) {
            SwingUtilities.invokeLater(() -> msg(completedMsg));
        } else {
            msg(completedMsg);
        }

        // update gui title
        Gui.setDisplayedBenchmarkTitle(benchmark);
        Gui.chart.getTitle().setVisible(true);

        // store local app state
        App.benchmark = benchmark;

        boolean saved = false;
        if (App.autoSave) {
            EntityManager em = EM.getEntityManager();
            try {
                em.getTransaction().begin();
                em.persist(benchmark);
                em.getTransaction().commit();
                saved = true;
            } catch (Exception e) {
                Logger.getLogger(BenchmarkWorker.class.getName())
                      .log(Level.SEVERE, "Failed to save benchmark to DB", e);
                if (em.getTransaction().isActive()) {
                    em.getTransaction().rollback();
                }
            }
        }
        // #67 upload to community portal; #303 marks the run synced on success.
        // Runs in the background so the result returns to the UI immediately.
        if (App.sharePortal) {
            PortalSync.uploadCompleted(List.of(benchmark));
        }
        // on the EDT so the archive view check and the insert cannot interleave
        // with a view switch
        final Benchmark completed = benchmark;
        final boolean savedRun = saved;
        SwingUtilities.invokeLater(() -> {
            listed = App.addCompletedRun(completed, savedRun);
            if (listed) {
                selectNewRunWhenReady();
            } else {
                msg("Archive view is active: exit archive view to see the new benchmark in the list.");
            }
        });
        App.nextSampleNumber += App.numOfSamples;
        return benchmark;
    }

    @Override
    protected void process(List<Sample> sampleList) {
        sampleList.stream().forEach((Sample s) -> {
            switch (s.getType()) {
                case WRITE -> Gui.addWriteSample(s);
                case READ -> Gui.addReadSample(s);
            }
        });
    }

    @Override
    protected void done() {
        try {
            get();
        } catch (CancellationException e) {
            // Normal cancellation path — no error to report
        } catch (ExecutionException e) {
            if (e.getCause() instanceof CancellationException ce) {
                msg(ce.getMessage());
            } else {
                App.err("Benchmark failed: " + e.getCause().getMessage(), e.getCause());
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        // On cancel Swing calls done() before the benchmark thread has stopped;
        // the controls stay busy until doInBackground() returns to idle. If it
        // never started (cancelled first), there is nothing to wait for.
        if (!isCancelled() || !started) {
            returnToIdle();
        }
        // Switch to the Benchmarks tab (the new record is selected when it is listed),
        // or to Events when a problem was logged during the run.
        Gui.selectBottomTab(Gui.eventsNeedAttention ? Tabs.BOTTOM_EVENTS : Tabs.BOTTOM_BENCHMARKS);
        finished = true;
        selectNewRunWhenReady();
        if (showLockNotice) {
            Gui.showDirectLockKeptNotice(dataDir);
        }
    }
}
