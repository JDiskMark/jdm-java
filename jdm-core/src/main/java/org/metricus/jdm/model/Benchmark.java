package org.metricus.jdm.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.databind.JsonSerializer;
import com.fasterxml.jackson.databind.SerializerProvider;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Enumerated;
import jakarta.persistence.EnumType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.NamedQueries;
import jakarta.persistence.NamedQuery;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import java.io.IOException;
import java.io.Serializable;
import java.text.DecimalFormat;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.metricus.jdm.App;
import org.metricus.jdm.util.Util;
import org.metricus.jdm.os.UtilOs;


/**
 * A benchmark
 */
@Entity
@Table(name="Benchmark")
@NamedQueries({
@NamedQuery(name="Benchmark.findAll",
    query="SELECT b FROM Benchmark b"),
@NamedQuery(name="Benchmark.findActive",
    query="SELECT b FROM Benchmark b WHERE b.archived = false"),
@NamedQuery(name="Benchmark.findArchived",
    query="SELECT b FROM Benchmark b WHERE b.archived = true"),
@NamedQuery(name="Benchmark.findByBatchId",
    query="SELECT b FROM Benchmark b WHERE b.batchId = :batchId ORDER BY b.startTime")
})
public class Benchmark implements Serializable {

    static final DecimalFormat DF = new DecimalFormat("###.##");
    static final DecimalFormat DFT = new DecimalFormat("###");
    static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    public enum BenchmarkType {
        READ("Read"),
        WRITE("Write"),
        READ_WRITE("Read & Write");

        private final String display;
        BenchmarkType(String display) { this.display = display; }
        @Override
        public String toString() { return display; }
    }

    public enum IOMode {
        READ("Read"),
        WRITE("Write");

        private final String display;
        IOMode(String display) { this.display = display; }
        @Override
        public String toString() { return display; }
    }

    public enum BlockSequence {
        SEQUENTIAL("Sequential"),
        RANDOM("Random");

        private final String display;
        BlockSequence(String display) { this.display = display; }
        @Override
        public String toString() { return display; }
    }

    /**
     * Jackson custom serializer to convert the Java UUID into a plain string.
     *
     * IMPORTANT NOTE on UUID vs ObjectId:
     * - UUID is a 16-byte value (36-character string representation).
     * - MongoDB ObjectId is a 12-byte value (24-character hex string).
     * Since they are different lengths and structures, a direct conversion
     * is non-standard. The industry best practice for external clients sending
     * their own primary key is to send the UUID as a simple string, and the MERN
     * backend will store it as the document's _id (usually as a string, not a native ObjectId object).
     * This serializer performs that essential conversion.
     */
    public static class UuidToMongoIdSerializer extends JsonSerializer<UUID> {
        @Override
        public void serialize(UUID value, JsonGenerator gen, SerializerProvider serializers) throws IOException {
            if (value == null) {
                gen.writeNull();
            } else {
                // Serializes the UUID into its standard string representation.
                // Example: "a1b2c3d4-e5f6-7890-1234-567890abcdef"
                gen.writeString(value.toString());
            }
        }
    }

    // surrogate key
    /**
     * The unique identifier for this benchmark run.
     * Mapped as the primary key for JPA/Derby.
     * The GenerationType.UUID tells JPA to use the database's UUID generation
     * mechanism (or an equivalent strategy provided by the JPA vendor).
     */
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @JdbcTypeCode(SqlTypes.VARCHAR) // Hibernate 6 changed UUID default to VARBINARY; keep VARCHAR to match existing Derby schema
    // --- JSON Serialization for MERN App ---

    /**
     * @JsonProperty("_id"): Ensures that when this object is serialized to JSON,
     * the key name for this field is "_id", matching the standard MongoDB primary key convention.
     *
     * @JsonSerialize(using = UuidToMongoIdSerializer.class): Tells Jackson to use
     * our custom inner class serializer to handle the conversion logic of UUID ->
     * JSON string.
     */
    @JsonProperty("_id")
    @JsonSerialize(using = UuidToMongoIdSerializer.class)
    private UUID id;

