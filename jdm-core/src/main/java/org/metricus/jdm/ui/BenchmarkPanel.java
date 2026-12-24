package org.metricus.jdm.ui;

import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.LinkedList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;
import javax.swing.GroupLayout;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.ListSelectionModel;
import javax.swing.table.DefaultTableModel;
import javax.swing.table.TableColumn;
import javax.swing.table.TableColumnModel;

import org.metricus.jdm.App;
import org.metricus.jdm.model.Benchmark;
import org.metricus.jdm.model.BenchmarkOperation;

/**
 * Benchmarks history table: one row per operation, so a read/write benchmark
 * has two rows. Hand-coded (no longer a NetBeans form, #303).
 */
public class BenchmarkPanel extends JPanel {
    private static final Logger LOG = Logger.getLogger(BenchmarkPanel.class.getName());

    // model column indices
    public static final int ID_COLUMN = 0;
    public static final int SYNC_COLUMN = 1;
    public static final int START_TIME_COLUMN = 9;
    private static final int FIRST_CENTERED_COLUMN = 4;

    private static final String[] COLUMNS = {
        "ID", "Sync", "Drive Model", "Profile", "Type", "Order", "Qty", "Blocks",
        "Thread", "Start Time", "Lat", "IOPS", "BW (MB/s)"
    };

    private final JTable runTable;

    public BenchmarkPanel() {
        Gui.runPanel = this;

        runTable = new JTable(new DefaultTableModel(new Object[][] {}, COLUMNS) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        }) {
            // #43 show the note of the run under the cursor; the sync column keeps its own tooltip
            @Override
            public String getToolTipText(MouseEvent e) {
                int row = rowAtPoint(e.getPoint());
                int col = columnAtPoint(e.getPoint());
                if (row >= 0 && col >= 0 && convertColumnIndexToModel(col) != SYNC_COLUMN
                        && getModel().getValueAt(convertRowIndexToModel(row), SYNC_COLUMN) instanceof Benchmark b
                        && b.getNote() != null) {
                    return Gui.noteTooltip(b.getNote());
                }
                return super.getToolTipText(e);
            }
        };
        runTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        runTable.setToolTipText("Mode: Write* means Write Sync was enabled");

        TableColumnModel cm = runTable.getColumnModel();
        cm.getColumn(0).setPreferredWidth(10);
        TableColumn sync = cm.getColumn(SYNC_COLUMN);
        sync.setPreferredWidth(36);
        sync.setMaxWidth(40);
        sync.setCellRenderer(new SyncStatusRenderer());
        cm.getColumn(2).setPreferredWidth(135);
        cm.getColumn(3).setPreferredWidth(110);
        cm.getColumn(3).setMaxWidth(130);
        cm.getColumn(4).setPreferredWidth(6);
        cm.getColumn(5).setPreferredWidth(30);
        cm.getColumn(6).setPreferredWidth(6);
        cm.getColumn(7).setPreferredWidth(35);
        cm.getColumn(8).setPreferredWidth(45);
        cm.getColumn(8).setMaxWidth(45);
        cm.getColumn(9).setPreferredWidth(80);
        cm.getColumn(10).setPreferredWidth(10);
        cm.getColumn(11).setPreferredWidth(20);
        cm.getColumn(12).setResizable(false);
        cm.getColumn(12).setPreferredWidth(32);
        for (int i = FIRST_CENTERED_COLUMN; i < cm.getColumnCount(); i++) {
            cm.getColumn(i).setCellRenderer(new CenterTableCellRenderer());
        }

        // #73 load new selected operation
        runTable.getSelectionModel().addListSelectionListener(
                new OperationTableSelectionListener(runTable));

        // auto scroll to bottom when a new record is added
        runTable.addComponentListener(new ComponentAdapter() {
            @Override
            public void componentResized(ComponentEvent e) {
                runTable.scrollRectToVisible(
                        runTable.getCellRect(runTable.getRowCount() - 1, 0, true));
            }
        });

