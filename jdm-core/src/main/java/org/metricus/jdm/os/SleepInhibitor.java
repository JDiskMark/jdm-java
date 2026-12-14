package org.metricus.jdm.os;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.metricus.jdm.App;

/**
 * Keeps the system from sleeping or idling while a benchmark runs (#291).
 *
 * <p>Usage: {@code try (SleepInhibitor ignored = SleepInhibitor.acquire()) { ... }}.
 * Handles are reference counted so nested or overlapping holders share one OS
 * inhibitor, released when the last handle closes.
 *
 * <ul>
 *   <li><b>Windows</b> — {@code SetThreadExecutionState(ES_CONTINUOUS | ES_SYSTEM_REQUIRED
 *       | ES_DISPLAY_REQUIRED)} via FFM on a dedicated thread (the state is per thread).</li>
 *   <li><b>macOS</b> — {@code caffeinate -d -i -m -w <jvm pid>} (display, idle and disk
 *       idle sleep).</li>
 *   <li><b>Linux</b> — {@code systemd-inhibit --what=sleep:idle --mode=block} holding
 *       {@code tail --pid=<jvm pid>}.</li>
 *   <li><b>Flatpak / other</b> — no-op with a log message.</li>
 * </ul>
 *
 * <p>The helper processes are tied to the JVM pid, so a crash also releases the
 * inhibitor. Explicit user sleep (lid close, Sleep menu) is not prevented.
 */
public final class SleepInhibitor implements AutoCloseable {

    private static final Logger LOGGER = Logger.getLogger(SleepInhibitor.class.getName());
    private static final String WHY = "Disk benchmark running";
    // a helper that exits within this window failed to take the inhibitor
    private static final long STARTUP_CHECK_MS = 250;

    private static final Object LOCK = new Object();
    private static int holders = 0;
    private static Inhibit active;

    private final boolean counted;
    private boolean closed;

    private SleepInhibitor(boolean counted) {
        this.counted = counted;
    }

    /**
     * Acquires the inhibitor, or returns an inert handle when
     * {@link App#preventSleep} is off. Never throws; failures are logged.
     */
    public static SleepInhibitor acquire() {
        if (!App.preventSleep) {
            return new SleepInhibitor(false);
        }
        synchronized (LOCK) {
            if (holders++ == 0) {
                active = start();
            }
        }
        return new SleepInhibitor(true);
    }

    @Override
    public void close() {
        if (!counted) return;
        synchronized (LOCK) {
            if (closed) return;
            closed = true;
            if (--holders == 0 && active != null) {
                active.release();
                active = null;
                LOGGER.info("Sleep inhibitor released");
            }
        }
    }

    /** Number of open handles; package-private for tests. */
    static int holders() {
        synchronized (LOCK) {
            return holders;
        }
    }

    private interface Inhibit {
        void release();
    }

    private static Inhibit start() {
        try {
            Inhibit inhibit;
            if (App.isWindows()) {
                inhibit = startWindows();
            } else if (App.isMacOs()) {
                inhibit = startProcess(List.of("/usr/bin/caffeinate", "-d", "-i", "-m",
                        "-w", String.valueOf(ProcessHandle.current().pid())));
            } else if (App.isLinux()) {
                inhibit = startLinux();
            } else {
                LOGGER.info("Sleep inhibitor not supported on " + App.osName());
                return null;
            }
            if (inhibit != null) {
                LOGGER.info("Sleep inhibitor acquired");
            }
            return inhibit;
        } catch (Throwable ex) {
            LOGGER.log(Level.WARNING, "Sleep inhibitor unavailable", ex);
            return null;
        }
    }

    private static Inhibit startLinux() throws IOException, InterruptedException {
        if (UtilOs.isFlatpak()) {
            LOGGER.info("Sleep inhibitor not available inside Flatpak");
            return null;
        }
        String systemdInhibit = UtilOs.findOnPath("systemd-inhibit");
        if (systemdInhibit == null) {
            LOGGER.info("Sleep inhibitor unavailable: systemd-inhibit not found");
            return null;
        }
        return startProcess(List.of(systemdInhibit,
                "--what=sleep:idle", "--who=JDiskMark", "--why=" + WHY, "--mode=block",
                "tail", "--pid=" + ProcessHandle.current().pid(), "-f", "/dev/null"));
    }

    private static Inhibit startProcess(List<String> command)
            throws IOException, InterruptedException {
        Process process = new ProcessBuilder(command)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start();
        if (process.waitFor(STARTUP_CHECK_MS, TimeUnit.MILLISECONDS)) {
            LOGGER.warning("Sleep inhibitor helper exited with code " + process.exitValue()
                    + ": " + command.get(0));
            return null;
        }
        return () -> {
            // systemd-inhibit's child (tail) would otherwise linger until JVM exit
            process.descendants().forEach(ProcessHandle::destroy);
            process.destroy();
        };
    }

    private static final int ES_CONTINUOUS = 0x80000000;
    private static final int ES_SYSTEM_REQUIRED = 0x00000001;
    private static final int ES_DISPLAY_REQUIRED = 0x00000002;

    private static Inhibit startWindows() throws Exception {
        Linker linker = Linker.nativeLinker();
        SymbolLookup kernel32 = SymbolLookup.libraryLookup("kernel32", Arena.global());
        MethodHandle setState = linker.downcallHandle(
                kernel32.findOrThrow("SetThreadExecutionState"),
                FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT));

        CountDownLatch releaseSignal = new CountDownLatch(1);
        CompletableFuture<Boolean> started = new CompletableFuture<>();
        Thread holder = Thread.ofPlatform().daemon().name("jdm-sleep-inhibitor").start(() -> {
            try {
                int previous = (int) setState.invokeExact(
                        ES_CONTINUOUS | ES_SYSTEM_REQUIRED | ES_DISPLAY_REQUIRED);
                started.complete(previous != 0);
                if (previous != 0) {
                    releaseSignal.await();
                }
            } catch (Throwable ex) {
                started.completeExceptionally(ex);
            } finally {
                try {
                    int ignored = (int) setState.invokeExact(ES_CONTINUOUS);
                } catch (Throwable ex) {
                    LOGGER.log(Level.FINE, "SetThreadExecutionState reset failed", ex);
                }
            }
        });

        Inhibit release = () -> {
            releaseSignal.countDown();
            try {
                holder.join(2000);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        };
        boolean ok = false;
        try {
            ok = started.get(2, TimeUnit.SECONDS);
            if (!ok) {
                LOGGER.warning("SetThreadExecutionState failed");
            }
        } finally {
            if (!ok) {
                // a late-succeeding holder must not wait forever
                release.release();
            }
        }
        return ok ? release : null;
    }
}
