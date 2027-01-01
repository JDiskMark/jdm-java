package org.metricus.jdm.ui;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Component;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Area;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.Rectangle2D;
import javax.swing.Icon;
import javax.swing.UIManager;

/**
 * Cloud icon for portal sync status (#303), drawn in the component's
 * foreground colour so it follows the theme and table selection.
 */
public final class SyncStatusIcon implements Icon {

    public enum State { SYNCED, PARTIAL, LOCAL }

    public static final SyncStatusIcon SYNCED = new SyncStatusIcon(State.SYNCED);
    public static final SyncStatusIcon PARTIAL = new SyncStatusIcon(State.PARTIAL);
    public static final SyncStatusIcon LOCAL = new SyncStatusIcon(State.LOCAL);

    private static final int WIDTH = 16;
    private static final int HEIGHT = 12;
    // local only is the common case, so it recedes and synced/partial rows stand out
    private static final int LOCAL_ALPHA = 80;
    private static final Area CLOUD = cloud();

    private final State state;

    private SyncStatusIcon(State state) {
        this.state = state;
    }

    public static SyncStatusIcon of(State state) {
        return switch (state) {
            case SYNCED -> SYNCED;
            case PARTIAL -> PARTIAL;
            case LOCAL -> LOCAL;
        };
    }

    public State getState() { return state; }

    private static Area cloud() {
        Area a = new Area(new Ellipse2D.Double(1, 4, 7, 7));
        a.add(new Area(new Ellipse2D.Double(4.5, 1, 7, 7)));
        a.add(new Area(new Ellipse2D.Double(9, 4.5, 6, 6)));
        a.add(new Area(new Rectangle2D.Double(4.5, 6, 7.5, 5)));
        return a;
    }

    @Override
    public void paintIcon(Component c, Graphics g, int x, int y) {
        Graphics2D g2 = (Graphics2D) g.create();
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
            g2.translate(x, y);
            Color fg = c != null ? c.getForeground() : UIManager.getColor("Label.foreground");
            if (fg == null) fg = Color.GRAY;
            g2.setStroke(new BasicStroke(1.2f));
            switch (state) {
                case SYNCED -> {
                    g2.setColor(fg);
                    g2.fill(CLOUD);
                }
                case PARTIAL -> {
                    g2.setColor(fg);
                    g2.draw(CLOUD);
                    Graphics2D half = (Graphics2D) g2.create();
                    half.clip(new Rectangle2D.Double(0, 0, WIDTH / 2.0, HEIGHT));
                    half.fill(CLOUD);
                    half.dispose();
                }
                case LOCAL -> {
                    g2.setColor(new Color(fg.getRed(), fg.getGreen(), fg.getBlue(), LOCAL_ALPHA));
                    g2.draw(CLOUD);
                    g2.draw(new Line2D.Double(2, HEIGHT - 0.5, WIDTH - 2, 0.5));
                }
            }
        } finally {
            g2.dispose();
        }
    }

    @Override
    public int getIconWidth() { return WIDTH; }

    @Override
    public int getIconHeight() { return HEIGHT; }
}
