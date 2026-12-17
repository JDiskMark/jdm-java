package org.metricus.jdm.ui;

import java.awt.BorderLayout;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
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

import org.metricus.jdm.model.Benchmark;


/**
 * Bottom tab panel showing saved batch run history.
 * Selecting a row loads the batch results into the Batch top tab.
 */
public class BatchReportsPanel extends JPanel {
    private static final Logger LOG = Logger.getLogger(BatchReportsPanel.class.getName());

    private final JTable historyTable;
    private final List<UUID> batchIds = new ArrayList<>();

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
     * runs remain, or a disabled status line when none do.
     */
    private void installUploadMenu() {
        JPopupMenu menu = new JPopupMenu();
        JMenuItem upload = new JMenuItem("Upload Batch to Community Portal");
        upload.addActionListener(e -> PortalSync.uploadOnDemand(getSelectedBatchBenchmarks()));
        menu.add(upload);

        historyTable.addMouseListener(new MouseAdapter() {
            @Override public void mousePressed(MouseEvent e) { maybeShow(e); }
            @Override public void mouseReleased(MouseEvent e) { maybeShow(e); }

            private void maybeShow(MouseEvent e) {
                if (!e.isPopupTrigger()) return;
                int row = historyTable.rowAtPoint(e.getPoint());
                if (row < 0) return;
                historyTable.setRowSelectionInterval(row, row);
                PortalSync.MenuState state = PortalSync.menuState(getSelectedBatchBenchmarks(), true);
                upload.setText(state.label());
                upload.setEnabled(state.enabled());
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

    /** Repaints sync indicators after an upload status change. */
    public void refreshSyncStatus() {
        historyTable.repaint();
    }

    public void refresh() {
        DefaultTableModel model = (DefaultTableModel) historyTable.getModel();
        model.setRowCount(0);
        batchIds.clear();
        try {
            List<UUID> ids = Benchmark.findDistinctBatchIds();
            for (UUID batchId : ids) {
                List<Benchmark> benchmarks = Benchmark.findByBatchId(batchId);
                if (benchmarks.isEmpty()) continue;

                batchIds.add(batchId);

                String dateTime = benchmarks.getFirst().getStartTimeString();

                String drives = benchmarks.stream()
                        .map(b -> b.getDriveInfo().getDriveModel())
                        .distinct()
                        .collect(Collectors.joining(", "));

                String profiles = benchmarks.stream()
                        .map(b -> b.getConfig().getProfile() != null ? b.getConfig().getProfile().getName() : "—")
                        .distinct()
                        .collect(Collectors.joining(", "));

                int runs = benchmarks.size();

                String duration = "—";
                var first = benchmarks.getFirst().getStartTime();
                var last = benchmarks.getLast().getEndTime();
                if (first != null && last != null) {
                    Duration dur = Duration.between(first, last);
                    duration = String.format("%dm %ds", dur.toMinutes(), dur.toSecondsPart());
                }

                model.addRow(new Object[]{benchmarks, dateTime, drives, profiles, runs, duration});
            }
        } catch (Exception e) {
            LOG.log(Level.WARNING, "Failed to load batch history", e);
        }
    }

    private void loadSelectedBatch() {
        int row = historyTable.getSelectedRow();
        if (row < 0 || row >= batchIds.size()) return;
        UUID batchId = batchIds.get(row);

        if (Gui.batchPanel != null) {
            Gui.batchPanel.showBatchFromHistory(batchId);
            Gui.selectMainTab(org.metricus.jdm.ui.Tabs.TOP_BATCH);
        }
    }
}
