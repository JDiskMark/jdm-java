package org.metricus.jdm;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.logging.FileHandler;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.LogManager;
import java.util.logging.Logger;
import javax.swing.SwingUtilities;
import picocli.CommandLine;

import org.metricus.jdm.App.IoEngine;
import org.metricus.jdm.App.SectorAlignment;
import static org.metricus.jdm.core.DriveChecker.validateTargetDirectory;
import org.metricus.jdm.core.DriveChecker;
import org.metricus.jdm.core.BenchmarkRunner;
import org.metricus.jdm.core.GcDetector;
import org.metricus.jdm.cli.BenchmarkCallable;
import org.metricus.jdm.cli.Cli;
import org.metricus.jdm.model.DiskUsageInfo;
import org.metricus.jdm.model.Batch;
import org.metricus.jdm.model.RenderFrequencyMode;
import org.metricus.jdm.model.Benchmark.BenchmarkType;
import org.metricus.jdm.model.Benchmark.BlockSequence;
import org.metricus.jdm.model.BenchmarkProfile;
import org.metricus.jdm.model.BenchmarkConfig;
import org.metricus.jdm.model.BenchmarkOperation;
import org.metricus.jdm.model.Benchmark;
import org.metricus.jdm.model.Sample;
import org.metricus.jdm.model.Smart;
import org.metricus.jdm.os.UtilsMac;
import org.metricus.jdm.os.UtilsLinux;
import org.metricus.jdm.os.UtilsWin;
import org.metricus.jdm.os.UtilOs;
import org.metricus.jdm.ui.Palette;
import org.metricus.jdm.ui.Theme;
import org.metricus.jdm.ui.DriveCheckDialogs;
import org.metricus.jdm.ui.Gui;
import org.metricus.jdm.ui.BenchmarkWorker;
import org.metricus.jdm.ui.SelectDriveFrame;
import org.metricus.jdm.util.DriveDetailsCache;
import org.metricus.jdm.util.LockedTestData;
import org.metricus.jdm.util.Logging;
import org.metricus.jdm.util.Util;
import org.metricus.jdm.util.Portal;


/**
 * Primary class for global variables.
 */
public class App {
    public static final String APP_NAME = "JDiskMark";
    private static final Properties BUILD_PROPERTIES = loadBuildProperties();
    /** Version used for filesystem paths — no +build-metadata suffix. */
    public static final String INSTALL_VERSION  = BUILD_PROPERTIES.getProperty("install.version",
            BUILD_PROPERTIES.getProperty("version", "0.0"));
    /** Version used for display: About dialog, exports, jdm.properties header. */
    public static final String DISPLAY_VERSION  = BUILD_PROPERTIES.getProperty("display.version",
            BUILD_PROPERTIES.getProperty("version", "0.0"));
    /** Back-compat alias — equals DISPLAY_VERSION. */
    public static final String VERSION = DISPLAY_VERSION;
    /** Returns a value from META-INF/build.properties, or "?" if absent. */
    public static String buildProp(String key) {
        return BUILD_PROPERTIES.getProperty(key, "?");
    }
    public static final String APP_CACHE_DIR_NAME = System.getProperty("user.home") + File.separator + ".jdm"
            + File.separator + INSTALL_VERSION;
    public static final File APP_CACHE_DIR = new File(APP_CACHE_DIR_NAME);
    public static final String PROPERTIES_FILENAME = "jdm.properties";
    public static final File PROPERTIES_FILE = new File(APP_CACHE_DIR_NAME + File.separator + PROPERTIES_FILENAME);
    public static final String BUILD_TOKEN_FILENAME = "build.properties";
    public static final String DATADIRNAME = "jdm-data";
    public static final String SLASH_DATADIRNAME = "/" + DATADIRNAME;
    public static final String ESBL_EXE = "EmptyStandbyList.exe";
    // error messages
    public static final String LOCATION_NOT_SELECTED_ERROR = "Location has not been selected";
    // Standard Binary Units (Power of 2), longs to avoid overflow
    public static final long KILOBYTE = 1_024L;
    public static final long MEGABYTE = 1_024L * KILOBYTE;
    public static final long GIGABYTE = 1_024L * MEGABYTE;
    // numeric constants
    public static final int IDLE_STATE = 0;
    public static final int DISK_TEST_STATE = 1;

    // command line or graphical mode
    public enum Mode {
        CLI, GUI
    }

    // benchmark state
    public static enum State {
        IDLE_STATE, DISK_TEST_STATE
    };

    // io api, modern introduced w jdk 25 lts
    public enum IoEngine {
        MODERN("Modern (FFM API)"),
        LEGACY("Legacy (RandomAccessFile)");

        private final String display;

        IoEngine(String label) {
            this.display = label;
        }

        @Override
        public String toString() {
            return display;
        }
    }

    public enum SectorAlignment {
        NONE(-1, "None (OS Default)"),
        ALIGN_512(512, "512 B (Legacy)"),
        ALIGN_4K(4096, "4 KB (Standard)"),
        ALIGN_8K(8192, "8 KB (Enterprise)"),
        ALIGN_16K(16384, "16 KB (High-End)"),
        ALIGN_32K(32768, "32 KB (FAT32)"),
        ALIGN_64K(65536, "64 KB (RAID/Stripe)");

        public final int bytes;
        public final String display;

        SectorAlignment(int bytes, String label) {
            this.bytes = bytes;
            this.display = label;
        }

        @Override
        public String toString() {
            return display;
        }
    }

    // application mode
    public static Mode mode = Mode.CLI;

    // Single-instance enforcement via NIO FileLock.
    // The OS releases this lock automatically when the JVM exits by any means
    // (normal, exception, SIGKILL, OOM crash) — stale locks are impossible.
    // Kept as static fields so GC never closes the channel while the app runs.
    private static java.nio.channels.FileChannel instanceLockChannel;
    private static java.nio.channels.FileLock instanceLock;
    // elevated priviledges
    public static boolean isRoot = false;
    public static boolean isAdmin = false;
    // system info
    public static String os;
    public static String arch;
    public static String processorName;
    private static final long HARDWARE_INFO_TIMEOUT_SECONDS = 10;
    private static volatile CompletableFuture<Util.HardwareInfo> hardwareFuture;
    public static String jdk;
    public static String osLabel;
    /** Windows Insider preview build, or null where not detected (#271). */
    public static Boolean osPreview;
    // PII: OS username collection removed (#117 — use anonymous or a non-PII system
    // id instead).
    // public static String username;

    /**
     * Stable, non-PII system identifier (32-char SHA-256 hex derived from the
     * OS machine GUID / machine-id). Persisted in {@code jdm.properties} so
     * it survives app restarts. See {@link UtilOs#getMachineSystemId}.
     */
    public static String systemId;

    // --- OS convenience helpers ---
    // Delegate to UtilOs primitives. Safe to call before init() (e.g. early in
    // main() or in CLI mode where App.os is never populated).

    /**
     * Returns {@code true} when running on macOS.
     * 
     * @return
     */
    public static boolean isMacOs() {
        return UtilOs.isMacOs(osName());
    }

    /**
     * Returns {@code true} when running on Windows.
     * 
     * @return
     */
    public static boolean isWindows() {
        return UtilOs.isWindows(osName());
    }

    /**
     * Returns {@code true} when running on Linux.
     * 
     * @return
     */
    public static boolean isLinux() {
        return UtilOs.isLinux(osName());
    }

