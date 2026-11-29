package org.metricus.jdm.model;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jdiskmark.RoundingSerializer;

@Embeddable
public class BenchmarkDriveInfo {
    @Column
    String driveModel = null;
    public String getDriveModel() { return driveModel; }
    public void setDriveModel(String driveModel) { this.driveModel = driveModel; }

    @Column
    String partitionId;      // on windows the drive letter
    public String getPartitionId() { return partitionId; }
    public void setPartitionId(String partitionId) { this.partitionId = partitionId; }

    @Column
    long percentUsed;
    public long getPercentUsed() { return percentUsed; }
    public void setPercentUsed(long percentUsed) { this.percentUsed = percentUsed; }

    @Column
    double usedGb;
    @JsonSerialize(using = RoundingSerializer.class)
    public double getUsedGb() { return usedGb; }
    public void setUsedGb(double usedGb) { this.usedGb = usedGb; }

    @Column
    double totalGb;
    @JsonSerialize(using = RoundingSerializer.class)
    public double getTotalGb() { return totalGb; }
    public void setTotalGb(double totalGb) { this.totalGb = totalGb; }

    @Column
    String driveInterface = null;
    public String getDriveInterface() { return driveInterface; }
    public void setDriveInterface(String driveInterface) { this.driveInterface = driveInterface; }

    @Column
    String driveInterfaceVersion = null;     // e.g. USB link version "3.0"
    public String getDriveInterfaceVersion() { return driveInterfaceVersion; }
    public void setDriveInterfaceVersion(String driveInterfaceVersion) { this.driveInterfaceVersion = driveInterfaceVersion; }

    @Column
    String usbVendorId = null;               // 4-char lowercase hex, e.g. "0781"
    public String getUsbVendorId() { return usbVendorId; }
    public void setUsbVendorId(String usbVendorId) { this.usbVendorId = usbVendorId; }

    @Column
    String usbProductId = null;              // 4-char lowercase hex, e.g. "5583"
    public String getUsbProductId() { return usbProductId; }
    public void setUsbProductId(String usbProductId) { this.usbProductId = usbProductId; }

    public BenchmarkDriveInfo() {}
}