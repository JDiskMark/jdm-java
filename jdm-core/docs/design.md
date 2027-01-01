# Design Decisions

## Established GUI behavior
 
- the top section is the active benchmark being run or loaded from history
- the top-left section of the benchmark tab is called the settings controls
- the top-right section of the benchmark is the chart
- the bottom section is the historical list of runs and common status output
- the Total Tx progress bar below the bottom tabs is visible only on the Benchmark tab or while a non-batch benchmark is running; batch runs use their own progress view. Otherwise it is hidden and its space goes to the bottom tabs (`MainFrame.updateProgressPanelVisibility`)
- the Batch tab's **Suite** combo (#299) is a shortcut over the profile checkboxes, which stay the source of truth: picking a suite checks exactly its profiles, and hand edits switch the combo to the matching suite or to Custom. Suites are defined in `model.BenchmarkSuite` so the CLI and batch records can reuse them

# Active design trades

- loading a benchmark 
    - updates:
        - active control settings
        - options/advanced options
    - running a benchmark immediately after a load will cause the next run to use the loaded benchmark's settings, options, and advanced options

- Benchmark Current/Results View Separation Option: an alternate approach is to separate the current benchmark view from the historical benchmark view so that changing the settings does not affect the loaded benchmark. This way on the active view highlights could be used to indicate deviation from the selected profile instead of indicating they differ from the saved benchmark. the loaded historical benchmark view would be immutable. this alternate approach could split the active benchmark view from a loaded/saved benchmark view tab

if expanded to SMART benchmark view:

Top Panel Tabs
- Drive - active configurable
- Benchmark - active configurable
- Batch - batch drive benchmark (setup → running → results comparison chart)
- Benchmark Results - historical immutable
- SMART - active configurable
- SMART Results - historical immutable

Bottom Panel Tabs (common to all):
- Benchmarks -- linked to benchmark results view
- SMART Reports -- linked to SMART results view
- All Drives -- a unified view of all drives and their status
- Batch Reports -- batch history, selecting loads into Batch top tab
- Events
- Sharing -- controls to share benchmarks to community portal

# Package organization

New classes should be introduced in this structure:

org.metricus.jdm
  - core - benchmark algorithms
  - model - persisted and serialized data objects (JPA entities, embeddables,
    converters, Jackson-mapped types)
  - os - OS abstraction and platform implementations
  - cli - command line interface
  - ui - user interface, themes, palettes
  - ui.palette - chart palettes
  - ui.theme - themes
  - util - sharing, logging, export, translation

## Proposed Mapping

**root** — App

**core** — BenchmarkRunner, BenchmarkWorker, BatchWorker, DiskUsageInfo,
DriveChecker, GcDetector, RenderFrequencyMode, SmartEscalation

**model** — JPA entities: Benchmark, BenchmarkOperation, SmartSnapshot;
JPA embeddables: BenchmarkConfig, BenchmarkDriveInfo, BenchmarkSystemInfo;
JPA converters: GcRetriedSamplesConverter, SampleAttributeConverter,
LocalDateTimeAttributeConverter; Jackson-mapped: Sample, Smart,
BenchmarkProfile, RoundingSerializer; batch data: BatchConfig, BatchEvent,
BatchResult, BenchmarkSuite; persistence access: EM

Model classes must stay GUI and CLI agnostic: no Swing, and no writes to `App`
state. `BatchWorker` owns applying a batch profile to `App`.

Every JPA managed class (entities, embeddables, converters) is listed as a
`<class>` entry in `META-INF/persistence.xml` (`exclude-unlisted-classes` is
`true`); update it when adding or moving one. Table and column names are
derived from simple class and field names, so a package move does not change
the Derby schema.

**cli** — Cli, RunBenchmarkCommand, VersionProvider, BenchmarkCallable

**ui** — Gui, MainFrame, BenchmarkPanel, SelectDriveFrame

**util** — Portal, Exporter, Logging

Already in `org.metricus.jdm.cli`: Cli, RunBenchmarkCommand, VersionProvider,
BenchmarkCallable (CLI progress-bar wrapper around BenchmarkRunner).

