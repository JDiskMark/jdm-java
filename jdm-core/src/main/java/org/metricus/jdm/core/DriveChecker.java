package org.metricus.jdm.core;

import java.io.File;
import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.metricus.jdm.App;
import org.metricus.jdm.core.BenchmarkRunner;
import org.metricus.jdm.model.BenchmarkProfile;
import org.metricus.jdm.util.LockedTestData;

/**
 * Pre-benchmark checks on a target location. Checks report problems through a
 * {@link Result} and never show UI; see {@code ui.DriveCheckDialogs}.
 */
public class DriveChecker {

    private static final Logger LOG = Logger.getLogger(DriveChecker.class.getName());

    private static final double SPACE_MARGIN = 1.10;
    private static final long MIN_MARGIN_BYTES = 10L * 1024 * 1024; // 10 MB

    /** Why a check failed. */
    public enum Problem {
        NO_LOCATION, NO_ACCESS,
        INSUFFICIENT_SPACE, SPACE_HELD_BY_LOCKED_DATA, FILE_TOO_LARGE
    }

    /**
     * Outcome of a check. {@code problem} is {@code null} when the check passed.
     * {@code requiredBytes} and {@code availableBytes} are set for the disk
     * space and file size problems, otherwise 0.
     */
    public record Result(Problem problem, String message, File location,
            long requiredBytes, long availableBytes) {

        static final Result OK = new Result(null, null, null, 0, 0);

        static Result fail(Problem problem, String message, File location) {
            return new Result(problem, message, location, 0, 0);
        }

        public boolean ok() { return problem == null; }
    }

    /**
     * Read and write access to a directory as found by {@link #probeAccess}.
     */
    public record Access(boolean read, boolean write) {
        public boolean ok() { return read && write; }
    }

