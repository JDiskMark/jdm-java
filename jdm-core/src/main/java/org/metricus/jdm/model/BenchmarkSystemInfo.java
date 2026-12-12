package org.metricus.jdm.model;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.io.Serializable;

@Embeddable
public class BenchmarkSystemInfo implements Serializable {
    // system data
    @Column
    String os;
    public String getOs() { return os; }
    public void setOs(String os) { this.os = os; }

    @Column
    String arch;
    public String getArch() { return arch; }
    public void setArch(String arch) { this.arch = arch; }

    @Column
    String processorName;
    public String getProcessorName() { return processorName; }
    public void setProcessorName(String processorName) { this.processorName = processorName; }

    @Column
    String motherboardVendor;
    public String getMotherboardVendor() { return motherboardVendor; }
    public void setMotherboardVendor(String motherboardVendor) { this.motherboardVendor = motherboardVendor; }

    @Column
    String motherboardModel;
    public String getMotherboardModel() { return motherboardModel; }
    public void setMotherboardModel(String motherboardModel) { this.motherboardModel = motherboardModel; }

    @Column
    String systemVendor;
    public String getSystemVendor() { return systemVendor; }
    public void setSystemVendor(String systemVendor) { this.systemVendor = systemVendor; }

    @Column
    String systemModel;
    public String getSystemModel() { return systemModel; }
    public void setSystemModel(String systemModel) { this.systemModel = systemModel; }

    @Column
    String jdk;
    public String getJdk() { return jdk; }
    public void setJdk(String jdk) { this.jdk = jdk; }

    @Column
    String locationDir;
    public String getLocationDir() { return locationDir; }
    public void setLocationDir(String locationDir) { this.locationDir = locationDir; }

    @Column
    String osLabel;
    public String getOsLabel() { return osLabel; }
    public void setOsLabel(String osLabel) { this.osLabel = osLabel; }

    /** Windows Insider preview build; null on older rows and where not detected (#271). */
    @Column
    Boolean osPreview;
    public Boolean getOsPreview() { return osPreview; }
    public void setOsPreview(Boolean osPreview) { this.osPreview = osPreview; }

    public BenchmarkSystemInfo() {}
}