    /**
     * Returns {@code true} when running inside a Flatpak sandbox.
     *
     * @return
     */
    public static boolean isFlatpak() {
        return UtilOs.isFlatpak();
    }

    /**
     * Returns {@code true} when the current packaging context supports SMART.
     *
     * @return
     */
    public static boolean isSmartSupported() {
        return UtilOs.isSmartSupported(osName());
    }

    /**
     * Resolves the OS name, falling back to the system property when {@link #os} is
     * not yet set.Safe to call before {@link #init()} and in CLI mode.
     * 
     * @return
     */
    public static String osName() {
        return (os != null) ? os : System.getProperty("os.name", "");
    }

    // benchmark options
    public static Properties p;
    public static File locationDir = null;
    public static File exportPath = null;
    public static File dataDir = null; // refactor to dataPath after all branches merged
    public static File testFile = null; // still used for cli
    public static boolean autoSave = false;
    public static boolean sharePortal = false;
    // True if sharePortal was enabled in the last session; used to offer a
    // one-click re-enable prompt at startup rather than silently resuming network
    // activity.
    public static boolean sharePortalPreviouslyEnabled = false;
    public static boolean shareSmartPortal = false;
    // True once the user has answered the first-run portal-consent prompt.
    // Persisted so the prompt is shown exactly once (issue #117).
    public static boolean portalConsentAsked = false;
    public static boolean verbose = false; // affects cli output
    public static boolean multiFile = true;
    public static boolean autoRemoveData = true;
    public static boolean autoReset = true;
    /** Hold an OS sleep/idle inhibitor while a benchmark runs (#291). */
    public static boolean preventSleep = true;
    public static boolean directEnable = true;
    /** Preference from {@code --direct-lock} (#257); {@code null} when not given. */
    public static BenchmarkRunner.DirectLockChoice directLockChoice = null;
    public static boolean writeSyncEnable = false;

    // benchmark io options
    public static IoEngine ioEngine = IoEngine.MODERN;
    public static SectorAlignment sectorAlignment = SectorAlignment.ALIGN_4K;
    // benchmark configuration
    public static BenchmarkProfile activeProfile = BenchmarkProfile.QUICK_TEST;
    public static BenchmarkType benchmarkType = BenchmarkType.READ_WRITE;
    public static BlockSequence blockSequence = BlockSequence.SEQUENTIAL;
    public static int numOfSamples = 200; // desired number of samples
    public static int numOfBlocks = 32; // desired number of blocks
    public static int blockSizeKb = 512; // size of a block in KBs
    public static int numOfThreads = 1; // number of threads
    // render / display options
    public static RenderFrequencyMode rmOption = RenderFrequencyMode.PER_SAMPLE;
    // active benchmark state
    public static State state = State.IDLE_STATE;
    public static int nextSampleNumber = 1; // number of the next sample
    public static double wMax = -1, wMin = -1, wAvg = -1, wAcc = -1;
    public static double rMax = -1, rMin = -1, rAvg = -1, rAcc = -1;
    public static long wIops = -1;
    public static long rIops = -1;
    // rolling window state for volatility band (sum-of-squares method)
    public static final int BAND_WINDOW = 20;
    public static final double BAND_K = 2.0;
    static double[] wBwWindow = new double[BAND_WINDOW];
    static double[] rBwWindow = new double[BAND_WINDOW];
    static int wWindowCount = 0, rWindowCount = 0;
    static double wWindowSum = 0, rWindowSum = 0;
    static double wWindowSumSq = 0, rWindowSumSq = 0;
    // benchmark result containers
    public static BenchmarkWorker worker = null;
    public static boolean batchRunning = false;
    public static Future<Benchmark> cliResult = null;
    // completed benchmarks and operations
    public static Benchmark benchmark; // last or loaded benchmark

    public static BenchmarkOperation operation; // last loaded operation - not sure this is actively used
    // saved benchmarks for loading
    public static HashMap<String, Benchmark> benchmarks = new LinkedHashMap<>();
    public static HashMap<String, BenchmarkOperation> operations = new LinkedHashMap<>();
    public static boolean archiveViewActive = false;

    private static final DateTimeFormatter DATE_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS");

    private static String formatWithTimestamp(String message) {
        return DATE_FORMATTER.format(LocalDateTime.now()) + ": " + message;
    }

    private static void configureLogging() {
        try (InputStream is = App.class.getResourceAsStream("/logging.properties")) {
            if (is != null) LogManager.getLogManager().readConfiguration(is);
        } catch (IOException e) {
            // non-fatal — fall back to JVM defaults
        }
    }

    /**
     * @param args the command line arguments
     */
    public static void main(String args[]) {
        configureLogging();
        mode = (args.length == 0) ? Mode.GUI : Mode.CLI;

        // Initialise file-based logging before anything else so that all
        // java.util.logging output (including Hibernate, Derby, etc.) is
        // captured to the rotating log file from the very first log call.
        Logging.init(mode);
        int exitCode = 0;

        switch (mode) {
            case Mode.GUI -> {
                App.autoSave = true;
                // App.verbose = true; // force verbose to true
                // On macOS, redirect the menu bar to the native system menu bar at the
                // top of the screen (standard macOS HIG). Must be set before AWT initialises.
                if (App.isMacOs()) {
                    // The app name shown in the macOS menu bar and in Dock menus.
                    // Must be set before AWT initialises (same requirement as useScreenMenuBar).
                    System.setProperty("apple.awt.application.name", APP_NAME);
                    System.setProperty("apple.laf.useScreenMenuBar", "true");
                }
                if (!acquireInstanceLock()) {
                    return; // another instance is already running — exit
                }
                java.awt.EventQueue.invokeLater(App::init);
                return;
            }
            case Mode.CLI -> {
                Cli cli = new Cli();
                exitCode = new CommandLine(cli)
                        .setUsageHelpWidth(100)
                        .execute(args); // run command & exit w its code
            }
        }
        // If execution completes, exit the process.
        System.exit(exitCode);
    }

    /**
     * Load build.properties from the classpath, the working directory, or the
     * jpackage app/ directory. Returns an empty Properties on failure.
     */
    private static Properties loadBuildProperties() {
        Properties bp = new Properties();
        InputStream input = App.class.getResourceAsStream("/META-INF/build.properties");
        if (input != null) {
            try (input) {
                bp.load(input);
            } catch (IOException e) {
                Logger.getLogger(App.class.getName()).log(Level.SEVERE, null, e);
            }
        } else if (Files.exists(Paths.get(BUILD_TOKEN_FILENAME))) { // ide and zip release
            try (var fis = new FileInputStream(BUILD_TOKEN_FILENAME)) {
                bp.load(fis);
            } catch (IOException ex) {
                System.err.println("If in NetBeans please do a "
                        + "Clean and Build Project from the Run Menu or press F11");
                Logger.getLogger(App.class.getName()).log(Level.SEVERE, null, ex);
            }
        } else {
            // GH-14 jpackage windows environment
            try (var fis = new FileInputStream("app/" + BUILD_TOKEN_FILENAME)) {
                bp.load(fis);
            } catch (IOException ex) {
                Logger.getLogger(App.class.getName()).log(Level.SEVERE, null, ex);
            }
        }
        return bp;
    }

    /**
     * Get the raw {@code version} key from build.properties.
     * Defaults to {@code "0.0"} if not found.
     *
     * @return version string
     */
    public static String getVersion() {
        return BUILD_PROPERTIES.getProperty("version", "0.0");
    }

