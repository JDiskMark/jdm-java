package org.metricus.jdm.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import java.io.Serializable;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * One planned drive/profile run of a {@link Batch} (#43), kept whether it
 * completed or was skipped. Start and end span every attempt of the run,
 * including a retry, but not the cooldown before it.
 */
@Entity
@Table(name = "BatchRun")
public class BatchRun implements Serializable {

    public static final int ERROR_MAX_LENGTH = 1000;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @JsonIgnore
    private Long id;

    @ManyToOne(optional = false)
    @JoinColumn(name = "batchId", nullable = false)
    @JsonIgnore
    Batch batch;

    @Column
    private int runIndex;

    @Column
    private String drivePath;

    @Column
    private String driveModel;

    @Enumerated(EnumType.STRING)
    @Column
    private BenchmarkProfile profile;

    @Enumerated(EnumType.STRING)
    @Column
    private BatchResult.DriveStatus status;

    @Column(length = ERROR_MAX_LENGTH)
    private String errorMessage;

    @Convert(converter = LocalDateTimeAttributeConverter.class)
    @Column(columnDefinition = "TIMESTAMP")
    private LocalDateTime startTime;

    @Convert(converter = LocalDateTimeAttributeConverter.class)
    @Column(columnDefinition = "TIMESTAMP")
    private LocalDateTime endTime;

    // the saved benchmark of a completed run; null when skipped or not saved
    @Column
    @JdbcTypeCode(SqlTypes.VARCHAR)
    private UUID benchmarkId;

    // the completed run in this session, so an unsaved run can still be shown and referenced
    @Transient
    private Benchmark benchmark;

    public BatchRun() {}

    public BatchRun(int runIndex, String drivePath, String driveModel, BenchmarkProfile profile,
                    BatchResult.DriveStatus status, String errorMessage,
                    LocalDateTime startTime, LocalDateTime endTime, Benchmark benchmark) {
        this.runIndex = runIndex;
        this.drivePath = drivePath;
        this.driveModel = driveModel;
        this.profile = profile;
        this.status = status;
        this.errorMessage = errorMessage != null && errorMessage.length() > ERROR_MAX_LENGTH
                ? errorMessage.substring(0, ERROR_MAX_LENGTH - 1) + "\u2026"
                : errorMessage;
        this.startTime = startTime;
        this.endTime = endTime;
        this.benchmark = benchmark;
    }

    /** Links the saved benchmark; call after the benchmark was persisted. */
    public void setBenchmarkId(UUID benchmarkId) { this.benchmarkId = benchmarkId; }

    public int getRunIndex() { return runIndex; }
    public String getDrivePath() { return drivePath; }
    public String getDriveModel() { return driveModel; }
    public BatchResult.DriveStatus getStatus() { return status; }
    public String getErrorMessage() { return errorMessage; }

    @JsonIgnore
    public BenchmarkProfile getProfile() { return profile; }
    public String getProfileName() { return profile != null ? profile.getName() : null; }

    @JsonIgnore
    public LocalDateTime getStartTime() { return startTime; }
    @JsonIgnore
    public LocalDateTime getEndTime() { return endTime; }
    @JsonIgnore
    public Benchmark getBenchmark() { return benchmark; }

    /** Id of the run's benchmark, including an id given to an unsaved run for upload. */
    public UUID getBenchmarkId() {
        if (benchmarkId != null) return benchmarkId;
        return benchmark != null ? benchmark.getId() : null;
    }

    @JsonIgnore
    public boolean isSuccess() {
        return status == BatchResult.DriveStatus.COMPLETED
                || status == BatchResult.DriveStatus.RETRIED_THEN_COMPLETED;
    }

    public String getStartTimeString() { return offsetString(startTime); }
    public String getEndTimeString() { return offsetString(endTime); }

    /** Run duration in milliseconds, or null when unknown. */
    public Long getDurationMs() {
        if (startTime == null || endTime == null) return null;
        return Duration.between(startTime, endTime).toMillis();
    }

    static String offsetString(LocalDateTime time) {
        if (time == null) return null;
        return time.atZone(ZoneId.systemDefault()).truncatedTo(ChronoUnit.MILLIS)
                .format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
    }
}
