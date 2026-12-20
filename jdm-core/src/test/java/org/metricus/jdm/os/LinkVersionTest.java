package org.metricus.jdm.os;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** NVMe/SATA link version formatting (#331). */
class LinkVersionTest {

    @Test
    void pcie_fromGenerationAndWidth() {
        assertEquals("PCIe 3.0 x4", LinkVersion.pcie(3, 4));
        assertEquals("PCIe 4.0 x2", LinkVersion.pcie(4, 2));
        assertEquals("PCIe 5.0 x4", LinkVersion.pcie(5, 4));
        assertNull(LinkVersion.pcie(0, 4));
        assertNull(LinkVersion.pcie(4, 0));
        assertNull(LinkVersion.pcie(7, 4));
    }

    @Test
    void pcie_fromLinuxAndMacText() {
        assertEquals("PCIe 4.0 x4", LinkVersion.pcie("16.0 GT/s PCIe", "4"));
        assertEquals("PCIe 3.0 x4", LinkVersion.pcie("8.0 GT/s", "x4"));
        assertEquals("PCIe 1.0 x1", LinkVersion.pcie("2.5 GT/s PCIe", "1"));
        assertEquals("PCIe 5.0 x4", LinkVersion.pcie("32.0 GT/s PCIe", "4"));
    }

    @Test
    void pcie_unrecognisedTextGivesNull() {
        assertNull(LinkVersion.pcie("Unknown", "4"));
        assertNull(LinkVersion.pcie("12.0 GT/s", "4"));
        assertNull(LinkVersion.pcie("16.0 GT/s", "wide"));
        assertNull(LinkVersion.pcie(null, null));
    }

    @Test
    void sata_fromLinuxAndMacText() {
        assertEquals("SATA 6Gb/s", LinkVersion.sata("6.0 Gbps"));
        assertEquals("SATA 3Gb/s", LinkVersion.sata("3.0 Gbps"));
        assertEquals("SATA 1.5Gb/s", LinkVersion.sata("1.5 Gbps"));
        assertEquals("SATA 6Gb/s", LinkVersion.sata("6 Gigabit"));
    }

    @Test
    void sata_unrecognisedTextGivesNull() {
        assertNull(LinkVersion.sata("<unknown>"));
        assertNull(LinkVersion.sata("12 Gbps"));
        assertNull(LinkVersion.sata(null));
    }

    @Test
    void valid_matchesThePortalPattern() {
        assertEquals("PCIe 4.0 x4", LinkVersion.valid("PCIe 4.0 x4"));
        assertNull(LinkVersion.valid("Get-Partition : Invalid property"));
        assertNull(LinkVersion.valid("a value that is far longer than thirty-two characters"));
    }

    // --- per-OS parsers ---------------------------------------------------

    @Test
    void busNames_followWindowsReporting() {
        // Windows Get-PhysicalDisk BusType is the baseline: NVMe, SATA, USB
        assertEquals("NVMe", UtilsLinux.busName("NVME"));
        assertEquals("NVMe", UtilsLinux.busName("nvme"));
        assertEquals("SATA", UtilsLinux.busName("sata"));
        assertEquals("USB", UtilsLinux.busName("usb"));
        assertEquals("mmc", UtilsLinux.busName("mmc"));
        assertEquals("NVMe", UtilsMac.busName("PCI-Express"));
        assertEquals("SATA", UtilsMac.busName("SATA"));
        assertEquals("USB", UtilsMac.busName("USB"));
        assertEquals("Apple Fabric", UtilsMac.busName("Apple Fabric"));
    }

    @Test
    void windows_parsesGenerationAndWidthLine() {
        // DEVPKEY_PciDevice_CurrentLinkSpeed is the generation (4 = 16 GT/s)
        assertEquals("PCIe 4.0 x4", UtilsWin.parsePciLinkLine("4 4"));
        assertEquals("PCIe 3.0 x2", UtilsWin.parsePciLinkLine(" 3 2 "));
        assertNull(UtilsWin.parsePciLinkLine("Get-Partition : No MSFT_Partition objects found"));
        assertNull(UtilsWin.parsePciLinkLine(""));
    }

    @Test
    void linux_findsAtaPortInSysfsPath() {
        assertEquals(3, UtilsLinux.ataPortOf(
                "/sys/devices/pci0000:00/0000:00:17.0/ata3/host2/target2:0:0/2:0:0:0/block/sda"));
        assertNull(UtilsLinux.ataPortOf(
                "/sys/devices/pci0000:00/0000:00:1d.0/0000:3d:00.0/nvme/nvme0/nvme0n1"));
    }

    @Test
    void mac_parsesNvmeLinkForTheDrive() {
        String json = """
                {"SPNVMeDataType":[{"_name":"Generic SSD Controller","_items":[
                  {"_name":"Other SSD","bsd_name":"disk4","spnvme_linkspeed":"16.0 GT/s","spnvme_linkwidth":"x2"},
                  {"_name":"Samsung SSD","bsd_name":"disk2","spnvme_linkspeed":"8.0 GT/s","spnvme_linkwidth":"x4"}]}]}
                """;
        assertEquals("PCIe 3.0 x4", UtilsMac.parseNvmeLink(json, "disk2"));
        assertEquals("PCIe 4.0 x2", UtilsMac.parseNvmeLink(json, "disk4"));
        assertNull(UtilsMac.parseNvmeLink(json, "disk9"));
        assertNull(UtilsMac.parseNvmeLink("not json", "disk2"));
    }

    @Test
    void mac_parsesSataLinkFromTheController() {
        String json = """
                {"SPSerialATADataType":[
                  {"_name":"Controller A","spsata_negotiatedlinkspeed":"3 Gigabit",
                   "_items":[{"_name":"Old HDD","bsd_name":"disk1"}]},
                  {"_name":"Controller B","spsata_negotiatedlinkspeed":"6 Gigabit",
                   "_items":[{"_name":"Samsung SSD 860 EVO","bsd_name":"disk0"}]}]}
                """;
        assertEquals("SATA 6Gb/s", UtilsMac.parseSataLink(json, "disk0"));
        assertEquals("SATA 3Gb/s", UtilsMac.parseSataLink(json, "disk1"));
        assertNull(UtilsMac.parseSataLink(json, "disk5"));
    }
}
