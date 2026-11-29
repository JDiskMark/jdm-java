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
    @Column
    String arch;
    public String getArch() { return arch; }
    @Column
    String processorName;
    public String getProcessorName() { return processorName; }
    @Column
    String motherboardVendor;
    public String getMotherboardVendor() { return motherboardVendor; }
    @Column
    String motherboardModel;
    public String getMotherboardModel() { return motherboardModel; }
    @Column
    String systemVendor;
    public String getSystemVendor() { return systemVendor; }
    @Column
    String systemModel;
    public String getSystemModel() { return systemModel; }
    @Column
    String jdk;
    public String getJdk() { return jdk; }
    @Column
    String locationDir;
    public String getLocationDir() { return locationDir; }
    @Column
    String osLabel;
    public String getOsLabel() { return osLabel; }
    
    public BenchmarkSystemInfo() {}
}