Already in `org.metricus.jdm.os`: LinkVersion, SleepInhibitor, UtilOs, UtilsLinux, UtilsMac, UtilsWin.

`driveInfo.driveInterfaceVersion` holds the negotiated link (#331): the USB
version for USB drives (e.g. `3.2 Gen 2`), the PCIe link for NVMe (`PCIe 4.0 x4`)
and the SATA link for SATA (`SATA 6Gb/s`). `Util.getInterfaceVersion` picks the
lookup by interface and never throws; other interfaces and failures give `null`.
The OS code only reads raw values and `LinkVersion` formats and validates them
against the portal's `isValidInterface` pattern, so command error text can't be
sent:

| OS | NVMe | SATA |
|---|---|---|
| Linux | `current_link_speed` / `current_link_width` of the first sysfs ancestor (the PCI device) of `/sys/block/<dev>` | `/sys/class/ata_link/link<N>/sata_spd`, `N` from `ata<N>` in the device's sysfs path |
| macOS | `system_profiler -json SPNVMeDataType` (`spnvme_linkspeed`, `spnvme_linkwidth`) | `system_profiler -json SPSerialATADataType` (`spsata_negotiatedlinkspeed`, on the controller) |
| Windows | `DEVPKEY_PciDevice_CurrentLinkSpeed` / `_CurrentLinkWidth` of the first parent PnP device of the disk; the speed is the generation (4 = 16 GT/s) | ATA IDENTIFY word 77 (current speed, checked against supported speeds in word 76) via `IOCTL_STORAGE_QUERY_PROPERTY` / `StorageDeviceProtocolSpecificProperty` on `\\.\PhysicalDrive<N>`, opened with no access rights so no admin is needed; called through the FFM API |

`BenchmarkRunner` looks the version up in parallel with the drive model, since
both may run an external command.

`SleepInhibitor` (#291) holds an OS sleep/idle inhibitor for the duration of
`BenchmarkRunner.execute()`, toggled by `App.preventSleep` (Advanced Options,
default on). Handles are reference counted; `BatchWorker` holds one for the
whole batch (cooldowns included), so per-run holds nest and the OS inhibitor
is taken once and released when the batch ends. Windows uses
`SetThreadExecutionState` (system + display required) via FFM on a dedicated
holder thread, released on every startup failure path so a late holder never
leaks; macOS runs `caffeinate -d -i -m -w <pid>`; Linux runs `systemd-inhibit --what=sleep:idle`
around `tail --pid=<pid>`, so a JVM crash also releases it. Linux also holds
a desktop screen-saver inhibit (#325) on a private session-bus connection via
libdbus over FFM: `org.freedesktop.ScreenSaver.Inhibit` (KDE, XFCE and most
others), falling back to `org.gnome.SessionManager.Inhibit` (idle flag) on
GNOME. Services drop the inhibit when the connection closes, so the connection
stays open while held and a crash releases it; it is skipped when there is no
session bus (no `DBUS_SESSION_BUS_ADDRESS` or `$XDG_RUNTIME_DIR/bus`). Flatpak is a
no-op (no host `systemd-inhibit`; the portal inhibit needs a held D-Bus
connection). Explicit user sleep (lid close, Sleep menu) is not prevented.

Already in `org.metricus.jdm.ui`: AdvancedOptionsFrame, AppIcon, BatchPanel,
BatchReportsPanel, BenchmarkControlPanel, ButtonStyles,
CenterTableCellRenderer, DriveCheckDialogs, DrivePanel, ExportDialogs,
GraphPaletteMenu, GraphThemeMenu, OperationTableSelectionListener, Palette,
PaletteDefinition, PortalEnableDialog, PortalSync, RightTableCellRenderer,
SharingPanel, SmartPanel, SmartReportsPanel, SyncStatusIcon,
SyncStatusRenderer, Tabs, Theme, ThemeDefinition, plus `ui.palette`
and `ui.theme` implementations.

`BenchmarkPanel` (Benchmarks bottom tab) is hand-coded Swing since #303; only
`MainFrame` and `SelectDriveFrame` remain NetBeans forms. `MainFrame.form`
still creates it as a custom component, so keep its class name and no-arg
constructor. The table has one row per operation; model column 0 holds the
benchmark id (hidden) and the last column the `Benchmark` itself, rendered as
the sync status. Code that reads cells uses model indices (`BenchmarkPanel.*_COLUMN`).
The Sync column is the rightmost column in both Benchmarks and Batch Reports
(Batch Reports holds the batch's benchmark list there). It has a fixed narrow
width (`SyncStatusRenderer.configureColumn`) so it never takes space from the
data columns. The local-only icon is drawn faint, since most runs are never
uploaded; synced and partly synced icons are drawn at full strength so they
stand out. Like SMART Reports, the Benchmarks and Batch Reports tables fill
their tab edge to edge, with no padding or scroll pane border.
Completed runs (single and batch) are listed through `App.addCompletedRun` on
the EDT, so the archive view check cannot interleave with a view switch. It
skips the table while archive view is active, since that view shows archived
runs only. Leaving the view reloads saved runs from the database; runs that
were not saved (auto save off or the save failed) are kept in memory for the
session and merged back into the active view by `loadBenchmarks`.

### Notes (#43)

Benchmarks and batches can carry a free-text note, edited in a popup dialog
(`Gui.showNoteDialog`). A benchmark note is added from the Benchmarks
right-click menu (*Add Note…*, *Edit Note…* once present) and shown as the row
tooltip (except on the Sync column, which keeps its sync tooltip). A batch note
is added from the Batch Reports right-click menu (*Add/Edit Batch Note…*) or
the *Add Note* / *Edit Note* button left of *New Batch* on the batch results
view, whose tooltip shows the note. Notes are uploaded with their run or batch
report. Storage and upload are described in `database.md`.

The Batch Reports *Upload* item uploads the batch's remaining runs first; once
all runs are uploaded it offers *Upload Batch Report to Community Portal* until
the portal accepts the report (`PortalSync.batchMenuState`). Batch results
loaded from Batch Reports show skipped runs with their status, and *Runs* shows
completed/recorded when any run was skipped.

### Portal sync (#303)

Any run can be uploaded after the fact: right-click a row in Benchmarks
(*Upload to Community Portal*), a row in Batch Reports (*Upload Batch to
Community Portal*), or *Action → Upload Selected Benchmark*. The right-click
item is built from `PortalSync.menuState` each time the menu opens: a disabled
status line (*Uploaded to &lt;host&gt;*, *All runs uploaded to &lt;host&gt;*,
*Uploading…*) when nothing is left to upload, and *Upload N remaining runs* for
a partly uploaded batch. The Benchmarks menu also has *Archive* (*Unarchive* in
archive view) and *Delete…*; delete uses the existing confirmation and notes
that a portal copy is kept. Runs that were never saved have nothing to archive
or delete. Manual upload is
always available regardless of the Sharing setting; the explicit action is the
consent, so there is no confirmation dialog. Automatic upload on completion
(`App.sharePortal`) goes through the same path.

`PortalSync` queues uploads on one background thread (in memory only: queued
uploads are dropped on exit and those runs stay local only). `Portal` sets a
10 s connect and 60 s request timeout so a portal that never answers cannot
block the queue. A run is marked synced
(`Benchmark.uploadedAt` / `uploadHost`, see `database.md`) only when
`Portal.upload` returns true (HTTP 200/201), so failures stay local only and
can be retried. The portal guarantees one record per run: it deduplicates on
the run's UUID (sent as `_id`) and answers a repeat upload with
`200 {"duplicate": true}` (jdm-web#104), which the client treats as success.
So a retry after a timeout, a crash before the marker is saved, or a portal
switch in dev mode is safe. Runs not saved to Derby get a UUID when first
reserved so retries match too. The client still avoids needless re-sends:

- the upload URL is captured once per request; the run is sent to it and its
  host is what gets recorded;
- checking and reserving runs is one synchronized step (`PortalSync.reserve`),
  so automatic and manual uploads cannot queue the same run;
- the reservation is held until the run is marked uploaded, and released
  directly when the upload fails;
- runs already uploaded to the active host, or already queued, are skipped with
  an Events message that tells the two apart.

The marker is saved by `Benchmark.markUploaded` on the upload thread with its
own short-lived `EntityManager` (`EM.createEntityManager()`), never the shared
one, so it cannot roll back or join a save running on another thread. Runs
whose id was created only for upload (`Benchmark.hasUploadOnlyId()`) have no
row and are skipped. Runs whose lazy `operations` are already loaded (fresh
runs, and active runs listed in the Benchmarks table) are uploaded as they are,
keeping in-memory data such as start-of-run SMART. Runs whose operations are
not loaded (e.g. archived batch runs) are loaded by the upload thread as a
detached copy (`Benchmark.findWithOperations`, own `EntityManager`), so neither
the EDT nor the shared `EntityManager` does that work; the decision
(`Hibernate.isInitialized`) is made on the calling thread and does not query.
The in-memory marker is set on the EDT. The
in-memory marker is set after the save; if the save fails the run is still
marked for the session (the portal has it) and an error is logged; a later
re-upload is harmless because the portal keeps one copy.

`SyncStatusRenderer` draws a `SyncStatusIcon` relative to the active upload
host: solid cloud = synced, crossed-out cloud = local only, half-filled cloud
= batch partly synced. Switching the target in dev mode shows runs uploaded to
another host as local only. SMART data captured at run start is not stored, so
later uploads of a reloaded run carry no SMART data (deferred).

Dialogs stay out of `core` and `util`. Non-UI classes return a result and the
caller in `ui` shows the dialog through a static `*Dialogs` helper:
`DriveChecker` returns `DriveChecker.Result`, shown by `DriveCheckDialogs`;
`DriveChecker.checkBatchSpace` returns the runs that won't fit before a batch
starts, and `DriveCheckDialogs.confirmBatchSpace` asks whether to start anyway
(#300; space math in `dataBytes`/`withMargin`/`availableBytes`, shared with the
single-run `checkDiskSpace`);
`DriveChecker.probeAccess` decides read/write access by listing the folder and
creating a temporary folder with a file in it, then deleting both, because
`File.canWrite()` ignores Windows ACLs (a folder, not a file, because roots such
as `C:\` allow only folders). `validateTargetDirectory` does not change the
location: it probes an existing `jdm-data`, otherwise the location; `jdm-data`
itself is only created when a benchmark runs (`Util.prepareDirectory`). A
location without access shows the "Permissions Do Not Allow Benchmarking"
dialog when it is selected and when a run is started (batch skips the drive
with the reason);
`Exporter` only writes files, and `ExportDialogs` owns the save file chooser
and prompts. OS process calls such as `UtilOs.revealInFileManager` go in `os`.

Already in `org.metricus.jdm.util`: Util, DriveDetailsCache (per-drive OS
lookup cache for the drive UI, validated by volume fingerprint; see #267),
LockedTestData (Direct I/O test data Java keeps locked on Windows FAT32/exFAT;
see #268)

# Drive details caching

`DriveDetailsCache` (#267) holds the slow per-drive OS lookups (PowerShell,
`lsblk`, `diskutil`) used by the drive UI. Callers run it from `SwingWorker`
background threads, never on the EDT.

```mermaid
classDiagram
    class DriveDetailsCache {
        -Map~String, Slot~ CACHE
        +get(File location)$ Details
        +clear()$
        -fingerprint(File location)$ String
        -load(File location)$ Details
    }
    class Details {
        <<record>>
        model
        busType
        usbVersion
        filesystem
        sectorSize
        partitionId
        +busDisplay() String
    }
    class Slot {
        <<record>>
        fingerprint
        CompletableFuture~Details~ details
    }
    DriveDetailsCache *-- Slot
    Slot --> Details
    DriveDetailsCache ..> Util : load() on miss

    DrivePanel ..> DriveDetailsCache : fetchDriveModel() dropdown
    DrivePanel ..> DriveDetailsCache : fetchDriveAttributes() All Drives
    DrivePanel ..> DriveDetailsCache : refreshDriveInfo() Summary
    DrivePanel ..> DriveDetailsCache : refresh button clear()
    App ..> DriveDetailsCache : getDriveInfo() chart title
    BatchPanel ..> DriveDetailsCache : populateDrives() batch drive list
```

```mermaid
sequenceDiagram
    participant W as SwingWorker (caller)
    participant C as DriveDetailsCache
    participant FS as FileStore (fast)
    participant U as Util / OS tools (slow)
    W->>C: get(location)
    C->>FS: fingerprint = name | type | total size | volume serial (Windows)
    alt fingerprint unreadable (drive removed / not ready)
        C->>U: load(), not cached
    else cached slot with same fingerprint
        C-->>W: cached Details (waits if lookup in flight)
    else no slot, or fingerprint changed
        C->>U: load() model, bus, interface version, fs, sector, partition
        C->>C: store Slot(fingerprint, details)
    end
    C-->>W: Details
```

- **Key:** mount path (`G:\`, `/run/media/...`). The fingerprint check means a
  drive letter or mount point reassigned to a different device is looked up
  again without pressing ⟳.
- **Not cached:** usage / free space and read/write access are always read fresh.
- **Not used by benchmark or batch runs:** they call `Util` directly so the drive
  details recorded with results are always current.
- **Limitation:** Linux and macOS have no volume serial, so two devices with the
  same mount path, device node, file system and exact size are indistinguishable
  until ⟳ clears the cache.

# Direct I/O file lock on Windows FAT32 / exFAT

**Suspected JDK bug (#260, not yet filed):** on Windows, every
`FileChannel.open(..., ExtendedOpenOption.DIRECT)` leaks a handle.
`FileDispatcherImpl.setDirect0()` calls `ReOpenFile()` to query the sector size
and never closes it. On FAT32/exFAT a deleted file stays pending-delete while
any handle is open, so test files and their folder can't be deleted or
re-created until JDiskMark exits. NTFS is unaffected. The handle lives in the
JVM, so **closing JDiskMark frees it; no reboot is needed.** The same code is in
Oracle JDK and Temurin (both OpenJDK builds). Verify with
`java jdm-core/docs/repro/DirectIoLockRepro.java E:\` (exit code 1 = reproduced).

**Current workarounds (#257, #268):**
- `BenchmarkRunner.checkDirectIoLock()` probes once per location and volume
  serial whether a Direct I/O file can be released; only affected volumes go on.
- The user picks how to proceed (`DirectLockChoice`): **Keep** (default; Direct
  I/O kept, test data removed after exit), **Buffered** (Direct I/O off, disk
  cache cleared before READ) or **Cancel**. The GUI asks once per drive per
  session via `Gui.askDirectLockChoice()`; the CLI uses
  `--direct-lock=buffered|keep`.
- Locked test data is registered with `Util.removeDirectoryAfterExit()`, which
  deletes it from a separate process after the JVM exits.

**Consecutive runs (#268):** `LockedTestData` tracks locked folders and the
space they hold per location (keyed by path and volume serial).

- **Separate test folder per run:** once a drive holds locked data, later runs
  (single or batch) use a new `jdm-data/run-N` folder instead of deleting
  `jdm-data`. `LockedTestData.locationOf()` maps a run folder back to its drive
  location for the lock probe.
- **Batch:** `BatchPanel` asks once before the batch starts
  (`Gui.askBatchDirectLockChoice()`) for all affected drives and never prompts
  mid-batch. Runs skipped for lack of space say that locked data is the cause,
  and the results screen lists drives with locked data and the space held.
- **Restart only when space runs out:** `DriveChecker.checkDiskSpace()` counts
  the locked space; when it alone causes the shortfall, a GUI run offers
  **Restart JDiskMark** (`Gui.offerRestartForLockedData()`, links #260).
  `App.restart()` relaunches the jpackage launcher (`jpackage.app-path`) or
  java with the same options, via `Util.relaunchAfterExit()`, after the exit
  cleanup has removed the locked folders. Results are always saved in the GUI,
  so nothing is lost.
- **Startup cleanup:** every path registered for removal after exit is also
  written to `pending-removal.txt` in the app cache dir. At startup a
  background task deletes the listed test folders that still exist; paths on
  disconnected drives stay for next time. Drives are never scanned.

Remove the workarounds once a fixed JDK is the minimum (track in #260).


# 