    // PII: #117 set only after a user elects to login to access their profile
    // @Column
    String username = "anonymous"; // "user" is reserved in Derby
    // public String getUsername() { return username; }
    public String getUsername() { return "anonymous"; }

    /**
     * Non-PII stable system identifier derived from the OS machine GUID / machine-id.
     * 32-char lowercase SHA-256 hex.  Set from {@link App#systemId} at benchmark
     * creation time and included in every portal upload payload.
     * See {@link UtilOs#getMachineSystemId} for the derivation strategy.
     */
    @Column
    String systemId = "";
    public String getSystemId() { return systemId; }
    public void setSystemId(String id) { systemId = id; }

    // system info
    @Embedded
    final BenchmarkSystemInfo systemInfo = new BenchmarkSystemInfo();
    public BenchmarkSystemInfo getSystemInfo() { return systemInfo; }

    // drive info
    @Embedded
    final BenchmarkDriveInfo driveInfo = new BenchmarkDriveInfo();
    public BenchmarkDriveInfo getDriveInfo() { return driveInfo; }

    // benchmark parameters
    @Embedded
    BenchmarkConfig config = new BenchmarkConfig();
    public BenchmarkConfig getConfig() { return config; }

    // timestamps
    @Column
    private boolean archived = false;
    public boolean isArchived() { return archived; }
    public void setArchived(boolean archived) { this.archived = archived; }

    @Convert(converter = LocalDateTimeAttributeConverter.class)
    @Column(name = "startTime", columnDefinition = "TIMESTAMP")
    LocalDateTime startTime;
    public LocalDateTime getStartTime() { return startTime; }

    @Convert(converter = LocalDateTimeAttributeConverter.class)
    @Column
    LocalDateTime endTime = null;
    public LocalDateTime getEndTime() { return endTime; }

    // exact offset/zone at start; LocalDateTime is ambiguous in the DST fall-back hour
    @Transient
    private ZonedDateTime startZoned;

    @OneToMany(mappedBy = "benchmark", cascade = CascadeType.ALL, orphanRemoval = true)
    List<BenchmarkOperation> operations = new ArrayList<>();
    public List<BenchmarkOperation> getOperations() { return operations; }

    // render mode recorded at benchmark start time (persisted as string for readability)
    @Enumerated(EnumType.STRING)
    @Column
    private RenderFrequencyMode renderMode = RenderFrequencyMode.PER_SAMPLE;

    public RenderFrequencyMode getRenderMode() {
        return renderMode != null ? renderMode : RenderFrequencyMode.PER_SAMPLE;
    }

    public void setRenderMode(RenderFrequencyMode renderMode) {
        this.renderMode = renderMode;
    }

    // #109 Batch mode — groups benchmarks from the same batch run; the id of
    // its Batch row (#43). Sent to the portal as a plain UUID string.
    @Column
    @JdbcTypeCode(SqlTypes.VARCHAR)
    private UUID batchId;
    public UUID getBatchId() { return batchId; }
    public void setBatchId(UUID batchId) { this.batchId = batchId; }

    // #43 user note, part of the upload payload; batch notes are on Batch
    public static final int NOTE_MAX_LENGTH = 4000;
    @Column(length = NOTE_MAX_LENGTH)
    private String note;
    public String getNote() { return note; }
    public void setNote(String note) { this.note = normalizeNote(note); }

    /** Strips a note; blank becomes null so an empty note is stored as no note. */
    public static String normalizeNote(String note) {
        if (note == null) return null;
        String stripped = note.strip();
        return stripped.isEmpty() ? null : stripped;
    }

    @Transient
    private Smart smartData;
    public Smart getSmartData() { return smartData; }
    public void setSmartData(Smart smartData) { this.smartData = smartData; }

    // #303 portal sync: set when the portal accepted the upload; null = local only.
    // Not part of the upload payload.
    @Convert(converter = LocalDateTimeAttributeConverter.class)
    @Column
    @JsonIgnore
    private LocalDateTime uploadedAt;
    @Column
    @JsonIgnore
    private String uploadHost;
    @JsonIgnore
    public LocalDateTime getUploadedAt() { return uploadedAt; }
    @JsonIgnore
    public String getUploadHost() { return uploadHost; }

