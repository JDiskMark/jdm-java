package org.metricus.jdm.os;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.metricus.jdm.App;
import org.metricus.jdm.model.DiskUsageInfo;
import static org.metricus.jdm.os.UtilOs.isFlatpak;
import org.metricus.jdm.util.Util;

/**
 * Linux-specific utility methods for JDiskMark.
 */
public final class UtilsLinux {

    private static final Logger LOGGER = Logger.getLogger(UtilsLinux.class.getName());

    private UtilsLinux() {}

    /**
     * Returns the motherboard and system vendor/model from the DMI sysfs
     * files. See {@link #getMotherboard(Path, Path)} for the board fallbacks.
     */
    public static Util.HardwareInfo getHardwareInfo() {
        Path dmiDir = Path.of("/sys/class/dmi/id");
        return new Util.HardwareInfo(
                getMotherboard(dmiDir, Path.of("/proc/device-tree/model")),
                Util.SystemModel.of(
                        readFirstLine(dmiDir.resolve("sys_vendor")),
                        readFirstLine(dmiDir.resolve("product_name"))));
    }
    

    /** Reads /etc/machine-id (world-readable on all mainstream Linux distros). */
    public static String readMachineId() throws IOException {
        java.nio.file.Path mid = java.nio.file.Paths.get("/etc/machine-id");
        if (java.nio.file.Files.exists(mid)) {
            return java.nio.file.Files.readString(mid).trim();
        }
        java.nio.file.Path dbus = java.nio.file.Paths.get("/var/lib/dbus/machine-id");
        if (java.nio.file.Files.exists(dbus)) {
            return java.nio.file.Files.readString(dbus).trim();
        }
        return null;
    }

    /**
     * Returns the motherboard vendor and model from the DMI sysfs files.
     * Falls back to the system vendor/product, then to the device tree model
     * on ARM boards without DMI. The serial number is never read.
     */
    static Util.Motherboard getMotherboard(Path dmiDir, Path deviceTreeModel) {
        Util.Motherboard board = Util.Motherboard.of(
                readFirstLine(dmiDir.resolve("board_vendor")),
                readFirstLine(dmiDir.resolve("board_name")));
        if (board.model() == null) {
            Util.Motherboard product = Util.Motherboard.of(
                    readFirstLine(dmiDir.resolve("sys_vendor")),
                    readFirstLine(dmiDir.resolve("product_name")));
            if (product.model() != null) {
                board = product;
            }
        }
        if (board.isEmpty()) {
            board = Util.Motherboard.of(null, readFirstLine(deviceTreeModel));
        }
        return board;
    }

    private static String readFirstLine(Path file) {
        try {
            return Files.isReadable(file) ? Files.readString(file).trim() : null;
        } catch (IOException e) {
            LOGGER.log(Level.FINE, "Unable to read " + file, e);
            return null;
        }
    }

    /**
     * Returns the negotiated USB link version (e.g. {@code "3.0"}, {@code "3.2 Gen 2"})
     * from sysfs for a Linux path, or {@code null} when not USB-attached.
     */
    public static String getUsbVersion(Path path) {
        Path usbDir = findUsbSysfsDir(path);
        if (usbDir == null) return null;
        try {
            Path speedFile = usbDir.resolve("speed");
            if (Files.isRegularFile(speedFile)) {
                String speed = Files.readString(speedFile).trim();
                return mapUsbSpeed(speed, readUsbLanes(usbDir));
            }
        } catch (IOException | RuntimeException e) {
            LOGGER.log(Level.WARNING, "USB version detection failed for " + usbDir, e);
        }
        return null;
    }

    /**
     * Returns the USB Vendor ID and Product ID from sysfs for a Linux path,
     * or {@code null} when not USB-attached or unavailable.
     */
    public static Util.UsbIds getUsbIds(Path path) {
        Path usbDir = findUsbSysfsDir(path);
        if (usbDir == null) return null;
        try {
            Path vidFile = usbDir.resolve("idVendor");
            Path pidFile = usbDir.resolve("idProduct");
            if (Files.isRegularFile(vidFile) && Files.isRegularFile(pidFile)) {
                String vid = normalizeHexId(Files.readString(vidFile));
                String pid = normalizeHexId(Files.readString(pidFile));
                if (vid != null && pid != null) {
                    return new Util.UsbIds(vid, pid);
                }
            }
        } catch (IOException | RuntimeException e) {
            LOGGER.log(Level.WARNING, "USB VID/PID detection failed for " + usbDir, e);
        }
        return null;
    }

    /**
     * Walks up the sysfs device hierarchy from {@code /sys/block/<dev>} to find
     * the nearest ancestor directory representing the USB device (containing {@code idVendor}).
     */
    private static Path findUsbSysfsDir(Path path) {
        String devName = blockDeviceName(path);
        if (devName == null) return null;
        return findSysfsAncestor(devName, dir -> Files.isRegularFile(dir.resolve("idVendor")));
    }

