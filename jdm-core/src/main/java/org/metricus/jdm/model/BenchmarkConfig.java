package org.metricus.jdm.model;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jdiskmark.App.IoEngine;
import jdiskmark.App.SectorAlignment;
import jdiskmark.BenchmarkProfile;

@Embeddable
public class BenchmarkConfig {
    // app version performing the benchmark
    @Column
    String appVersion;
    public String getAppVersion() { return appVersion; }
    public void setAppVersion(String version) { appVersion = version; }
    
    @Column
    @Enumerated(EnumType.STRING)
    BenchmarkProfile profile;
    public BenchmarkProfile getProfile() { return profile; }
    public void setProfile(BenchmarkProfile profile) { this.profile = profile; }
    
    @Column
    boolean profileModified = false;
    public boolean getProfileModified() { return profileModified; }
    public void setProfileModified(boolean modified) { profileModified = modified; }
    
    // benchmark parameters
    @Column
    Benchmark.BenchmarkType benchmarkType;
    public Benchmark.BenchmarkType getBenchmarkType() { return benchmarkType; }
    public void setBenchmarkType(Benchmark.BenchmarkType type) { benchmarkType = type; }
    
    @Column
    Benchmark.BlockSequence blockOrder;
    public Benchmark.BlockSequence getBlockOrder() { return blockOrder; }
    public void setBlockOrder(Benchmark.BlockSequence order) { blockOrder = order; }
    
    @Column
    int numBlocks = 0;
    public int getNumBlocks() { return numBlocks; }
    public void setNumBlocks(int numBlocks) { this.numBlocks = numBlocks; }

    @Column
    long blockSize = 0;
    public long getBlockSize() { return blockSize; }
    public void setBlockSize(long blockSize) { this.blockSize = blockSize; }

    @Column
    int numSamples = 0;
    public int getNumSamples() { return numSamples; }
    public void setNumSamples(int numSamples) { this.numSamples = numSamples; }

    @Column
    long txSize = 0;
    public long getTxSize() { return txSize; }
    public void setTxSize(long txSize) { this.txSize = txSize; }

    @Column
    int numThreads = 1;
    public int getNumThreads() { return numThreads; }
    public void setNumThreads(int numThreads) { this.numThreads = numThreads; }
    
    // --- I/O Engine Settings ---

    @Column
    @Enumerated(EnumType.STRING)
    IoEngine ioEngine;
    public IoEngine getIoEngine() { return ioEngine; }
    public void setIoEngine(IoEngine engine) { ioEngine = engine; }

    @Column
    Boolean directIoEnabled;
    public Boolean getDirectIoEnabled() { return directIoEnabled; }
    public void setDirectIoEnabled(Boolean enable) { directIoEnabled = enable; }

    @Column
    Boolean writeSyncEnabled;
    public Boolean getWriteSyncEnabled() { return writeSyncEnabled; }
    public void setWriteSyncEnabled(Boolean enable) { writeSyncEnabled = enable; }

    @Column
    @Enumerated(EnumType.STRING)
    SectorAlignment sectorAlignment;
    public SectorAlignment getSectorAlignment() { return sectorAlignment; }
    public void setSectorAlignment(SectorAlignment bytes) { sectorAlignment = bytes; }

    @Column
    Boolean multiFileEnabled;
    public Boolean getMultiFileEnabled() { return multiFileEnabled; }
    public void setMultiFileEnabled(Boolean enable) { multiFileEnabled = enable; }
    
    @Column
    String testDir;
    public String getTestDir() { return testDir; }
    public void setTestDir(String testDir) { this.testDir = testDir; }

    @Column
    boolean gcRetryEnabled = false;
    public boolean getGcRetryEnabled() { return gcRetryEnabled; }
    public void setGcRetryEnabled(boolean enable) { gcRetryEnabled = enable; }
    
    @Column
    boolean gcHintsEnabled = false;
    public boolean getGcHintsEnabled() { return gcHintsEnabled; }
    public void setGcHintsEnabled(boolean enable) { gcHintsEnabled = enable; }
    
    public BenchmarkConfig() {}
    
    public boolean hasReadOperation() {
        return benchmarkType == Benchmark.BenchmarkType.READ || benchmarkType == Benchmark.BenchmarkType.READ_WRITE;
    }

    public boolean hasWriteOperation() {
        return benchmarkType == Benchmark.BenchmarkType.WRITE || benchmarkType == Benchmark.BenchmarkType.READ_WRITE;
    }
}