    /**
     * Initialize the GUI Application.
     */
    public static void init() {

        GcDetector.printActive();

        os = System.getProperty("os.name");
        arch = System.getProperty("os.arch");
        processorName = Util.getProcessorName();
        startHardwareInfoCollection();
        jdk = Util.getJvmInfo();
        osLabel = UtilOs.getOsLabel(os);
        osPreview = UtilOs.isOsPreview(os);

        checkPermission();
        if (!APP_CACHE_DIR.exists()) {
            APP_CACHE_DIR.mkdirs();
        }

        if (mode == Mode.GUI) {
            loadConfig();
        }

        // Derive the stable, non-PII machine identifier now that loadConfig() has
        // populated the persisted fallback value (if any). Resolved after loadConfig
        // so we never clobber portalConsentAsked or other flags with a premature
        // saveConfig() call.
        String fallbackSystemId = (systemId != null && !systemId.isBlank()) ? systemId : "";
        systemId = UtilOs.getMachineSystemId(os, fallbackSystemId);
        // systemId persisted by the shutdown-hook saveConfig() and other normal save
        // paths.

        // initialize data dir if necessary
        if (locationDir == null) {
            locationDir = new File(System.getProperty("user.home"));
            dataDir = new File(locationDir.getAbsolutePath()
                    + File.separator + DATADIRNAME);
        }

        if (mode == Mode.GUI) {
            Gui.init();
        }

        if (App.autoSave) {
            // configure the embedded DB in .jdm
            System.setProperty("derby.system.home", APP_CACHE_DIR_NAME);
            loadBenchmarks();
        }

        if (mode == Mode.GUI) {
            // load current drive
            Gui.updateDiskInfo();
            Gui.mainFrame.setVisible(true);
            // Bring the window to the front and request focus so the native
            // macOS menu bar shows all menu items (File, Action, Options, Help).
            // On macOS 26, jpackage-launched apps can open behind other windows
            // and never receive a focus event, which leaves the menu bar showing
            // only the application menu (JDiskMark) without the window's menus.
            Gui.mainFrame.toFront();
            Gui.mainFrame.requestFocus();
            // save configuration on exit...
            Runtime.getRuntime().addShutdownHook(new Thread() {
                @Override
                public void run() {
                    App.saveConfig();
                }
            });
            // remove test data an earlier session left locked (#268)
            LockedTestData.cleanupLeftoversAsync();
            // #117 First-run consent: ask once if the user has never been asked.
            // Fires for both test and production endpoints so the dialog can be
            // exercised from the IDE without any config changes.
            // This runs before the re-enable check so a brand-new install shows
            // the consent dialog rather than nothing.
            if (!portalConsentAsked) {
                javax.swing.SwingUtilities.invokeLater(Gui::promptFirstRunPortalConsent);
            } else if (sharePortalPreviouslyEnabled) {
                // Consent was already given and upload was active last session —
                // silently restore it. No need to ask again once consent is on record.
                sharePortal = true;
                javax.swing.SwingUtilities.invokeLater(() -> {
                    msg("Portal upload active — disable via the Sharing tab.");
                    if (Gui.mainFrame != null) {
                        Gui.mainFrame.loadPropertiesConfig();
                    }
                });
            }

            // --- Event: app started (session header) ---
            // Logged after the window is shown so it appears as the first visible entry.
            java.nio.file.Path logDir = Logging.getLogDir();
            msg(String.format(
                    "JDiskMark %s started — logs: %s",
                    VERSION,
                    logDir != null ? logDir.toAbsolutePath() : "(console only)"));
            // hardware lookup runs in the background; log it when it completes
            hardwareFuture.thenAccept(hardware -> msg("OS: " + os + " | JDK: " + jdk + " | "
                    + (hardware == null
                            ? "hardware info unavailable"
                            : "Machine: " + hardware.system().display()
                                    + " | Board: " + hardware.boardDisplay())
                    + " | CPU: " + processorName));
        }
    }

