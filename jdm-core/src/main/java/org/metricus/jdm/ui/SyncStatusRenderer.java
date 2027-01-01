package org.metricus.jdm.ui;

import java.awt.Component;
import java.time.format.DateTimeFormatter;
import java.util.Collection;
import javax.swing.JTable;
import javax.swing.SwingConstants;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.TableColumn;

import org.metricus.jdm.model.Benchmark;
import org.metricus.jdm.util.Portal;

/**
 * Renders portal sync status (#303) for a {@link Benchmark} cell, or for a
 * collection of benchmarks (a batch): synced, partially synced or local only,
 * relative to the active portal host.
 */
public class SyncStatusRenderer extends DefaultTableCellRenderer {

    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private static final int COLUMN_WIDTH = 36;

    /** Installs the renderer on a fixed-width sync column so it never takes space from data columns. */
    public static void configureColumn(TableColumn column) {
        column.setCellRenderer(new SyncStatusRenderer());
        column.setMinWidth(COLUMN_WIDTH);
        column.setPreferredWidth(COLUMN_WIDTH);
        column.setMaxWidth(COLUMN_WIDTH);
        column.setResizable(false);
    }

    public SyncStatusRenderer() {
        setHorizontalAlignment(SwingConstants.CENTER);
    }

    @Override
    public Component getTableCellRendererComponent(JTable table, Object value, boolean isSelected,
            boolean hasFocus, int row, int column) {
        super.getTableCellRendererComponent(table, null, isSelected, hasFocus, row, column);
        String host = Portal.getUploadHost();
        SyncStatusIcon.State state = stateOf(value, host);
        setIcon(state == null ? null : SyncStatusIcon.of(state));
        setText("");
        setToolTipText(state == null ? null : tooltip(value, state, host));
        return this;
    }

    /** Sync state of a benchmark or batch for {@code host}; null when not applicable. */
    static SyncStatusIcon.State stateOf(Object value, String host) {
        if (value instanceof Benchmark b) {
            return b.isUploadedTo(host) ? SyncStatusIcon.State.SYNCED : SyncStatusIcon.State.LOCAL;
        }
        if (value instanceof Collection<?> runs && !runs.isEmpty()) {
            long uploaded = uploadedCount(runs, host);
            if (uploaded == runs.size()) return SyncStatusIcon.State.SYNCED;
            return uploaded == 0 ? SyncStatusIcon.State.LOCAL : SyncStatusIcon.State.PARTIAL;
        }
        return null;
    }

    private static long uploadedCount(Collection<?> runs, String host) {
        return runs.stream().filter(r -> r instanceof Benchmark b && b.isUploadedTo(host)).count();
    }

    private static String tooltip(Object value, SyncStatusIcon.State state, String host) {
        if (value instanceof Benchmark b) {
            if (state == SyncStatusIcon.State.SYNCED) {
                return "Uploaded to " + host + " on " + b.getUploadedAt().format(WHEN);
            }
            if (b.getUploadedAt() != null && b.getUploadHost() != null) {
                return "Uploaded to " + b.getUploadHost() + " only; right-click to upload to " + host;
            }
            return "Local only; right-click to upload to " + host;
        }
        Collection<?> runs = (Collection<?>) value;
        long uploaded = uploadedCount(runs, host);
        return switch (state) {
            case SYNCED -> "All " + runs.size() + " runs uploaded to " + host;
            case PARTIAL -> uploaded + " of " + runs.size() + " runs uploaded to " + host
                    + "; right-click to upload the rest";
            case LOCAL -> "Local only; right-click to upload to " + host;
        };
    }
}
