package org.metricus.jdm.ui;

import java.awt.BorderLayout;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.time.Duration;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.stream.Collectors;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.border.EmptyBorder;
import javax.swing.table.DefaultTableModel;

import org.metricus.jdm.model.Batch;
import org.metricus.jdm.model.BatchRun;
import org.metricus.jdm.model.Benchmark;


/**
 * Bottom tab panel showing saved batch run history.
 * Selecting a row loads the batch results into the Batch top tab.
 */
public class BatchReportsPanel extends JPanel {
    private static final Logger LOG = Logger.getLogger(BatchReportsPanel.class.getName());

    private final JTable historyTable;
    private final List<Batch> batches = new ArrayList<>();
    private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    // model column holding the batch's benchmarks, rendered as sync status (#303)
    private static final int SYNC_COLUMN = 0;

    public BatchReportsPanel() {
        setLayout(new BorderLayout(8, 8));
        setBorder(new EmptyBorder(4, 4, 4, 4));

        historyTable = new JTable(new DefaultTableModel(
                new Object[][]{},
                new String[]{"Sync", "Date/Time", "Drives", "Profiles", "Runs", "Duration"}
        ) {
            @Override public boolean isCellEditable(int row, int col) { return false; }
        });
        historyTable.setSelectionMode(javax.swing.ListSelectionModel.SINGLE_SELECTION);
        historyTable.getSelectionModel().addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) {
                loadSelectedBatch();
            }
        });

        // Column widths: wider Drives, compact Sync/Runs/Duration
        javax.swing.table.TableColumnModel cm = historyTable.getColumnModel();
        cm.getColumn(0).setPreferredWidth(36);  // Sync
        cm.getColumn(0).setMaxWidth(40);
        cm.getColumn(0).setCellRenderer(new SyncStatusRenderer());
        cm.getColumn(1).setPreferredWidth(110); // Date/Time
        cm.getColumn(2).setPreferredWidth(300); // Drives
        cm.getColumn(3).setPreferredWidth(160); // Profiles
        cm.getColumn(4).setPreferredWidth(30);  // Runs
        cm.getColumn(5).setPreferredWidth(50);  // Duration

        // Center-align Runs and Duration columns
        javax.swing.table.DefaultTableCellRenderer centerRenderer =
                new javax.swing.table.DefaultTableCellRenderer();
        centerRenderer.setHorizontalAlignment(javax.swing.SwingConstants.CENTER);
        cm.getColumn(4).setCellRenderer(centerRenderer);
        cm.getColumn(5).setCellRenderer(centerRenderer);

        installUploadMenu();

        add(new JScrollPane(historyTable), BorderLayout.CENTER);
    }

    /**
     * Right-click → upload the batch under the cursor (#303); shows how many
     * runs remain, or a disabled status line when none do. Also adds or edits
     * the batch note (#43).
     */
    private void installUploadMenu() {
        JPopupMenu menu = new JPopupMenu();
        JMenuItem upload = new JMenuItem("Upload Batch to Community Portal");
        upload.addActionListener(e -> {
            Batch batch = getSelectedBatch();
            if (batch != null) PortalSync.uploadBatchOnDemand(batch, getSelectedBatchBenchmarks());
        });
        menu.add(upload);
        menu.addSeparator();
        JMenuItem note = new JMenuItem("Add Batch Note…");
        note.addActionListener(e -> {
            Batch batch = getSelectedBatch();
            if (batch != null && Gui.batchPanel != null) {
                Gui.batchPanel.editBatchNote(batch);
            }
        });
        menu.add(note);

        historyTable.addMouseListener(new MouseAdapter() {
            @Override public void mousePressed(MouseEvent e) { maybeShow(e); }
            @Override public void mouseReleased(MouseEvent e) { maybeShow(e); }

            private void maybeShow(MouseEvent e) {
                if (!e.isPopupTrigger()) return;
                int row = historyTable.rowAtPoint(e.getPoint());
                if (row < 0) return;
                historyTable.setRowSelectionInterval(row, row);
                Batch batch = getSelectedBatch();
                if (batch == null) return;
                PortalSync.MenuState state = PortalSync.batchMenuState(batch, getSelectedBatchBenchmarks());
                upload.setText(state.label());
                upload.setEnabled(state.enabled());
                note.setText(batch.getNote() != null ? "Edit Batch Note…" : "Add Batch Note…");
                menu.show(historyTable, e.getX(), e.getY());
            }
        });
    }

    @SuppressWarnings("unchecked")
    private List<Benchmark> getSelectedBatchBenchmarks() {
        int row = historyTable.getSelectedRow();
        if (row < 0) return List.of();
        Object value = historyTable.getModel().getValueAt(historyTable.convertRowIndexToModel(row), SYNC_COLUMN);
        return value instanceof List<?> runs ? (List<Benchmark>) runs : List.of();
    }

    private Batch getSelectedBatch() {
        int row = historyTable.getSelectedRow();
        if (row < 0) return null;
        int modelRow = historyTable.convertRowIndexToModel(row);
        return modelRow < batches.size() ? batches.get(modelRow) : null;
    }

    /** Repaints sync indicators after an upload status change. */
    public void refreshSyncStatus() {
        historyTable.repaint();
    }

    public void refresh() {
        DefaultTableModel model = (DefaultTableModel) historyTable.getModel();
        model.setRowCount(0);
        batches.clear();
        try {
            for (Batch batch : Batch.findAll()) {
                List<Benchmark> benchmarks = Benchmark.findByBatchId(batch.getId());
                batches.add(batch);

                String dateTime = batch.getStartTime() != null ? batch.getStartTime().format(DATE_FORMAT) : "—";

                String drives = batch.getRuns().stream()
                        .map(BatchRun::getDriveModel)
                        .filter(Objects::nonNull)
                        .distinct()
                        .collect(Collectors.joining(", "));

                String profiles = batch.getRuns().stream()
                        .map(r -> r.getProfileName() != null ? r.getProfileName() : "—")
                        .distinct()
                        .collect(Collectors.joining(", "));

                // completed of recorded runs when any were skipped
                int recorded = batch.getRuns().size();
                long completed = batch.getCompletedRunCount();
                String runs = completed == recorded ? String.valueOf(recorded) : completed + "/" + recorded;

                String duration = "—";
                Long durationMs = batch.getDurationMs();
                if (durationMs != null) {
                    Duration dur = Duration.ofMillis(durationMs);
                    duration = String.format("%dm %ds", dur.toMinutes(), dur.toSecondsPart());
                }

                model.addRow(new Object[]{benchmarks, dateTime, drives, profiles, runs, duration});
            }
        } catch (Exception e) {
            LOG.log(Level.WARNING, "Failed to load batch history", e);
        }
    }

    private void loadSelectedBatch() {
        Batch batch = getSelectedBatch();
        if (batch == null) return;

        if (Gui.batchPanel != null) {
            Gui.batchPanel.showBatchFromHistory(batch, getSelectedBatchBenchmarks());
            Gui.selectMainTab(org.metricus.jdm.ui.Tabs.TOP_BATCH);
        }
    }
}
