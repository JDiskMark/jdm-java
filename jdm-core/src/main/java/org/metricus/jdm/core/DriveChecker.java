package org.metricus.jdm.core;

import java.io.File;
import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.metricus.jdm.App;
import org.metricus.jdm.core.BenchmarkRunner;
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
     * configured benchmark.  Applies a 10% safety margin (minimum 10 MB) to
     * account for filesystem metadata, journaling, and rounding.
     *
     * @param locationDir the benchmark target directory
     * @return the check result; {@code requiredBytes} includes the margin
     */
    public static Result checkDiskSpace(File locationDir) {
        // single-file holds one region per sample, so both modes need the full size
        long requiredBytes = (long) App.blockSizeKb * App.numOfBlocks * App.numOfSamples * App.KILOBYTE;

        long margin = Math.max((long) (requiredBytes * (SPACE_MARGIN - 1.0)),
                               MIN_MARGIN_BYTES);
        long requiredWithMargin = requiredBytes + margin;

        long usableSpace = locationDir.getUsableSpace();

        if (usableSpace >= requiredWithMargin) {
            return Result.OK;
        }

        // Space held by Direct I/O test data Java keeps locked until exit (#268)
        long held = LockedTestData.lockedBytes(locationDir);
        if (held > 0 && usableSpace + held >= requiredWithMargin) {
            String msg = String.format(
                    "Not enough disk space to run benchmark.%n"
                  + "Required : %s (+ 10%% margin)%n"
                  + "Available: %s on %s%n"
                  + "Locked   : %s of earlier Direct I/O test data, freed when JDiskMark restarts",
                    formatBytes(requiredWithMargin),
                    formatBytes(usableSpace),
                    locationDir.getAbsolutePath(),
                    LockedTestData.describe(locationDir));
            App.err(msg);
            return new Result(Problem.SPACE_HELD_BY_LOCKED_DATA, msg, locationDir,
                    requiredWithMargin, usableSpace);
        }

        String msg = String.format(
                "Not enough disk space to run benchmark.%n"
              + "Required : %s (+ 10%% margin)%n"
              + "Available: %s on %s",
                formatBytes(requiredWithMargin),
                formatBytes(usableSpace),
                locationDir.getAbsolutePath());

        App.err(msg);
        return new Result(Problem.INSUFFICIENT_SPACE, msg, locationDir,
                requiredWithMargin, usableSpace);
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
        long sampleBytes = (long) App.blockSizeKb * App.numOfBlocks * App.KILOBYTE;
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
