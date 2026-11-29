package org.metricus.jdm.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import jakarta.persistence.Column;
import jakarta.persistence.Lob;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.EntityManager;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.NamedQueries;
import jakarta.persistence.NamedQuery;
import jakarta.persistence.Table;
import java.io.Serializable;
import java.text.DecimalFormat;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

import jdiskmark.App;
import jdiskmark.GcRetriedSamplesConverter;
import jdiskmark.LocalDateTimeAttributeConverter;
import jdiskmark.RoundingSerializer;
import jdiskmark.Sample;
import jdiskmark.SampleAttributeConverter;

import org.metricus.jdm.model.Benchmark.BlockSequence;
import org.metricus.jdm.model.Benchmark.IOMode;


/**
 * A read or write benchmark
 */
@Entity
@Table(name="BenchmarkOperation")
@NamedQueries({
@NamedQuery(name="BenchmarkOperation.findAll",
    query="SELECT o FROM BenchmarkOperation o")
})
public class BenchmarkOperation implements Serializable {
    
    public enum Status { COMPLETED, FAILED }
    public enum FailReason { CACHE_NOT_CLEARED }
    
    static final DecimalFormat DF = new DecimalFormat("###.##");
    static final DecimalFormat DFT = new DecimalFormat("###");
    static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    // surrogate key
    @Column
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    long id;
    