    /** Whole-disk block device name (e.g. {@code nvme0n1}, {@code sda}) for a path, or {@code null}. */
    private static String blockDeviceName(Path path) {
        String partition = getPartitionFromFilePath(path);
        if (partition == null || partition.isBlank()) return null;

        List<String> disks = getBaseDisks(partition);
        if (disks.isEmpty()) {
            disks = getDeviceNamesFromPartition(partition);
        }
        String devName = disks.isEmpty()
                ? partition.replace("/dev/", "")
                : disks.getFirst().trim();
        return devName.isEmpty() || devName.contains("/") ? null : devName;
    }

    /**
     * The nearest directory at or above {@code /sys/block/<devName>} (resolved
     * to its real path) that satisfies {@code match}, or {@code null}.
     */
    private static Path findSysfsAncestor(String devName, java.util.function.Predicate<Path> match) {
        try {
            Path sysPath = Path.of("/sys/block", devName);
            if (!Files.exists(sysPath)) return null;
            Path current = sysPath.toRealPath();
            while (current != null && current.getNameCount() > 0) {
                if (match.test(current)) {
                    return current;
                }
                current = current.getParent();
            }
        } catch (IOException | RuntimeException e) {
            LOGGER.log(Level.WARNING, "sysfs lookup failed for " + devName, e);
        }
        return null;
    }

    /**
     * Returns the negotiated PCIe link of an NVMe drive (e.g. {@code "PCIe 4.0 x4"},
     * #331) from {@code current_link_speed} and {@code current_link_width} of its
     * PCI device, the first sysfs ancestor of the block device that has them.
     */
    public static String getNvmeLinkVersion(Path path) {
        String devName = blockDeviceName(path);
        if (devName == null) return null;
        Path pciDir = findSysfsAncestor(devName,
                dir -> Files.isRegularFile(dir.resolve("current_link_speed"))
                        && Files.isRegularFile(dir.resolve("current_link_width")));
        if (pciDir == null) return null;
        return LinkVersion.pcie(readFirstLine(pciDir.resolve("current_link_speed")),
                readFirstLine(pciDir.resolve("current_link_width")));
    }

    /**
     * Returns the negotiated SATA link of a drive (e.g. {@code "SATA 6Gb/s"}, #331)
     * from {@code /sys/class/ata_link/link<N>/sata_spd}, where {@code ata<N>} is
     * the ATA port in the block device's sysfs path.
     */
    public static String getSataLinkVersion(Path path) {
        String devName = blockDeviceName(path);
        if (devName == null) return null;
        try {
            Path sysPath = Path.of("/sys/block", devName);
            if (!Files.exists(sysPath)) return null;
            Integer port = ataPortOf(sysPath.toRealPath().toString());
            if (port == null) return null;
            return LinkVersion.sata(readFirstLine(Path.of("/sys/class/ata_link", "link" + port, "sata_spd")));
        } catch (IOException | RuntimeException e) {
            LOGGER.log(Level.WARNING, "SATA link lookup failed for " + devName, e);
            return null;
        }
    }

    /**
     * The ATA port number in a block device's sysfs path, e.g. 3 for
     * {@code /sys/devices/pci0000:00/0000:00:17.0/ata3/host2/.../block/sda}.
     */
    static Integer ataPortOf(String realSysPath) {
        for (String name : realSysPath.split("/")) {
            if (name.matches("ata\\d+")) {
                return Integer.valueOf(name.substring(3));
            }
        }
        return null;
    }

    /**
     * Normalizes a sysfs USB hex ID (e.g. {@code "0x0781"}, {@code "781"})
     * to a 4-character lowercase hex string.
     */
    public static String normalizeHexId(String raw) {
        if (raw == null) return null;
        String s = raw.trim().toLowerCase();
        if (s.startsWith("0x")) {
            s = s.substring(2);
        }
        if (s.isEmpty() || !s.matches("[0-9a-f]{1,4}")) {
            return null;
        }
        return String.format("%4s", s).replace(' ', '0');
    }

    /** Reads {@code rx_lanes} (kernel 4.18+); defaults to 1 when absent. */
    private static int readUsbLanes(Path usbDevice) {
        try {
            Path lanes = usbDevice.resolve("rx_lanes");
            if (Files.isRegularFile(lanes)) {
                return Integer.parseInt(Files.readString(lanes).trim());
            }
        } catch (IOException | NumberFormatException e) {
            LOGGER.log(Level.FINE, "rx_lanes unreadable for " + usbDevice, e);
        }
        return 1;
    }

    static String mapUsbSpeed(String speedMbps, int lanes) {
        if (speedMbps == null) return null;
        return switch (speedMbps.trim()) {
            case "1.5"   -> "1.0";
            case "12"    -> "1.1";
            case "480"   -> "2.0";
            case "5000"  -> "3.0";
            case "10000" -> lanes == 2 ? "3.2 Gen 1x2" : "3.2 Gen 2";
            case "20000" -> "3.2 Gen 2x2";
            default      -> null;
        };
    }