    /** True when this run was accepted by the portal at {@code host}. */
    public boolean isUploadedTo(String host) {
        return uploadedAt != null && host != null && host.equalsIgnoreCase(uploadHost);
    }

    public void setUploaded(String host, LocalDateTime when) {
        this.uploadHost = host;
        this.uploadedAt = when;
    }

    // set when an unsaved run gets an id only so the portal can recognize retries
    @Transient
    @JsonIgnore
    private boolean uploadOnlyId;

    /** Gives a run that was never saved a stable id for upload; saved runs keep theirs. */
    public void ensureUploadId() {
        if (id == null) {
            id = UUID.randomUUID();
            uploadOnlyId = true;
        }
    }

    /** True when the id exists only for upload, i.e. there is no database row. */
    @JsonIgnore
    public boolean hasUploadOnlyId() { return uploadOnlyId; }

    // get the first operation of that type
    public BenchmarkOperation getOperation(IOMode mode) {
        for (BenchmarkOperation operation : operations) {
            if (operation.ioMode == mode) {
                return operation;
            }
        }
        return null;
    }

    @Override
    public String toString() {
        return "Benchmark(" + config.benchmarkType + ") start=" + startTime + "numOps=" + operations.size();
    }

    /**
     * Use for command line output
     * @return the result string
     */
    public String toResultString() {
        StringBuilder sb = new StringBuilder();
        sb.append("\n");
        sb.append("-------------------------------------------\n");
        sb.append("JDiskMark Benchmark Results (v").append(App.VERSION).append(")\n");
        sb.append("-------------------------------------------\n");
        sb.append("Profile: ").append(config.getProfile().getName()).append("\n");
        sb.append("Benchmark: ").append(config.benchmarkType).append("\n");
        sb.append("Drive: ").append(App.getDriveModel()).append("\n");
        sb.append("Capacity: ").append(App.getDriveCapacity()).append("\n");
        sb.append("Timestamp: ").append(startTime).append("\n");
        sb.append("CPU: ").append(systemInfo.processorName).append("\n");
        Util.HardwareInfo hardware = new Util.HardwareInfo(
                Util.Motherboard.of(systemInfo.motherboardVendor, systemInfo.motherboardModel),
                Util.SystemModel.of(systemInfo.systemVendor, systemInfo.systemModel));
        sb.append("Machine: ").append(hardware.system().display()).append("\n");
        sb.append("Board: ").append(hardware.boardDisplay()).append("\n");
        sb.append("System: ").append(UtilOs.formatOsDisplay(systemInfo.os, systemInfo.osLabel))
                .append(" / ").append(systemInfo.arch).append("\n");
        sb.append("Java: ").append(systemInfo.jdk).append("\n");
        sb.append("Path: ").append(systemInfo.locationDir).append("\n");
        for (BenchmarkOperation o : operations) {
            sb.append("-------------------------------------------\n");
            sb.append("Order: ").append(o.blockOrder).append("\n");
            sb.append("IOMode: ").append(o.ioMode).append("\n");
            sb.append("Thread(s): ").append(o.numThreads).append("\n");
            sb.append("Blocks(size): ").append(o.numBlocks).append("(").append(o.blockSize).append(")").append("\n");
            sb.append("Samples: ").append(o.numSamples).append("\n");
            sb.append("TxSize(KB): ").append(o.txSize).append("\n");
            sb.append("Speed(MB/s): ").append(DF.format(o.bwAvg)).append("\n");
            sb.append("SpeedMin(MB/s): ").append(DF.format(o.bwMin)).append("\n");
            sb.append("SpeedMax(MB/s): ").append(DF.format(o.bwMax)).append("\n");
            sb.append("Latency(ms): ").append(DF.format(o.accAvg)).append("\n");
            sb.append("IOPS: ").append(o.iops).append("\n");
        }
        sb.append("-------------------------------------------\n");
        return sb.toString();
    }