    // This is the foreign key relationship
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "benchmark_id") // Specifies the foreign key column
    @JsonIgnore
    private Benchmark benchmark;
    
    // benchmark parameters
    @Column
    IOMode ioMode;
    public IOMode getIoMode() { return ioMode; }
    @Column
    BlockSequence blockOrder;
    public BlockSequence getBlockOrder() { return blockOrder; }
    @Column
    int numBlocks = 0;
    public int getNumBlocks() { return numBlocks; }
    @Column
    long blockSize = 0;
    public long getBlockSize() { return blockSize; }
    @Column
    int numSamples = 0;
    public int getNumSamples() { return numSamples; }
    @Column
    long txSize = 0;
    public long getTxSize() { return txSize; }
    @Column
    int numThreads = 1;
    public int getNumThreads() { return numThreads; }
    // NEW: whether write-sync was enabled for this run (only meaningful for WRITE; may be null for READ)
    @Column
    Boolean writeSyncEnabled;
    
    // timestamps
    @Convert(converter = LocalDateTimeAttributeConverter.class)
    @Column(name = "startTime", columnDefinition = "TIMESTAMP")
    LocalDateTime startTime;
    @Convert(converter = LocalDateTimeAttributeConverter.class)
    @Column
    LocalDateTime endTime = null;
    
    // sample data - @Lob required: SampleAttributeConverter converts to byte[], so @Lob
    // maps to BLOB on any JPA database. Without it Derby defaults to VARCHAR(255) FOR BIT DATA
    // which truncates when sample count grows beyond ~3-4 samples.
    @Lob
    @Column
    @Convert(converter = SampleAttributeConverter.class)
    ArrayList<Sample> samples = new ArrayList<>();
    
    // results
    @Column
    double bwAvg = 0;
    @Column
    double bwMax = 0;
    public double getMax() { return bwMax; }
    public void setMax(double max) { bwMax = max; }
    @Column
    double bwMin = 0;
    public double getMin() { return bwMin; }
    public void setMin(double min) { bwMin = min; }
    @Column
    double accAvg = 0;
    @Column
    long iops = 0;
    
    // samples affected by background gc - @Lob maps to CLOB since GcRetriedSamplesConverter
    // converts to String. Data is small (comma-separated ints) but @Lob is used for
    // consistency with the samples field and portability across JPA databases.
    @Lob
    @Convert(converter = GcRetriedSamplesConverter.class)
    @Column(name = "gc_retried_samples")
    ArrayList<Integer> gcRetriedSamples = new ArrayList<>();
    public List<Integer> getGcRetriedSamples() { return gcRetriedSamples; }
    
    // null on rows saved before status tracking; treated as COMPLETED
    @Enumerated(EnumType.STRING)
    @Column
    Status status;
    public Status getStatus() { return status == null ? Status.COMPLETED : status; }
    public void setStatus(Status status) { this.status = status; }
    @Enumerated(EnumType.STRING)
    @Column
    FailReason failReason;
    public FailReason getFailReason() { return failReason; }
    public void setFailReason(FailReason failReason) { this.failReason = failReason; }
    @JsonIgnore
    public boolean isFailed() { return status == Status.FAILED; }
    
    @Override
    public String toString() {
        return "BenchmarkOp(" + ioMode + "," + blockOrder + "): " + numSamples + " bw avg: " + bwAvg;
    }
    
    public BenchmarkOperation() {
        startTime = LocalDateTime.now();
    }
    
    public BenchmarkOperation(IOMode mode, BenchmarkConfig config) {
        ioMode = mode;
        blockOrder = config.blockOrder;
        numSamples = config.numSamples;
        numBlocks = config.numBlocks;
        blockSize = config.blockSize;
        txSize = config.txSize;
        numThreads = config.numThreads;
        status = BenchmarkOperation.Status.COMPLETED;
        if (ioMode == IOMode.WRITE) {
            writeSyncEnabled = config.getWriteSyncEnabled();
        }
        startTime = LocalDateTime.now();
    }
    
    // basic getters and setters
    public Benchmark getBenchmark() {
        return benchmark;
    }
    public void setBenchmark(Benchmark benchmark) {
        this.benchmark = benchmark;
    }    
    public Long getId() {
        return id;
    }
    public void setId(Long id) {
        this.id = id;
    }
    
    public String getModeDisplay() {
        // Show "Write*" when write-sync was enabled for a WRITE run
        if (ioMode == IOMode.WRITE && Boolean.TRUE.equals(getWriteSyncEnabled())) {
            return "Write*";
        }
        return (ioMode == null) ? "" : ioMode.toString(); // "Read", "Write", "Read & Write"
    }
    
    // GH-20 TODO: review should this be synchronized or redone to not be blocking?
    public synchronized void add(Sample s) {
        samples.add(s);
    }
    
    public synchronized ArrayList<Sample> getSamples() {
        return samples;
    }
    
    // display friendly methods
    @JsonIgnore
    public String getBlocksDisplay() {
        return numBlocks + " (" + (blockSize / 1024) + "K)";
    }
    @JsonIgnore
    public String getStartTimeString() {
        return startTime.format(DATE_FORMAT);
    }
    @JsonIgnore
    public String getAccTimeDisplay() {
        return accAvg == -1? "- -" : DF.format(accAvg);
    }
    @JsonIgnore
    public String getBwMinDisplay() {
        return bwMin == -1 ? "- -" : DF.format(bwMin);
    }
    @JsonIgnore
    public String getBwMaxDisplay() {
        return bwMax == -1 ? "- -" : DF.format(bwMax);
    }
    @JsonIgnore
    public String getBwMinMaxDisplay() {
        return bwMax == -1 ? "- -" : DFT.format(bwMin) + "/" + DFT.format(bwMax);
    }
    @JsonIgnore
    public String getBwAvgDisplay() {
        if (isFailed()) return "Failed";
        return bwAvg == -1 ? "- -" : DF.format(bwAvg);
    }
    @JsonIgnore
    public String getIopsDisplay() {
        return iops == -1 ? "- -" : String.valueOf(iops);
    }
    
    public String getDuration() {
        if (endTime == null) {
            return "unknown";
        }
        long diffMs = Duration.between(startTime, endTime).toMillis();
        return String.valueOf(diffMs);
    }
    
    public void setTotalOps(long totalOps) {
        // iops = operations / sec = ops / (elapsed ms / 1,000ms)
        if (App.verbose) {
            System.err.println("startTime=" + startTime);
            System.err.println("endTime=" + endTime);
        }
        long diffNanos = Duration.between(startTime, endTime).toNanos();
        if (diffNanos > 0) {
            double seconds = diffNanos / 1_000_000_000.0;
            double iopsDouble = totalOps / seconds;
            iops = Math.round(iopsDouble);
        }
    }
    
    // NEW: getters/setters for writeSyncEnabled and iops (expose iops too if needed)

    public Boolean getWriteSyncEnabled() {
        return writeSyncEnabled;
    }

    public void setWriteSyncEnabled(Boolean writeSyncEnabled) {
        this.writeSyncEnabled = writeSyncEnabled;
    }

    // primary results
    
    @JsonSerialize(using = RoundingSerializer.class)
    public double getBandwidth() { return bwAvg; }
    public void setBandwidth(double bandwidth) { this.bwAvg = bandwidth; }
    
    @JsonSerialize(using = RoundingSerializer.class)
    public double getLatency() { return accAvg; }
    public void setLatency(double latency) { this.accAvg = latency; }
    
    public long getIops() { return iops; }
    public void setIops(long iops) { this.iops = iops; }
    
    public void recordEndTime() { endTime = LocalDateTime.now(); }
    
    public void recordFailedOp(IOMode mode, FailReason reason) {
        status = BenchmarkOperation.Status.FAILED;
        failReason = reason;
        bwAvg = -1;
        bwMax = -1;
        bwMin = -1;
        accAvg = -1;
        iops = -1;
        endTime = LocalDateTime.now();
    }
    
    // utility methods for collection
    
    public static List<BenchmarkOperation> findAll() {
        EntityManager em = EM.getEntityManager();
        return em.createNamedQuery("BenchmarkOperation.findAll", BenchmarkOperation.class).getResultList();
    }
    
    public static int deleteAll() {
        EntityManager em = EM.getEntityManager();
        em.getTransaction().begin();
        int deletedCount = em.createQuery("DELETE FROM BenchmarkOperation").executeUpdate();
        em.getTransaction().commit();
        return deletedCount;
    }
    
    public static int delete(List<Long> benchmarkIds) {
        EntityManager em = EM.getEntityManager();
        em.getTransaction().begin();
        String jpql = "DELETE FROM BenchmarkOperation b WHERE b.id IN :benchmarkOperationIds";
        int deletedCount = em.createQuery(jpql)
                .setParameter("benchmarkOperationIds", benchmarkIds)
                .executeUpdate();
        em.getTransaction().commit();
        return deletedCount;
    }
}