        installUploadMenu();

        JScrollPane scrollPane = new JScrollPane(runTable);
        GroupLayout layout = new GroupLayout(this);
        setLayout(layout);
        layout.setHorizontalGroup(layout.createParallelGroup(GroupLayout.Alignment.LEADING)
                .addGroup(layout.createSequentialGroup()
                        .addContainerGap()
                        .addComponent(scrollPane, GroupLayout.DEFAULT_SIZE, 789, Short.MAX_VALUE)
                        .addContainerGap()));
        layout.setVerticalGroup(layout.createParallelGroup(GroupLayout.Alignment.LEADING)
                .addGroup(layout.createSequentialGroup()
                        .addContainerGap()
                        .addComponent(scrollPane, GroupLayout.DEFAULT_SIZE, 118, Short.MAX_VALUE)
                        .addContainerGap()));
    }

    /**
     * Right-click menu for the benchmark under the cursor (#303): upload, shown
     * as a disabled status line when already uploaded or uploading, archive (or
     * unarchive in archive view), note (#43) and delete.
     */
    private void installUploadMenu() {
        JPopupMenu menu = new JPopupMenu();
        JMenuItem upload = new JMenuItem("Upload to Community Portal");
        upload.addActionListener(e -> PortalSync.uploadOnDemand(getSelectedBenchmarks()));
        menu.add(upload);
        menu.addSeparator();
        JMenuItem note = new JMenuItem("Add Note…");
        note.addActionListener(e -> editNoteOfSelected());
        menu.add(note);
        menu.addSeparator();
        JMenuItem archive = new JMenuItem("Archive");
        archive.addActionListener(e -> archiveSelected());
        menu.add(archive);
        menu.addSeparator();
        JMenuItem delete = new JMenuItem("Delete…");
        delete.addActionListener(e -> deleteSelected());
        menu.add(delete);

        runTable.addMouseListener(new MouseAdapter() {
            @Override public void mousePressed(MouseEvent e) { maybeShow(e); }
            @Override public void mouseReleased(MouseEvent e) { maybeShow(e); }

            private void maybeShow(MouseEvent e) {
                if (!e.isPopupTrigger()) return;
                int row = runTable.rowAtPoint(e.getPoint());
                if (row < 0) return;
                runTable.setRowSelectionInterval(row, row);
                PortalSync.MenuState state = PortalSync.menuState(getSelectedBenchmarks(), false);
                upload.setText(state.label());
                upload.setEnabled(state.enabled());
                archive.setText(App.archiveViewActive ? "Unarchive" : "Archive");
                List<Benchmark> selected = getSelectedBenchmarks();
                boolean hasNote = !selected.isEmpty() && selected.getFirst().getNote() != null;
                note.setText(hasNote ? "Edit Note…" : "Add Note…");
                menu.show(runTable, e.getX(), e.getY());
            }
        });
    }

    /** Ids of selected runs that have a database row (never-saved runs have none). */
    private List<UUID> selectedSavedIds() {
        return getSelectedBenchmarks().stream()
                .filter(App::isSavedRun)
                .map(Benchmark::getId)
                .toList();
    }

    private void archiveSelected() {
        List<UUID> ids = selectedSavedIds();
        if (ids.isEmpty()) {
            App.msg("Benchmark was not saved, nothing to archive.");
            return;
        }
        if (App.archiveViewActive) {
            App.unarchiveBenchmarks(ids);
            App.msg("Unarchived " + ids.size() + " benchmark(s).");
        } else {
            App.archiveBenchmarks(ids);
            App.msg("Archived " + ids.size() + " benchmark(s).");
        }
    }

    /** Edits the note of the selected run; saved runs are updated in the database too (#43). */
    private void editNoteOfSelected() {
        List<Benchmark> selected = getSelectedBenchmarks();
        if (selected.isEmpty()) return;
        Benchmark run = selected.getFirst();
        String edited = Gui.showNoteDialog(this, "Benchmark Note", run.getNote());
        if (edited == null) return;
        String note = Benchmark.normalizeNote(edited);
        if (Objects.equals(note, run.getNote())) return;
        if (App.isSavedRun(run)) {
            try {
                Benchmark.saveNote(run.getId(), note);
            } catch (RuntimeException ex) {
                LOG.log(Level.WARNING, "Failed to save benchmark note", ex);
                App.warn("Could not save the benchmark note: " + ex.getMessage());
                return;
            }
        }
        run.setNote(note);
    }

    private void deleteSelected() {
        List<Benchmark> selected = getSelectedBenchmarks();
        List<UUID> ids = selectedSavedIds();
        if (ids.isEmpty()) {
            App.msg("Benchmark was not saved, nothing to delete.");
            return;
        }
        boolean uploaded = selected.stream().anyMatch(b -> b.getUploadedAt() != null);
        String question = "Delete selected benchmark?" + (uploaded
                ? "\nThis removes it from this computer only; the copy on the community portal is kept."
                : "");
        int result = JOptionPane.showConfirmDialog(this, question, "Confirm Delete",
                JOptionPane.YES_NO_OPTION);
        if (result == JOptionPane.YES_OPTION) {
            App.deleteBenchmarks(ids);
            App.msg("Deleted " + ids.size() + " benchmark(s).");
        }
    }

    public void addRun(Benchmark run) {
        DefaultTableModel model = (DefaultTableModel) runTable.getModel();
        for (BenchmarkOperation o : run.getOperations()) {
            model.addRow(new Object[] {
                run.getId(),
                run,
                run.getDriveInfo().getDriveModel(),
                run.getConfig().getProfile(),
                o.getModeDisplay(),
                o.getBlockOrder(),
                o.getNumSamples(),
                o.getBlocksDisplay(),
                o.getNumThreads(),
                o.getStartTimeString(),
                o.getAccTimeDisplay(),
                o.getIopsDisplay(),
                o.getBwAvgDisplay(),
            });
        }
    }

    /** Hides the ID column; safe to call more than once. */
    public void hideFirstColumn() {
        TableColumnModel columnModel = runTable.getColumnModel();
        for (int i = 0; i < columnModel.getColumnCount(); i++) {
            TableColumn column = columnModel.getColumn(i);
            if (column.getModelIndex() == ID_COLUMN) {
                columnModel.removeColumn(column);
                return;
            }
        }
    }

    public void clearTable() {
        ((DefaultTableModel) runTable.getModel()).setRowCount(0);
    }

    public void deselect() {
        runTable.getSelectionModel().clearSelection();
    }

    /** Repaints sync indicators after an upload status change. */
    public void refreshSyncStatus() {
        runTable.repaint();
    }

    /**
     * Selects and scrolls to the last row in the table.
     * Called after a benchmark completes to auto-focus the new record.
     */
    public void selectLastRow() {
        int last = runTable.getRowCount() - 1;
        if (last >= 0) {
            runTable.setRowSelectionInterval(last, last);
            runTable.scrollRectToVisible(runTable.getCellRect(last, 0, true));
        }
    }

    /** Ids of the selected benchmarks; null for runs that were not saved. */
    public List<UUID> getSelectedIds() {
        LinkedList<UUID> ids = new LinkedList<>();
        for (int r : runTable.getSelectedRows()) {
            ids.add((UUID) runTable.getModel().getValueAt(runTable.convertRowIndexToModel(r), ID_COLUMN));
        }
        return ids;
    }

    /** Selected benchmarks, including runs that were not saved to the database. */
    public List<Benchmark> getSelectedBenchmarks() {
        LinkedList<Benchmark> selected = new LinkedList<>();
        for (int r : runTable.getSelectedRows()) {
            Object value = runTable.getModel().getValueAt(runTable.convertRowIndexToModel(r), SYNC_COLUMN);
            if (value instanceof Benchmark b && !selected.contains(b)) {
                selected.add(b);
            }
        }
        return selected;
    }
}