    /**
     * On Linux OS get the device path when given a file path.
     * e.g. {@code filePath = /home/james/Desktop/jdm-data} -> {@code /dev/sda2}
     *
     * @param path the file path
     * @return the device path, or {@code null} on failure
     */
    public static String getPartitionFromFilePath(Path path) {
        if (App.verbose) {
            System.out.println("filePath=" + path.toString());
        }
        try {
            ProcessBuilder pb = new ProcessBuilder("df", "-k", path.toString());
            Map<String, String> env = pb.environment();
            env.put("LC_ALL", "C");
            Process process = pb.start();
            BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()));
            String line;
            String curPartition = null;
            while ((line = reader.readLine()) != null) {
                if (App.verbose) {
                    System.out.println("curLine=" + line);
                }
                if (line.contains("/dev/")) {
                    curPartition = line.split(" ")[0];
                    break;
                }
            }
            int exitCode = process.waitFor();
            if (exitCode == 0 && curPartition != null) {
                return curPartition;
            }
        } catch (IOException | InterruptedException e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            LOGGER.log(Level.SEVERE, null, e);
        }
        return null;
    }

    /**
     * Returns a list of physical drive names for a partition, handling multiple
     * physical drives in case the partition is part of an LVM or RAID on Linux.
     *
     * @param partition the partition to look up
     * @return list of physical drives
     */
    public static List<String> getDeviceNamesFromPartition(String partition) {
        List<String> deviceNames = new ArrayList<>();
        if (partition == null) {
            return deviceNames;
        }
        try {
            ProcessBuilder pb = new ProcessBuilder("lsblk", "-no", "pkname", partition);
            Map<String, String> env = pb.environment();
            env.put("LC_ALL", "C");
            Process process = pb.start();
            BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()));
            String line;
            while ((line = reader.readLine()) != null) {
                if (App.verbose) {
                    System.err.println("devName=" + line);
                }
                if (!line.trim().isEmpty()) {
                    deviceNames.add(line.trim());
                }
            }
            int exitCode = process.waitFor();
            if (exitCode != 0) {
                deviceNames.clear();
            }
        } catch (IOException | InterruptedException e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            LOGGER.log(Level.SEVERE, null, e);
        }
        return deviceNames;
    }

    /**
     * Resolves a block device to the whole disk(s) beneath it, walking down
     * through partition, dm-crypt (LUKS), LVM and md RAID layers. Unlike
     * {@code lsblk -no pkname}, which stops one layer down (e.g. at the LUKS
     * partition), this always reaches devices of TYPE {@code disk}.
     *
     * @param device device path, e.g. {@code /dev/mapper/vg-root}
     * @return kernel names such as {@co    public static boolean isRunningAsRootLinux() {
        try {
            ProcessBuilder pb = new ProcessBuilder("id", "-u");
            Process process = pb.start();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                String line = reader.readLine();
                if (line != null) {
                    int uid = Integer.parseInt(line);
                    return uid == 0;
                }
            }
        } catch (IOException e) {
            LOGGER.log(Level.SEVERE, "Error executing command", e);
            return false;
        }
        return false;
    }de sda} or {@code nvme0n1}; empty on failure
     */
    public static List<String> getBaseDisks(String device) {
        Set<String> disks = new LinkedHashSet<>();
        if (device == null || device.isBlank()) return new ArrayList<>();
        Process process = null;
        try {
            ProcessBuilder pb = new ProcessBuilder("lsblk", "--inverse", "--noheadings",
                    "--raw", "--output", "KNAME,TYPE", device);
            pb.environment().put("LC_ALL", "C");
            pb.redirectError(ProcessBuilder.Redirect.DISCARD);
            Process p = pb.start();
            process = p;
            java.util.concurrent.CompletableFuture<List<String>> output =
                    java.util.concurrent.CompletableFuture.supplyAsync(() -> {
                try (BufferedReader reader = p.inputReader()) {
                    return reader.lines().toList();
                } catch (IOException e) {
                    throw new java.io.UncheckedIOException(e);
                }
            });
            if (!p.waitFor(10, java.util.concurrent.TimeUnit.SECONDS)) {
                LOGGER.log(Level.WARNING, "lsblk --inverse timed out for {0}", device);
                return new ArrayList<>();
            }
            if (p.exitValue() != 0) {
                return new ArrayList<>();
            }
            for (String line : output.get(1, java.util.concurrent.TimeUnit.SECONDS)) {
                String[] cols = line.trim().split("\\s+");
                if (cols.length >= 2 && "disk".equals(cols[1]) && !cols[0].isEmpty()) {
                    disks.add(cols[0]);
                }
            }
        } catch (IOException | InterruptedException
                | java.util.concurrent.ExecutionException
                | java.util.concurrent.TimeoutException e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            LOGGER.log(Level.WARNING, "lsblk --inverse failed for " + device, e);
            disks.clear();
        } finally {
            if (process != null && process.isAlive()) {
                process.destroyForcibly();
            }
        }
        return new ArrayList<>(disks);
    }
    
    public static boolean isRunningAsRoot() {
        try {
            ProcessBuilder pb = new ProcessBuilder("id", "-u");
            Process process = pb.start();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                String line = reader.readLine();
                if (line != null) {
                    int uid = Integer.parseInt(line);
                    return uid == 0;
                }
            }
        } catch (IOException e) {
            LOGGER.log(Level.SEVERE, "Error executing command", e);
            return false;
        }
        return false;
    }
    
    // -----------------------------------------------------------------------
    // Drive attributes — Linux
    // -----------------------------------------------------------------------

    /**
     * Returns the filesystem type for the given path on Linux (e.g. "ext4", "xfs").
     * Uses {@code df -T}. No admin required.
     *
     * <p>Example output:
     * <pre>
     * Filesystem     Type  1K-blocks     Used Available Use% Mounted on
     * /dev/sda2      ext4  238737052 54179492 172357524  24% /
     * </pre>
     *
     * @param path path on the target filesystem
     * @return filesystem type or {@code null} on failure
     */
    public static String getFilesystem(Path path) {
        try {
            ProcessBuilder pb = new ProcessBuilder("df", "-T", path.toString());
            pb.environment().put("LC_ALL", "C");
            pb.redirectErrorStream(true);
            Process process = pb.start();
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream()))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    // Skip the header line; data lines start with /dev/ or a device name
                    if (line.startsWith("/dev/") || line.contains("/dev/")) {
                        String[] parts = line.trim().split("\\s+");
                        if (parts.length >= 2) {
                            return parts[1]; // Type column
                        }
                    }
                }
            }
            process.waitFor(10, java.util.concurrent.TimeUnit.SECONDS);
        } catch (IOException | InterruptedException e) {
            LOGGER.log(Level.WARNING, "df -T failed for " + path, e);
        }
        return null;
    }

    /**
     * Returns the bus/interface type for the given path on Linux (e.g. "nvme", "sata", "usb").
     * Uses {@code lsblk -no TRAN}. No admin required.
     *
     * @param path path on the target filesystem
     * @return bus type (uppercased) or {@code null} on failure
     */
    public static String getBusType(Path path) {
        String partition = UtilsLinux.getPartitionFromFilePath(path);
        if (partition == null || partition.isBlank()) return null;
        for (String disk : UtilsLinux.getBaseDisks(partition)) {
            String diskTran = lsblkTran("/dev/" + disk);
            if (diskTran != null) return diskTran;
        }
        // TRAN is only reported on the parent disk device, not on partitions.
        // Try the partition first; if empty, resolve the parent device and retry.
        String tran = lsblkTran(partition);
        if (tran != null) return tran;

        List<String> parents = UtilsLinux.getDeviceNamesFromPartition(partition);
        if (!parents.isEmpty()) {
            tran = lsblkTran("/dev/" + parents.getFirst());
            if (tran != null) return tran;
        }
        return null;
    }

    /**
     * Maps an {@code lsblk} TRAN value to the bus name Windows reports
     * (e.g. {@code nvme} → {@code NVMe}); used for both the uploaded interface
     * and the drive UI, so they always match. Other values are kept as reported.
     */
    static String busName(String tran) {
        return switch (tran.toLowerCase(java.util.Locale.ROOT)) {
            case "nvme" -> "NVMe";
            case "sata" -> "SATA";
            case "usb" -> "USB";
            case "sas" -> "SAS";
            case "spi" -> "SPI";
            default -> tran;
        };
    }

    private static String lsblkTran(String device) {
        try {
            ProcessBuilder pb = new ProcessBuilder("lsblk", "-no", "TRAN", device);
            pb.environment().put("LC_ALL", "C");
            pb.redirectErrorStream(true);
            Process process = pb.start();
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream()))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    String trimmed = line.trim();
                    if (!trimmed.isEmpty()) {
                        return busName(trimmed);
                    }
                }
            }
            process.waitFor(10, java.util.concurrent.TimeUnit.SECONDS);
        } catch (IOException | InterruptedException e) {
            LOGGER.log(Level.WARNING, "lsblk TRAN failed for " + device, e);
        }
        return null;
    }
    
    /**
     * Returns the sector size for the given path on Linux
     * (e.g. "512 B", "512 B / 4096 B").
     * Uses {@code lsblk -no LOG-SEC,PHY-SEC}. No admin required.
     *
     * @param path path on the target filesystem
     * @return sector size string or {@code null} on failure
     */
    public static String getSectorSize(Path path) {
        String partition = UtilsLinux.getPartitionFromFilePath(path);
        if (partition == null || partition.isBlank()) return null;
        try {
            ProcessBuilder pb = new ProcessBuilder("lsblk", "-no", "LOG-SEC,PHY-SEC", partition);
            pb.environment().put("LC_ALL", "C");
            pb.redirectErrorStream(true);
            Process process = pb.start();
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream()))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    String[] parts = line.trim().split("\\s+");
                    if (parts.length >= 2) {
                        String logical = parts[0];
                        String physical = parts[1];
                        if (logical.equals(physical)) {
                            return logical + " B";
                        }
                        return logical + " B / " + physical + " B";
                    } else if (parts.length == 1 && !parts[0].isEmpty()) {
                        return parts[0] + " B";
                    }
                }
            }
            process.waitFor(10, java.util.concurrent.TimeUnit.SECONDS);
        } catch (IOException | InterruptedException e) {
            LOGGER.log(Level.WARNING, "lsblk sector size failed for " + partition, e);
        }
        return null;
    }
    
    /**
     * Returns the Linux distribution name from {@code PRETTY_NAME} in
     * os-release. {@code /run/host/os-release} is checked first so Flatpak
     * reports the host distro instead of the sandbox runtime.
     */
    static String getDistroName() {
        for (String file : List.of("/run/host/os-release", "/etc/os-release", "/usr/lib/os-release")) {
            Path osRelease = Path.of(file);
            if (!java.nio.file.Files.isReadable(osRelease)) continue;
            try {
                for (String line : java.nio.file.Files.readAllLines(osRelease)) {
                    if (line.startsWith("PRETTY_NAME=")) {
                        String value = line.substring("PRETTY_NAME=".length()).trim();
                        if (value.length() >= 2
                                && (value.startsWith("\"") || value.startsWith("'"))
                                && value.endsWith(value.substring(0, 1))) {
                            value = value.substring(1, value.length() - 1);
                        }
                        if (!value.isBlank()) return value;
                    }
                }
            } catch (IOException e) {
                LOGGER.log(Level.WARNING, "Failed to read " + file, e);
            }
        }
        return null;
    }
    
    /**
     * GH-2 flush data to disk
     */
    public static void flushDataToDrive() {
        String[] command = {"sync"};
        System.out.println("running: " + Arrays.toString(command));

        try {
            ProcessBuilder builder = new ProcessBuilder(command);
            Process process = builder.start();
            boolean interrupted = false;
            boolean finished = false;
            // prevent interruption from interfering with flush
            while (!finished) {
                try {
                    int exitValue = process.waitFor();

                    try (BufferedReader outputReader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                        String line;
                        while ((line = outputReader.readLine()) != null) {
                            System.out.println(line);
                        }
                    }

                    StringBuilder stderr = new StringBuilder();
                    try (BufferedReader errorReader = new BufferedReader(new InputStreamReader(process.getErrorStream()))) {
                        String line;
                        while ((line = errorReader.readLine()) != null) {
                            stderr.append(line).append(System.lineSeparator());
                        }
                    }

                    if (!stderr.isEmpty() || exitValue != 0) {
                        String errMsg = "sync failed (exit=" + exitValue + ")"
                                + (stderr.isEmpty() ? "" : ": " + stderr.toString().trim());
                        App.warn(errMsg);
                    }
                    System.out.println("EXIT VALUE: " + exitValue);
                    finished = true;
                } catch (InterruptedException e) {
                    interrupted = true;
                    LOGGER.log(Level.WARNING, "Interrupted while waiting for sync, retrying", e);
                }
            }
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        } catch (IOException e) {
            App.err("sync command failed: " + e.getMessage(), e);
        }
    }
    
    /**
     * GH-2 Drop the write cache, used to prevent invalid read measurement
     * @return true if the cache was dropped
     */
    public static boolean dropWriteCache() {

        String[] command = {"/bin/sh", "-c", "echo 1 > /proc/sys/vm/drop_caches"};
        System.out.println("running: " + Arrays.toString(command));
        boolean success = false;

        try {
            ProcessBuilder builder = new ProcessBuilder(command);
            Process process = builder.start();
            boolean interrupted = false;
            boolean finished = false;
            // prevent interruption from interfering with cleaning cache
            while (!finished) {
                try {
                    int exitValue = process.waitFor();

                    try (BufferedReader outputReader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                        String line;
                        while ((line = outputReader.readLine()) != null) {
                            System.out.println(line);
                        }
                    }

                    StringBuilder stderr = new StringBuilder();
                    try (BufferedReader errorReader = new BufferedReader(new InputStreamReader(process.getErrorStream()))) {
                        String line;
                        while ((line = errorReader.readLine()) != null) {
                            stderr.append(line).append(System.lineSeparator());
                        }
                    }

                    if (!stderr.isEmpty() || exitValue != 0) {
                        String errMsg = "drop_caches failed (exit=" + exitValue + ")"
                                + (stderr.isEmpty() ? "" : ": " + stderr.toString().trim());
                        App.warn(errMsg);
                    }
                    success = exitValue == 0;
                    System.out.println("EXIT VALUE: " + exitValue);
                    finished = true;
                } catch (InterruptedException e) {
                    interrupted = true;
                    LOGGER.log(Level.WARNING, "Interrupted while waiting for drop_caches, retrying", e);
                }
            }
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        } catch (IOException e) {
            App.err("drop_caches command failed: " + e.getMessage(), e);
        }
        return success;
    }
    
    /**
     * $ df -h /home/james
     * Filesystem      Size  Used Avail Use% Mounted on
     * /dev/sda2       228G   52G  165G  24% /
     * * @param outputLines
     * @return usage object
     */
    public static DiskUsageInfo parseDiskUsageInfo(List<String> outputLines) {
        String usageLine = outputLines.get(1); // Assuming the relevant information is on the second line
        String[] parts = usageLine.trim().split("\\s+");

        /* Grab relevant bits from df output and convert from kilobytes to gigabytes. - JSL 2024-01-06 */
        double usedGb = Double.parseDouble(parts[2])/Math.pow(2,20);
        double totalGb = Double.parseDouble(parts[1])/Math.pow(2,20);
        double percentUsed = usedGb / totalGb * 100;

        return new DiskUsageInfo(percentUsed, usedGb, totalGb);
    }
    
    public static String getProcessorName() {
        try {
            // Use lscpu command to get details about the CPU
            ProcessBuilder pb = new ProcessBuilder("lscpu");
            Map<String, String> env = pb.environment();
            env.put("LC_ALL", "C"); // set language to english
            Process process = pb.start();
            
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    // Search for the line starting with "Model name:"
                    if (line.startsWith("Model name:")) {
                        // Extract the processor name after the colon
                        return line.substring(line.indexOf(":") + 2).trim();
                    }
                }
            }

            int exitCode = process.waitFor();
            if (exitCode != 0) {
                // Handle error if the process didn't exit successfully
                Logger.getLogger(UtilOs.class.getName()).log(Level.SEVERE,
                       "Failed to get processor name. Exit code: {0}", exitCode);
            }
        } catch (IOException | InterruptedException e) {
            LOGGER.log(Level.SEVERE, null, e);
        }

        return ""; // Return an empty string if no processor name was found
    }
    
    /**
     * On Linux OS use the lsblk command to get the disk model number for a 
     * specific Device ie. /dev/sda
     * * Example output of command:
     * ~$ lsblk /dev/sda --output MODEL
     * MODEL
     * Samsung SSD 860 EVO M.2 250GB
     * * @param devicePath path of the device
     * @return the disk model number
     */
    static public String getDeviceModel(String devicePath) {
        try {
            ProcessBuilder pb = new ProcessBuilder("lsblk", devicePath, "--output", "MODEL");
            Map<String, String> env = pb.environment();
            env.put("LC_ALL", "C"); // set language to english
            pb.redirectErrorStream(true);
            Process process = pb.start();
            BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()));
            String line;
            while ((line  = reader.readLine()) != null) {
                // return the first line that does not contain the header
                if (!line.equals("MODEL") && !line.trim().isEmpty()) {
                    return line.trim();
                }
            }
        } catch (IOException e) {
            LOGGER.log(Level.SEVERE, null, e);
        }
        return null;
    }
    
    /**
     * On Linux OS use the lsblk command to get the combined vendor and model
     * for a specific device (e.g. /dev/sda, /dev/sdb).
     *
     * <p>For NVMe drives, the MODEL column already includes the manufacturer
     * (e.g. "SAMSUNG MZVLB512HBJQ-000L7"), so the vendor is not prepended.
     * For USB drives, the VENDOR and MODEL columns are separate
     * (e.g. VENDOR="Lexar", MODEL="USB Flash Drive"), so they are combined
     * into "Lexar USB Flash Drive".
     *
     * @param devicePath path of the device (e.g. "/dev/sdb")
     * @return the combined vendor and model string, or null if unavailable
     */
    static public String getVendorModel(String devicePath) {
        String result = null;
        try {
            ProcessBuilder pb = new ProcessBuilder(
                    "lsblk", devicePath, "--nodeps", "--output", "VENDOR,MODEL");
            Map<String, String> env = pb.environment();
            env.put("LC_ALL", "C");
            pb.redirectErrorStream(true);
            Process process = pb.start();
            try (BufferedReader reader = new BufferedReader(new
                    InputStreamReader(process.getInputStream()))) {
                String headerLine = reader.readLine();
                int modelOffset = headerLine != null ?
                        headerLine.indexOf("MODEL") : -1;
                if (modelOffset >= 0) {
                    String dataLine = reader.readLine();
                    if (dataLine != null && !dataLine.trim().isEmpty()) {
                        String vendor = dataLine.length() > modelOffset
                                ? dataLine.substring(0, modelOffset).trim() :
                                "";
                        String model  = dataLine.length() > modelOffset
                                ? dataLine.substring(modelOffset).trim() :
                                dataLine.trim();
                        if (!vendor.isEmpty() && !model.toUpperCase()
                                .startsWith(vendor.toUpperCase())) {
                            result = vendor + " " + model;
                        } else if (!model.isEmpty()) {
                            result = model;
                        }
                    }
                }
            }
            process.waitFor(5, java.util.concurrent.TimeUnit.SECONDS);
        } catch (IOException | InterruptedException e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            LOGGER.log(Level.SEVERE, null, e);
        }
        return result;
    }
    
    /**
     * On Linux OS use the lsblk command to get the disk size for a 
     * specific Device ie. /dev/sda
     * * The full command is:
     * * $ lsblk /dev/sda
     * NAME   MAJ:MIN RM   SIZE RO TYPE MOUNTPOINTS
     * sda      8:0    0 232.9G  0 disk 
     * ├─sda1   8:1    0   512M  0 part /boot/efi
     * └─sda2   8:2    0 232.4G  0 part /var/snap/firefox/common/host-hunspell
     * * Retrieving just the size column is:
     * * $ lsblk /dev/sda --output SIZE
     * SIZE
     * 232.9G
     * 512M
     * 232.4G
     * * @param devicePath path of the device
     * @return the size of the device
     */
    static public String getDeviceSize(String devicePath) {
        System.out.println("getting size of " + devicePath);
        try {
            ProcessBuilder pb = new ProcessBuilder("lsblk", devicePath, "--output", "SIZE");
            Map<String, String> env = pb.environment();
            env.put("LC_ALL", "C"); // set language to english
            pb.redirectErrorStream(true);
            Process process = pb.start();

            BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()));
            String line;
            // return the first entry which is not the column header
            while ((line = reader.readLine()) != null) {
                if (!line.contains("SIZE") && !line.trim().isEmpty()) {
                    return line;
                }
            }
        } catch (IOException e) {
            LOGGER.log(Level.SEVERE, null, e);
        }
        return null;
    }
    
    /**
     * Get the storage transport for a Linux device using {@code lsblk --output TRAN}.
     *
     * <p>Returns values like {@code sata}, {@code nvme}, {@code usb}, or null.
     *
     * @param devicePath the device path (e.g. "/dev/sda", "/dev/nvme0n1")
     * @return the transport string, or null if unavailable
     */
    public static String getDriveInterface(String devicePath) {
        try {
            ProcessBuilder pb = new ProcessBuilder(
                    "lsblk", devicePath, "--nodeps", "--noheadings", "--output", "TRAN");
            Map<String, String> env = pb.environment();
            env.put("LC_ALL", "C");
            pb.redirectErrorStream(true);
            Process process = pb.start();
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream()))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    line = line.trim();
                    if (!line.isEmpty()) {
                        return busName(line);
                    }
                }
            }
        } catch (IOException e) {
            LOGGER.log(Level.WARNING, "Could not detect drive interface on Linux", e);
        }
        return null;
    }
    
    
    /**
     * Mount-point prefixes that belong to the Flatpak sandbox itself
     * (runtime, app bundle, host passthrough, per-app data) rather than to
     * user storage. Bind mounts under these paths share the host block device
     * and would otherwise appear as duplicate drives (GH-229).
     */
    private static final List<String> FLATPAK_SANDBOX_PREFIXES = List.of(
            "/usr", "/app", "/etc", "/run/host", "/run/flatpak", "/run/user",
            "/proc", "/sys", "/dev", "/var", "/tmp");

    /**
     * Returns mount points for real block-device-backed filesystems on Linux
     * by reading {@code /proc/mounts}. Virtual filesystems (procfs, sysfs,
     * tmpfs, etc.), snap loopback mounts, and boot partitions are excluded.
     *
     * <p>This replaces {@code File.listRoots()} for Linux drive enumeration,
     * since {@code listRoots()} only returns {@code /} on Linux and never
     * discovers additional mounted drives.
     *
     * <p>Inside a Flatpak sandbox {@code /} is a tmpfs and the runtime is
     * bind-mounted from the host, so a sandbox-aware filter is applied
     * instead; see {@link #filterFlatpakMounts(List)}.
     *
     * @return list of mount-point directories; never empty on a running
     *         Linux system
     */
    public static List<File> getMountedDrives() {
        List<String[]> entries = new ArrayList<>();
        try {
            List<String> lines = java.nio.file.Files.readAllLines(
                    java.nio.file.Path.of("/proc/mounts"));
            for (String line : lines) {
                String[] parts = line.split("\\s+");
                if (parts.length < 3) continue;

                String device     = parts[0];
                String mountPoint = unescapeMountField(parts[1]);

                // Only real block devices
                if (!device.startsWith("/dev/")) continue;

                // Exclude snap loopback mounts (Ubuntu)
                if (mountPoint.startsWith("/snap/")) continue;

                // Exclude boot partitions
                if (mountPoint.startsWith("/boot/") || mountPoint.equals("/boot")) continue;

                File mountDir = new File(mountPoint);
                // Single-file bind mounts (e.g. /etc/resolv.conf) are not drives
                if (!mountDir.isDirectory()) continue;
                if (mountDir.getTotalSpace() == 0) continue;

                entries.add(new String[]{ device, mountPoint });
            }
        } catch (IOException e) {
            LOGGER.log(Level.WARNING, "Failed to read /proc/mounts", e);
        }

        return isFlatpak() ? filterFlatpakMounts(entries) : filterNativeMounts(entries);
    }

    /**
     * Native Linux: one entry per block device (the shortest mount path), with
     * {@code /} guaranteed present. A device mounted more than once, such as
     * btrfs subvolumes at {@code /} and {@code /home} (Fedora, openSUSE) or a
     * bind mount, is a single drive (GH-313).
     */
    private static List<File> filterNativeMounts(List<String[]> entries) {
        Map<String, String> byDevice = new java.util.LinkedHashMap<>();
        for (String[] e : entries) {
            byDevice.merge(e[0], e[1],
                    (prev, cur) -> cur.length() < prev.length() ? cur : prev);
        }
        List<File> mounts = new ArrayList<>();
        for (String mountPoint : byDevice.values()) {
            mounts.add(new File(mountPoint));
        }
        if (mounts.stream().noneMatch(f -> f.getAbsolutePath().equals("/"))) {
            mounts.addFirst(new File("/"));
        }
        return mounts;
    }

    /**
     * Flatpak: drop the tmpfs root and sandbox bind mounts, then keep a single
     * entry per block device (the shortest mount path, e.g. {@code /home/deck}
     * rather than {@code /home/deck/.var/app/...}). Falls back to the user's
     * home directory when nothing remains.
     */
    private static List<File> filterFlatpakMounts(List<String[]> entries) {
        String home = System.getProperty("user.home", "/");
        Map<String, String> byDevice = new java.util.LinkedHashMap<>();
        for (String[] e : entries) {
            String device = e[0];
            String mountPoint = e[1];
            if (mountPoint.equals("/")) continue;
            // Home may itself sit under /var (Fedora Atomic: /var/home/<user>)
            boolean underHome = isUnderAny(mountPoint, List.of(home));
            if (!underHome && isUnderAny(mountPoint, FLATPAK_SANDBOX_PREFIXES)) continue;
            byDevice.merge(device, mountPoint,
                    (prev, cur) -> cur.length() < prev.length() ? cur : prev);
        }

        List<File> mounts = new ArrayList<>();
        for (String mountPoint : byDevice.values()) {
            mounts.add(new File(mountPoint));
        }
        if (mounts.isEmpty()) {
            File homeDir = new File(home);
            mounts.add(homeDir.getTotalSpace() > 0 ? homeDir : new File("/"));
        }
        return mounts;
    }
    
    private static boolean isUnderAny(String path, List<String> prefixes) {
        for (String prefix : prefixes) {
            if (path.equals(prefix) || path.startsWith(prefix + "/")) {
                return true;
            }
        }
        return false;
    }

    /** Decodes the octal escapes used by {@code /proc/mounts}. */
    private static String unescapeMountField(String field) {
        return field.replace("\\040", " ")
                .replace("\\011", "\t")
                .replace("\\012", "\n")
                .replace("\\134", "\\");
    }
    
    // -----------------------------------------------------------------------
    // Drive attributes — Linux
    // -----------------------------------------------------------------------

    /**
     * Returns the filesystem type for the given path on Linux (e.g. "ext4", "xfs").
     * Uses {@code df -T}. No admin required.
     *
     * <p>Example output:
     * <pre>
     * Filesystem     Type  1K-blocks     Used Available Use% Mounted on
     * /dev/sda2      ext4  238737052 54179492 172357524  24% /
     * </pre>
     *
     * @param path path on the target filesystem
     * @return filesystem type or {@code null} on failure
     */
    public static String getFilesystemLinux(Path path) {
        try {
            ProcessBuilder pb = new ProcessBuilder("df", "-T", path.toString());
            pb.environment().put("LC_ALL", "C");
            pb.redirectErrorStream(true);
            Process process = pb.start();
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream()))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    // Skip the header line; data lines start with /dev/ or a device name
                    if (line.startsWith("/dev/") || line.contains("/dev/")) {
                        String[] parts = line.trim().split("\\s+");
                        if (parts.length >= 2) {
                            return parts[1]; // Type column
                        }
                    }
                }
            }
            process.waitFor(10, java.util.concurrent.TimeUnit.SECONDS);
        } catch (IOException | InterruptedException e) {
            LOGGER.log(Level.WARNING, "df -T failed for " + path, e);
        }
        return null;
    }

    /**
     * Returns the bus/interface type for the given path on Linux (e.g. "nvme", "sata", "usb").
     * Uses {@code lsblk -no TRAN}. No admin required.
     *
     * @param path path on the target filesystem
     * @return bus type (uppercased) or {@code null} on failure
     */
    public static String getBusTypeLinux(Path path) {
        String partition = UtilsLinux.getPartitionFromFilePath(path);
        if (partition == null || partition.isBlank()) return null;
        for (String disk : UtilsLinux.getBaseDisks(partition)) {
            String diskTran = lsblkTran("/dev/" + disk);
            if (diskTran != null) return diskTran;
        }
        // TRAN is only reported on the parent disk device, not on partitions.
        // Try the partition first; if empty, resolve the parent device and retry.
        String tran = lsblkTran(partition);
        if (tran != null) return tran;

        List<String> parents = UtilsLinux.getDeviceNamesFromPartition(partition);
        if (!parents.isEmpty()) {
            tran = lsblkTran("/dev/" + parents.getFirst());
            if (tran != null) return tran;
        }
        return null;
    }
}
