package org.metricus.jdm;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import org.metricus.jdm.App;
import org.metricus.jdm.model.Sample;
import org.metricus.jdm.ui.AppIcon;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Behavioral regression tests for App.
 *
 * Keep tests here only when they guard against a realistic, documented risk.
 * Avoid testing literal constant values — those add refactoring friction
 * without protecting against real bugs.
 */
class AppTest {

    /**
     * Portal sharing must ALWAYS default to false.
     * This is a documented privacy requirement: network activity must be
     * explicitly opt-in each session, never silently resumed.
     * See App.loadConfig() and the App.sharePortal field comments.
     */
    @Test
    void sharePortal_onStartup_isFalse() {
        assertFalse(App.sharePortal,
                "sharePortal must default to false — network activity requires explicit user opt-in each session");
    }

    /**
     * The first-run consent flag must default to false so that a brand-new
     * installation always presents the portal-upload consent dialog (issue #117).
     */
    @Test
    void portalConsentAsked_onStartup_isFalse() {
        assertFalse(App.portalConsentAsked,
                "portalConsentAsked must default to false so first-run consent dialog is shown on a new install");
    }

    /**
     * Every AppIcon enum entry must resolve to an actual classpath resource.
     * This guards against icon renames or path typos that would cause the
     * About dialog (and taskbar/title-bar) to silently display no icon.
     */
    @ParameterizedTest
    @EnumSource(AppIcon.class)
    void appIcon_load_isNonNull(AppIcon icon) {
        assertNotNull(icon.load(),
                "Icon resource not found on classpath: " + java.util.Arrays.toString(icon.resourcePaths));
    }

    /**
     * Multi-threaded runs complete samples out of sample-number order (#337).
     * Running avg/latency and the rolling std dev must follow completion count.
     * Positions 1, 21, ..., 401 (bw 10..210) map to the same ring slot when
     * indexed by sample number and are heavily misweighted in the average.
     */
    @ParameterizedTest
    @EnumSource(Sample.Type.class)
    void updateMetrics_outOfOrderSamples_usesCompletionCount(Sample.Type type) {
        App.resetTestData();
        Sample last = null;
        for (int i = 0; i <= 20; i++) {
            last = new Sample(type, 1 + i * App.BAND_WINDOW);
            last.setBwMbSec(10 + i * 10);
            last.setAccessTimeMs(1 + i);
            App.updateMetrics(last);
        }
        assertEquals(110.0, last.getAvg(), 1e-9);
        assertEquals(11.0, last.getCumAccTimeMs(), 1e-9);
        // population std dev of the last 20 values 20..210
        assertEquals(10 * Math.sqrt(399.0 / 12), last.getStdDev(), 1e-9);
        assertEquals(10.0, type == Sample.Type.WRITE ? App.wMin : App.rMin);
        assertEquals(210.0, type == Sample.Type.WRITE ? App.wMax : App.rMax);
        App.resetTestData();
    }

    /**
     * updateMetrics is called from every worker thread; concurrent updates
     * must not be lost (#337).
     */
    @Test
    void updateMetrics_concurrentWorkers_noLostUpdates() throws Exception {
        App.resetTestData();
        int threads = 8, perThread = 5000;
        var pool = java.util.concurrent.Executors.newFixedThreadPool(threads);
        var start = new java.util.concurrent.CountDownLatch(1);
        var futures = new java.util.ArrayList<java.util.concurrent.Future<?>>();
        for (int t = 0; t < threads; t++) {
            int base = 1 + t * perThread;
            futures.add(pool.submit(() -> {
                start.await();
                for (int s = base; s < base + perThread; s++) {
                    Sample sample = new Sample(Sample.Type.WRITE, s);
                    sample.setBwMbSec(100);
                    sample.setAccessTimeMs(2);
                    App.updateMetrics(sample);
                }
                return null;
            }));
        }
        start.countDown();
        for (var f : futures) f.get();
        pool.shutdown();
        assertEquals(threads * perThread, App.wWindowCount);
        assertEquals(100.0, App.wAvg, 1e-9);
        assertEquals(2.0, App.wAcc, 1e-9);
        App.resetTestData();
    }
}
