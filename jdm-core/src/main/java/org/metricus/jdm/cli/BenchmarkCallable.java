package org.metricus.jdm.cli;

import jakarta.persistence.EntityManager;
import java.io.IOException;
import java.util.concurrent.Callable;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.metricus.jdm.App;
import org.metricus.jdm.model.Benchmark;
import org.metricus.jdm.model.BenchmarkProfile;
import org.metricus.jdm.core.BenchmarkRunner;
import org.metricus.jdm.model.EM;
import org.metricus.jdm.util.Exporter;
import org.metricus.jdm.model.Sample;
import static org.metricus.jdm.App.msg;

import org.metricus.jdm.util.Util;


/**
 * CLI version of the benchmark runner.
 * Uses BenchmarkRunner to perform the disk I/O while rendering a progress bar.
 */
public class BenchmarkCallable implements Callable<Benchmark> {
    private static final Logger logger = Logger.getLogger(BenchmarkCallable.class.getName());
    static final int CLI_BAR_LENGTH = 50;

    /**
     * Renders a standard CLI progress bar with a carriage return
     */
    private void drawProgressBar(int completed, int total) {
        float percent = (float) completed / total * 100f;
        int displayPercent = Math.min(100, (int) percent);
        int numChars = (int) Math.floor((double) displayPercent / 100 * CLI_BAR_LENGTH);
        
        StringBuilder bar = new StringBuilder("[");
        for (int i = 0; i < CLI_BAR_LENGTH; i++) {
            bar.append(i < numChars ? "#" : " ");
        }
        bar.append("]");
        
        System.out.printf("\rProgress: %s %3d%% (%d/%d units) ", bar.toString(), displayPercent, completed, total);
        System.out.flush();
    }
    
    // Implementation of the listener for CLI output
    private final BenchmarkRunner.BenchmarkListener listener = new BenchmarkRunner.BenchmarkListener() {
        @Override
        public void onSampleComplete(Sample s) {
            if (App.verbose) {
                System.out.println(String.format("\n%s Sample %d: %s MB/s", s.getType(), s.getSampleNum(), s.getBwMbSecDisplay()));
            }
        }

        @Override
        public void onProgressUpdate(long completed, long total) {
            drawProgressBar((int) completed, (int) total);
        }

        @Override
        public boolean isCancelled() {
            // CLI benchmarks usually run to completion unless the process is killed
            return false; 
        }

        @Override
        public boolean attemptCacheDrop() {
            System.out.println("\nDropping OS caches...");
            return Cli.dropCache();
        }
    };

    public BenchmarkCallable() {}

    @Override
    public Benchmark call() throws Exception {
        // Apply "Quick Test" as the default CLI behavior if not specified
        if (App.activeProfile == null) {
            App.loadProfile(BenchmarkProfile.QUICK_TEST);
        }

        System.out.println(App.benchmarkType + " benchmark started...");
        long start = System.currentTimeMillis();

        if (App.verbose) {
            msg("*** starting new CLI benchmark thread");
            msg("Profile: " + App.activeProfile);
            msg("num samples: " + App.numOfSamples + ", num blks: " + App.numOfBlocks
                    + ", blk size (kb): " + App.blockSizeKb + ", blockSequence: "
                    + App.blockSequence);
        }

        // Standard Pre-benchmark cleanup
        if (App.autoReset) {
            App.resetTestData();
        }

        // Orchestration via BenchmarkRunner
        BenchmarkRunner bRunner = new BenchmarkRunner(listener, App.getConfig());
        Benchmark benchmark;
        try {
            benchmark = bRunner.execute();
            // 4. Persistence & Export (successful runs only)
            handlePostBenchmark(benchmark);
        } finally {
            // remove test data even when the run failed so the next run starts clean
            removeTestData(bRunner);
        }

        long duration = System.currentTimeMillis() - start;
        System.out.println(); 
        System.out.println(App.benchmarkType + " benchmark finished after " + duration + "ms.");
        
        return benchmark;
    }

    private void handlePostBenchmark(Benchmark benchmark) {
        // In CLI mode we intentionally do not retain benchmarks/operations in App.*
        // In-memory history is managed by other modes; persistence here is via DB/JSON only.

        if (App.autoSave) {
            try {
                EntityManager em = EM.getEntityManager();
                em.getTransaction().begin();
                em.persist(benchmark);
                em.getTransaction().commit();
            } catch (Exception e) {
                logger.log(Level.SEVERE, "Failed to save benchmark to DB", e);
            }
        }

        if (App.exportPath != null) {
            try {
                Exporter.writeBenchmarkToJson(benchmark, App.exportPath.getAbsolutePath());
            } catch (IOException ex) {
                logger.log(Level.SEVERE, "export error", ex);
            }
        }

        App.nextSampleNumber += App.numOfSamples;
    }

    /** Removes test data after the run (mirrors BenchmarkWorker for the CLI path). */
    private void removeTestData(BenchmarkRunner runner) {
        if (App.autoRemoveData && App.dataDir != null) {
            if (!runner.isCleanupSafe()) {
                String msg = "Test data in " + App.dataDir + " was kept because benchmark threads were "
                        + "still running; it is removed at the start of the next run.";
                logger.severe(msg);
                App.err(msg);
                return;
            }
            boolean directLockKept = runner.isDirectLockKept();
            String failure;
            try {
                failure = Util.deleteDirectoryReason(App.dataDir);
            } catch (RuntimeException e) {
                failure = App.dataDir + ": " + e.getMessage();
            }
            if (failure != null) {
                String msg = "Unable to delete test data: " + failure
                        + (directLockKept ? " (kept Direct I/O: the file is removed when JDiskMark exits)" : "");
                logger.severe(msg);
                App.err(msg);
                Util.removeDirectoryAfterExit(App.dataDir);
            } else if (App.verbose) {
                App.msg("Data dir removed: " + App.dataDir);
            }
        }
    }
}