    /**
     * Probes access by listing {@code dir} and by creating a temporary folder in
     * it with a small file inside, writing and reading the file, then deleting
     * both. This mirrors a benchmark, which creates its test data folder and
     * writes, reads and deletes files in it; a folder is used because some
     * locations (e.g. {@code C:\}) allow creating folders but not files.
     * Unlike {@link File#canWrite()}, which on Windows only reflects the read-only
     * attribute, this honours file system permissions (Windows ACLs, POSIX
     * ownership and mode, read-only mounts).
     * @param dir an existing directory
     * @return the access found
     */
    public static Access probeAccess(File dir) {
        Path p = dir.toPath();
        boolean read;
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(p)) {
            read = true;
        } catch (IOException | SecurityException e) {
            read = false;
        }
        boolean write;
        boolean fileRead = true;
        try {
            Path probeDir = Files.createTempDirectory(p, ".jdm-access-");
            try {
                Path probe = probeDir.resolve("probe.tmp");
                try {
                    Files.write(probe, new byte[] { 0 });
                    try {
                        Files.readAllBytes(probe);
                    } catch (IOException | SecurityException e) {
                        fileRead = false;
                    }
                } finally {
                    Files.deleteIfExists(probe);
                }
            } finally {
                Files.deleteIfExists(probeDir);
            }
            write = true;
        } catch (IOException | SecurityException e) {
            write = false;
        }
        return new Access(read && fileRead, write);
    }

    /** Explains that the permissions on {@code dir} do not allow a benchmark. */
    static String permissionMessage(File dir, Access access) {
        return """
                The permissions on this location do not allow benchmarking.

                    Location : %s
                    Read     : %s
                    Write    : %s

                A benchmark creates, writes, reads and deletes test files here.
                Choose a different drive or folder, or have the owner or an
                administrator give your account read and write permission.

                Windows also denies access to a folder that was deleted while
                another program (e.g. File Explorer) still has it open; close
                that program and try again."""
                .formatted(dir, access.read() ? "allowed" : "denied",
                        access.write() ? "allowed" : "denied");
    }

    /**
     * Validates a target directory for benchmarking without changing it. The
     * "jdm-data" folder is only created when a benchmark runs
     * ({@code Util.prepareDirectory}), so this probes an existing "jdm-data",
     * whose permissions may differ from its location, or else the location.
     * @param targetLocation location to validate
     * @return the check result
     */
    public static Result validateTargetDirectory(File targetLocation) {

        if (targetLocation == null) {
            String msg = "Target location is null";
            LOG.log(Level.SEVERE, msg);
            return Result.fail(Problem.NO_LOCATION, msg, null);
        }
        if (!targetLocation.isDirectory()) {
            String msg = "Target location not found: " + targetLocation;
            LOG.log(Level.WARNING, msg);
            return Result.fail(Problem.NO_LOCATION, msg, targetLocation);
        }

        File dataDir = new File(targetLocation, App.DATADIRNAME);
        if (dataDir.exists() && !dataDir.isDirectory()) {
            // a run would fail to create the folder, and removing old test data would delete this file
            String msg = "A file named " + App.DATADIRNAME + " already exists at " + targetLocation
                    + ".\nRename or remove it, or choose a different location.";
            LOG.log(Level.WARNING, msg);
            return Result.fail(Problem.NO_LOCATION, msg, targetLocation);
        }
        File probeDir = dataDir.isDirectory() ? dataDir : targetLocation;
        Access access = probeAccess(probeDir);
        if (!access.ok()) {
            String msg = permissionMessage(probeDir, access);
            LOG.log(Level.WARNING, msg);
            return Result.fail(Problem.NO_ACCESS, msg, targetLocation);
        }
        return Result.OK;
    }

    /**
     * Checks whether the target location has enough usable disk space for the
     * configured benchmark, including a safety margin ({@link #withMargin}).
     * Old test data the run deletes first counts as available.
     *
     * @param locationDir the benchmark target directory
     * @return the check result; {@code requiredBytes} includes the margin
     */
    public static Result checkDiskSpace(File locationDir) {
        // single-file holds one region per sample, so both modes need the full size
        long requiredWithMargin = withMargin(dataBytes(App.blockSizeKb, App.numOfBlocks, App.numOfSamples));

        long usableSpace = locationDir.getUsableSpace();
        if (usableSpace >= requiredWithMargin) {
            return Result.OK;
        }
        // only walk the old test data when free space alone is not enough
        long availableBytes = usableSpace + reclaimableBytes(locationDir, App.autoRemoveData);
        if (availableBytes >= requiredWithMargin) {
            return Result.OK;
        }

        // Space held by Direct I/O test data Java keeps locked until exit (#268)
        long held = LockedTestData.lockedBytes(locationDir);
        if (held > 0 && availableBytes + held >= requiredWithMargin) {
            String msg = String.format(
                    "Not enough disk space to run benchmark.%n"
                  + "Required : %s (+ 10%% margin)%n"
                  + "Available: %s on %s%n"
                  + "Locked   : %s of earlier Direct I/O test data, freed when JDiskMark restarts",
                    formatBytes(requiredWithMargin),
                    formatBytes(availableBytes),
                    locationDir.getAbsolutePath(),
                    LockedTestData.describe(locationDir));
            App.err(msg);
            return new Result(Problem.SPACE_HELD_BY_LOCKED_DATA, msg, locationDir,
                    requiredWithMargin, availableBytes);
        }

        String msg = String.format(
                "Not enough disk space to run benchmark.%n"
              + "Required : %s (+ 10%% margin)%n"
              + "Available: %s on %s",
                formatBytes(requiredWithMargin),
                formatBytes(availableBytes),
                locationDir.getAbsolutePath());

        App.err(msg);
        return new Result(Problem.INSUFFICIENT_SPACE, msg, locationDir,
                requiredWithMargin, availableBytes);
    }

    // ---------------------------------------------------------------------
    // Space estimates, shared by the single-run and batch checks (#207, #300)
    // ---------------------------------------------------------------------

    /** Bytes of test data a run writes: samples x blocks x block size. */
    public static long dataBytes(long blockSizeKb, long numBlocks, long numSamples) {
        return blockSizeKb * numBlocks * numSamples * App.KILOBYTE;
    }

    /** Bytes of test data a run of {@code profile} writes. */
    public static long dataBytes(BenchmarkProfile profile) {
        return dataBytes(profile.getBlockSizeKb(), profile.getNumBlocks(), profile.getNumSamples());
    }

    /**
     * {@code dataBytes} plus a 10% safety margin (at least 10 MB) for file
     * system metadata, journaling and rounding.
     */
    public static long withMargin(long dataBytes) {
        return dataBytes + Math.max((long) (dataBytes * (SPACE_MARGIN - 1.0)), MIN_MARGIN_BYTES);
    }

    /**
     * Space a run at {@code location} can use: free space plus the old test
     * data in {@code jdm-data} the run deletes before it starts.
     *
     * @param deletesOldData whether the run deletes the old test data first
     */
    public static long availableBytes(File location, boolean deletesOldData) {
        return location.getUsableSpace() + reclaimableBytes(location, deletesOldData);
    }

    /**
     * Old test data a run deletes first. While earlier Direct I/O test data is
     * locked (#268) the run uses a fresh folder and deletes nothing.
     */
    static long reclaimableBytes(File location, boolean deletesOldData) {
        if (!deletesOldData || LockedTestData.hasLocked(location)) return 0;
        return LockedTestData.sizeOf(new File(location, App.DATADIRNAME));
    }

    /**
     * True when {@code profile} writes with Direct I/O through the modern
     * engine, which Java can leave locked on Windows FAT32/exFAT (#257, #268).
     */
    public static boolean usesDirectIo(BenchmarkProfile profile) {
        return profile.isDirectEnable() && profile.getIoEngine() == App.IoEngine.MODERN;
    }

    /** A selected profile that won't fit on a drive, and the space its run needs. */
    public record ProfileNeed(BenchmarkProfile profile, long requiredBytes) {}

    /**
     * A drive where some selected profiles won't fit; the batch skips those runs.
     * {@code lockedBytes} is earlier Direct I/O test data freed by a restart.
     */
    public record SpaceShortfall(File drive, File location, long availableBytes,
            long lockedBytes, List<ProfileNeed> profiles) {}

    /**
     * Checks, before a batch starts, which runs won't have enough space (#300).
     * A batch run deletes the previous run's test data first, so each run needs
     * room for its own data only, except where Java keeps Direct I/O test data
     * locked until exit and it piles up run after run.
     *
     * @param drives          the selected drives (mount points)
     * @param profiles        the selected profiles, in run order
     * @param keepsLockedData whether a drive keeps Direct I/O test data locked
     *                        during this batch (Windows FAT32/exFAT, Direct I/O kept)
     * @return the drives with runs that won't fit; empty when everything fits
     */
    public static List<SpaceShortfall> checkBatchSpace(List<File> drives,
            List<BenchmarkProfile> profiles, Predicate<File> keepsLockedData) {
        List<SpaceShortfall> shortfalls = new ArrayList<>();
        for (File drive : drives) {
            File location = resolveLocationForRoot(drive);
            if (location == null) location = drive;
            if (!location.isDirectory()) continue; // the run itself reports a missing drive
            boolean keepsLocked = keepsLockedData.test(drive);
            long available = location.getUsableSpace();
            List<ProfileNeed> runsThatDoNotFit = profilesThatDoNotFit(profiles, available, keepsLocked);
            if (!runsThatDoNotFit.isEmpty()) {
                // only walk the old test data (slow on USB drives) when free space alone is short
                available += reclaimableBytes(location, true);
                runsThatDoNotFit = profilesThatDoNotFit(profiles, available, keepsLocked);
            }
            if (!runsThatDoNotFit.isEmpty()) {
                shortfalls.add(new SpaceShortfall(drive, location, available,
                        LockedTestData.lockedBytes(location), runsThatDoNotFit));
            }
        }
        return shortfalls;
    }

    /**
     * The profiles that won't fit in {@code availableBytes}, run in order. A
     * skipped run writes nothing; with {@code keepsLockedData}, each Direct I/O
     * run that does fit leaves its data behind for the runs after it.
     */
    static List<ProfileNeed> profilesThatDoNotFit(List<BenchmarkProfile> profiles,
            long availableBytes, boolean keepsLockedData) {
        List<ProfileNeed> runsThatDoNotFit = new ArrayList<>();
        long held = 0;
        for (BenchmarkProfile profile : profiles) {
            long required = withMargin(dataBytes(profile)) + held;
            if (required > availableBytes) {
                runsThatDoNotFit.add(new ProfileNeed(profile, required));
            } else if (keepsLockedData && usesDirectIo(profile)) {
                held += dataBytes(profile);
            }
        }
        return runsThatDoNotFit;
    }

    /** FAT12/16/32 limit a file to 4 GiB - 1 bytes. */
    public static final long FAT_MAX_FILE_BYTES = 4L * App.GIGABYTE - 1;

    /**
     * Largest file the file system type allows ({@link java.nio.file.FileStore#type()}:
     * "FAT32"/"FAT" on Windows, "vfat"/"msdos" on Linux, "msdos" on macOS),
     * or {@link Long#MAX_VALUE} when there is no practical limit.
     */
    public static long maxFileBytes(String fsType) {
        if (fsType == null) return Long.MAX_VALUE;
        return switch (fsType.toLowerCase(Locale.ROOT)) {
            case "fat", "fat12", "fat16", "fat32", "vfat", "msdos" -> FAT_MAX_FILE_BYTES;
            default -> Long.MAX_VALUE;
        };
    }

    /**
     * Checks that one sample fits in the file system's maximum file size.
     * Single-file data larger than the limit is split by the runner, but a
     * single sample can't be split (#253).
     *
     * @param locationDir the benchmark target directory
     * @return the check result; {@code requiredBytes} is the sample size and
     *         {@code availableBytes} the file system's maximum file size
     */
    public static Result checkMaxFileSize(File locationDir) {
        long sampleBytes = dataBytes(App.blockSizeKb, App.numOfBlocks, 1);
        String fsType = BenchmarkRunner.fileSystemType(locationDir.toPath());
        long maxBytes = maxFileBytes(fsType);
        if (sampleBytes <= maxBytes) {
            return Result.OK;
        }

        String msg = String.format(
                "Sample size exceeds the %s maximum file size.%n"
              + "Sample : %s (%d blocks x %d KB)%n"
              + "Maximum: %s on %s%n"
              + "Reduce the number of blocks or the block size.",
                fsType, formatBytes(sampleBytes), App.numOfBlocks, App.blockSizeKb,
                formatBytes(maxBytes), locationDir.getAbsolutePath());

        App.err(msg);
        return new Result(Problem.FILE_TOO_LARGE, msg, locationDir, sampleBytes, maxBytes);
    }

    /**
     * Resolves a drive root (mount point) to a user-writable location suitable
     * for benchmark data.  On Linux the root filesystem ({@code /}) is not
     * writable by normal users, so when {@code root} equals the root component
     * of {@code user.home} (e.g., {@code /} or {@code C:\\}) we return the home
     * directory instead.
     * @param root the drive mount point
     * @return a writable directory on that drive, or {@code null} if none found
     */
    public static File resolveLocationForRoot(File root) {
        File home = new File(System.getProperty("user.home", ""));
        if (home.exists()) {
            java.nio.file.Path homeRoot = home.toPath().getRoot();
            if (homeRoot != null && homeRoot.equals(root.toPath())) {
                File candidate = new File(home, App.DATADIRNAME);
                if (candidate.exists() ? candidate.canWrite() : home.canWrite()) {
                    return home;
                }
            }
        }
        if (root.canRead() && root.canWrite()) return root;
        return null;
    }

    public static String formatBytes(long bytes) {
        if (bytes >= App.GIGABYTE) {
            return String.format("%.1f GB", bytes / (double) App.GIGABYTE);
        } else if (bytes >= App.MEGABYTE) {
            return String.format("%.1f MB", bytes / (double) App.MEGABYTE);
        } else {
            return String.format("%.1f KB", bytes / (double) App.KILOBYTE);
        }
    }
}
