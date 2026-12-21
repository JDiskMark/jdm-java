package org.metricus.jdm.os;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.RandomAccessFile;
import java.io.UncheckedIOException;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.metricus.jdm.App;
import org.metricus.jdm.model.DiskUsageInfo;
import org.metricus.jdm.model.Smart;
import org.metricus.jdm.util.Util;


/**
 * Windows-specific utility methods for JDiskMark.
 */
public final class UtilsWin {

    private static final Logger LOGGER = Logger.getLogger(UtilsWin.class.getName());
    private static final long TIMEOUT_SECONDS = 15;

    private UtilsWin() {}

    /** Reads HKLM\SOFTWARE\Microsoft\Cryptography\MachineGuid (no admin required). */
    public static String readMachineGuid() throws IOException, InterruptedException {
        Process p = new ProcessBuilder(
                "reg", "query",
                "HKLM\\SOFTWARE\\Microsoft\\Cryptography",
                "/v", "MachineGuid")
                .redirectErrorStream(true)
                .start();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
            String line;
            while ((line = br.readLine()) != null) {
                if (line.contains("MachineGuid")) {
                    String[] parts = line.trim().split("\\s+");
                    if (parts.length >= 3) {
                        return parts[parts.length - 1].trim();
                    }
                }
            }
        }
        p.waitFor();
        return null;
    }
    
    /* Not used kept here for reference. */
    static public void readPhysicalDrive() throws FileNotFoundException, IOException {
        File diskRoot = new File ("\\\\.\\PhysicalDrive0");
        RandomAccessFile diskAccess = new RandomAccessFile (diskRoot, "r");
        byte[] content = new byte[1024];
        diskAccess.readFully (content);
        System.out.println("done reading fully");
        System.out.println("content " + Arrays.toString(content));
    }
    
    public static String getDriveLetter(Path dataDirPath) {
        // get disk info for windows
        String driveLetter = dataDirPath.getRoot().toFile().toString().split(":")[0];
        if (driveLetter.length() == 1 && Character.isLetter(driveLetter.charAt(0))) {
            // Only proceed if the driveLetter is a single character and a letter
            return driveLetter;
        }
        return "unknown";
    }
    
    /**
     * Get the drive model ({@code Win32_DiskDrive.Model}) for a Windows drive
     * letter by following the drive letter to its partition and disk, e.g.
     * {@code Samsung SSD 990 PRO 4TB}. Same value the former disk-model.ps1
     * returned, so stored and uploaded model names stay consistent.
     *
     * @param driveLetter single drive letter (e.g. "C" or "C:")
     * @return the model, or null if unavailable
     */
    public static String getDriveModel(String driveLetter) {
        if (driveLetter == null || !driveLetter.trim().matches(DRIVE_LETTER_PATTERN)) {
            return null;
        }
        String letter = driveLetter.trim().substring(0, 1).toUpperCase(Locale.ROOT);
        String model = runPowerShellOneLiner(
                "Get-CimInstance Win32_LogicalDisk | Where-Object DeviceID -eq '" + letter + ":'"
                        + " | Get-CimAssociatedInstance -ResultClassName Win32_DiskPartition"
                        + " | Get-CimAssociatedInstance -ResultClassName Win32_DiskDrive"
                        + " | Select-Object -First 1 -ExpandProperty Model");
        if (model == null) {
            LOGGER.log(Level.WARNING, "Drive model not detected for {0}:", letter);
        }
        return model;
    }
    
    /**
     * Get the storage bus interface for a Windows drive letter using
     * PowerShell's Get-Partition / Get-Disk pipeline.
     *
     * <p>Returns the BusType string from {@code Get-Disk}, e.g.

     * {@code NVMe}, {@code SATA}, {@code USB}, {@code RAID}, {@code SAS}.
     *
     * @param driveLetter single drive letter (e.g. "C")
     * @return the bus type string, or null if unavailable
     */
    public static String getDriveInterface(String driveLetter) {
        String letter = driveLetter.trim().substring(0, 1).toUpperCase(Locale.ROOT);
        String busType = validValue(runPowerShellOneLiner(
                "Get-Partition -DriveLetter '" + letter + "' -ErrorAction Stop"
                        + " | Get-Disk -ErrorAction Stop | Select-Object -ExpandProperty BusType"),
                BUS_TYPE_PATTERN);
        if (busType != null) return busType;

        // Get-Partition fails when the Storage provider cannot enumerate the partition (#271):
        // resolve the disk number (with its WMI fallback) and ask Get-PhysicalDisk instead.
        String diskNum = getPhysicalDriveNumber(letter);
        if (diskNum != null) {
            busType = validValue(runPowerShellOneLiner(
                    "Get-PhysicalDisk -ErrorAction Stop | Where-Object DeviceId -eq '" + diskNum
                            + "' | Select-Object -ExpandProperty BusType"),
                    BUS_TYPE_PATTERN);
            if (busType != null) return busType;
        }
        LOGGER.log(Level.WARNING, "Drive interface not detected for {0}:", letter);
        return null;
    }

    private static final String BUS_TYPE_PATTERN = "[A-Za-z0-9][A-Za-z0-9 ]*";
    private static final String FILESYSTEM_PATTERN = "[A-Za-z0-9]+";
    private static final String NUMBER_PATTERN = "\\d+";
    private static final String DRIVE_LETTER_PATTERN = "[A-Za-z]:?";
    private static final double BYTES_PER_GB = 1024d * 1024 * 1024;

    /**
     * Returns {@code value} when it matches {@code pattern}, otherwise {@code null},
     * so unexpected PowerShell output is never stored as a drive attribute (#271).
     */
    private static String validValue(String value, String pattern) {
        if (value == null) return null;
        if (value.matches(pattern)) return value;
        LOGGER.log(Level.WARNING, "Rejected unexpected PowerShell output: {0}", value);
        return null;
    }
    
    /**
     * Total, free and used space of a Windows drive in GB (2 decimals), read
     * directly from the file system.
     *
     * @param driveLetter single drive letter (e.g. "C" or "C:")
     * @return the usage, with zero values if the drive is unavailable
     */
    public static DiskUsageInfo getCapacity(String driveLetter) {
        DiskUsageInfo usageInfo = new DiskUsageInfo();
        if (driveLetter == null || !driveLetter.trim().matches(DRIVE_LETTER_PATTERN)) {
            LOGGER.log(Level.WARNING, "Capacity not available for drive: {0}", driveLetter);
            return usageInfo;
        }
        File root = new File(driveLetter.trim().substring(0, 1).toUpperCase(Locale.ROOT) + ":\\");
        long totalBytes = root.getTotalSpace();
        if (totalBytes == 0) {
            LOGGER.log(Level.WARNING, "Capacity not available for drive: {0}", root);
            return usageInfo;
        }
        long freeBytes = root.getFreeSpace();
        usageInfo.totalGb = toGb(totalBytes);
        usageInfo.freeGb = toGb(freeBytes);
        usageInfo.usedGb = toGb(totalBytes - freeBytes);
        usageInfo.calcPercentageUsed();
        return usageInfo;
    }

    private static double toGb(long bytes) {
        return Math.round(bytes / BYTES_PER_GB * 100) / 100.0;
    }
    
    /**
     * Get the USB Vendor ID and Product ID for a Windows drive letter by
     * walking up the PnP parent chain from {@code Win32_DiskDrive.PNPDeviceID}.
     * ({@code Get-Disk}/MSFT_Disk does not expose a PNPDeviceID property.)
     *
     * @param driveLetter single drive letter (e.g. "E")
     * @return USB VID/PID pair, or {@code null} if unavailable
     */
    public static Util.UsbIds getUsbIds(String driveLetter) {
        String letter = normalizeDriveLetter(driveLetter);
        if (letter == null) return null;
        String script = """
                $n = (Get-Partition -DriveLetter %s).DiskNumber
                $id = (Get-CimInstance Win32_DiskDrive | Where-Object Index -eq $n).PNPDeviceID
                for ($i = 0; $i -lt 4 -and $id; $i++) {
                    if ($id -match 'VID_[0-9A-Fa-f]{4}&PID_[0-9A-Fa-f]{4}') { $id; break }
                    $id = (Get-PnpDeviceProperty -InstanceId $id -KeyName DEVPKEY_Device_Parent -ErrorAction SilentlyContinue).Data
                }
                """.formatted(letter);
        for (String line : runPowerShellLines(script, "USB VID/PID lookup for drive " + letter)) {
            Util.UsbIds ids = parseUsbIdsFromPnpId(line.trim());
            if (ids != null) {
                return ids;
            }
        }
        return null;
    }

    /**
     * Returns the baseboard ({@code Win32_BaseBoard}) and system
     * ({@code Win32_ComputerSystem}) vendor/model in a single PowerShell
     * call, bounded by {@link #TIMEOUT_SECONDS}. Parts that cannot be read
     * are {@code null}.
     */
    public static Util.HardwareInfo getHardwareInfo() {
        String script = """
                $b = Get-CimInstance Win32_BaseBoard | Select-Object -First 1
                $s = Get-CimInstance Win32_ComputerSystem | Select-Object -First 1
                "BoardManufacturer=$($b.Manufacturer)"
                "BoardProduct=$($b.Product)"
                "SystemManufacturer=$($s.Manufacturer)"
                "SystemModel=$($s.Model)"
                """;
        return parseHardwareInfo(runPowerShellLines(script, "hardware lookup"));
    }

    /**
     * Parses the labeled lines emitted by {@link #getHardwareInfo()}
     * ({@code BoardManufacturer=}, {@code BoardProduct=},
     * {@code SystemManufacturer=}, {@code SystemModel=}); other lines are ignored.
     */
    public static Util.HardwareInfo parseHardwareInfo(List<String> lines) {
        String boardVendor = null;
        String boardModel = null;
        String systemVendor = null;
        String systemModel = null;
        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.startsWith("BoardManufacturer=")) {
                boardVendor = trimmed.substring("BoardManufacturer=".length());
            } else if (trimmed.startsWith("BoardProduct=")) {
                boardModel = trimmed.substring("BoardProduct=".length());
            } else if (trimmed.startsWith("SystemManufacturer=")) {
                systemVendor = trimmed.substring("SystemManufacturer=".length());
            } else if (trimmed.startsWith("SystemModel=")) {
                systemModel = trimmed.substring("SystemModel=".length());
            }
        }
        return new Util.HardwareInfo(
                Util.Motherboard.of(boardVendor, boardModel),
                Util.SystemModel.of(systemVendor, systemModel));
    }

    /**
     * Returns the negotiated USB interface version (e.g. {@code "2.0"}, {@code "3.0"},
     * {@code "3.2 Gen 2"}) for a Windows drive letter by querying its parent USB hub
     * via {@code IOCTL_USB_GET_NODE_CONNECTION_INFORMATION_EX} and {@code _V2}.
     *
     * @param driveLetter single drive letter (e.g. "E")
     * @return USB version string, or {@code null} if unavailable or not USB-attached
     */
    public static String getUsbVersion(String driveLetter) {
        String letter = normalizeDriveLetter(driveLetter);
        if (letter == null) return null;
        String script = """
                $n = (Get-Partition -DriveLetter %s).DiskNumber
                $id = (Get-CimInstance Win32_DiskDrive | Where-Object Index -eq $n).PNPDeviceID
                for ($i = 0; $i -lt 4 -and $id; $i++) {
                    if ($id -match 'VID_[0-9A-Fa-f]{4}&PID_[0-9A-Fa-f]{4}') { break }
                    $id = (Get-PnpDeviceProperty -InstanceId $id -KeyName DEVPKEY_Device_Parent -ErrorAction SilentlyContinue).Data
                }
                if (-not ($id -match 'VID_[0-9A-Fa-f]{4}&PID_[0-9A-Fa-f]{4}')) { return }
                $hub = (Get-PnpDeviceProperty -InstanceId $id -KeyName DEVPKEY_Device_Parent -ErrorAction SilentlyContinue).Data
                $port = (Get-PnpDeviceProperty -InstanceId $id -KeyName DEVPKEY_Device_Address -ErrorAction SilentlyContinue).Data
                if (-not $hub -or -not $port) { return }
                Add-Type -TypeDefinition @'
                using System;
                using System.Runtime.InteropServices;
                using Microsoft.Win32.SafeHandles;
                public static class JdmUsbIoctl {
                    [DllImport("kernel32.dll", CharSet = CharSet.Unicode, SetLastError = true)]
                    public static extern SafeFileHandle CreateFile(string lpFileName, uint dwDesiredAccess, uint dwShareMode, IntPtr lpSecurityAttributes, uint dwCreationDisposition, uint dwFlagsAndAttributes, IntPtr hTemplateFile);
                    [DllImport("kernel32.dll", SetLastError = true)]
                    public static extern bool DeviceIoControl(SafeFileHandle hDevice, uint dwIoControlCode, IntPtr lpInBuffer, int nInBufferSize, IntPtr lpOutBuffer, int nOutBufferSize, out int lpBytesReturned, IntPtr lpOverlapped);
                    public static string Query(string hubId, int port) {
                        string path = "\\\\\\\\.\\\\" + hubId.Replace('\\\\', '#') + "#{f18a0e88-c30c-11d0-8815-00a0c906bed8}";
                        using (SafeFileHandle h = CreateFile(path, 0xC0000000u, 3u, IntPtr.Zero, 3u, 0u, IntPtr.Zero)) {
                            if (h.IsInvalid) return null;
                            IntPtr b1 = Marshal.AllocHGlobal(256);
                            try {
                                for (int i = 0; i < 256; i++) Marshal.WriteByte(b1, i, 0);
                                Marshal.WriteInt32(b1, 0, port);
                                int ret;
                                if (!DeviceIoControl(h, 0x00220448u, b1, 256, b1, 256, out ret, IntPtr.Zero)) return null;
                                byte speed = Marshal.ReadByte(b1, 23);
                                int flags = 0;
                                int v2 = 0;
                                IntPtr b2 = Marshal.AllocHGlobal(16);
                                try {
                                    for (int i = 0; i < 16; i++) Marshal.WriteByte(b2, i, 0);
                                    Marshal.WriteInt32(b2, 0, port);
                                    Marshal.WriteInt32(b2, 4, 16);
                                    Marshal.WriteInt32(b2, 8, 0x07);
                                    if (DeviceIoControl(h, 0x0022045Cu, b2, 16, b2, 16, out ret, IntPtr.Zero)) {
                                        flags = Marshal.ReadInt32(b2, 12);
                                        v2 = 1;
                                    }
                                } finally { Marshal.FreeHGlobal(b2); }
                                return speed + " " + flags + " " + v2;
                            } finally { Marshal.FreeHGlobal(b1); }
                        }
                    }
                }
                '@
                [JdmUsbIoctl]::Query($hub, [int]$port)
                """.formatted(letter);
        for (String line : runPowerShellLines(script, "USB version lookup for drive " + letter)) {
            String[] parts = line.trim().split("\\s+");
            if (parts.length == 3) {
                try {
                    int speed = Integer.parseInt(parts[0]);
                    int flags = Integer.parseInt(parts[1]);
                    boolean v2Ok = "1".equals(parts[2]);
                    String version = mapUsbVersion(speed, flags, v2Ok);
                    if (version != null) {
                        return version;
                    }
                } catch (NumberFormatException ignored) {
                    // Ignore non-numeric diagnostic lines
                }
            }
        }
        return null;
    }

    /**
     * Maps {@code USB_NODE_CONNECTION_INFORMATION_EX.Speed} and
     * {@code USB_NODE_CONNECTION_INFORMATION_EX_V2.Flags} to a USB version string.
     * Windows reports SuperSpeed devices as high speed in the V1 structure, so
     * high speed is only trusted as USB 2.0 when the V2 query succeeded.
     */
    public static String mapUsbVersion(int speed, int v2Flags, boolean v2Ok) {
        if (v2Ok && (v2Flags & 0x04) != 0) {
            return "3.2 Gen 2";
        }
        if (v2Ok && (v2Flags & 0x01) != 0) {
            return "3.0";
        }
        return switch (speed) {
            case 3 -> "3.0";
            case 2 -> v2Ok ? "2.0" : null;
            case 1 -> "1.1";
            case 0 -> "1.0";
            default -> null;
        };
    }

    /**
     * Returns the negotiated PCIe link of the NVMe drive behind a drive letter
     * (e.g. {@code "PCIe 4.0 x4"}, #331). Walks up from the disk to its NVMe
     * controller, the first parent device that reports
     * {@code DEVPKEY_PciDevice_CurrentLinkSpeed} and {@code _CurrentLinkWidth}.
     *
     * @param driveLetter single drive letter (e.g. "C")
     * @return PCIe link, or {@code null} when unavailable
     */
    public static String getNvmeLinkVersion(String driveLetter) {
        String letter = normalizeDriveLetter(driveLetter);
        if (letter == null) return null;
        String script = """
                $n = (Get-Partition -DriveLetter %s -ErrorAction SilentlyContinue).DiskNumber
                if ($null -eq $n) { return }
                $id = (Get-CimInstance Win32_DiskDrive | Where-Object Index -eq $n).PNPDeviceID
                for ($i = 0; $i -lt 4 -and $id; $i++) {
                    $p = Get-PnpDeviceProperty -InstanceId $id -KeyName DEVPKEY_PciDevice_CurrentLinkSpeed, DEVPKEY_PciDevice_CurrentLinkWidth, DEVPKEY_Device_Parent -ErrorAction SilentlyContinue
                    $s = ($p | Where-Object KeyName -eq 'DEVPKEY_PciDevice_CurrentLinkSpeed').Data
                    $w = ($p | Where-Object KeyName -eq 'DEVPKEY_PciDevice_CurrentLinkWidth').Data
                    if ($s -and $w) { "$s $w"; return }
                    $id = ($p | Where-Object KeyName -eq 'DEVPKEY_Device_Parent').Data
                }
                """.formatted(letter);
        for (String line : runPowerShellLines(script, "NVMe link lookup for drive " + letter)) {
            String version = parsePciLinkLine(line);
            if (version != null) {
                return version;
            }
        }
        return null;
    }

    /**
     * Parses {@code "<speed> <width>"} from {@link #getNvmeLinkVersion}. Windows
     * reports the link speed as the PCIe generation (1 = 2.5 GT/s ... 5 = 32 GT/s).
     * Other lines, such as PowerShell error text, give {@code null}.
     */
    static String parsePciLinkLine(String line) {
        if (line == null) return null;
        String[] parts = line.trim().split("\\s+");
        if (parts.length != 2) return null;
        try {
            return LinkVersion.pcie(Integer.parseInt(parts[0]), Integer.parseInt(parts[1]));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * Returns the negotiated SATA link of the drive behind a drive letter
     * (e.g. {@code "SATA 6Gb/s"}, #331) from its ATA IDENTIFY data. The data
     * comes from {@code IOCTL_STORAGE_QUERY_PROPERTY}
     * ({@code StorageDeviceProtocolSpecificProperty}, ATA identify), which the
     * storage driver answers on a handle opened with no access rights, so it
     * works without admin. Drivers that don't support the query (some RAID/RST
     * drivers) give {@code null}.
     *
     * @param driveLetter single drive letter (e.g. "C")
     * @return SATA link, or {@code null} when unavailable
     */
    public static String getSataLinkVersion(String driveLetter) {
        String letter = normalizeDriveLetter(driveLetter);
        if (letter == null) return null;
        try (Arena arena = Arena.ofConfined()) {
            Integer disk = StorageIoctl.diskNumber(arena, "\\\\.\\" + letter + ":");
            if (disk == null) return null;
            return parseSataIdentify(StorageIoctl.ataIdentify(arena, disk));
        } catch (Throwable t) {
            LOGGER.log(Level.WARNING, "SATA link lookup failed for drive " + letter, t);
            return null;
        }
    }

    /**
     * SATA link from 512 bytes of ATA IDENTIFY DEVICE data, or {@code null}.
     * Word 76 lists the supported speeds (bit 1 = 1.5, 2 = 3, 3 = 6 Gb/s) and
     * word 77 bits 3:1 hold the current negotiated speed (same coding). The
     * current speed must be one the drive claims to support, and the word 255
     * checksum must hold when its signature is present.
     */
    static String parseSataIdentify(byte[] id) {
        if (id == null || id.length < 512) return null;
        if ((id[510] & 0xFF) == 0xA5) {
            int sum = 0;
            for (int i = 0; i < 512; i++) sum += id[i];
            if ((sum & 0xFF) != 0) return null;
        }
        int supported = identifyWord(id, 76);
        int current = (identifyWord(id, 77) >> 1) & 0x7;
        if (supported == 0 || supported == 0xFFFF || (supported & 1) != 0) return null;
        if (current < 1 || current > 3 || (supported & (1 << current)) == 0) return null;
        return LinkVersion.sata(switch (current) {
            case 1 -> "1.5";
            case 2 -> "3";
            default -> "6";
        });
    }

    private static int identifyWord(byte[] id, int word) {
        return (id[word * 2] & 0xFF) | (id[word * 2 + 1] & 0xFF) << 8;
    }

    /** kernel32 storage IOCTLs used by {@link #getSataLinkVersion}; loaded on first use. */
    private static final class StorageIoctl {
        private static final int IOCTL_STORAGE_GET_DEVICE_NUMBER = 0x002D1080;
        private static final int IOCTL_STORAGE_QUERY_PROPERTY = 0x002D1400;
        private static final int FILE_SHARE_READ_WRITE = 0x3;
        private static final int OPEN_EXISTING = 3;
        private static final int FILE_DEVICE_DISK = 0x7;
        private static final int STORAGE_DEVICE_PROTOCOL_SPECIFIC_PROPERTY = 50;
        private static final int PROTOCOL_TYPE_ATA = 2;
        private static final int ATA_DATA_TYPE_IDENTIFY = 1;
        // STORAGE_PROPERTY_QUERY header (PropertyId, QueryType), then
        // STORAGE_PROTOCOL_SPECIFIC_DATA (10 DWORDs), then the IDENTIFY data
        private static final int HEADER = 8;
        private static final int PROTOCOL_DATA = 40;
        private static final int IDENTIFY_LENGTH = 512;

        private static final MethodHandle CREATE_FILE;
        private static final MethodHandle DEVICE_IO_CONTROL;
        private static final MethodHandle CLOSE_HANDLE;

        static {
            Linker linker = Linker.nativeLinker();
            SymbolLookup kernel32 = SymbolLookup.libraryLookup("kernel32", Arena.global());
            CREATE_FILE = linker.downcallHandle(kernel32.findOrThrow("CreateFileW"),
                    FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                            ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                            ValueLayout.JAVA_INT, ValueLayout.ADDRESS));
            DEVICE_IO_CONTROL = linker.downcallHandle(kernel32.findOrThrow("DeviceIoControl"),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                            ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.ADDRESS,
                            ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
            CLOSE_HANDLE = linker.downcallHandle(kernel32.findOrThrow("CloseHandle"),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS));
        }

        private StorageIoctl() {}

        /** Disk number of a volume such as {@code \\.\C:}, or {@code null} (e.g. spanned volumes). */
        static Integer diskNumber(Arena arena, String volume) throws Throwable {
            MemorySegment handle = open(arena, volume);
            if (handle == null) return null;
            try {
                // STORAGE_DEVICE_NUMBER: DeviceType, DeviceNumber, PartitionNumber
                MemorySegment out = arena.allocate(12, 4);
                if (ioctl(arena, handle, IOCTL_STORAGE_GET_DEVICE_NUMBER, MemorySegment.NULL, out) < 12) return null;
                if (out.get(ValueLayout.JAVA_INT, 0) != FILE_DEVICE_DISK) return null;
                return out.get(ValueLayout.JAVA_INT, 4);
            } finally {
                close(handle);
            }
        }

        /** The 512-byte ATA IDENTIFY data of {@code \\.\PhysicalDrive<n>}, or {@code null}. */
        static byte[] ataIdentify(Arena arena, int disk) throws Throwable {
            MemorySegment handle = open(arena, "\\\\.\\PhysicalDrive" + disk);
            if (handle == null) return null;
            try {
                long size = HEADER + PROTOCOL_DATA + IDENTIFY_LENGTH;
                MemorySegment in = arena.allocate(size, 8);
                in.set(ValueLayout.JAVA_INT, 0, STORAGE_DEVICE_PROTOCOL_SPECIFIC_PROPERTY);
                in.set(ValueLayout.JAVA_INT, 4, 0); // PropertyStandardQuery
                in.set(ValueLayout.JAVA_INT, HEADER, PROTOCOL_TYPE_ATA);
                in.set(ValueLayout.JAVA_INT, HEADER + 4, ATA_DATA_TYPE_IDENTIFY);
                in.set(ValueLayout.JAVA_INT, HEADER + 16, PROTOCOL_DATA);
                in.set(ValueLayout.JAVA_INT, HEADER + 20, IDENTIFY_LENGTH);
                // STORAGE_PROTOCOL_DATA_DESCRIPTOR: Version, Size, then the protocol data
                MemorySegment out = arena.allocate(size, 8);
                long returned = ioctl(arena, handle, IOCTL_STORAGE_QUERY_PROPERTY, in, out);
                if (returned < HEADER + PROTOCOL_DATA) return null;
                long offset = HEADER + Integer.toUnsignedLong(out.get(ValueLayout.JAVA_INT, HEADER + 16));
                long length = Integer.toUnsignedLong(out.get(ValueLayout.JAVA_INT, HEADER + 20));
                if (length < IDENTIFY_LENGTH || offset + IDENTIFY_LENGTH > returned) return null;
                return out.asSlice(offset, IDENTIFY_LENGTH).toArray(ValueLayout.JAVA_BYTE);
            } finally {
                close(handle);
            }
        }

        /** Opens a device with no access rights (query IOCTLs only), or {@code null}. */
        private static MemorySegment open(Arena arena, String path) throws Throwable {
            MemorySegment handle = (MemorySegment) CREATE_FILE.invokeExact(
                    arena.allocateFrom(path, StandardCharsets.UTF_16LE), 0, FILE_SHARE_READ_WRITE,
                    MemorySegment.NULL, OPEN_EXISTING, 0, MemorySegment.NULL);
            long address = handle.address();
            return address == -1L || address == 0L ? null : handle;
        }

        /** Bytes returned, or -1 when the IOCTL fails. */
        private static long ioctl(Arena arena, MemorySegment handle, int code,
                MemorySegment in, MemorySegment out) throws Throwable {
            MemorySegment returned = arena.allocate(ValueLayout.JAVA_INT);
            int ok = (int) DEVICE_IO_CONTROL.invokeExact(handle, code, in, (int) in.byteSize(),
                    out, (int) out.byteSize(), returned, MemorySegment.NULL);
            return ok == 0 ? -1 : Integer.toUnsignedLong(returned.get(ValueLayout.JAVA_INT, 0));
        }

        private static void close(MemorySegment handle) throws Throwable {
            int ignored = (int) CLOSE_HANDLE.invokeExact(handle);
        }
    }

    private static String normalizeDriveLetter(String driveLetter) {
        if (driveLetter == null) return null;
        String trimmed = driveLetter.trim().toUpperCase(Locale.ROOT);
        if (trimmed.length() != 1 || trimmed.charAt(0) < 'A' || trimmed.charAt(0) > 'Z') {
            return null;
        }
        return trimmed;
    }

    private static List<String> runPowerShellLines(String script, String context) {
        Process process = null;
        try {
            String encoded = Base64.getEncoder()
                    .encodeToString(script.getBytes(StandardCharsets.UTF_16LE));
            ProcessBuilder pb = new ProcessBuilder("powershell", "-NoProfile",
                    "-ExecutionPolicy", "Bypass", "-EncodedCommand", encoded);
            pb.redirectErrorStream(true);
            Process p = pb.start();
            process = p;
            CompletableFuture<List<String>> output = CompletableFuture.supplyAsync(() -> {
                try (BufferedReader reader = p.inputReader()) {
                    return reader.lines().toList();
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            });
            if (!p.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                LOGGER.log(Level.WARNING, "{0} timed out", context);
                return List.of();
            }
            return output.get(1, TimeUnit.SECONDS);
        } catch (IOException | InterruptedException | ExecutionException | TimeoutException e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            LOGGER.log(Level.WARNING, context + " failed", e);
        } finally {
            if (process != null && process.isAlive()) {
                process.destroyForcibly();
            }
        }
        return List.of();
    }

    /**
     * Extracts a lowercase 4-digit hex {@link Util.UsbIds} pair from a Windows
     * PnP device instance ID (e.g.{@code USB\VID_0781&PID_5583\...}).
     * @param pnpId
     * @return usb ids
     */
    public static Util.UsbIds parseUsbIdsFromPnpId(String pnpId) {
        if (pnpId == null || pnpId.isBlank()) return null;
        Matcher m = Pattern.compile("VID_([0-9A-Fa-f]{4})&PID_([0-9A-Fa-f]{4})",
                Pattern.CASE_INSENSITIVE).matcher(pnpId);
        if (m.find()) {
            return new Util.UsbIds(m.group(1).toLowerCase(), m.group(2).toLowerCase());
        }
        return null;
    }
    
    public static boolean isRunningAsAdmin() {
        try {
            ProcessBuilder pb = new ProcessBuilder("cmd", "/c", "net session");
            // Redirect output and error streams to avoid hanging if admin privileges are missing
            pb.redirectOutput(ProcessBuilder.Redirect.DISCARD);
            pb.redirectError(ProcessBuilder.Redirect.DISCARD);
            Process process = pb.start();
            int exitCode = process.waitFor();
            return exitCode == 0;
        } catch (IOException | InterruptedException e) {
            LOGGER.log(Level.SEVERE, "Error executing command", e);
            return false;
        }
    }
    
    static public void emptyStandbyList(File esblExe) {

        // there seem to be some testing issues with only doing the standbylist
        //String[] command = { ".\\EmptyStandbyList.exe", "standbylist" };
        
        //String[] command = {".\\EmptyStandbyList.exe"};
        String[] command = { esblExe.getAbsolutePath() };
        System.out.println("running: " + Arrays.toString(command));

        try {
            ProcessBuilder builder = new ProcessBuilder(command);
            Process process = builder.start();
            int exitValue = process.waitFor();

            try (BufferedReader outputReader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                String line;
                System.out.println("Standard Output:");
                while ((line = outputReader.readLine()) != null) {
                    System.out.println(line);
                }
            }

            try (BufferedReader errorReader = new BufferedReader(new InputStreamReader(process.getErrorStream()))) {
                String line;
                System.err.println("Standard Error:");
                while ((line = errorReader.readLine()) != null) {
                    System.err.println(line);
                }
            }
            System.out.println("EXIT VALUE: " + exitValue);

        } catch (IOException | InterruptedException e) {
            LOGGER.log(Level.SEVERE, "Error executing command", e);
        }
    }
    
    /**
     * This parses disk usage on windows, tested on w11.
     * * >cmd.exe /c fsutil volume diskfree c:\Users\james
     * Total free bytes                :  35,466,014,720 ( 33.0 GB)
     * Total bytes                     : 511,324,794,880 (476.2 GB)
     * Total quota free bytes          :  35,466,014,720 ( 33.0 GB)
     * Unavailable pool bytes          :               0 (  0.0 KB)
     * Quota unavailable pool bytes    :               0 (  0.0 KB)
     * Used bytes                      : 475,832,217,600 (443.2 GB)
     * Total Reserved bytes            :      26,562,560 ( 25.3 MB)
     * Volume storage reserved bytes   :               0 (  0.0 KB)
     * Available committed bytes       :               0 (  0.0 KB)
     * Pool available bytes            :               0 (  0.0 KB)
     * * @param outputLines lines to parse
     * @return A data structure with disk usage
     */
    @Deprecated
    public static DiskUsageInfo parseDiskUsageInfo(List<String> outputLines) {
        double freeGb = 0;
        double usedGb = 0;
        double totalGb = 0;
        boolean usedBytesDetected = false;
        for (int i = 0; i < outputLines.size(); i++) {
            String line = outputLines.get(i);
            if (line.contains("Total bytes")
                    || line.contains("Total de bytes:") // spanish
                    ) {
                line = line.split(":")[1].trim().split("\\s+")[0];
                String bytes = line.replace(",", "");
                long totalBytes = Long.parseLong(bytes);
                totalGb = (double) totalBytes / (double) (1024.0 * 1024.0 * 1024.0);
            } else if (line.contains("Used bytes")) {
                line = line.split(":")[1].trim().split("\\s+")[0];
                String bytes = line.replace(",", "");
                long usedBytes = Long.parseLong(bytes);
                usedGb = (double) usedBytes / (double) (1024.0 * 1024.0 * 1024.0);
                usedBytesDetected = true;
            } else if (line.contains("Total free bytes")
                    || line.contains("Total de bytes:") // spanish
                    ) {
                line = line.split(":")[1].trim().split("\\s+")[0];
                String bytes = line.replace(",", "");
                long freeBytes = Long.parseLong(bytes);
                freeGb = (double) freeBytes / (double) (1024.0 * 1024.0 * 1024.0);
            }
        }
        if (!usedBytesDetected) {
            usedGb = totalGb - freeGb;
        }
        double percentUsed = usedGb / totalGb * 100;
        System.out.println("-------------------------------------");
        System.out.println("freeGb=" + freeGb);
        System.out.println("usedGb=" + usedGb);
        System.out.println("totalGb=" + totalGb);
        System.out.println("percentUsed=" + percentUsed);
        return new DiskUsageInfo(percentUsed, freeGb, usedGb, totalGb);
    }
    
    public static String getProcessorName() {
        try {
            ProcessBuilder pb = new ProcessBuilder("wmic", "cpu", "get", "Name");
            Process process = pb.start();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (!line.startsWith("Name") && !line.trim().isEmpty()) {
                        return line.trim();
                    }
                }
            }
            int exitCode = process.waitFor();
            if (exitCode != 0) {
                // Handle error if the process didn't exit successfully
                LOGGER.log(Level.SEVERE,
                        "Failed to get processor name. Exit code: {0}", exitCode);
            }
        } catch (IOException e) {
            // wmic may not be available on newer Windows versions (e.g. Windows 11)
            LOGGER.log(Level.INFO, "wmic not available, falling back to PowerShell: {0}", e.getMessage());
            return getProcessorNamePowerShell();
        } catch (InterruptedException e) {
            LOGGER.log(Level.SEVERE, null, e);
        }

        return ""; // Return an empty string if no processor name was found
    }

    static String getProcessorNamePowerShell() {
        try {
            ProcessBuilder pb = new ProcessBuilder(
                    "powershell.exe", "-Command",
                    "Get-CimInstance -Class Win32_Processor | Select-Object -ExpandProperty Name");
            Process process = pb.start();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (!line.trim().isEmpty()) {
                        return line.trim();
                    }
                }
            }
            int exitCode = process.waitFor();
            if (exitCode != 0) {
                LOGGER.log(Level.SEVERE,
                        "Failed to get processor name via PowerShell. Exit code: {0}", exitCode);
            }
        } catch (IOException | InterruptedException e) {
            LOGGER.log(Level.SEVERE, null, e);
        }
        return "";
    }

    // -----------------------------------------------------------------------
    // Drive attributes — Windows (no admin required)
    // -----------------------------------------------------------------------

    /**
     * Returns the filesystem type for the given drive letter (e.g. "NTFS", "FAT32").
     * Uses PowerShell {@code Get-Volume}. No admin required.
     *
     * @param driveLetter single letter, e.g. "C"
     * @return filesystem type or {@code null} on failure
     */
    public static String getFilesystem(String driveLetter) {
        String psCmd = "(Get-Volume -DriveLetter '" + driveLetter + "' -ErrorAction Stop).FileSystemType";
        return validValue(runPowerShellOneLiner(psCmd), FILESYSTEM_PATTERN);
    }

    /**
     * Returns the bus/interface type for the given drive letter (e.g. "NVMe", "SATA", "USB").
     * Uses PowerShell {@code Get-Partition | Get-Disk}. No admin required.
     *
     * @param driveLetter single letter, e.g. "C"
     * @return bus type or {@code null} on failure
     */
    public static String getBusType(String driveLetter) {
        return getDriveInterface(driveLetter);
    }

    /**
     * Returns the sector size for the given drive letter (e.g. "512 B", "512 B / 4096 B").
     * When logical and physical sector sizes differ, both are shown.
     * Uses PowerShell {@code Get-Partition | Get-Disk}. No admin required.
     *
     * @param driveLetter single letter, e.g. "C"
     * @return sector size string or {@code null} on failure
     */
    public static String getSectorSize(String driveLetter) {
        String logicalStr = validValue(runPowerShellOneLiner(
                "Get-Partition -DriveLetter '" + driveLetter
                        + "' -ErrorAction Stop | Get-Disk -ErrorAction Stop"
                        + " | Select-Object -ExpandProperty LogicalSectorSize"), NUMBER_PATTERN);
        String physicalStr = validValue(runPowerShellOneLiner(
                "Get-Partition -DriveLetter '" + driveLetter
                        + "' -ErrorAction Stop | Get-Disk -ErrorAction Stop"
                        + " | Select-Object -ExpandProperty PhysicalSectorSize"), NUMBER_PATTERN);
        if (logicalStr == null && physicalStr == null) return null;

        // Format like pydiskmark: "512 B" or "512 B / 4096 B"
        if (logicalStr != null && physicalStr != null && !logicalStr.equals(physicalStr)) {
            return logicalStr + " B / " + physicalStr + " B";
        } else if (logicalStr != null) {
            return logicalStr + " B";
        } else {
            return physicalStr + " B";
        }
    }

    /**
     * Returns the physical drive number for the given drive letter (e.g. "1" or "0").
     * Uses PowerShell {@code Get-Partition -DriveLetter <Letter>}. Falls back to WMI if needed.
     *
     * @param driveLetter single letter, e.g. "C"
     * @return physical drive number string or {@code null} on failure
     */
    public static String getPhysicalDriveNumber(String driveLetter) {
        if (driveLetter == null || driveLetter.trim().isEmpty()) {
            return null;
        }
        String letter = driveLetter.trim().substring(0, 1).toUpperCase(Locale.ROOT);
        
        // 1. Try using Get-Partition
        String diskNum = runPowerShellOneLiner(
                "Get-Partition -DriveLetter '" + letter + "' | Select-Object -ExpandProperty DiskNumber");
        if (diskNum != null) {
            diskNum = diskNum.trim();
            if (diskNum.matches("\\d+")) {
                return diskNum;
            }
        }
        
        // 2. Fallback using WMI / Get-CimInstance
        String fallbackNum = runPowerShellOneLiner(
                "Get-CimInstance Win32_LogicalDiskToPartition | " +
                "Where-Object { $_.Dependent.DeviceId -eq '" + letter + ":' } | " +
                "ForEach-Object { $_.Antecedent.DeviceId }");
        if (fallbackNum != null && fallbackNum.contains("Disk #")) {
            String parts[] = fallbackNum.split("Disk #");
            if (parts.length > 1) {
                String diskNumPart = parts[1].split(",")[0].trim();
                if (diskNumPart.matches("\\d+")) {
                    return diskNumPart;
                }
            }
        }
        
        return null;
    }

    /**
     * Runs a single PowerShell command and returns the first non-blank line of
     * output, or {@code null} on any error. Timeout: 15 seconds.
     */
    private static String runPowerShellOneLiner(String command) {
        try {
            ProcessBuilder pb = new ProcessBuilder(
                    "powershell", "-NoProfile", "-Command", command);
            // stderr is discarded so PowerShell error text is never mistaken for a value (#271)
            pb.redirectError(ProcessBuilder.Redirect.DISCARD);
            Process process = pb.start();
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream()))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    String trimmed = line.trim();
                    if (!trimmed.isEmpty()) {
                        if (!process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                            process.destroyForcibly();
                            return null;
                        }
                        return process.exitValue() == 0 ? trimmed : null;
                    }
                }
            }
            if (!process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                process.destroyForcibly();
            }
        } catch (IOException | InterruptedException e) {
            LOGGER.log(Level.WARNING, "PowerShell command failed: " + command, e);
        }
        return null;
    }
    
    /**
     * Windows: clears the standby list (disk cache) with EmptyStandbyList.exe
     * through the elevated SMART agent, so the UAC prompt appears at most once
     * per session and is shared with SMART (#258).
     *
     * @return {@code UNAVAILABLE} when the agent or EmptyStandbyList.exe is not
     *         installed (e.g. IDE runs), {@code DENIED} when UAC is cancelled or
     *         the tool fails
     */
    public static UtilOs.CacheDropResult dropCacheElevated() {
        if (!SmartEscalation.isInstalled()) {
            return UtilOs.CacheDropResult.UNAVAILABLE;
        }
        String smartctlPath = Smart.resolveSmartctlPath();
        if (!SmartEscalation.isAgentReady()) {
            App.msg("Requesting administrator privileges to clear the disk cache...");
        }
        try {
            // GH-2: delays in place of flushing the cache, as in the admin path
            Thread.sleep(1300);
            Integer code = SmartEscalation.dropCacheElevated(smartctlPath);
            if (code == null) {
                return UtilOs.CacheDropResult.DENIED;
            }
            if (code == SmartEscalation.DROP_CACHE_MISSING) {
                LOGGER.warning("EmptyStandbyList.exe is not installed next to the elevated agent");
                return UtilOs.CacheDropResult.UNAVAILABLE;
            }
            if (code != 0) {
                LOGGER.log(Level.WARNING, "Elevated cache drop failed, exit={0}", code);
                return UtilOs.CacheDropResult.DENIED;
            }
            Thread.sleep(700);
            App.msg("Disk cache cleared");
            return UtilOs.CacheDropResult.CLEARED;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return UtilOs.CacheDropResult.DENIED;
        } catch (IOException e) {
            LOGGER.log(Level.WARNING, "Elevated cache drop failed", e);
            return UtilOs.CacheDropResult.DENIED;
        }
    }
    

    /**
     * Returns e.g. {@code "Windows 11 23H2 (build 26100)"} using the
     * registry, or {@code null} if no release details are available.
     * The registry {@code ProductName} is not used because it still reports
     * "Windows 10" on Windows 11.
     */
    static String getWindowsLabel(String osName) {
        String key = CURRENT_VERSION_KEY;
        String release = readWindowsRegistryValue(key, "DisplayVersion");
        if (release == null) release = readWindowsRegistryValue(key, "ReleaseId");
        String build = readWindowsRegistryValue(key, "CurrentBuild");
        if (release == null && build == null) return null;
        StringBuilder sb = new StringBuilder(osName);
        if (release != null) sb.append(' ').append(release);
        if (build != null) sb.append(" (build ").append(build).append(')');
        return sb.toString();
    }

    private static final String CURRENT_VERSION_KEY = "HKLM\\SOFTWARE\\Microsoft\\Windows NT\\CurrentVersion";
    private static final String INSIDER_KEY = "HKLM\\SOFTWARE\\Microsoft\\WindowsSelfHost\\Applicability";

    /**
     * Whether this is a Windows Insider preview build (#271): the display version is
     * {@code Dev}, {@code Canary} or {@code Beta}, or the machine is enrolled in an
     * Insider channel other than Release Preview (whose builds match public releases).
     */
    static boolean isWindowsPreviewBuild() {
        String display = readWindowsRegistryValue(CURRENT_VERSION_KEY, "DisplayVersion");
        if (display != null && (display.equalsIgnoreCase("Dev") || display.equalsIgnoreCase("Canary")
                || display.equalsIgnoreCase("Beta"))) {
            return true;
        }
        String branch = readWindowsRegistryValue(INSIDER_KEY, "BranchName");
        if (branch == null || branch.isBlank() || branch.equalsIgnoreCase("ReleasePreview")) {
            return false;
        }
        String enabled = readWindowsRegistryValue(INSIDER_KEY, "EnablePreviewBuilds");
        return enabled == null || !enabled.equalsIgnoreCase("0x0");
    }

    private static String readWindowsRegistryValue(String key, String name) {
        try {
            ProcessBuilder pb = new ProcessBuilder("reg", "query", key, "/v", name);
            pb.redirectErrorStream(true);
            Process process = pb.start();
            String value = null;
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream()))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    String trimmed = line.trim();
                    if (trimmed.startsWith(name) && trimmed.contains("REG_")) {
                        String[] parts = trimmed.split("\\s+", 3);
                        if (parts.length == 3 && !parts[2].isBlank()) {
                            value = parts[2].trim();
                        }
                    }
                }
            }
            process.waitFor(10, java.util.concurrent.TimeUnit.SECONDS);
            return value;
        } catch (IOException | InterruptedException e) {
            LOGGER.log(Level.WARNING, "reg query failed for " + name, e);
            return null;
        }
    }
}
