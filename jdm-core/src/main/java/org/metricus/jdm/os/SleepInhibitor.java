package org.metricus.jdm.os;

import java.io.IOException;
import java.lang.foreign.AddressLayout;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.nio.file.Files;
import java.nio.file.Path;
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
 *       {@code tail --pid=<jvm pid>}, plus a desktop screen-saver inhibit on the session
 *       bus ({@code org.freedesktop.ScreenSaver}, falling back to
 *       {@code org.gnome.SessionManager}) via libdbus over FFM (#325).</li>
 *   <li><b>Flatpak / other</b> — no-op with a log message.</li>
 * </ul>
 *
 * <p>The helper processes are tied to the JVM pid and the D-Bus inhibit to the
 * JVM's bus connection, so a crash also releases the inhibitor. Explicit user sleep (lid close, Sleep menu) is not prevented.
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
            if (ex instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            LOGGER.log(Level.WARNING, "Sleep inhibitor unavailable", ex);
            return null;
        }
    }

    private static Inhibit startLinux() throws IOException, InterruptedException {
        if (UtilOs.isFlatpak()) {
            LOGGER.info("Sleep inhibitor not available inside Flatpak");
            return null;
        }
        Inhibit system = startSystemdInhibit();
        Inhibit screen = startScreenSaver();
        if (system == null) return screen;
        if (screen == null) return system;
        return () -> {
            screen.release();
            system.release();
        };
    }

    private static Inhibit startSystemdInhibit() throws IOException, InterruptedException {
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
        Inhibit release = () -> {
            // systemd-inhibit's child (tail) would otherwise linger until JVM exit
            process.descendants().forEach(ProcessHandle::destroy);
            process.destroy();
        };
        try {
            if (process.waitFor(STARTUP_CHECK_MS, TimeUnit.MILLISECONDS)) {
                LOGGER.warning("Sleep inhibitor helper exited with code " + process.exitValue()
                        + ": " + command.get(0));
                return null;
            }
        } catch (InterruptedException ex) {
            release.release();
            throw ex;
        }
        return release;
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

    private static DBus dbus;

    /** Desktop screen-saver / display-blanking inhibit on the session bus (#325). */
    private static Inhibit startScreenSaver() {
        if (!sessionBusAvailable()) {
            LOGGER.info("Screen saver inhibitor unavailable: no session bus");
            return null;
        }
        try {
            if (dbus == null) {
                dbus = new DBus();
            }
            return dbus.inhibitScreenSaver();
        } catch (Throwable ex) {
            LOGGER.info("Screen saver inhibitor unavailable: " + ex);
            return null;
        }
    }

    // avoids libdbus autolaunching a bus daemon when there is no desktop session
    private static boolean sessionBusAvailable() {
        if (System.getenv("DBUS_SESSION_BUS_ADDRESS") != null) return true;
        String runtimeDir = System.getenv("XDG_RUNTIME_DIR");
        return runtimeDir != null && Files.exists(Path.of(runtimeDir, "bus"));
    }

    /**
     * Minimal libdbus binding. Services drop an inhibit when the caller's bus
     * connection closes, so the private connection stays open while held.
     */
    private static final class DBus {

        private static final String FDO = "org.freedesktop.ScreenSaver";
        private static final String FDO_PATH = "/org/freedesktop/ScreenSaver";
        private static final String GNOME = "org.gnome.SessionManager";
        private static final String GNOME_PATH = "/org/gnome/SessionManager";
        private static final int GNOME_INHIBIT_IDLE = 8;

        private static final int BUS_SESSION = 0;
        private static final int TYPE_STRING = 's';
        private static final int TYPE_UINT32 = 'u';
        private static final int TIMEOUT_MS = 2000;
        // over-allocated: DBusError is 32 bytes and DBusMessageIter 72 bytes on LP64
        private static final long ERROR_SIZE = 64;
        private static final long ITER_SIZE = 128;

        private static final ValueLayout.OfInt I = ValueLayout.JAVA_INT;
        private static final AddressLayout A = ValueLayout.ADDRESS;

        private final Linker linker = Linker.nativeLinker();
        private final SymbolLookup lib = SymbolLookup.libraryLookup("libdbus-1.so.3", Arena.global());

        private final MethodHandle errorInit = handle("dbus_error_init", FunctionDescriptor.ofVoid(A));
        private final MethodHandle errorIsSet = handle("dbus_error_is_set", FunctionDescriptor.of(I, A));
        private final MethodHandle errorFree = handle("dbus_error_free", FunctionDescriptor.ofVoid(A));
        private final MethodHandle busGetPrivate = handle("dbus_bus_get_private", FunctionDescriptor.of(A, I, A));
        private final MethodHandle setExitOnDisconnect = handle("dbus_connection_set_exit_on_disconnect",
                FunctionDescriptor.ofVoid(A, I));
        private final MethodHandle newMethodCall = handle("dbus_message_new_method_call",
                FunctionDescriptor.of(A, A, A, A, A));
        private final MethodHandle iterInitAppend = handle("dbus_message_iter_init_append",
                FunctionDescriptor.ofVoid(A, A));
        private final MethodHandle iterAppendBasic = handle("dbus_message_iter_append_basic",
                FunctionDescriptor.of(I, A, I, A));
        private final MethodHandle sendWithReplyAndBlock = handle("dbus_connection_send_with_reply_and_block",
                FunctionDescriptor.of(A, A, A, I, A));
        private final MethodHandle messageUnref = handle("dbus_message_unref", FunctionDescriptor.ofVoid(A));
        private final MethodHandle iterInit = handle("dbus_message_iter_init", FunctionDescriptor.of(I, A, A));
        private final MethodHandle iterGetArgType = handle("dbus_message_iter_get_arg_type",
                FunctionDescriptor.of(I, A));
        private final MethodHandle iterGetBasic = handle("dbus_message_iter_get_basic",
                FunctionDescriptor.ofVoid(A, A));
        private final MethodHandle connectionClose = handle("dbus_connection_close", FunctionDescriptor.ofVoid(A));
        private final MethodHandle connectionUnref = handle("dbus_connection_unref", FunctionDescriptor.ofVoid(A));

        private MethodHandle handle(String name, FunctionDescriptor descriptor) {
            return linker.downcallHandle(lib.findOrThrow(name), descriptor);
        }

        Inhibit inhibitScreenSaver() throws Throwable {
            MemorySegment conn;
            try (Arena arena = Arena.ofConfined()) {
                MemorySegment err = newError(arena);
                conn = (MemorySegment) busGetPrivate.invokeExact(BUS_SESSION, err);
                if (conn.address() == 0) {
                    LOGGER.info("Screen saver inhibitor unavailable: " + takeError(err));
                    return null;
                }
            }
            // closing the connection on any failure also drops a partially installed inhibit
            boolean held = false;
            try {
                // libdbus would otherwise _exit() the JVM if the bus goes away
                setExitOnDisconnect.invokeExact(conn, 0);

                Integer cookie = call(conn, FDO, FDO_PATH, FDO, "Inhibit", "JDiskMark", WHY);
                if (cookie != null) {
                    LOGGER.info("Screen saver inhibited via " + FDO);
                    held = true;
                    return release(conn, FDO, FDO_PATH, "UnInhibit", cookie);
                }
                cookie = call(conn, GNOME, GNOME_PATH, GNOME, "Inhibit", "JDiskMark", 0, WHY, GNOME_INHIBIT_IDLE);
                if (cookie != null) {
                    LOGGER.info("Screen saver inhibited via " + GNOME);
                    held = true;
                    return release(conn, GNOME, GNOME_PATH, "Uninhibit", cookie);
                }
                LOGGER.info("Screen saver inhibitor unavailable: no supported session service");
                return null;
            } finally {
                if (!held) {
                    close(conn);
                }
            }
        }

        private Inhibit release(MemorySegment conn, String service, String path, String method, int cookie) {
            return () -> {
                try {
                    call(conn, service, path, service, method, cookie);
                } catch (Throwable ex) {
                    LOGGER.log(Level.FINE, "Screen saver uninhibit failed", ex);
                } finally {
                    close(conn);
                }
            };
        }

        private void close(MemorySegment conn) {
            try {
                connectionClose.invokeExact(conn);
                connectionUnref.invokeExact(conn);
            } catch (Throwable ex) {
                LOGGER.log(Level.FINE, "D-Bus connection close failed", ex);
            }
        }

        /**
         * Calls a method with String ({@code s}) and Integer ({@code u}) args.
         * Returns the reply's first uint32, or null on error or no uint32 reply.
         */
        private Integer call(MemorySegment conn, String service, String path, String iface,
                String method, Object... args) throws Throwable {
            try (Arena arena = Arena.ofConfined()) {
                MemorySegment msg = (MemorySegment) newMethodCall.invokeExact(
                        arena.allocateFrom(service), arena.allocateFrom(path),
                        arena.allocateFrom(iface), arena.allocateFrom(method));
                if (msg.address() == 0) return null;
                MemorySegment reply;
                MemorySegment err = newError(arena);
                try {
                    MemorySegment iter = arena.allocate(ITER_SIZE, 8);
                    iterInitAppend.invokeExact(msg, iter);
                    for (Object arg : args) {
                        int type;
                        MemorySegment value;
                        if (arg instanceof String s) {
                            type = TYPE_STRING;
                            value = arena.allocate(A);
                            value.set(A, 0, arena.allocateFrom(s));
                        } else {
                            type = TYPE_UINT32;
                            value = arena.allocateFrom(I, (Integer) arg);
                        }
                        if ((int) iterAppendBasic.invokeExact(iter, type, value) == 0) return null;
                    }
                    reply = (MemorySegment) sendWithReplyAndBlock.invokeExact(conn, msg, TIMEOUT_MS, err);
                } finally {
                    messageUnref.invokeExact(msg);
                }
                if (reply.address() == 0) {
                    LOGGER.fine(service + "." + method + " failed: " + takeError(err));
                    return null;
                }
                try {
                    MemorySegment iter = arena.allocate(ITER_SIZE, 8);
                    if ((int) iterInit.invokeExact(reply, iter) == 0
                            || (int) iterGetArgType.invokeExact(iter) != TYPE_UINT32) {
                        return null;
                    }
                    MemorySegment value = arena.allocate(I);
                    iterGetBasic.invokeExact(iter, value);
                    return value.get(I, 0);
                } finally {
                    messageUnref.invokeExact(reply);
                }
            }
        }

        private MemorySegment newError(Arena arena) throws Throwable {
            MemorySegment err = arena.allocate(ERROR_SIZE, 8);
            errorInit.invokeExact(err);
            return err;
        }

        // DBusError starts with the name and message pointers
        private String takeError(MemorySegment err) throws Throwable {
            if ((int) errorIsSet.invokeExact(err) == 0) return "unknown error";
            String text = cString(err.get(A, 0)) + ": " + cString(err.get(A, A.byteSize()));
            errorFree.invokeExact(err);
            return text;
        }

        private static String cString(MemorySegment pointer) {
            return pointer.address() == 0 ? "" : pointer.reinterpret(Long.MAX_VALUE).getString(0);
        }
    }
}
