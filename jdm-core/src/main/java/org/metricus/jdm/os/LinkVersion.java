package org.metricus.jdm.os;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Formats the negotiated link of an NVMe or SATA drive for
 * {@code driveInfo.driveInterfaceVersion} (#331), e.g. {@code PCIe 4.0 x4}
 * or {@code SATA 6Gb/s}. The OS-specific lookups in {@code UtilsLinux},
 * {@code UtilsMac} and {@code UtilsWin} only read raw values and pass them
 * here, so the format and its validation live in one place.
 *
 * <p>Every method returns {@code null} for anything it doesn't recognise, so
 * command error text can never be reported as a version.
 */
public final class LinkVersion {

    /** The portal's {@code isValidInterface} pattern; values that don't match are dropped. */
    private static final Pattern VALID = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9 ._+()/-]{0,31}$");
    private static final Pattern NUMBER = Pattern.compile("(\\d+(?:\\.\\d+)?)");

    private LinkVersion() {}

    /**
     * PCIe link from generation and lane count, e.g. {@code PCIe 4.0 x4}.
     * Generations 1 to 6 (2.5 to 64 GT/s) and widths 1 to 16 are accepted.
     */
    public static String pcie(int generation, int width) {
        if (generation < 1 || generation > 6 || width < 1 || width > 16) return null;
        return valid("PCIe " + generation + ".0 x" + width);
    }

    /**
     * PCIe generation from a transfer rate such as {@code "16.0 GT/s PCIe"}
     * (Linux sysfs) or {@code "8.0 GT/s"} (macOS), or {@code null}.
     */
    public static Integer pcieGeneration(String transferRate) {
        Double gts = firstNumber(transferRate);
        if (gts == null) return null;
        // 2.5 GT/s = 1.0, 5 = 2.0, 8 = 3.0, 16 = 4.0, 32 = 5.0, 64 = 6.0
        if (gts == 2.5) return 1;
        if (gts == 5) return 2;
        if (gts == 8) return 3;
        if (gts == 16) return 4;
        if (gts == 32) return 5;
        if (gts == 64) return 6;
        return null;
    }

    /** Lane count from {@code "4"} (Linux sysfs) or {@code "x4"} (macOS), or {@code null}. */
    public static Integer pcieWidth(String width) {
        if (width == null) return null;
        String w = width.trim().toLowerCase(Locale.ROOT);
        if (w.startsWith("x")) w = w.substring(1);
        try {
            return Integer.parseInt(w);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** PCIe link from raw text values, e.g. {@code ("16.0 GT/s PCIe", "4")}. */
    public static String pcie(String transferRate, String width) {
        Integer generation = pcieGeneration(transferRate);
        Integer lanes = pcieWidth(width);
        return generation == null || lanes == null ? null : pcie(generation, lanes);
    }

    /**
     * SATA link from a speed such as {@code "6.0 Gbps"} (Linux sysfs) or
     * {@code "6 Gigabit"} (macOS), e.g. {@code SATA 6Gb/s}. Only the three
     * SATA speeds are accepted.
     */
    public static String sata(String speed) {
        Double gbps = firstNumber(speed);
        if (gbps == null) return null;
        if (gbps == 1.5) return valid("SATA 1.5Gb/s");
        if (gbps == 3) return valid("SATA 3Gb/s");
        if (gbps == 6) return valid("SATA 6Gb/s");
        return null;
    }

    /** {@code value} when it matches the portal's interface pattern, else {@code null}. */
    static String valid(String value) {
        return value != null && VALID.matcher(value).matches() ? value : null;
    }

    private static Double firstNumber(String text) {
        if (text == null) return null;
        Matcher m = NUMBER.matcher(text);
        return m.find() ? Double.valueOf(m.group(1)) : null;
    }
}
