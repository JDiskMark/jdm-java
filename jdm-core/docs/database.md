# JDiskMark Database Storage

Local persistence of benchmark results, batch runs and SMART snapshots, and how it relates to JSON export and portal upload.

## 1. Stack

| Item | Value |
|---|---|
| Database | Embedded Apache Derby, `jdbc:derby:derbyDB;create=true` |
| Location | `derby.system.home` = `~/.jdm/<install version>/` (`App.APP_CACHE_DIR_NAME`) |
| ORM | Hibernate via JPA, persistence unit `JDiskMarkPU` (`META-INF/persistence.xml`) |
| Entities | `Benchmark`, `BenchmarkOperation`, `Batch`, `BatchRun`, `SmartSnapshot` (unlisted classes excluded) |
| Schema | `hibernate.hbm2ddl.auto=update`, no migration scripts |

The database directory is per install version, so a new version starts with an empty history.

## 2. Tables

| Table | Entity | Rows | Contents |
|---|---|---|---|
| `Benchmark` | `Benchmark` | one per run | UUID id (stored as VARCHAR), `systemId`, start/end time, `archived`, batch id (the `Batch` row's id, no foreign key), portal sync marker (`uploadedAt`, `uploadHost`, #303), user `note` (#43). `BenchmarkConfig`, `BenchmarkSystemInfo` (CPU, motherboard and system vendor and model, OS, `osPreview` flag for Windows Insider builds) and `BenchmarkDriveInfo` are `@Embedded`, so their fields are columns in this row |
| `BenchmarkOperation` | `BenchmarkOperation` | one per operation (WRITE, READ) | `@OneToMany` from `Benchmark` (cascade all, orphan removal). Metrics (`bwAvg/Max/Min`, `accAvg`, `iops`), settings used, `status`, `failReason`, samples lob |
| `Batch` | `Batch` | one per batch run (#43) | UUID id assigned by the client (VARCHAR), `systemId`, start/end time, `cooldownSeconds`, `plannedRuns`, `cancelled`, `note`, portal sync marker (`uploadedAt`, `uploadHost`) |
| `BatchRun` | `BatchRun` | one per drive/profile run of a batch, including skipped runs | Identity id, `batchId` (FK to `Batch`), `@OneToMany` from `Batch` (cascade all, orphan removal, ordered by `runIndex`). `drivePath`, `driveModel`, `profile`, `status` (`BatchResult.DriveStatus`), `errorMessage` (max 1000), start/end time spanning every attempt but not the cooldown, `benchmarkId` of the saved benchmark (null when skipped or not saved) |
| `SmartSnapshot` | `SmartSnapshot` | one per SMART capture | Identity id, `capturedAt`, device/model/serial/firmware, health summary columns, full `smartctl` output in `rawJson` |

SMART data captured at benchmark start (`Benchmark.smartData`) is `@Transient`: it is uploaded with the run but not stored in the `Benchmark` table. Persisted SMART history lives only in `SmartSnapshot`.

## 3. Lob Columns

| Column | Format | Converter |
|---|---|---|
| `BenchmarkOperation.samples` | JSON array of `Sample` (Jackson), stored as bytes | `SampleAttributeConverter` |
| `BenchmarkOperation.gc_retried_samples` | CSV of sample numbers, e.g. `3,17,42` | `GcRetriedSamplesConverter` |
| `SmartSnapshot.rawJson` | `smartctl --json` output (CLOB) | none |

Samples are not queryable in SQL; per-operation aggregates are stored as columns for listing and sorting.

## 3a. Batches and Notes (#43)

`BatchWorker` creates the `Batch` when the batch starts, adds a `BatchRun` after each run (completed or skipped) and saves the batch with its runs when it ends or is cancelled, if auto save is on. Benchmarks reference it through `Benchmark.batchId`. Batch Reports lists `Batch.findAll()` and matches runs to benchmarks by `benchmarkId`; a deleted benchmark leaves its run recorded without results. Benchmarks that carry a `batchId` but have no `Batch` row (saved by dev builds before #43) are not listed. *Delete All* also deletes all batches.

`Benchmark.note` and `Batch.note` are nullable `VARCHAR(4000)` (`Benchmark.NOTE_MAX_LENGTH`); a blank note is stored as `null`. Edits are saved by `Benchmark.saveNote` / `Batch.saveNote` with a short-lived `EntityManager`, like `markUploaded`, and the caller updates the in-memory object. Unsaved runs and batches keep their note in memory for the session.

## 4. Schema Evolution

`update` adds new tables and columns but never drops, renames or retypes them.

- New fields must be nullable or have a safe default; rows saved earlier read the default. Example: `status` is `null` on older operations and `getStatus()` returns `COMPLETED`.
- Renaming a field creates a new column and orphans the old one. Keep the column name with `@Column(name = ...)` instead.
- Changing a type (e.g. Hibernate 6 UUID to VARBINARY) breaks existing databases; pin it with `@JdbcTypeCode` as `Benchmark.id` does.
- Enums are stored with `@Enumerated(EnumType.STRING)` so reordering constants is safe.
- Avoid Derby reserved words as column names (`user` is why the field is `username`).

## 5. JSON Export and Portal Upload

No JSON copy of a benchmark is stored. Export and `Portal.upload` serialise the `Benchmark` object graph with Jackson each time, including `operations` and their `samples`; a run reloaded from Derby serialises the same way.

- Every public getter is part of the payload unless `@JsonIgnore`d; display helpers (`getBwAvgDisplay()`, `isFailed()`) are ignored.
- Adding a getter changes the portal payload. Confirm the portal tolerates the new field before release.
- `Benchmark.id` is sent as `_id` (`UuidToMongoIdSerializer`); upload adds `startTimeString` and `timeZone`. The portal stores it as `clientBenchmarkId` (unique) and assigns its own `_id`; a repeat upload of the same run returns `200 {"duplicate": true}` instead of a second record (jdm-web#104). Portals without that change store every upload.
- `uploadedAt` / `uploadHost` (#303) record that the portal at that host (authority of the upload URL, e.g. `test.jdiskmark.net`) accepted the run (HTTP 200/201). Both are nullable (`null` = local only), `@JsonIgnore`d so they are not part of the payload, and set by `Benchmark.markUploaded` (its own short-lived `EntityManager`, never the shared one) only for runs saved to Derby; an unsaved run keeps the marker in memory for the session. Runs uploaded to a host are not uploaded to it again (see `design.md`, Portal sync). Only the most recent host is kept, which is enough because the portal deduplicates.
- `note` and `batchId` (#43) are part of the benchmark payload (and JSON/YAML/CSV export). The portal is expected to show notes only to authenticated users and let a user who claims the run delete them.
- A batch report (`Batch` with its `runs`) is posted to `/api/batches/upload` (`Portal.uploadBatch`), queued after the batch's benchmarks. `Batch.id` is sent as `_id`; runs reference benchmarks by `benchmarkId` and carry `status`, `errorMessage`, `startTimeString`, `endTimeString` and `durationMs`. The portal endpoint is not built yet: a 404 is logged as a message and the batch stays local only. The batch has its own `uploadedAt` / `uploadHost` marker (`Batch.markUploaded`).
- Notes edited after an upload are not re-sent; the portal keeps the copy it has.

## 6. Guidelines

- Store what the run produced; derive display values in getters.
- Use a column when a value must survive reload, export and re-upload of a saved run. Use `@Transient` only for runtime state.
- Keep per-sample data in the samples lob; promote a value to a column only when it is listed, sorted or filtered.
- Failed operations are stored with `status = FAILED`, a `failReason`, no samples and `-1` metrics (see `benchmarks.md` §4.3).
