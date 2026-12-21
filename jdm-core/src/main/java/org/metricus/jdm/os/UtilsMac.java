package org.metricus.jdm.os;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.metricus.jdm.model.DiskUsageInfo;
import org.metricus.jdm.util.Util;

/**
 * macOS-specific utility methods for JDiskMark.
 */
public final class UtilsMac {

    private static final Logger LOGGER = Logger.getLogger(UtilsMac.class.getName());
    private static final long HARDWARE_TIMEOUT_SECONDS = 5;

    private UtilsMac() {}


    /** Returns e.g. {@code "macOS 15.1"} via {@code sw_vers}, or {@code null}. */
    public static String getMacOsLabel() {
        String name = runForFirstLine("sw_vers", "-productName");
        String version = runForFirstLine("sw_vers", "-productVersion");
        if (version == null) version = System.getProperty("os.version");
        if (version == null || version.isBlank()) return null;
        return (name != null ? name : "macOS") + " " + version;
    }
    
    private static String runForFirstLine(String... command) {
        try {
            ProcessBuilder pb = new ProcessBuilder(command);
            pb.redirectErrorStream(true);
            Process process = pb.start();
            String first;
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream()))) {
                first = reader.readLine();
            }
            boolean done = process.waitFor(10, java.util.concurrent.TimeUnit.SECONDS);
            if (!done) process.destroy();
            if (!done || process.exitValue() != 0 || first == null || first.isBlank()) {
                return null;
            }
            return first.trim();
        } catch (IOException | InterruptedException e) {
            LOGGER.log(Level.WARNING, "Command failed: " + String.join(" ", command), e);
            return null;
        }
    }
    
    /** Reads IOPlatformUUID via ioreg (no admin required on macOS). */
    public static String readPlatformUuid() throws IOException, InterruptedException {
        Process p = new ProcessBuilder(
                "ioreg", "-rd1", "-c", "IOPlatformExpertDevice")
                .redirectErrorStream(true)
                .start();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
            String line;
            while ((line = br.readLine()) != null) {
                if (line.contains("IOPlatformUUID")) {
                    int eq = line.indexOf('=');
                    if (eq >= 0) {
                        return line.substring(eq + 1).trim().replace("\"", "");
                    }
                }
            }
        }
        p.waitFor();
        return null;
    }
    
    // -----------------------------------------------------------------------
    // Volume / device resolution
    // -----------------------------------------------------------------------

    /**
     * Returns the /dev/diskXsY device path for the volume containing
     * {@code path} by parsing {@code df -k} output.
     *
     * @param path any path on the target volume
     * @return device path (e.g. {@code /dev/disk4s1}) or {@code null} on failure
     */
    public static String getDeviceFromPath(Path path) {
        try {
            ProcessBuilder pb = new ProcessBuilder("df", "-k", path.toString());
            Map<String, String> env = pb.environment();
            env.put("LC_ALL", "C");
            pb.redirectErrorStream(true);
            Process process = pb.start();
            BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()));
            String line;
            while ((line = reader.readLine()) != null) {
                System.out.println(line);
                if (line.contains("/dev/")) {
                    return line.split(" ")[0];
                }
            }
        } catch (IOException e) {
            LOGGER.log(Level.SEVERE, null, e);
        }
        return null;
    }

    /**
     * Extracts the whole-disk device name from a macOS partition path.
     *
     * <p>macOS partitions follow the {@code /dev/disk<N>s<P>} convention, where
     * APFS volumes can be nested further (e.g. {@code /dev/disk1s5s1}).
     * {@code smartctl} requires the whole disk ({@code disk0}, {@code disk1}, …),
     * so this method strips everything after the first {@code s} suffix.
     *
     * @param partitionPath full device path from {@code df}, e.g. {@code /dev/disk1s5s1}
     * @return the whole-disk identifier, e.g. {@code disk1}, or {@code null} on parse failure
     */
    public static String getWholeDeviceName(String partitionPath) {
        if (partitionPath == null) return null;
        String dev = partitionPath.startsWith("/dev/") ? partitionPath.substring(5) : partitionPath;
        Matcher m = Pattern.compile("^(disk\\d+)").matcher(dev);
        return m.find() ? m.group(1) : null;
    }

    /**
     * Returns the device model for the given macOS device path
     * (e.g. {@code /dev/disk4} or {@code /dev/disk4s1}).
     * Tries {@code diskutil info} first, falls back to {@code system_profiler}.
     *
     * @param devicePath the device path
     * @return device model string, or a fallback message on failure
     */
    public static String getDeviceModel(String devicePath) {
        if (devicePath == null || devicePath.isEmpty()) {
            throw new IllegalArgumentException("Invalid device path");
        }

        try {
            ProcessBuilder pb = new ProcessBuilder("diskutil", "info", devicePath);
            Map<String, String> env = pb.environment();
            env.put("LC_ALL", "C");
            pb.redirectErrorStream(true);
            Process process = pb.start();

            BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()));
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.contains("Device / Media Name:")) {
                    return line.split("Device / Media Name:")[1].trim();
                }
            }
        } catch (IOException e) {
            LOGGER.log(Level.SEVERE, null, e);
        }

        String deviceId = devicePath;
        if (deviceId.contains("/dev/")) {
            deviceId = deviceId.split("/dev/")[1];
        }

        try {
            ProcessBuilder pb = new ProcessBuilder("system_profiler", "SPStorageDataType");
            pb.redirectErrorStream(true);
            Process process = pb.start();

            BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()));
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.contains(deviceId)) {
                    String lineAfterId;
                    while ((lineAfterId = reader.readLine()) != null) {
                        if (lineAfterId.contains("Device Name: ")) {
                            return lineAfterId.split("Device Name: ")[1];
                        }
                    }
                }
            }
        } catch (IOException e) {
            LOGGER.log(Level.SEVERE, null, e);
        }

        return "Model unavailable for " + deviceId;
    }

    /**
     * Returns the storage bus interface for the given macOS device path
     * by parsing the {@code Protocol} field from {@code diskutil info}.
     *
     * <p>Common values: {@code PCI-Express} (NVMe), {@code SATA},
     * {@code USB}, {@code Apple Fabric}.
     *
     * @param devicePath the device path (e.g. {@code /dev/disk4s1})
     * @return the protocol string, or null if unavailable
     */
    public static String getDriveInterfaceMacOs(String devicePath) {
        if (devicePath == null || devicePath.isEmpty()) {
            return null;
        }
        try {
            ProcessBuilder pb = new ProcessBuilder("diskutil", "info", devicePath);
            Map<String, String> env = pb.environment();
            env.put("LC_ALL", "C");
            pb.redirectErrorStream(true);
            Process process = pb.start();

            String protocol = null;
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (line.contains("Protocol:")) {
                        protocol = line.split("Protocol:")[1].trim();
                        break;
                    }
                }
            }

            try {
                process.waitFor();
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
            }

            if (protocol != null) {
                return busName(protocol);
            }
        } catch (IOException e) {
            LOGGER.log(Level.WARNING, "Could not detect drive interface on macOS", e);
        }
        return null;
    }

    // -----------------------------------------------------------------------
    // Cache flush / drop
    // -----------------------------------------------------------------------

    /** Flushes pending writes to disk (delegates to the shared sync implementation). */
    public static void flushDataToDrive() {
        UtilsLinux.flushDataToDrive();
    }

    /**
     * Drops the OS write cache via {@code purge}.
     * @return true if purge exited successfully
     */
    public static boolean dropWriteCache() {
        String[] command = {"purge"};
        System.out.println("running: " + java.util.Arrays.toString(command));
        boolean success = false;

        try {
            ProcessBuilder builder = new ProcessBuilder(command);
            Process process = builder.start();
            int exitValue = process.waitFor();

            try (BufferedReader outputReader = new BufferedReader(
                    new InputStreamReader(process.getInputStream()))) {
                String line;
                System.out.println("Standard Output:");
                while ((line = outputReader.readLine()) != null) {
                    System.out.println(line);
                }
            }

            try (BufferedReader errorReader = new BufferedReader(
                    new InputStreamReader(process.getErrorStream()))) {
                String line;
                System.err.println("Standard Error:");
                while ((line = errorReader.readLine()) != null) {
                    System.err.println(line);
                }
            }

            System.out.println("EXIT VALUE: " + exitValue);
            success = exitValue == 0;

        } catch (IOException | InterruptedException e) {
            LOGGER.log(Level.SEVERE, "Error executing command", e);
        }
        return success;
    }

    // -----------------------------------------------------------------------
    // Privilege detection
    // -----------------------------------------------------------------------

    /** Returns {@code true} when the process is running as root on macOS. */
    public static boolean isRunningAsRoot() {
        return UtilsLinux.isRunningAsRoot();
    }

    // -----------------------------------------------------------------------
    // Disk usage parsing
    // -----------------------------------------------------------------------

    /**
     * Parses macOS {@code df -k} output into a {@link DiskUsageInfo}.
     *
     * <p>Example:
     * <pre>
     * Filesystem     Size   Used  Avail Capacity iused               ifree %iused  Mounted on
     * /dev/disk1s1  466Gi  191Gi  273Gi    42%  947563 9223372036853828244   0%   /
     * </pre>
     *
     * @param outputLines lines from {@code df -k}
     * @return parsed usage object
     */
    public static DiskUsageInfo parseDiskUsageInfo(List<String> outputLines) {
        String usageLine = outputLines.get(1);
        String[] parts = usageLine.trim().split("\\s+");

        double usedGb  = Double.parseDouble(parts[2]) / Math.pow(2, 20);
        double totalGb = Double.parseDouble(parts[1]) / Math.pow(2, 20);
        double percentUsed = usedGb / totalGb * 100;

        return new DiskUsageInfo(percentUsed, usedGb, totalGb);
    }

    // -----------------------------------------------------------------------
    // Processor name
    // -----------------------------------------------------------------------

    /** Returns the CPU model string via {@code sysctl -n machdep.cpu.brand_string}. */
    public static String getProcessorName() {
        try {
            ProcessBuilder pb = new ProcessBuilder("sysctl", "-n", "machdep.cpu.brand_string");
            pb.environment().put("LC_ALL", "C");
            Process process = pb.start();

            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream()))) {
                String line = reader.readLine();
                return line.trim();
            }
        } catch (IOException e) {
            LOGGER.log(Level.SEVERE, null, e);
        }
        return "";
    }

    /**
     * Returns the Mac hardware model identifier (e.g. {@code Mac17,2}, via
     * {@code sysctl -n hw.model}) as the board and the system family name
     * (e.g. {@code MacBook Pro}, via {@code system_profiler}), both with Apple
     * as the vendor. Each command is bounded by {@link #HARDWARE_TIMEOUT_SECONDS};
     * parts that cannot be read are {@code null}.
     */
    public static Util.HardwareInfo getHardwareInfo() {
        String identifier = runWithTimeout("sysctl", "-n", "hw.model");
        String json = runWithTimeout("system_profiler", "-json", "SPHardwareDataType");
        String family = parseMachineName(json);
        return new Util.HardwareInfo(
                identifier == null ? null : Util.Motherboard.of("Apple", identifier.trim()),
                family == null ? null : Util.SystemModel.of("Apple", family));
    }

    /**
     * Extracts {@code machine_name} from {@code system_profiler -json SPHardwareDataType}.
     *
     * <pre>
     * {"SPHardwareDataType":[{"machine_name":"MacBook Pro","machine_model":"Mac17,2", ...}]}
     * </pre>
     *
     * @return the family name, or {@code null} if absent or unparseable
     */
    public static String parseMachineName(String json) {
        if (json == null || json.isBlank()) return null;
        try {
            JsonNode name = new ObjectMapper().readTree(json)
                    .path("SPHardwareDataType").path(0).path("machine_name");
            return name.isTextual() ? name.asText() : null;
        } catch (IOException e) {
            LOGGER.log(Level.FINE, "Unable to parse system_profiler output", e);
            return null;
        }
    }

    /** Runs a command and returns its stdout, or {@code null} on failure or timeout. */
    private static String runWithTimeout(String... command) {
        Process process = null;
        try {
            ProcessBuilder pb = new ProcessBuilder(command);
            pb.environment().put("LC_ALL", "C");
            pb.redirectError(ProcessBuilder.Redirect.DISCARD);
            process = pb.start();
            // hardware queries emit well under the pipe buffer, so read after exit
            if (!process.waitFor(HARDWARE_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                LOGGER.log(Level.WARNING, "{0} timed out", String.join(" ", command));
                return null;
            }
            String out = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            return out.isBlank() ? null : out;
        } catch (IOException e) {
            LOGGER.log(Level.FINE, "Unable to run " + String.join(" ", command), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            if (process != null && process.isAlive()) {
                process.destroyForcibly();
            }
        }
        return null;
    }

    // -----------------------------------------------------------------------
    // Volume enumeration (new)
    // -----------------------------------------------------------------------

    /**
     * Returns all user-visible mounted volumes on macOS by parsing {@code mount}
     * output. System-internal volumes tagged {@code nobrowse} are excluded.
     * Analogous to {@link UtilOs#getMountedDrivesLinux()}.
     *
     * <p>Example {@code mount} lines:
     * <pre>
     * /dev/disk3s1s1 on / (apfs, sealed, local, read-only, journaled)
     * /dev/disk4s1 on /Volumes/SANDISK USB (msdos, local, nodev, nosuid, ...)
     * /dev/disk3s5 on /System/Volumes/Data (apfs, local, journaled, nobrowse, ...)
     * </pre>
     *
     * @return list of mount-point {@link File}s with non-zero total space
     */
    public static List<File> getMountedDrives() {
        List<File> mounts = new ArrayList<>();
        try {
            ProcessBuilder pb = new ProcessBuilder("mount");
            pb.environment().put("LC_ALL", "C");
            pb.redirectErrorStream(true);
            Process process = pb.start();
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream()))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (!line.startsWith("/dev/disk")) continue;
                    if (line.contains("nobrowse")) continue;

                    // Format: /dev/diskXsY on /mount/point (options)
                    int onIdx    = line.indexOf(" on ");
                    int parenIdx = line.indexOf(" (", onIdx);
                    if (onIdx < 0 || parenIdx < 0) continue;

                    String mountPoint = line.substring(onIdx + 4, parenIdx);
                    File mountDir = new File(mountPoint);
                    if (mountDir.getTotalSpace() == 0) continue;
                    mounts.add(mountDir);
                }
            }
            process.waitFor(10, java.util.concurrent.TimeUnit.SECONDS);
        } catch (IOException | InterruptedException e) {
            LOGGER.log(Level.WARNING, "Failed to read mount output on macOS", e);
        }
        return mounts;
    }

    // -----------------------------------------------------------------------
    // Drive attributes (new)
    // -----------------------------------------------------------------------

    /**
     * Returns the bus/interface type for the volume containing {@code path}
     * (e.g. {@code "USB"}, {@code "NVMe"}, {@code "SATA"}).
     * Uses {@code diskutil info} on the whole disk. No admin required.
     *
     * @param path any path on the target volume
     * @return bus type or {@code null} on failure
     */
    public static String getBusType(Path path) {
        String partition = getDeviceFromPath(path);
        if (partition == null) return null;
        String wholeDisk = getWholeDeviceName(partition);
        if (wholeDisk == null) return null;
        for (String line : runDiskutilInfo("/dev/" + wholeDisk)) {
            if (line.contains("Protocol:")) {
                return busName(line.split("Protocol:")[1].trim());
            }
        }
        return null;
    }

    /**
     * Maps a {@code diskutil} protocol to the bus name Windows reports
     * ({@code PCI-Express} → {@code NVMe}); used for both the uploaded interface
     * and the drive UI, so they always match. Other values ({@code SATA},
     * {@code USB}, {@code Apple Fabric}) are kept as reported.
     */
    static String busName(String protocol) {
        return protocol.contains("PCI") ? "NVMe" : protocol;
    }

    /**
     * Returns the filesystem type for the volume containing {@code path}
     * (e.g. {@code "MS-DOS FAT32"}, {@code "APFS"}).
     * Uses {@code diskutil info} on the partition. No admin required.
     *
     * @param path any path on the target volume
     * @return filesystem name or {@code null} on failure
     */
    public static String getFilesystem(Path path) {
        String partition = getDeviceFromPath(path);
        if (partition == null) return null;
        for (String line : runDiskutilInfo(partition)) {
            if (line.contains("File System Personality:")) {
                return line.split("File System Personality:")[1].trim();
            }
        }
        return null;
    }

    /**
     * Returns the logical sector size for the volume containing {@code path}
     * (e.g. {@code "512 B"}).
     * Uses {@code diskutil info} on the partition. No admin required.
     *
     * @param path any path on the target volume
     * @return sector size string or {@code null} on failure
     */
    public static String getSectorSize(Path path) {
        String partition = getDeviceFromPath(path);
        if (partition == null) return null;
        for (String line : runDiskutilInfo(partition)) {
            if (line.contains("Device Block Size:")) {
                // "   Device Block Size:         512 Bytes"
                String raw = line.split("Device Block Size:")[1].trim();
                String[] parts = raw.split("\\s+");
                return parts[0] + " B";
            }
        }
        return null;
    }

    /**
     * Returns the USB version string for the device at {@code path}
     * (e.g. {@code "3.2 Gen 1"}, {@code "3.2 Gen 2"}), or {@code null} when
     * the device is not USB-attached or no generation string is found.
     *
     * <p>Reads the negotiated link speed from {@code ioreg -r -c IOUSBHostDevice -l}
     * and falls back to the {@code Device / Media Name:} field from
     * {@code diskutil info} (e.g. {@code "SanDisk 3.2Gen1"}).
     *
     * @param path any path on the target volume
     * @return USB version string or {@code null}
     */
    public static String getUsbVersion(Path path) {
        String partition = getDeviceFromPath(path);
        if (partition == null) return null;
        String wholeDisk = getWholeDeviceName(partition);
        if (wholeDisk == null) return null;

        String physicalDisk = resolvePhysicalWholeDisk(wholeDisk);
        List<String> ioregLines = runCommandLines("ioreg", "-r", "-c", "IOUSBHostDevice", "-l");
        String version = parseUsbVersionFromIoreg(ioregLines, physicalDisk);
        if (version == null && !physicalDisk.equals(wholeDisk)) {
            version = parseUsbVersionFromIoreg(ioregLines, wholeDisk);
        }
        if (version != null) return version;

        for (String line : runDiskutilInfo("/dev/" + wholeDisk)) {
            if (line.contains("Device / Media Name:")) {
                String name = line.split("Device / Media Name:")[1].trim();
                return parseUsbVersionFromName(name);
            }
        }
        return null;
    }

    /**
     * Returns the USB Vendor ID and Product ID for the USB-attached volume at {@code path}
     * by parsing {@code ioreg -r -c IOUSBHostDevice -l}, or {@code null} when unavailable.
     *
     * @param path any path on the target volume
     * @return USB VID/PID pair, or {@code null}
     */
    public static Util.UsbIds getUsbIds(Path path) {
        if (path == null) return null;
        String partition = getDeviceFromPath(path);
        if (partition == null) return null;
        String wholeDisk = getWholeDeviceName(partition);
        if (wholeDisk == null) return null;
        String physicalDisk = resolvePhysicalWholeDisk(wholeDisk);

        List<String> lines = runCommandLines("ioreg", "-r", "-c", "IOUSBHostDevice", "-l");
        if (lines.isEmpty()) return null;
        Util.UsbIds ids = parseUsbIdsFromIoreg(lines, physicalDisk);
        if (ids == null && !physicalDisk.equals(wholeDisk)) {
            ids = parseUsbIdsFromIoreg(lines, wholeDisk);
        }
        return ids;
    }

    // -----------------------------------------------------------------------
    // NVMe / SATA link version (#331)
    // -----------------------------------------------------------------------

    /**
     * Returns the negotiated PCIe link of an NVMe drive (e.g. {@code "PCIe 3.0 x4"})
     * from {@code system_profiler -json SPNVMeDataType}, or {@code null}.
     */
    public static String getNvmeLinkVersion(Path path) {
        String disk = physicalWholeDisk(path);
        if (disk == null) return null;
        return parseNvmeLink(runWithTimeout("system_profiler", "-json", "SPNVMeDataType"), disk);
    }

    /**
     * Returns the negotiated SATA link of a drive (e.g. {@code "SATA 6Gb/s"})
     * from {@code system_profiler -json SPSerialATADataType}, or {@code null}.
     */
    public static String getSataLinkVersion(Path path) {
        String disk = physicalWholeDisk(path);
        if (disk == null) return null;
        return parseSataLink(runWithTimeout("system_profiler", "-json", "SPSerialATADataType"), disk);
    }

    /**
     * Parses {@code SPNVMeDataType} JSON for the drive {@code bsdName}:
     * <pre>
     * {"SPNVMeDataType":[{"_name":"Generic SSD Controller","_items":[
     *   {"bsd_name":"disk2","spnvme_linkspeed":"8.0 GT/s","spnvme_linkwidth":"x4", ...}]}]}
     * </pre>
     */
    static String parseNvmeLink(String json, String bsdName) {
        JsonNode root = readJson(json);
        if (root == null) return null;
        return LinkVersion.pcie(findForDisk(root, bsdName, "spnvme_linkspeed", null),
                findForDisk(root, bsdName, "spnvme_linkwidth", null));
    }

    /**
     * Parses {@code SPSerialATADataType} JSON for the drive {@code bsdName}; the
     * negotiated speed is reported on the controller above the drive:
     * <pre>
     * {"SPSerialATADataType":[{"_name":"Intel 7 Series Chipset",
     *   "spsata_negotiatedlinkspeed":"6 Gigabit","_items":[{"bsd_name":"disk0", ...}]}]}
     * </pre>
     */
    static String parseSataLink(String json, String bsdName) {
        JsonNode root = readJson(json);
        if (root == null) return null;
        return LinkVersion.sata(findForDisk(root, bsdName, "spsata_negotiatedlinkspeed", null));
    }

    /**
     * Value of {@code key} on the entry whose {@code bsd_name} is {@code bsdName},
     * or on its nearest parent entry that has it; {@code null} when the drive isn't listed.
     */
    private static String findForDisk(JsonNode node, String bsdName, String key, String inherited) {
        if (node.isArray()) {
            for (JsonNode child : node) {
                String found = findForDisk(child, bsdName, key, inherited);
                if (found != null) return found;
            }
            return null;
        }
        if (!node.isObject()) return null;
        JsonNode own = node.get(key);
        String value = own != null && own.isTextual() ? own.asText() : inherited;
        if (bsdName.equals(node.path("bsd_name").asText(null))) {
            return value;
        }
        for (JsonNode child : node) {
            if (child.isContainerNode()) {
                String found = findForDisk(child, bsdName, key, value);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static JsonNode readJson(String json) {
        if (json == null || json.isBlank()) return null;
        try {
            return new ObjectMapper().readTree(json);
        } catch (IOException e) {
            LOGGER.log(Level.FINE, "Unable to parse system_profiler output", e);
            return null;
        }
    }

    /** Physical whole disk (e.g. {@code disk0}) for a path, resolving APFS containers. */
    private static String physicalWholeDisk(Path path) {
        String partition = getDeviceFromPath(path);
        if (partition == null) return null;
        String wholeDisk = getWholeDeviceName(partition);
        return wholeDisk == null ? null : resolvePhysicalWholeDisk(wholeDisk);
    }

    /**
     * Resolves a synthesized APFS container disk (e.g. {@code disk5}) to its
     * underlying physical whole disk (e.g. {@code disk4}) via {@code diskutil info}.
     */
    private static String resolvePhysicalWholeDisk(String wholeDisk) {
        for (String line : runDiskutilInfo("/dev/" + wholeDisk)) {
            if (line.contains("APFS Physical Store:")) {
                String store = line.split("APFS Physical Store:")[1].trim();
                String physical = getWholeDeviceName(store);
                if (physical != null) {
                    return physical;
                }
            }
        }
        return wholeDisk;
    }

    /**
     * Parses {@code ioreg -r -c IOUSBHostDevice -l} output to find the
     * {@code idVendor} and {@code idProduct} owning {@code targetWholeDisk}
     * (e.g. {@code "disk4"}).
     */
    public static Util.UsbIds parseUsbIdsFromIoreg(List<String> lines, String targetWholeDisk) {
        if (lines == null || targetWholeDisk == null || targetWholeDisk.isBlank()) {
            return null;
        }
        Pattern vendorPattern = Pattern.compile("\"idVendor\"\\s*=\\s*(\\d+)");
        Pattern productPattern = Pattern.compile("\"idProduct\"\\s*=\\s*(\\d+)");
        Pattern bsdPattern = Pattern.compile("\"BSD Name\"\\s*=\\s*\"([^\"]+)\"");

        String currentVid = null;
        String currentPid = null;
        for (String line : lines) {
            if (line.contains("<class IOUSBHostDevice,")) {
                currentVid = null;
                currentPid = null;
                continue;
            }
            Matcher vm = vendorPattern.matcher(line);
            if (vm.find()) {
                currentVid = formatDecimalAsHex4(vm.group(1));
                continue;
            }
            Matcher pm = productPattern.matcher(line);
            if (pm.find()) {
                currentPid = formatDecimalAsHex4(pm.group(1));
                continue;
            }
            Matcher bm = bsdPattern.matcher(line);
            if (bm.find()) {
                String bsdName = bm.group(1).trim();
                if ((bsdName.equals(targetWholeDisk) || bsdName.startsWith(targetWholeDisk + "s"))
                        && currentVid != null && currentPid != null) {
                    return new Util.UsbIds(currentVid, currentPid);
                }
            }
        }
        return null;
    }

    /**
     * Parses {@code ioreg -r -c IOUSBHostDevice -l} output to find the negotiated
     * USB link speed of the device owning {@code targetWholeDisk}, using
     * {@code UsbLinkSpeed} (bits/s) or, if absent, {@code Device Speed}.
     */
    public static String parseUsbVersionFromIoreg(List<String> lines, String targetWholeDisk) {
        if (lines == null || targetWholeDisk == null || targetWholeDisk.isBlank()) {
            return null;
        }
        Pattern linkSpeedPattern = Pattern.compile("\"UsbLinkSpeed\"\\s*=\\s*(\\d+)");
        Pattern deviceSpeedPattern = Pattern.compile("\"Device Speed\"\\s*=\\s*(\\d+)");
        Pattern bsdPattern = Pattern.compile("\"BSD Name\"\\s*=\\s*\"([^\"]+)\"");

        String currentVersion = null;
        boolean fromLinkSpeed = false;
        for (String line : lines) {
            if (line.contains("<class IOUSBHostDevice,")) {
                currentVersion = null;
                fromLinkSpeed = false;
                continue;
            }
            Matcher lm = linkSpeedPattern.matcher(line);
            if (lm.find()) {
                String v = usbVersionFromLinkSpeed(lm.group(1));
                if (v != null) {
                    currentVersion = v;
                    fromLinkSpeed = true;
                }
                continue;
            }
            Matcher dm = deviceSpeedPattern.matcher(line);
            if (dm.find()) {
                if (!fromLinkSpeed) {
                    currentVersion = usbVersionFromDeviceSpeed(dm.group(1));
                }
                continue;
            }
            Matcher bm = bsdPattern.matcher(line);
            if (bm.find()) {
                String bsdName = bm.group(1).trim();
                if ((bsdName.equals(targetWholeDisk) || bsdName.startsWith(targetWholeDisk + "s"))
                        && currentVersion != null) {
                    return currentVersion;
                }
            }
        }
        return null;
    }

    private static String usbVersionFromLinkSpeed(String bitsPerSecond) {
        try {
            long bps = Long.parseLong(bitsPerSecond);
            if (bps == 1_500_000L || bps == 12_000_000L) return "1.1";
            if (bps == 480_000_000L) return "2.0";
            if (bps == 5_000_000_000L) return "3.2 Gen 1";
            if (bps == 10_000_000_000L) return "3.2 Gen 2";
            if (bps == 20_000_000_000L) return "3.2 Gen 2x2";
            return null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String usbVersionFromDeviceSpeed(String code) {
        return switch (code) {
            case "0", "1" -> "1.1";
            case "2" -> "2.0";
            case "3" -> "3.2 Gen 1";
            case "4" -> "3.2 Gen 2";
            case "5" -> "3.2 Gen 2x2";
            default -> null;
        };
    }

    private static String formatDecimalAsHex4(String decimalStr) {
        try {
            int val = Integer.parseInt(decimalStr);
            if (val < 0 || val > 0xFFFF) return null;
            return String.format("%04x", val);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    // -----------------------------------------------------------------------
    // Private helpers
    // -----------------------------------------------------------------------

    /**
     * Runs {@code diskutil info <device>} and returns all output lines.
     * Returns an empty list on any error.
     */
    private static List<String> runDiskutilInfo(String device) {
        return runCommandLines("diskutil", "info", device);
    }

    private static List<String> runCommandLines(String... command) {
        Process process = null;
        try {
            ProcessBuilder pb = new ProcessBuilder(command);
            pb.environment().put("LC_ALL", "C");
            pb.redirectErrorStream(true);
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
                LOGGER.log(Level.WARNING, "Command timed out: {0}", String.join(" ", command));
                return new ArrayList<>();
            }
            return new ArrayList<>(output.get(1, java.util.concurrent.TimeUnit.SECONDS));
        } catch (IOException | InterruptedException
                | java.util.concurrent.ExecutionException
                | java.util.concurrent.TimeoutException e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            LOGGER.log(Level.WARNING, "Command failed: " + String.join(" ", command), e);
        } finally {
            if (process != null && process.isAlive()) {
                process.destroyForcibly();
            }
        }
        return new ArrayList<>();
    }

    /**
     * Extracts a human-readable USB version string from a device media name.
     *
     * <p>Handles patterns such as:
     * <ul>
     *   <li>{@code "SanDisk 3.2Gen1"}  → {@code "3.2 Gen 1"}</li>
     *   <li>{@code "Kingston 3.2Gen2"} → {@code "3.2 Gen 2"}</li>
     *   <li>{@code "USB 3.0 Flash"}    → {@code "3.0"}</li>
     * </ul>
     *
     * @param name the {@code Device / Media Name} string from {@code diskutil info}
     * @return USB version string, or {@code null} if not recognisable
     */
    private static String parseUsbVersionFromName(String name) {
        if (name == null || name.isBlank()) return null;
        // e.g. "3.2Gen1", "3.2Gen2", "3.2 Gen 2x2"
        Matcher m = Pattern.compile("(\\d\\.\\d)\\s*Gen\\s*(\\d(?:x\\d)?)",
                Pattern.CASE_INSENSITIVE).matcher(name);
        if (m.find()) {
            return m.group(1) + " Gen " + m.group(2);
        }
        // Fallback: bare "USB 3.0" or "USB3.0" style
        m = Pattern.compile("USB\\s*(\\d\\.\\d)", Pattern.CASE_INSENSITIVE).matcher(name);
        if (m.find()) {
            return m.group(1);
        }
        return null;
    }
}