    public Benchmark() {}

    public Benchmark(BenchmarkConfig config) {
        this.config = config;
    }

    public void recordStartTime() {
        startZoned = ZonedDateTime.now();
        startTime = startZoned.toLocalDateTime();
    }

    public void recordEndTime() {
        endTime = LocalDateTime.now();
    }

    // basic getters and setters

    public UUID getId() { return id; }
    public void setId(UUID id) { this.id = id; }

    @JsonIgnore
    public String getDriveInfoDisplay() {
        return driveInfo.driveModel + " - " + driveInfo.partitionId + ": " + getUsageTitleDisplay();
    }

    @JsonIgnore
    public String getUsageTitleDisplay() {
        return  driveInfo.percentUsed + "% (" + DFT.format(driveInfo.usedGb) + "/" + DFT.format(driveInfo.totalGb) + " GB)";
    }

    @JsonIgnore
    public String getUsageColumnDisplay() {
        return driveInfo.percentUsed + "%";
    }

    public String getStartTimeString() {
        return startTime.format(DATE_FORMAT);
    }

    // ISO 8601 with UTC offset, e.g. 2026-10-31T19:32:24-07:00, so the portal
    // can store the exact instant instead of guessing the time zone
    @JsonIgnore
    public String getStartTimeOffsetString() {
        ZonedDateTime zoned = startZoned != null
                ? startZoned
                : startTime.atZone(ZoneId.systemDefault());
        return zoned.truncatedTo(ChronoUnit.MILLIS)
                .format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
    }

    @JsonIgnore
    public String getStartTimeZoneId() {
        return startZoned != null
                ? startZoned.getZone().getId()
                : ZoneId.systemDefault().getId();
    }

    public String getDuration() {
        if (endTime == null) {
            return "unknown";
        }
        long diffMs = Duration.between(startTime, endTime).toMillis();
        return String.valueOf(diffMs);
    }

    // utility methods for collection

    @JsonIgnore
    public static List<Benchmark> findAll() {
        EntityManager em = EM.getEntityManager();
        return em.createNamedQuery("Benchmark.findAll", Benchmark.class).getResultList();
    }

    @JsonIgnore
    public static int deleteAll() {
        EntityManager em = EM.getEntityManager();
        // If a prior operation left a transaction open, roll it back first.
        if (em.getTransaction().isActive()) {
            em.getTransaction().rollback();
        }
        try {
            em.getTransaction().begin();
            int deletedOperationsCount = em.createQuery("DELETE FROM BenchmarkOperation").executeUpdate();
            int deletedBenchmarksCount = em.createQuery("DELETE FROM Benchmark").executeUpdate();
            if (App.verbose) {
                App.msg("deletedOperations=" + deletedOperationsCount);
                App.msg("deletedBenchmarks=" + deletedBenchmarksCount);
            }
            em.getTransaction().commit();
            return deletedBenchmarksCount;
        } catch (Exception e) {
            if (em.getTransaction().isActive()) {
                em.getTransaction().rollback();
            }
            throw e;
        }
    }

    @JsonIgnore
    public static void archive(List<UUID> benchmarkIds) {
        if (benchmarkIds.isEmpty()) return;
        EntityManager em = EM.getEntityManager();
        em.getTransaction().begin();
        em.createQuery("UPDATE Benchmark b SET b.archived = true WHERE b.id IN :ids")
                .setParameter("ids", benchmarkIds)
                .executeUpdate();
        em.getTransaction().commit();
    }

    @JsonIgnore
    public static void unarchive(List<UUID> benchmarkIds) {
        if (benchmarkIds.isEmpty()) return;
        EntityManager em = EM.getEntityManager();
        em.getTransaction().begin();
        em.createQuery("UPDATE Benchmark b SET b.archived = false WHERE b.id IN :ids")
                .setParameter("ids", benchmarkIds)
                .executeUpdate();
        em.getTransaction().commit();
    }