    /**
     * Starts the motherboard and system vendor/model lookup on a daemon
     * thread. The lookup can take a second or more (PowerShell on Windows,
     * system_profiler on macOS), so it never runs on the startup path; it is
     * abandoned after {@link #HARDWARE_INFO_TIMEOUT_SECONDS}.
     */
    private static void startHardwareInfoCollection() {
        hardwareFuture = CompletableFuture
                .supplyAsync(Util::getHardwareInfo, task -> {
                    Thread t = new Thread(task, "jdm-hardware-info");
                    t.setDaemon(true);
                    t.start();
                })
                .orTimeout(HARDWARE_INFO_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .exceptionally(ex -> {
                    Logger.getLogger(App.class.getName())
                            .log(Level.WARNING, "Hardware info unavailable", ex);
                    return null;
                });
    }

    /**
     * Returns the motherboard and system vendor/model, waiting at most the
     * remainder of the collection timeout. Returns {@code null} if the lookup
     * failed or timed out. Do not call from the EDT.
     */
    public static Util.HardwareInfo getHardwareInfo() {
        CompletableFuture<Util.HardwareInfo> future = hardwareFuture;
        return future == null ? null : future.join();
    }

    /**
     * Attempts to acquire an OS-level advisory lock on a file in the per-version
     * cache directory. Called once at startup in GUI mode, before {@link #init()}.
     *
     * <p>
     * The lock is held by a {@link java.nio.channels.FileLock} whose lifecycle
     * is tied to the JVM process: the OS kernel releases it automatically when the
     * process exits by <em>any</em> means (normal exit, uncaught exception,
     * {@code SIGKILL}, OOM crash). Stale lock files left behind after a crash are
     * therefore impossible — the next launch will always succeed.
     *
     * <p>
     * If another instance already holds the lock a user-friendly dialog is shown
     * and the method returns {@code false}, allowing {@code main()} to exit cleanly
     * without opening any window or touching the Derby database.
     *
     * @return {@code true} if the lock was acquired and this instance may continue;
     *         {@code false} if another instance is running (caller should exit).
     */
    public static boolean acquireInstanceLock() {
        // Ensure the cache directory exists before we try to create the lock file.
        if (!APP_CACHE_DIR.exists()) {
            APP_CACHE_DIR.mkdirs();
        }
        java.io.File lockFile = new java.io.File(APP_CACHE_DIR, "jdm.lock");
        try {
            // Open (or create) the lock file. StandardOpenOption.CREATE ensures the
            // file exists; WRITE is required for FileLock.
            instanceLockChannel = java.nio.channels.FileChannel.open(
                    lockFile.toPath(),
                    java.nio.file.StandardOpenOption.CREATE,
                    java.nio.file.StandardOpenOption.WRITE);
            // tryLock() returns null (non-blocking) if another process holds the lock.
            instanceLock = instanceLockChannel.tryLock();
        } catch (java.io.IOException e) {
            Logger.getLogger(App.class.getName()).log(Level.WARNING,
                    "Could not open instance lock file: " + lockFile, e);
            // If we cannot even open the file (e.g. permissions), allow the app to
            // start rather than refusing to run on a technicality.
            return true;
        }

        if (instanceLock == null) {
            // Lock is held by another process — show a concise dialog, then bail.
            try {
                instanceLockChannel.close();
            } catch (java.io.IOException ignored) {
            }
            instanceLockChannel = null;

            // Show the dialog on the EDT (we have no window yet, so null parent is fine).
            javax.swing.SwingUtilities.invokeLater(() -> {
                javax.swing.JOptionPane.showMessageDialog(
                        null,
                        """
                                JDiskMark is already running.
                                Only one instance can be open at a time.
                                """,
                        "JDiskMark — Already Running",
                        javax.swing.JOptionPane.WARNING_MESSAGE);
                System.exit(0);
            });
            return false;
        }
        return true;
    }

    public static void checkPermission() {
        if (App.isLinux()) {
            isRoot = UtilsLinux.isRunningAsRoot();
        } else if (App.isMacOs()) {
            isRoot = UtilsMac.isRunningAsRoot();
        } else if (App.isWindows()) {
            isAdmin = UtilsWin.isRunningAsAdmin();
        }
        if (isRoot || isAdmin) {
            System.out.println("Running w elevated priviledges");
        }
    }

    public static void loadProfile(BenchmarkProfile profile) {
        try {
            activeProfile = profile;

            // TODO: later relocate into a BenchmarkConfiguration.java
            benchmarkType = profile.getBenchmarkType();
            blockSequence = profile.getBlockSequence();
            numOfThreads = profile.getNumThreads();
            numOfSamples = profile.getNumSamples();
            numOfBlocks = profile.getNumBlocks();
            blockSizeKb = profile.getBlockSizeKb();
            ioEngine = profile.getIoEngine();
            directEnable = profile.isDirectEnable();
            writeSyncEnable = profile.isWriteSyncEnable();
            sectorAlignment = profile.getSectorAlignment();
            multiFile = profile.isMultiFile();
            // Smart.smartEnable = profile.getEnableSmart();
        } finally {
            // the CLI must not overwrite the GUI's saved settings
            if (mode != Mode.CLI) {
                saveConfig();
            }
        }
    }

    public static void loadConfig() {
        if (PROPERTIES_FILE.exists()) {
            System.out.println("loading: " + PROPERTIES_FILE.getAbsolutePath());
        } else {
            // generate default properties file if it does not exist
            System.out.println(PROPERTIES_FILE + " does not exist generating...");
            saveConfig();
        }

        // read properties file
        if (p == null) {
            p = new Properties();
        }
        try {
            try (InputStream in = new FileInputStream(PROPERTIES_FILE)) {
                p.load(in);
            }
        } catch (IOException ex) {
            Logger.getLogger(App.class.getName()).log(Level.SEVERE, null, ex);
        }

        // configure settings from properties
        String value;

        // Remember previous state only to offer convenient one-click re-enable prompt.
        value = p.getProperty("sharePortal", "false");
        sharePortalPreviouslyEnabled = Boolean.parseBoolean(value);
        sharePortal = false; // always start disabled; prompt offered after window visible

        value = p.getProperty("shareSmartPortal", "false");
        shareSmartPortal = Boolean.parseBoolean(value);

        // #117 one-time first-run consent flag
        value = p.getProperty("portalConsentAsked", "false");
        portalConsentAsked = Boolean.parseBoolean(value);

        // Non-PII system identifier (blank on very first run; resolved in init())
        systemId = p.getProperty("systemId", "");

        Portal.uploadResourceLocator = p.getProperty("uploadResourceLocator", Portal.uploadResourceLocator);
        Portal.uploadProtocol = p.getProperty("uploadProtocol", Portal.uploadProtocol);

        // Migrate legacy locators that included the explicit :5000 port.
        // Uploads now go through Nginx on the standard HTTPS port (443).
        Portal.uploadResourceLocator = Portal.uploadResourceLocator
                .replace("jdiskmark.net:5000/", "jdiskmark.net/");

        value = p.getProperty("activeProfile", activeProfile.name());
        BenchmarkProfile previousActiveProfile = activeProfile;
        try {
            activeProfile = BenchmarkProfile.valueOf(value.toUpperCase());
        } catch (IllegalArgumentException e) {
            Logger.getLogger(App.class.getName()).log(
                    Level.WARNING,
                    "Invalid activeProfile value in properties file: \"{0}\". Falling back to default: {1}",
                    new Object[] { value, previousActiveProfile.name() });
            activeProfile = previousActiveProfile;
        }

        value = p.getProperty("benchmarkType", benchmarkType.name());
        try {
            benchmarkType = BenchmarkType.valueOf(value.toUpperCase());
        } catch (IllegalArgumentException e) {
            Logger.getLogger(App.class.getName()).log(
                    Level.WARNING,
                    "Invalid benchmarkType value in properties: \"{0}\", using default: {1}",
                    new Object[] { value, benchmarkType.name() });
        }

        value = p.getProperty("multiFile", String.valueOf(multiFile));
        multiFile = Boolean.parseBoolean(value);

        // last selected drive location; keep the default when it is not available
        value = p.getProperty("locationDir", "");
        if (!value.isBlank()) {
            File savedLocation = new File(value);
            if (savedLocation.isDirectory()) {
                locationDir = savedLocation;
                dataDir = new File(savedLocation.getAbsolutePath() + File.separator + DATADIRNAME);
            } else {
                Logger.getLogger(App.class.getName()).log(Level.INFO,
                        "Saved location {0} is not available, using the default", value);
            }
        }
        
        value = p.getProperty("smartEnable", String.valueOf(Smart.smartEnable));
        Smart.smartEnable = Boolean.parseBoolean(value);

        value = p.getProperty("autoRemoveData", String.valueOf(autoRemoveData));
        autoRemoveData = Boolean.parseBoolean(value);

        value = p.getProperty("autoReset", String.valueOf(autoReset));
        autoReset = Boolean.parseBoolean(value);

        value = p.getProperty("preventSleep", String.valueOf(preventSleep));
        preventSleep = Boolean.parseBoolean(value);

        value = p.getProperty("blockSequence", blockSequence.name());
        try {
            blockSequence = BlockSequence.valueOf(value.toUpperCase());
        } catch (IllegalArgumentException e) {
            Logger.getLogger(App.class.getName()).log(
                    Level.WARNING,
                    "Invalid blockSequence value in properties: \"{0}\", using default: {1}",
                    new Object[] { value, blockSequence.name() });
        }

        value = p.getProperty("numOfSamples", String.valueOf(numOfSamples));
        numOfSamples = Integer.parseInt(value);

        value = p.getProperty("numOfBlocks", String.valueOf(numOfBlocks));
        numOfBlocks = Integer.parseInt(value);

        value = p.getProperty("blockSizeKb", String.valueOf(blockSizeKb));
        blockSizeKb = Integer.parseInt(value);

        value = p.getProperty("numOfThreads", String.valueOf(numOfThreads));
        numOfThreads = Integer.parseInt(value);

        value = p.getProperty("ioEngine", ioEngine.name());
        try {
            ioEngine = IoEngine.valueOf(value.toUpperCase());
        } catch (IllegalArgumentException e) {
            Logger.getLogger(App.class.getName()).log(
                    Level.WARNING,
                    "Invalid ioEngine value in properties: " + value + ", using default: " + ioEngine.name(),
                    e);
        }

        value = p.getProperty("writeSyncEnable", String.valueOf(writeSyncEnable));
        writeSyncEnable = Boolean.parseBoolean(value);

        value = p.getProperty("directEnable", String.valueOf(directEnable));
        directEnable = Boolean.parseBoolean(value);

        value = p.getProperty("sectorAlignment", sectorAlignment.name());
        try {
            sectorAlignment = SectorAlignment.valueOf(value.toUpperCase());
        } catch (IllegalArgumentException e) {
            Logger.getLogger(App.class.getName()).log(
                    Level.WARNING,
                    "Invalid sectorAlignment value in properties: \"{0}\", using default: {1}",
                    new Object[] { value, sectorAlignment.name() });
        }

        value = p.getProperty("gcRetryEnabled", String.valueOf(GcDetector.gcRetryEnabled));
        GcDetector.gcRetryEnabled = Boolean.parseBoolean(value);

        value = p.getProperty("gcHintsEnabled", String.valueOf(GcDetector.gcHintsEnabled));
        GcDetector.gcHintsEnabled = Boolean.parseBoolean(value);

        value = p.getProperty("theme", Gui.theme.name());
        // Backward compat: "PATRIOT" was renamed to "OLD_GLORY" in v0.8.0.
        if ("PATRIOT".equals(value)) value = "OLD_GLORY";
        try {
            Gui.theme = Theme.valueOf(value);
        } catch (IllegalArgumentException e) {
            Logger.getLogger(App.class.getName()).log(
                    Level.WARNING,
                    "Invalid theme value in properties: \"{0}\", using default: {1}",
                    new Object[] { value, Gui.theme.name() });
        }

        value = p.getProperty("palette", String.valueOf(Gui.palette));
        // Backward compat: palette constants renamed in v0.8.0.
        value = switch (value) {
            case "BLUE_GREEN" -> "LAGOON";
            case "BARD_COOL"  -> "MARINE";
            case "BARD_WARM"  -> "EMBER";
            case "BETA"       -> "BETA_DARK";
            default -> value;
        };
        try {
            Gui.palette = Palette.valueOf(value);
        } catch (IllegalArgumentException e) {
            Logger.getLogger(App.class.getName()).log(
                    Level.WARNING,
                    "Invalid palette value in properties: \"{0}\", using default: {1}",
                    new Object[] { value, Gui.palette.name() });
        }

        value = p.getProperty("renderMode", rmOption.name());
        try {
            rmOption = RenderFrequencyMode.valueOf(value.toUpperCase());
        } catch (IllegalArgumentException e) {
            Logger.getLogger(App.class.getName()).log(
                    Level.WARNING,
                    "Invalid renderMode value in properties: \"{0}\", using default: {1}",
                    new Object[] { value, rmOption.name() });
        }

        value = p.getProperty("showMaxMin", String.valueOf(Gui.showMaxMin));
        Gui.showMaxMin = Boolean.parseBoolean(value);

        value = p.getProperty("showVolatilityBand", String.valueOf(Gui.showVolatilityBand));
        Gui.showVolatilityBand = Boolean.parseBoolean(value);

        value = p.getProperty("showBadges", String.valueOf(Gui.showBadges));
        Gui.showBadges = Boolean.parseBoolean(value);

        value = p.getProperty("showDriveAccess", String.valueOf(Gui.showDriveAccess));
        Gui.showDriveAccess = Boolean.parseBoolean(value);

        value = p.getProperty("showSingleOp", String.valueOf(Gui.showSingleOp));
        Gui.showSingleOp = Boolean.parseBoolean(value);
    }

    public static void saveConfig() {
        if (p == null) {
            p = new Properties();
        }

        // configure properties
        p.setProperty("sharePortal", String.valueOf(sharePortal));
        p.setProperty("shareSmartPortal", String.valueOf(shareSmartPortal));
        p.setProperty("portalConsentAsked", String.valueOf(portalConsentAsked)); // #117
        if (systemId != null && !systemId.isBlank()) {
            p.setProperty("systemId", systemId);
        }
        if (Portal.uploadResourceLocator != null) {
            p.setProperty("uploadResourceLocator", Portal.uploadResourceLocator);
        }
        if (Portal.uploadProtocol != null) {
            p.setProperty("uploadProtocol", Portal.uploadProtocol);
        }
        p.setProperty("activeProfile", activeProfile.name());
        // computed from live settings; drop the value persisted by older versions
        p.remove("profileModified");
        p.setProperty("benchmarkType", benchmarkType.name());
        p.setProperty("multiFile", String.valueOf(multiFile));
        // a batch points locationDir at each batch drive temporarily; keep the user's choice
        if (locationDir != null && !batchRunning) {
            p.setProperty("locationDir", locationDir.getAbsolutePath());
        }
        p.setProperty("smartEnable", String.valueOf(Smart.smartEnable));
        p.setProperty("autoRemoveData", String.valueOf(autoRemoveData));
        p.setProperty("autoReset", String.valueOf(autoReset));
        p.setProperty("preventSleep", String.valueOf(preventSleep));
        p.setProperty("blockSequence", blockSequence.name());
        p.setProperty("numOfSamples", String.valueOf(numOfSamples));
        p.setProperty("numOfBlocks", String.valueOf(numOfBlocks));
        p.setProperty("blockSizeKb", String.valueOf(blockSizeKb));
        p.setProperty("numOfThreads", String.valueOf(numOfThreads));
        p.setProperty("ioEngine", ioEngine.name());
        p.setProperty("writeSyncEnable", String.valueOf(writeSyncEnable));
        p.setProperty("directEnable", String.valueOf(directEnable));
        p.setProperty("sectorAlignment", sectorAlignment.name());
        p.setProperty("gcRetryEnabled", String.valueOf(GcDetector.gcRetryEnabled));
        p.setProperty("gcHintsEnabled", String.valueOf(GcDetector.gcHintsEnabled));
        // display properties
        p.setProperty("theme", Gui.theme.name());
        p.setProperty("palette", Gui.palette.name());
        p.setProperty("renderMode", rmOption.name());
        p.setProperty("showMaxMin", String.valueOf(Gui.showMaxMin));
        p.setProperty("showVolatilityBand", String.valueOf(Gui.showVolatilityBand));
        p.setProperty("showBadges", String.valueOf(Gui.showBadges));
        p.setProperty("showDriveAccess", String.valueOf(Gui.showDriveAccess));
        p.setProperty("showSingleOp", String.valueOf(Gui.showSingleOp));

        // write properties file
        try {
            File parent = PROPERTIES_FILE.getParentFile();
            if (parent != null && !parent.exists()) {
                parent.mkdirs();
            }
            try (OutputStream out = new FileOutputStream(PROPERTIES_FILE)) {
                p.store(out, "JDiskMark " + VERSION + " Properties File");
            }
        } catch (IOException ex) {
            Logger.getLogger(SelectDriveFrame.class.getName()).log(Level.SEVERE, null, ex);
        }
    }

    /**
     * Creates a point-in-time snapshot of the current settings.
     *
     * @return the configuration for benchmarking
     */
    public static BenchmarkConfig getConfig() {
        BenchmarkConfig config = new BenchmarkConfig();
        config.setAppVersion(VERSION);
        config.setProfile(activeProfile);
        config.setProfileModified(isProfileModified());
        config.setBenchmarkType(benchmarkType);
        config.setBlockOrder(blockSequence);
        config.setNumBlocks(numOfBlocks);
        config.setBlockSize((long) blockSizeKb * KILOBYTE);
        config.setNumSamples(numOfSamples);
        config.setNumThreads(numOfThreads);
        config.setTxSize(targetOperationTxSizeKb());
        config.setIoEngine(ioEngine);
        config.setDirectIoEnabled(directEnable);
        config.setWriteSyncEnabled(writeSyncEnable);
        config.setSectorAlignment(sectorAlignment);
        config.setGcRetryEnabled(GcDetector.gcRetryEnabled);
        config.setGcHintsEnabled(GcDetector.gcHintsEnabled);
        config.setMultiFileEnabled(multiFile);
        config.setTestDir(dataDir.getAbsolutePath());
        return config;
    }

    /**
     * Whether the live settings differ from the active profile's defaults.
     * Computed on demand so programmatic UI updates can't leave it stale.
     * GC options are not part of a profile and are not compared.
     */
    public static boolean isProfileModified() {
        BenchmarkProfile p = activeProfile;
        if (p == null) return true;
        return benchmarkType != p.getBenchmarkType()
            || blockSequence != p.getBlockSequence()
            || numOfThreads != p.getNumThreads()
            || numOfSamples != p.getNumSamples()
            || numOfBlocks != p.getNumBlocks()
            || blockSizeKb != p.getBlockSizeKb()
            || ioEngine != p.getIoEngine()
            || directEnable != p.isDirectEnable()
            || writeSyncEnable != p.isWriteSyncEnable()
            || sectorAlignment != p.getSectorAlignment()
            || multiFile != p.isMultiFile();
    }

    public static boolean hasReadOperation() {
        return benchmarkType == BenchmarkType.READ || benchmarkType == BenchmarkType.READ_WRITE;
    }

    public static boolean hasWriteOperation() {
        return benchmarkType == BenchmarkType.WRITE || benchmarkType == BenchmarkType.READ_WRITE;
    }

    public static String getConfigString() {
        StringBuilder sb = new StringBuilder();
        sb.append("Config for JDiskMark ").append(VERSION).append('\n');
        sb.append("readTest: ").append(hasReadOperation()).append('\n');
        sb.append("writeTest: ").append(hasWriteOperation()).append('\n');
        sb.append("locationDir: ").append(locationDir).append('\n');
        sb.append("multiFile: ").append(multiFile).append('\n');


        sb.append("autoRemoveData: ").append(autoRemoveData).append('\n');
        sb.append("autoReset: ").append(autoReset).append('\n');
        sb.append("preventSleep: ").append(preventSleep).append('\n');
        sb.append("blockSequence: ").append(blockSequence).append('\n');
        sb.append("numOfFiles: ").append(numOfSamples).append('\n');
        sb.append("numOfBlocks: ").append(numOfBlocks).append('\n');
        sb.append("blockSizeKb: ").append(blockSizeKb).append('\n');
        sb.append("numOfThreads: ").append(numOfThreads).append('\n');
        sb.append("benchmarkType: ").append(benchmarkType).append('\n');
        sb.append("ioEngine: ").append(ioEngine).append('\n');
        sb.append("writeSyncEnable: ").append(writeSyncEnable).append('\n');
        sb.append("directEnable: ").append(directEnable).append('\n');
        sb.append("palette: ").append(Gui.palette).append('\n');
        sb.append("showMaxMin: ").append(Gui.showMaxMin).append('\n');
        sb.append("showVolatilityBand: ").append(Gui.showVolatilityBand).append('\n');
        sb.append("showBadges: ").append(Gui.showBadges).append('\n');
        return sb.toString();
    }

    public static void loadBenchmarks() {
        if (verbose) {
            System.out.println("loading benchmarks");
        }

        // populate benchmark and operation map w runs from db
        benchmarks.clear();
        operations.clear();
        List<Benchmark> results = archiveViewActive ? Benchmark.findArchived() : Benchmark.findActive();
        results.stream().forEach((Benchmark run) -> {
            benchmarks.put(run.getStartTimeString(), run);
            for (BenchmarkOperation o : run.getOperations()) {
                operations.put(o.getStartTimeString(), o);
            }
        });
        // runs not saved to the database are only in memory; keep them in the active view
        if (!archiveViewActive) {
            for (Benchmark run : unsavedRuns) {
                putRun(run);
            }
        }

        // populate gui table
        if (mode == Mode.GUI) {
            Gui.runPanel.clearTable();
            for (Benchmark run : benchmarks.values()) {
                Gui.runPanel.addRun(run);
            }
        }
    }

    // completed runs that were not saved to the database (auto save off or the
    // save failed); session only, merged into the active view by loadBenchmarks
    private static final List<Benchmark> unsavedRuns = new ArrayList<>();

    private static void putRun(Benchmark run) {
        benchmarks.put(run.getStartTimeString(), run);
        for (BenchmarkOperation o : run.getOperations()) {
            operations.put(o.getStartTimeString(), o);
        }
    }

    /**
     * True when the run has a database row. A failed save can still leave an id
     * assigned by persist(), so the recorded save outcome is checked too.
     */
    public static boolean isSavedRun(Benchmark run) {
        return run.getId() != null && !run.hasUploadOnlyId()
                && unsavedRuns.stream().noneMatch(r -> r == run);
    }

    /**
     * Lists a just-completed run in the Benchmarks table. EDT only, so it cannot
     * interleave with an archive view switch. In archive view the table shows
     * archived runs only, so a new run stays out of it; leaving the view reloads
     * saved runs from the database and re-adds unsaved ones from memory.
     *
     * @param saved whether the run was saved to the database
     * @return true when the run was listed
     */
    public static boolean addCompletedRun(Benchmark run, boolean saved) {
        if (!saved) {
            unsavedRuns.add(run);
        }
        if (archiveViewActive) {
            return false;
        }
        putRun(run);
        if (mode == Mode.GUI && Gui.runPanel != null) {
            Gui.runPanel.addRun(run);
        }
        return true;
    }

    public static void deleteAllBenchmarks() {
        Benchmark.deleteAll();
        Batch.deleteAll();
        unsavedRuns.clear();
        benchmarks.clear();
        loadBenchmarks();
    }

    // only tested for single delete but should work
    public static void deleteBenchmarks(List<UUID> benchmarkIds) {
        Benchmark.delete(benchmarkIds);
        benchmarks.clear(); // clear the cache
        loadBenchmarks();
    }

    public static void archiveBenchmarks(List<UUID> benchmarkIds) {
        if (benchmarkIds.isEmpty())
            return;
        Benchmark.archive(benchmarkIds);
        benchmarks.clear();
        loadBenchmarks();
    }

    public static void unarchiveBenchmarks(List<UUID> benchmarkIds) {
        if (benchmarkIds.isEmpty())
            return;
        Benchmark.unarchive(benchmarkIds);
        benchmarks.clear();
        loadBenchmarks();
    }

    /** Logger name for Events tab lines in the log file, so they can be filtered (#264). */
    public static final String EVENTS_LOGGER = "jdiskmark.events";

    /**
     * Writes an event to the log file only. The console already receives events
     * via stdout/stderr, so the root ConsoleHandler is bypassed to avoid duplicates.
     */
    private static void logEvent(Level level, String message, Throwable thrown) {
        LogRecord record = new LogRecord(level, message);
        record.setLoggerName(EVENTS_LOGGER);
        record.setThrown(thrown);
        for (Handler h : Logger.getLogger("").getHandlers()) {
            if (h instanceof FileHandler) {
                h.publish(record);
            }
        }
    }

    /** Failure event: red in the Events tab, {@code SEVERE} in the log file. */
    public static void err(String message) {
        err(message, null);
    }

    /** Like {@link #err(String)}, with the stack trace of {@code thrown} written to the log file. */
    public static void err(String message, Throwable thrown) {
        logEvent(Level.SEVERE, message, thrown);
        String formattedMsg = formatWithTimestamp(message);
        switch (mode) {
            case GUI -> {
                System.err.println(formattedMsg);
                noteEventsAttention();
                if (Gui.mainFrame != null) {
                    SwingUtilities.invokeLater(() -> Gui.mainFrame.err(formattedMsg));
                }
            }
            case CLI -> System.err.println(formattedMsg);
        }
    }

    /** Like {@link #err(String)} for recoverable problems: amber in the Events tab, {@code WARNING} in the log file. */
    public static void warn(String message) {
        warn(message, null);
    }

    /** Like {@link #warn(String)}, with the stack trace of {@code thrown} written to the log file. */
    public static void warn(String message, Throwable thrown) {
        logEvent(Level.WARNING, message, thrown);
        String formattedMsg = formatWithTimestamp(message);
        switch (mode) {
            case GUI -> {
                System.err.println(formattedMsg);
                noteEventsAttention();
                if (Gui.mainFrame != null) {
                    SwingUtilities.invokeLater(() -> Gui.mainFrame.warn(formattedMsg));
                }
            }
            case CLI -> System.err.println(formattedMsg);
        }
    }

    /** During a single benchmark run, brings the Events tab forward so problems are seen. */
    private static void noteEventsAttention() {
        if (state != State.DISK_TEST_STATE || batchRunning) return;
        Gui.eventsNeedAttention = true;
        SwingUtilities.invokeLater(() -> Gui.selectBottomTab(org.metricus.jdm.ui.Tabs.BOTTOM_EVENTS));
    }

    /** Information event: normal in the Events tab, {@code INFO} in the log file. */
    public static void msg(String message) {
        logEvent(Level.INFO, message, null);
        String formattedMsg = formatWithTimestamp(message);
        switch (mode) {
            case GUI -> {
                if (Gui.mainFrame != null) {
                    SwingUtilities.invokeLater(() -> Gui.mainFrame.msg(formattedMsg));
                }
            }
            case CLI -> System.out.println(formattedMsg);
        }
    }

    public static void cancelBenchmark() {
        if (worker == null) {
            msg("worker is null abort...");
            return;
        }
        worker.cancel(true);
    }

    public static void startBenchmark() {

        // clear the selected benchmark and operation
        App.benchmark = null;
        App.operation = null;

        DriveChecker.Result access = validateTargetDirectory(locationDir);
        if (!access.ok()) {
            err("Benchmark aborted: " + access.message().lines().findFirst().orElse("")
                    + " (" + locationDir + ")");
            if (mode == Mode.GUI && Gui.mainFrame != null) {
                DriveCheckDialogs.show(access);
            }
            return;
        }

        // 1. check that there isn't already a worker in progress
        if (state == State.DISK_TEST_STATE) {
            msg("Test in progress, aborting...");
            return;
        }
        if (batchRunning) {
            msg("Batch in progress, aborting...");
            return;
        }
        if (BenchmarkRunner.previousWorkersRunning()) {
            err("Threads of the previous benchmark are still running, benchmark aborted. "
                    + "Wait for them to finish or restart JDiskMark.");
            return;
        }

        // 2. check enough disk space for the configured benchmark
        DriveChecker.Result check = DriveChecker.checkDiskSpace(locationDir);
        if (check.ok()) {
            check = DriveChecker.checkMaxFileSize(locationDir);
        }
        if (!check.ok()) {
            if (mode == Mode.GUI && Gui.mainFrame != null) {
                DriveCheckDialogs.show(check);
            }
            return;
        }

        // 3. update state
        Gui.eventsNeedAttention = false;
        state = State.DISK_TEST_STATE;
        if (mode == Mode.GUI) {
            Gui.mainFrame.adjustSensitivity();
        }

        // 4. create data dir reference
        dataDir = new File(locationDir.getAbsolutePath() + File.separator + DATADIRNAME);
        LockedTestData.awaitStartupCleanup();

        // 5. remove existing test data if present; abort if it can't be removed
        // so the run doesn't fail on a locked or stale test file. Test data an
        // earlier Direct I/O run left locked on this drive can't be removed
        // until JDiskMark exits, so this run uses a fresh folder instead (#268).
        if (LockedTestData.hasLocked(locationDir)) {
            dataDir = LockedTestData.nextRunDir(locationDir);
            msg("Test data from an earlier Direct I/O run on this drive is locked until "
                    + "JDiskMark closes (" + LockedTestData.describe(locationDir)
                    + "); this run uses " + dataDir);
        } else if (autoRemoveData && dataDir.exists()) {
            String failure = Util.deleteDirectoryReason(dataDir);
            if (failure != null) {
                err("Unable to delete existing test data, benchmark aborted: " + failure
                        + ". Close any program using it or restart JDiskMark, then try again.");
                Util.removeDirectoryAfterExit(dataDir);
                state = State.IDLE_STATE;
                if (mode == Mode.GUI) {
                    Gui.mainFrame.adjustSensitivity();
                }
                return;
            }
            if (verbose) {
                msg("Removed existing data dir: " + dataDir);
            }
        }

        // 6. create the data dir and make sure it is usable; a folder deleted
        // while another program has it open can vanish later in the run
        String dirFailure = Util.prepareDirectory(dataDir);
        if (dirFailure != null) {
            err("Unable to create test data folder, benchmark aborted: " + dirFailure);
            state = State.IDLE_STATE;
            if (mode == Mode.GUI) {
                Gui.mainFrame.adjustSensitivity();
            }
            return;
        }

        // 7. start benchmark job thread
        switch (mode) {
            case GUI -> {
                worker = new BenchmarkWorker();
                worker.addPropertyChangeListener(new Gui.WorkerProgressListener());
                worker.execute();
            }
            case CLI -> {
                ExecutorService executor = Executors.newFixedThreadPool(1);
                BenchmarkCallable benchmarkCallable = new BenchmarkCallable();
                cliResult = executor.submit(benchmarkCallable);
            }
        }
    }

    // currently only used by cli implementation, assess if gui switch should
    // be removed or a common blocking pattern is recommended
    public static void waitBenchmarkDone() {
        switch (mode) {
            case GUI -> {
                try {
                    benchmark = worker.get();
                } catch (InterruptedException | ExecutionException e) {
                    Logger.getLogger(App.class.getName()).log(Level.SEVERE, null, e);
                }
            }
            case CLI -> {
                if (cliResult == null) {
                    return;
                }
                try {
                    benchmark = cliResult.get();
                } catch (InterruptedException | ExecutionException e) {
                    Throwable cause = (e instanceof ExecutionException && e.getCause() != null)
                            ? e.getCause() : e;
                    if (cause instanceof java.util.concurrent.CancellationException) {
                        err(cause.getMessage());
                    } else {
                        err("Benchmark failed: " + cause.getMessage(), cause);
                    }
                }
            }
        }
        if (benchmark != null) {
            msg(benchmark.toResultString());
        }
    }

    public static long targetSampleSizeKb() {
        return (long) blockSizeKb * numOfBlocks;
    }

    public static long targetOperationTxSizeKb() {
        return (long) blockSizeKb * numOfBlocks * numOfSamples;
    }

    public static long targetBenchmarkTxSizeKb() {
        long operationTxSize = targetOperationTxSizeKb();
        switch (benchmarkType) {
            case WRITE -> {
                return operationTxSize;
            }
            case READ, READ_WRITE -> {
                return 2L * operationTxSize;
            }
            default -> throw new IllegalStateException("Unexpected value: " + benchmarkType);
        }
    }

    public static synchronized void updateMetrics(Sample s) {
        // completion count, not sample number: threads complete their ranges out of order (#337)
        int n = (s.getType() == Sample.Type.WRITE ? wWindowCount : rWindowCount) + 1;
        double bwMbSec = s.getBwMbSec();
        if (s.getType() == Sample.Type.WRITE) {
            if (wMax == -1 || wMax < bwMbSec) {
                wMax = bwMbSec;
            }
            if (wMin == -1 || wMin > bwMbSec) {
                wMin = bwMbSec;
            }
            // cumulative average bw
            if (wAvg == -1) {
                wAvg = bwMbSec;
            } else {
                wAvg = (((double) (n - 1) * wAvg) + bwMbSec) / (double) n;
            }
            // cumulative access time
            if (wAcc == -1) {
                wAcc = s.getAccessTimeMs();
            } else {
                wAcc = (((double) (n - 1) * wAcc) + s.getAccessTimeMs()) / (double) n;
            }
            // update sample
            s.setAvg(wAvg);
            s.setMax(wMax);
            s.setMin(wMin);
            s.setCumAccTimeMs(wAcc);
            // rolling window std dev for volatility band
            int wi = (n - 1) % BAND_WINDOW;
            if (wWindowCount >= BAND_WINDOW) {
                double old = wBwWindow[wi];
                wWindowSum -= old;
                wWindowSumSq -= old * old;
            }
            wBwWindow[wi] = bwMbSec;
            wWindowSum += bwMbSec;
            wWindowSumSq += bwMbSec * bwMbSec;
            wWindowCount++;
            int wn = Math.min(wWindowCount, BAND_WINDOW);
            if (wn >= 2) {
                double mean = wWindowSum / wn;
                double variance = (wWindowSumSq / wn) - (mean * mean);
                s.setStdDev(Math.sqrt(Math.max(0, variance)));
            }
        } else {
            if (rMax == -1 || rMax < bwMbSec) {
                rMax = bwMbSec;
            }
            if (rMin == -1 || rMin > bwMbSec) {
                rMin = bwMbSec;
            }
            // cumulative bw
            if (rAvg == -1) {
                rAvg = bwMbSec;
            } else {
                rAvg = (((double) (n - 1) * rAvg) + bwMbSec) / (double) n;
            }
            // cumulative access time
            if (rAcc == -1) {
                rAcc = s.getAccessTimeMs();
            } else {
                rAcc = (((double) (n - 1) * rAcc) + s.getAccessTimeMs()) / (double) n;
            }
            // update sample
            s.setAvg(rAvg);
            s.setMax(rMax);
            s.setMin(rMin);
            s.setCumAccTimeMs(rAcc);
            // rolling window std dev for volatility band
            int ri = (n - 1) % BAND_WINDOW;
            if (rWindowCount >= BAND_WINDOW) {
                double old = rBwWindow[ri];
                rWindowSum -= old;
                rWindowSumSq -= old * old;
            }
            rBwWindow[ri] = bwMbSec;
            rWindowSum += bwMbSec;
            rWindowSumSq += bwMbSec * bwMbSec;
            rWindowCount++;
            int rn = Math.min(rWindowCount, BAND_WINDOW);
            if (rn >= 2) {
                double mean = rWindowSum / rn;
                double variance = (rWindowSumSq / rn) - (mean * mean);
                s.setStdDev(Math.sqrt(Math.max(0, variance)));
            }
        }
    }

    static public void resetSequence() {
        nextSampleNumber = 1;
    }

    static public void resetTestData() {
        nextSampleNumber = 1;
        wAvg = -1;
        wMax = -1;
        wMin = -1;
        wAcc = -1;
        wIops = -1;
        rAvg = -1;
        rMax = -1;
        rMin = -1;
        rAcc = -1;
        rIops = -1;
        wBwWindow = new double[BAND_WINDOW];
        rBwWindow = new double[BAND_WINDOW];
        wWindowCount = 0; rWindowCount = 0;
        wWindowSum = 0; rWindowSum = 0;
        wWindowSumSq = 0; rWindowSumSq = 0;
    }

    /**
     * Get a string summary of current drive capacity info
     *
     * @return String summarizing the drive information.
     */
    static public String getDriveInfo() {
        if (locationDir == null) {
            return LOCATION_NOT_SELECTED_ERROR;
        }
        DriveDetailsCache.Details details = DriveDetailsCache.get(locationDir);
        String driveModel = details.model();
        String partitionId = details.partitionId();
        DiskUsageInfo usageInfo;
        try {
            usageInfo = Util.getDiskUsage(locationDir.toString());
        } catch (IOException | InterruptedException ex) {
            usageInfo = new DiskUsageInfo();
            Logger.getLogger(App.class.getName()).log(Level.SEVERE, null, ex);
        }
        return driveModel + " - " + partitionId + ": " + usageInfo.getUsageTitleDisplay();
    }

    static public String getDriveModel() {
        if (locationDir == null) {
            return LOCATION_NOT_SELECTED_ERROR;
        }
        return Util.getDriveModel(locationDir);
    }

    static public String getDriveCapacity() {
        if (locationDir == null) {
            return LOCATION_NOT_SELECTED_ERROR;
        }
        DiskUsageInfo usageInfo;
        try {
            usageInfo = Util.getDiskUsage(locationDir.toString());
        } catch (IOException | InterruptedException ex) {
            usageInfo = new DiskUsageInfo();
            Logger.getLogger(App.class.getName()).log(Level.SEVERE, null, ex);
        }
        return usageInfo.getUsageTitleDisplay();
    }

    /**
     * This sets the location directory and configures the data directory within it.
     *
     * @param directory the dir to store
     */
    static public void setLocationDir(File directory) {
        locationDir = directory;
        dataDir = new File(locationDir.getAbsolutePath() + File.separator + DATADIRNAME);
        // --- Event: drive location changed ---
        msg("Drive location set to: " + locationDir.getAbsolutePath());
    }

    /**
     * Windows only: restarts JDiskMark so Direct I/O test data Java keeps
     * locked is freed (#268). The config is saved by the shutdown hook; the new
     * instance starts after this process has ended and the locked folders are
     * removed.
     */
    static public void restart() {
        Util.relaunchAfterExit(relaunchCommand());
        System.exit(0);
    }

    /** Command that starts this JDiskMark again: the jpackage launcher, or java with the same options. */
    private static List<String> relaunchCommand() {
        String appPath = System.getProperty("jpackage.app-path");
        if (appPath != null && !appPath.isBlank()) {
            return List.of(appPath);
        }
        File bin = new File(System.getProperty("java.home"), "bin");
        File javaw = new File(bin, "javaw.exe");
        List<String> cmd = new java.util.ArrayList<>();
        cmd.add((javaw.exists() ? javaw : new File(bin, "java.exe")).getAbsolutePath());
        cmd.addAll(java.lang.management.ManagementFactory.getRuntimeMXBean().getInputArguments());
        cmd.add("-cp");
        cmd.add(System.getProperty("java.class.path"));
        cmd.add(App.class.getName());
        return cmd;
    }
}
