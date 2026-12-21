package org.metricus.jdm.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import java.io.Serializable;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * A batch run (#43): one row per batch, with one {@link BatchRun} per planned
 * drive/profile run, including runs that were skipped. Benchmarks link back
 * through {@link Benchmark#getBatchId()}, which holds this batch's id.
 */
@Entity
@Table(name = "Batch")
public class Batch implements Serializable {

    // assigned by the client so benchmarks can reference it before the batch is saved
    @Id
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @JsonProperty("_id")
    @JsonSerialize(using = Benchmark.UuidToMongoIdSerializer.class)
    private UUID id;

    @Column
    private String systemId = "";

    @Convert(converter = LocalDateTimeAttributeConverter.class)
    @Column(columnDefinition = "TIMESTAMP")
    private LocalDateTime startTime;

    @Convert(converter = LocalDateTimeAttributeConverter.class)
    @Column(columnDefinition = "TIMESTAMP")
    private LocalDateTime endTime;

    // exact offset/zone at start; LocalDateTime is ambiguous in the DST fall-back hour
    @Transient
    private ZonedDateTime startZoned;

    @Column
    private int cooldownSeconds;

    @Column
    private int plannedRuns;

    @Column
    private boolean cancelled;

    @Column(length = Benchmark.NOTE_MAX_LENGTH)
    private String note;

    @OneToMany(mappedBy = "batch", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("runIndex")
    private List<BatchRun> runs = new ArrayList<>();

    // portal sync marker, as on Benchmark (#303); not part of the upload payload
    @Convert(converter = LocalDateTimeAttributeConverter.class)
    @Column
    private LocalDateTime uploadedAt;
    @Column
    private String uploadHost;

    // true once the batch has a database row
    @Transient
    private boolean saved;

    public Batch() {}

    public Batch(UUID id, String systemId, int cooldownSeconds, int plannedRuns) {
        this.id = id;
        this.systemId = systemId != null ? systemId : "";
        this.cooldownSeconds = cooldownSeconds;
        this.plannedRuns = plannedRuns;
    }

    @PostLoad
    @PostPersist
    void markSaved() {
        saved = true;
    }

    public UUID getId() { return id; }
    public String getSystemId() { return systemId; }
    public int getCooldownSeconds() { return cooldownSeconds; }
    public int getPlannedRuns() { return plannedRuns; }
    public boolean isCancelled() { return cancelled; }
    public void setCancelled(boolean cancelled) { this.cancelled = cancelled; }
    public String getNote() { return note; }
    public void setNote(String note) { this.note = Benchmark.normalizeNote(note); }
    public List<BatchRun> getRuns() { return Collections.unmodifiableList(runs); }

    @JsonIgnore
    public LocalDateTime getStartTime() { return startTime; }
    @JsonIgnore
    public LocalDateTime getEndTime() { return endTime; }
    @JsonIgnore
    public boolean isSaved() { return saved; }
    @JsonIgnore
    public LocalDateTime getUploadedAt() { return uploadedAt; }
    @JsonIgnore
    public String getUploadHost() { return uploadHost; }

    public void recordStartTime() {
        startZoned = ZonedDateTime.now();
        startTime = startZoned.toLocalDateTime();
    }

    public void recordEndTime() {
        endTime = LocalDateTime.now();
    }

    public void addRun(BatchRun run) {
        run.batch = this;
        runs.add(run);
    }

    /** True when this batch report was accepted by the portal at {@code host}. */
    public boolean isUploadedTo(String host) {
        return uploadedAt != null && host != null && host.equalsIgnoreCase(uploadHost);
    }

    public void setUploaded(String host, LocalDateTime when) {
        this.uploadHost = host;
        this.uploadedAt = when;
    }

    // ISO 8601 with UTC offset, as sent for benchmarks
    public String getStartTimeString() {
        if (startTime == null) return null;
        ZonedDateTime zoned = startZoned != null ? startZoned : startTime.atZone(ZoneId.systemDefault());
        return zoned.truncatedTo(ChronoUnit.MILLIS).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
    }

    public String getEndTimeString() {
        return BatchRun.offsetString(endTime);
    }

    public String getTimeZone() {
        return startZoned != null ? startZoned.getZone().getId() : ZoneId.systemDefault().getId();
    }

    /** Wall time from batch start to end in milliseconds, or null when unknown. */
    public Long getDurationMs() {
        if (startTime == null || endTime == null) return null;
        return Duration.between(startTime, endTime).toMillis();
    }

    @JsonIgnore
    public long getCompletedRunCount() {
        return runs.stream().filter(BatchRun::isSuccess).count();
    }

    // persistence

    /** All saved batches with their runs, newest first. */
    @JsonIgnore
    public static List<Batch> findAll() {
        EntityManager em = EM.getEntityManager();
        return em.createQuery(
                "SELECT DISTINCT b FROM Batch b LEFT JOIN FETCH b.runs ORDER BY b.startTime DESC",
                Batch.class)
                .getResultList();
    }

    /** Persists the note of a saved batch; the caller updates the in-memory batch. */
    @JsonIgnore
    public static void saveNote(UUID batchId, String note) {
        EntityManager em = EM.createEntityManager();
        try {
            em.getTransaction().begin();
            em.createQuery("UPDATE Batch b SET b.note = :note WHERE b.id = :id")
                    .setParameter("note", Benchmark.normalizeNote(note))
                    .setParameter("id", batchId)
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

    /** Persists the upload marker of a saved batch report. */
    @JsonIgnore
    public static void markUploaded(UUID batchId, String host, LocalDateTime when) {
        EntityManager em = EM.createEntityManager();
        try {
            em.getTransaction().begin();
            em.createQuery("UPDATE Batch b SET b.uploadedAt = :when, b.uploadHost = :host WHERE b.id = :id")
                    .setParameter("when", when)
                    .setParameter("host", host)
                    .setParameter("id", batchId)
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

    /** Deletes all batches and their runs on the shared EntityManager. */
    @JsonIgnore
    public static void deleteAll() {
        EntityManager em = EM.getEntityManager();
        if (em.getTransaction().isActive()) {
            em.getTransaction().rollback();
        }
        try {
            em.getTransaction().begin();
            em.createQuery("DELETE FROM BatchRun").executeUpdate();
            em.createQuery("DELETE FROM Batch").executeUpdate();
            em.getTransaction().commit();
        } catch (RuntimeException e) {
            if (em.getTransaction().isActive()) {
                em.getTransaction().rollback();
            }
            throw e;
        }
    }
}