    /**
     * Loads a run with its operations on a new EntityManager and returns it
     * detached, or null when there is no such row. Safe off the EDT (#303).
     */
    @JsonIgnore
    public static Benchmark findWithOperations(UUID benchmarkId) {
        EntityManager em = EM.createEntityManager();
        try {
            List<Benchmark> found = em.createQuery(
                    "SELECT DISTINCT b FROM Benchmark b LEFT JOIN FETCH b.operations WHERE b.id = :id",
                    Benchmark.class)
                    .setParameter("id", benchmarkId)
                    .getResultList();
            return found.isEmpty() ? null : found.get(0);
        } finally {
            em.close();
        }
    }

    /**
     * Persists the upload marker for a saved run (#303). Uses its own
     * EntityManager so it never touches a transaction on the shared instance;
     * safe to call from any thread.
     */
    @JsonIgnore
    public static void markUploaded(UUID benchmarkId, String host, LocalDateTime when) {
        EntityManager em = EM.createEntityManager();
        try {
            em.getTransaction().begin();
            em.createQuery("UPDATE Benchmark b SET b.uploadedAt = :when, b.uploadHost = :host WHERE b.id = :id")
                    .setParameter("when", when)
                    .setParameter("host", host)
                    .setParameter("id", benchmarkId)
                    .executeUpdate();
            em.getTransaction().commit();
        } catch (RuntimeException e) {
            if (em.getTransaction().isActive()) {
                em.getTransaction().rollback();
            }
            throw e;
        } finally {
            em.close();
        }
    }

    /**
     * Persists the note of a saved run (#43) with its own EntityManager, like
     * {@link #markUploaded}. The caller updates the in-memory run.
     */
    @JsonIgnore
    public static void saveNote(UUID benchmarkId, String note) {
        EntityManager em = EM.createEntityManager();
        try {
            em.getTransaction().begin();
            em.createQuery("UPDATE Benchmark b SET b.note = :note WHERE b.id = :id")
                    .setParameter("note", normalizeNote(note))
                    .setParameter("id", benchmarkId)
                    .executeUpdate();
            em.getTransaction().commit();
        } catch (RuntimeException e) {
            if (em.getTransaction().isActive()) {
                em.getTransaction().rollback();
            }
            throw e;
        } finally {
            em.close();
        }
    }

    @JsonIgnore
    public static List<Benchmark> findActive() {
        EntityManager em = EM.getEntityManager();
        return em.createNamedQuery("Benchmark.findActive", Benchmark.class).getResultList();
    }

    @JsonIgnore
    public static List<Benchmark> findArchived() {
        EntityManager em = EM.getEntityManager();
        return em.createNamedQuery("Benchmark.findArchived", Benchmark.class).getResultList();
    }

    @JsonIgnore
    public static int delete(List<UUID> benchmarkIds) {
        if (benchmarkIds.isEmpty()) {
            return 0;
        }

        EntityManager em = EM.getEntityManager();
        em.getTransaction().begin();

        // delete the child BenchmarkOperation records.
        String deleteOperationsJpql = "DELETE FROM BenchmarkOperation bo WHERE bo.benchmark.id IN :benchmarkIds";
        int deletedOperationsCount = em.createQuery(deleteOperationsJpql)
                .setParameter("benchmarkIds", benchmarkIds)
                .executeUpdate();

        // delete the parent BenchmarkOperation records
        String deleteBenchmarksJpql = "DELETE FROM Benchmark b WHERE b.id IN :benchmarkIds";
        int deletedBenchmarksCount = em.createQuery(deleteBenchmarksJpql)
                .setParameter("benchmarkIds", benchmarkIds)
                .executeUpdate();

        if (App.verbose) {
            App.msg("deletedOperations=" + deletedOperationsCount);
            App.msg("deletedBenchmarks=" + deletedBenchmarksCount);
        }

        em.getTransaction().commit();
        return deletedBenchmarksCount;
    }

    @JsonIgnore
    public static List<Benchmark> findByBatchId(UUID batchId) {
        EntityManager em = EM.getEntityManager();
        return em.createNamedQuery("Benchmark.findByBatchId", Benchmark.class)
                .setParameter("batchId", batchId)
                .getResultList();
    }
}
