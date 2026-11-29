package org.metricus.jdm.ui;

import org.metricus.jdm.ui.SelectDriveFrame;
import org.metricus.jdm.ui.BenchmarkPanel;
import org.metricus.jdm.ui.MainFrame;
import org.metricus.jdm.model.Smart;
import org.metricus.jdm.model.Sample;
import org.metricus.jdm.model.SmartSnapshot;
import org.metricus.jdm.model.BenchmarkConfig;
import org.metricus.jdm.model.BenchmarkOperation;
import org.metricus.jdm.model.Benchmark;
import org.metricus.jdm.ui.BatchReportsPanel;
import org.metricus.jdm.ui.BatchPanel;
import org.metricus.jdm.ui.BenchmarkControlPanel;
import org.metricus.jdm.ui.SmartReportsPanel;
import org.metricus.jdm.ui.AdvancedOptionsFrame;
import org.metricus.jdm.ui.SmartPanel;
import org.metricus.jdm.ui.DrivePanel;
import com.formdev.flatlaf.FlatLaf;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Shape;
import java.awt.geom.Rectangle2D;
import java.beans.PropertyChangeEvent;
import java.beans.PropertyChangeListener;
import java.io.File;
import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Path;
import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.logging.Level;
import java.util.logging.Logger;
import javax.swing.JOptionPane;
import javax.swing.JProgressBar;
import javax.swing.SwingWorker.StateValue;
import static javax.swing.SwingWorker.StateValue.DONE;
import static javax.swing.SwingWorker.StateValue.STARTED;
import javax.swing.UIManager;
import javax.swing.UnsupportedLookAndFeelException;
import jdiskmark.App;
import org.metricus.jdm.core.BenchmarkRunner;
import org.metricus.jdm.util.Portal;
import org.metricus.jdm.model.RenderFrequencyMode;
import org.metricus.jdm.os.SmartEscalation;
import org.jfree.chart.ChartMouseEvent;
import org.jfree.chart.ChartMouseListener;
import org.jfree.chart.ChartPanel;
import org.jfree.chart.JFreeChart;
import org.jfree.chart.axis.AxisLocation;
import org.jfree.chart.axis.NumberAxis;
import org.jfree.chart.block.BlockBorder;
import org.jfree.chart.LegendItem;
import org.jfree.chart.LegendItemCollection;
import org.jfree.chart.LegendItemSource;
import org.jfree.chart.title.LegendTitle;
import org.jfree.chart.plot.XYPlot;
import org.jfree.chart.renderer.xy.XYLineAndShapeRenderer;
import org.jfree.chart.renderer.xy.XYDifferenceRenderer;
import org.jfree.chart.title.TextTitle;
import org.jfree.data.xy.XYSeries;
import org.jfree.data.xy.XYSeriesCollection;
import org.jfree.chart.ui.HorizontalAlignment;
import org.jfree.chart.ui.RectangleEdge;
import org.jfree.chart.ui.RectangleInsets;

import org.metricus.jdm.model.Benchmark.IOMode;
import static org.metricus.jdm.model.Benchmark.IOMode.READ;
import static org.metricus.jdm.model.Benchmark.IOMode.WRITE;
import org.metricus.jdm.os.UtilOs;
import org.metricus.jdm.os.UtilsLinux;
import org.metricus.jdm.os.UtilsMac;
import org.metricus.jdm.os.UtilsWin;
import org.metricus.jdm.ui.Tabs;
import org.metricus.jdm.util.LockedTestData;
import org.metricus.jdm.ui.AppIcon;
import org.metricus.jdm.ui.ButtonStyles;
import org.metricus.jdm.ui.Palette;
import org.metricus.jdm.ui.Theme;
import org.metricus.jdm.ui.ThemeDefinition;

/**
 * Store GUI references for easy access
 */
public final class Gui {
    
    // display settings
    public static Theme theme = Theme.DARK;
    public static Palette palette = Palette.BETA_DARK;
    public static boolean showBadges = true;
    public static boolean showMaxMin = false;
    public static boolean showVolatilityBand = false;
    public static boolean showDriveAccess = true;
    public static boolean showSingleOp = false;
    // form components
    public static ChartPanel chartPanel = null;
    public static MainFrame mainFrame = null;
    public static BenchmarkControlPanel controlPanel = null;
    public static SelectDriveFrame selFrame = null;
    public static BenchmarkPanel runPanel = null;
    public static SmartPanel smartPanel = null;
    public static DrivePanel drivePanel = null;
    public static SmartReportsPanel smartReportsPanel = null;
    public static BatchPanel batchPanel = null;
    public static BatchReportsPanel batchReportsPanel = null;
    public static javax.swing.JTabbedPane mainTabPane = null;
    /** The bottom tabbed pane (Benchmarks / Events / All Drives / SMART Reports / Sharing). */
    public static javax.swing.JTabbedPane bottomTabPane = null;
    public static JProgressBar progressBar = null;
    // chart badge strip — declared null until createChartPanel() wires them up
    public static javax.swing.JLabel directIoLabel = null;
    public static javax.swing.JLabel writeSyncLabel = null;
    public static javax.swing.JLabel sectorLabel = null;
    public static javax.swing.JLabel renderModeLabel = null;
    public static javax.swing.JLabel ioEngineLabel = null;
    public static javax.swing.JLabel multiFileLabel = null;
    /** Priority-ordered list used by the single-row truncation listener. */
    private static List<javax.swing.JLabel> chartBadgeList = null;
    /** The badge strip panel — held so setChartBadgesVisible() can show/hide it. */
    private static javax.swing.JPanel chartBadgeTopPanel = null;

    // --- Stale-badge tracking ---
    /** Amber used when a badge value differs from the last-run config. */
    public static Color BADGE_STALE_BG   = new Color(0xC8, 0x78, 0x00); // deep amber
    static Color BADGE_DEFAULT_BG = new Color(40, 40, 40, 180);
    static Color BADGE_DEFAULT_FG = new Color(200, 200, 200);
    /** Foreground to use when a badge is stale (set together with BADGE_STALE_BG). */
    static Color BADGE_STALE_FG   = Color.WHITE;

    // --- Auto-adjusted badge tracking ---
    /** Teal used when the runner changed a setting automatically during a run. */
    static Color BADGE_AUTO_BG = new Color(0x0E, 0x7C, 0x9A);
    static Color BADGE_AUTO_FG = Color.WHITE;
    /** Set when an error or warning is logged during a run; the run then ends on the Events tab. */
    public static volatile boolean eventsNeedAttention = false;
    /** Run whose settings were auto-adjusted; highlights only apply while it is shown. */
    private static Benchmark autoRun = null;
    private static String directIoAutoReason = null;
    private static boolean directIoAutoValue;

    /** Chart subtitle shown when current settings diverge from the displayed benchmark. */
    private static TextTitle modifiedSubtitle = null;
    /** Chart subtitle shown when a READ will need admin rights to clear the disk cache. */
    private static TextTitle cacheDropSubtitle = null;

    // --- Drive-change tracking (EDT only) ---
    /** Chart title of the plotted benchmark; null when nothing is plotted. */
    private static String displayedTitle = null;
    /** True when the selected drive differs from the plotted benchmark's drive. */
    private static boolean driveChanged = false;
    /** Last settings-stale value given to the subtitle, reused on drive-only refreshes. */
    private static boolean settingsStale = false;
    /** Theme/palette title paint, restored when the drive is no longer changed. */
    private static java.awt.Paint titleBasePaint = null;

    private static void runOnEdt(Runnable r) {
        if (javax.swing.SwingUtilities.isEventDispatchThread()) r.run();
        else javax.swing.SwingUtilities.invokeLater(r);
    }

    /**
     * Shows or hides the "⚠ Settings modified" subtitle on the chart. A changed
     * drive also keeps the subtitle visible, with wording that reflects which
     * of the two differ. Safe to call from any thread.
     * @param visible true when any run setting differs from the displayed benchmark
     */
    public static void setChartModifiedIndicator(boolean visible) {
        if (chart == null) return;
        Runnable r = () -> {
            settingsStale = visible;
            String text = null;
            if (visible && driveChanged) {
                text = "⚠  Drive and settings modified — results shown reflect prior run";
            } else if (driveChanged) {
                text = "⚠  Drive changed — results shown are from the previous drive";
            } else if (visible) {
                text = "⚠  Settings modified — results shown reflect prior configuration";
            }
            if (text != null) {
                if (modifiedSubtitle == null) {
                    modifiedSubtitle = new TextTitle(text, new Font("SansSerif", Font.BOLD, 11));
                    modifiedSubtitle.setPosition(RectangleEdge.BOTTOM);
                    modifiedSubtitle.setHorizontalAlignment(HorizontalAlignment.CENTER);
                    modifiedSubtitle.setPadding(new RectangleInsets(0, 0, 4, 0));
                } else {
                    modifiedSubtitle.setText(text);
                }
                // Refresh paint from themed accent — may have changed since creation
                modifiedSubtitle.setPaint(BADGE_STALE_BG);
                // Only add if not already present
                if (!chart.getSubtitles().contains(modifiedSubtitle)) {
                    chart.addSubtitle(modifiedSubtitle);
                }
            } else {
                if (modifiedSubtitle != null) {
                    chart.removeSubtitle(modifiedSubtitle);
                }
            }
        };
        runOnEdt(r);
    }

    /**
     * Returns the cache drop notice for the current settings, or null when
     * Direct IO is on, there is no READ, the app runs as root/admin, or the
     * privileged shell is already authenticated.
     */
    private static String cacheDropNoticeText() {
        if (App.directEnable || !App.hasReadOperation() || App.isRoot || App.isAdmin) return null;
        if (Smart.process != null && Smart.process.isAlive()) return null;
        if (App.isWindows()) {
            if (SmartEscalation.isAgentReady()) return null;
            if (SmartEscalation.isInstalled()) {
                return "Direct IO off — administrator approval (UAC) required to clear the disk cache before READ";
            }
            return "Direct IO off — run as administrator to clear the disk cache automatically before READ";
        }
        if (UtilOs.isFlatpak()) {
            return "Direct IO off — the disk cache must be cleared manually before READ";
        }
        return "Direct IO off — administrator login required to clear the disk cache before READ";
    }

    /** Shows or hides the cache drop notice subtitle. Safe to call from any thread. */
    public static void refreshCacheDropNotice() {
        if (chart == null) return;
        runOnEdt(() -> {
            String text = cacheDropNoticeText();
            if (text == null) {
                if (cacheDropSubtitle != null) chart.removeSubtitle(cacheDropSubtitle);
                return;
            }
            if (cacheDropSubtitle == null) {
                cacheDropSubtitle = new TextTitle(text, new Font("SansSerif", Font.BOLD, 11));
                cacheDropSubtitle.setPosition(RectangleEdge.BOTTOM);
                cacheDropSubtitle.setHorizontalAlignment(HorizontalAlignment.CENTER);
                cacheDropSubtitle.setPadding(new RectangleInsets(0, 0, 4, 0));
            } else {
                cacheDropSubtitle.setText(text);
            }
            cacheDropSubtitle.setPaint(BADGE_AUTO_BG);
            if (!chart.getSubtitles().contains(cacheDropSubtitle)) {
                chart.addSubtitle(cacheDropSubtitle);
            }
        });
    }

    /**
     * Sets the theme/palette paint for the chart title. The stale accent
     * overrides it while the selected drive differs from the plotted run.
     * @param paint title paint for the current theme or palette
     */
    public static void setChartTitleBasePaint(java.awt.Paint paint) {
        titleBasePaint = paint;
        applyTitlePaint();
    }

    private static void applyTitlePaint() {
        if (chart == null) return;
        java.awt.Paint base = (titleBasePaint != null) ? titleBasePaint : foregroundColor;
        chart.getTitle().setPaint(driveChanged ? BADGE_STALE_BG : base);
    }

    private static void setDriveChanged(boolean changed) {
        driveChanged = changed;
        applyTitlePaint();
    }

    /** Drive portion of a chart title ("model - partition"), excluding usage. */
    private static String driveIdentity(String title) {
        if (title == null) return "";
        int i = title.lastIndexOf(": ");
        return (i > 0) ? title.substring(0, i) : title;
    }

    /**
     * Shows the plotted benchmark's drive in the chart title and caches it as
     * the baseline for drive-change detection. Safe to call from any thread.
     * A loaded result is the new baseline, so the plot, title and settings all
     * match it; a drive change is only flagged when the selection changes after.
     * @param benchmark the benchmark now plotted
     */
    public static void setDisplayedBenchmarkTitle(Benchmark benchmark) {
        if (chart == null || benchmark == null) return;
        runOnEdt(() -> {
            displayedTitle = benchmark.getDriveInfoDisplay();
            chart.getTitle().setText(displayedTitle);
            setDriveChanged(false);
        });
    }

    /**
     * Logs a user-initiated load. Not called on chart redraws.
     * @param benchmark the benchmark loaded
     */
    public static void logBenchmarkLoaded(Benchmark benchmark) {
        if (benchmark == null || benchmark.getStartTime() == null) return;
        App.msg("Loaded " + benchmark.getDriveInfo().getDriveModel()
                + " benchmark from " + benchmark.getStartTimeString());
    }
    
    public static void updateProgress() {
        if (progressBar == null) return;
        progressBar.setString(String.valueOf(App.targetBenchmarkTxSizeKb()));
    }

    /**
     * Clears all badge and control-panel highlights at the start of a new run or load.
     * The comparison baseline is App.benchmark.config (set at end of prior run / on load).
     */
    public static void clearAllStaleHighlights() {
        clearBadgeHighlights();
        // queued before the subtitle update so it sees the cleared drive state
        runOnEdt(() -> setDriveChanged(false));
        setChartModifiedIndicator(false);
        if (controlPanel != null) controlPanel.clearRowHighlights();
    }

    /** Resets all badge backgrounds and foregrounds to the default style. */
    public static void clearBadgeHighlights() {
        if (chartBadgeList == null) return;
        ThemeDefinition def = theme.definition();
        for (int i = 0; i < chartBadgeList.size(); i++) {
            javax.swing.JLabel b = chartBadgeList.get(i);
            b.setBackground(BADGE_DEFAULT_BG);
            b.setToolTipText(null);
            if (def.cycleBadgeColors()) {
                b.setForeground(i % 2 == 0 ? def.badgeEvenFg() : def.badgeOddFg());
            } else {
                b.setForeground(BADGE_DEFAULT_FG);
            }
        }
    }

    /** Updates badge colors to match the current window theme. */
    static void updateBadgeThemeColors() {
        ThemeDefinition def = theme.definition();
        BADGE_DEFAULT_BG = def.badgeDefaultBg();
        BADGE_DEFAULT_FG = def.badgeDefaultFg();
        BADGE_STALE_BG   = def.badgeStaleBg();
        BADGE_STALE_FG   = def.badgeStaleFg();
        BADGE_AUTO_BG    = def.badgeAutoBg();
        BADGE_AUTO_FG    = def.badgeAutoFg();
        applyTitlePaint();

        if (chartBadgeList != null) {
            javax.swing.border.Border sharedBorder = null;
            if (!def.cycleBadgeBorderColors() && !def.useGeneratedBadgeBorderWhenUnset()) {
                Color borderColor = def.badgeBorderColor();
                sharedBorder = (borderColor != null)
                        ? javax.swing.BorderFactory.createCompoundBorder(
                                javax.swing.BorderFactory.createLineBorder(borderColor, 1),
                                javax.swing.BorderFactory.createEmptyBorder(2, 5, 2, 5))
                        : javax.swing.BorderFactory.createEmptyBorder(2, 6, 2, 6);
            }

            for (int i = 0; i < chartBadgeList.size(); i++) {
                javax.swing.JLabel b = chartBadgeList.get(i);
                b.setBackground(BADGE_DEFAULT_BG);
                Color fg;
                if (def.cycleBadgeColors()) {
                    fg = (i % 2 == 0) ? def.badgeEvenFg() : def.badgeOddFg();
                } else {
                    fg = BADGE_DEFAULT_FG;
                }
                b.setForeground(fg);

                if (sharedBorder != null) {
                    b.setBorder(sharedBorder);
                } else {
                    Color borderColor = resolveBadgeBorderColor(def, i, fg);
                    javax.swing.border.Border badgeBorder = (borderColor != null)
                            ? javax.swing.BorderFactory.createCompoundBorder(
                                    javax.swing.BorderFactory.createLineBorder(borderColor, 1),
                                    javax.swing.BorderFactory.createEmptyBorder(2, 5, 2, 5))
                            : javax.swing.BorderFactory.createEmptyBorder(2, 6, 2, 6);
                    b.setBorder(badgeBorder);
                }
            }
        }
        applyBadgeHighlights();
        if (controlPanel != null) controlPanel.showSettingsDrift();
        if (modifiedSubtitle != null && chart != null
                && chart.getSubtitles().contains(modifiedSubtitle)) {
            modifiedSubtitle.setPaint(BADGE_STALE_BG);
        }
    }

    /** Returns the effective badge border color for one badge index. */
    private static Color resolveBadgeBorderColor(ThemeDefinition def, int index, Color fg) {
        Color border = def.cycleBadgeBorderColors()
                ? (index % 2 == 0 ? def.badgeEvenBorderColor() : def.badgeOddBorderColor())
                : def.badgeBorderColor();
        if (border != null) return border;
        if (def.cycleBadgeBorderColors() && def.badgeBorderColor() != null) {
            return def.badgeBorderColor();
        }
        if (!def.useGeneratedBadgeBorderWhenUnset()) return null;
        return generateRecommendedBadgeBorder(fg);
    }

    /**
     * Experimental border recommendation: derive a slightly darker, less saturated
     * version of the text color for better edge separation without stealing focus.
     */
    static Color generateRecommendedBadgeBorder(Color textColor) {
        if (textColor == null) return null;
        float[] hsb = Color.RGBtoHSB(textColor.getRed(), textColor.getGreen(), textColor.getBlue(), null);
        float sat = clamp01(hsb[1] * 0.85f);
        float bri = clamp01(hsb[2] * 0.72f);
        int rgb = Color.HSBtoRGB(hsb[0], sat, bri);
        Color c = new Color(rgb);
        return new Color(c.getRed(), c.getGreen(), c.getBlue(), Math.min(255, textColor.getAlpha()));
    }

    private static float clamp01(float v) {
        return Math.max(0f, Math.min(1f, v));
    }
    // lazy-init singleton — created on first access after the LAF is applied
    private static AdvancedOptionsFrame advancedFrame = null;

    /**
     * Returns the Advanced Options dialog, creating it on the first call.
     * The singleton is initialised lazily so the Look-and-Feel is fully applied
     * before any Swing components are constructed.
     * @return reference to the Advanced Options Frame
     */
    public static AdvancedOptionsFrame getAdvancedFrame() {
        if (advancedFrame == null) {
            advancedFrame = new AdvancedOptionsFrame();
        }
        return advancedFrame;
    }

    // last SMART data captured via runSmart() — used by Save Snapshot button
    public static Smart lastSmartData = null;
    public static String lastSmartDeviceName = null;
    /**
     * {@code true} while the SMART tab is displaying a stored {@link SmartSnapshot}
     * rather than freshly fetched live data.  Cleared when {@link #runSmart()}
     * starts a new live query; set by {@link #loadSnapshot(SmartSnapshot)}.
     */
    public static boolean viewingSnapshot = false;
    // graph component
    public static JFreeChart chart;
    public static NumberAxis msAxis, bwAxis, sampleAxis;
    public static XYSeries wSeries, wAvgSeries, wMaxSeries, wMinSeries, wDrvAccess;
    public static XYSeries rSeries, rAvgSeries, rMaxSeries, rMinSeries, rDrvAccess;
    public static XYSeries wUpperBand, wLowerBand, rUpperBand, rLowerBand;
    public static XYLineAndShapeRenderer bwRenderer;
    public static XYLineAndShapeRenderer msRenderer;
    public static XYDifferenceRenderer wBandRenderer;
    public static XYDifferenceRenderer rBandRenderer;
    public static LegendTitle writeLegend;
    public static LegendTitle readLegend;
    public static LegendTitle combinedLegend;
    static Color foregroundColor;

    /**
     * Removes UIManager overrides set by custom theme LAF configurations.
     * Called before each LAF installation so the new LAF's own defaults take over.
     */
    private static void clearThemeOverrides() {
        FlatLaf.setGlobalExtraDefaults(null);
        UIManager.put("Table.selectionBackground",  null);
        UIManager.put("Table.selectionForeground",  null);
        UIManager.put("List.selectionBackground",   null);
        UIManager.put("List.selectionForeground",   null);
        UIManager.put("Tree.selectionBackground",   null);
        UIManager.put("Tree.selectionForeground",   null);
        UIManager.put("TabbedPane.selectedBackground",     null);
        UIManager.put("TabbedPane.selectedForeground",     null);
        UIManager.put("TabbedPane.underlineColor",         null);
        UIManager.put("TabbedPane.inactiveUnderlineColor", null);
        UIManager.put("TabbedPane.focusColor",             null);
        UIManager.put("TabbedPane.hoverColor",             null);
        UIManager.put("TabbedPane.hoverForeground",        null);
        UIManager.put("ScrollBar.thumb",            null);
        UIManager.put("ScrollBar.thumbHover",       null);
        UIManager.put("ScrollBar.thumbPressed",     null);
        UIManager.put("TitlePane.foreground",       null);
        UIManager.put("Button.default.background",  null);
        UIManager.put("Button.default.foreground",  null);
    }

    /**
     * Forces every open window to re-read the current UIManager defaults.
     * <p>
     * {@code FlatLaf.updateUI()} alone does not always propagate themed
     * overrides (e.g.&nbsp;{@code Table.selectionBackground}) to components
     * whose colors were explicitly set by a previous theme's
     * {@code updateUI()} pass.  Walking all {@link java.awt.Window}s with
     * {@code updateComponentTreeUI()} ensures every component picks up
     * the new UIManager values.
     * </p>
     */
    private static void refreshAllWindows() {
        for (java.awt.Window w : java.awt.Window.getWindows()) {
            javax.swing.SwingUtilities.updateComponentTreeUI(w);
        }
    }

    /**
     * Installs the FlatLaf look-and-feel described by the given definition.
     * Called at startup and by {@link #applyTheme(Theme)} on theme switch.
     */
    public static void configureLaf(ThemeDefinition def) {
        try {
            clearThemeOverrides();
            java.util.Map<String, String> extras = def.flatLafExtras();
            FlatLaf.setGlobalExtraDefaults(extras);
            UIManager.setLookAndFeel(def.lafClassName());
            java.util.Map<String, Object> overrides = def.uiManagerOverrides();
            if (overrides != null) {
                overrides.forEach(UIManager::put);
            }
            if (!App.isMacOs()) {
                javax.swing.JFrame.setDefaultLookAndFeelDecorated(true);
                javax.swing.JDialog.setDefaultLookAndFeelDecorated(true);
            }
        } catch (ClassNotFoundException | InstantiationException
                | IllegalAccessException | UnsupportedLookAndFeelException e) {
            try {
                UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
            } catch (ClassNotFoundException | InstantiationException
                    | IllegalAccessException | javax.swing.UnsupportedLookAndFeelException ex) {
                java.util.logging.Logger.getLogger(MainFrame.class.getName())
                        .log(java.util.logging.Level.SEVERE, null, ex);
            }
        }
    }

    /**
     * Switches to a theme at runtime: installs LAF, refreshes all windows,
     * updates chart style, title bar, progress bar, and linked chart palette.
     */
    public static void applyTheme(Theme t) {
        ThemeDefinition def = t.definition();
        configureLaf(def);
        FlatLaf.updateUI();
        refreshAllWindows();
        updateChartPanelStyle();
        if (mainFrame != null) {
            mainFrame.getRootPane().putClientProperty(
                "JRootPane.titleBarForeground", def.titleBarForeground());
        }
        Color pbFg = def.progressBarForeground();
        if (progressBar != null) {
            progressBar.setForeground(pbFg != null
                    ? pbFg
                    : UIManager.getColor("ProgressBar.foreground"));
        }
        if (t.hasLinkedPalette() && chart != null) {
            t.applyLinkedPalette();
        } else if (chart != null) {
            palette.apply();
        }
        if (mainFrame != null) {
            mainFrame.getGraphPaletteMenu().setAllItemsEnabled(!t.hasLinkedPalette());
        }
        applyStartButtonStyle(t);
        applyCancelButtonStyle(t);
        applyIconToWindow(t);
        if (batchPanel != null) batchPanel.refreshChartTheme();
    }

    /**
     * Applies the Start button style for the given theme.
     * Themes can override {@link ThemeDefinition#startButtonStyle()} to supply
     * their own accent; the default falls back to GitHub green.
     */
    public static void applyStartButtonStyle(Theme t) {
        if (controlPanel == null) return;
        String style = t.definition().startButtonStyle();
        if (style == null) style = ButtonStyles.DEFAULT_START;
        controlPanel.startButton.putClientProperty("FlatLaf.style", style);
        if (smartPanel != null) {
            smartPanel.runButton.putClientProperty("FlatLaf.style", style.replace("font: bold ", "font: "));
        }
        if (batchPanel != null) {
            batchPanel.applyStartButtonStyle(style);
        }
    }

    /**
     * Loads and applies the branding icon to the main window, tinting it for
     * the given theme when the theme provides icon tint colors.
     */
    private static void applyIconToWindow(Theme t) {
        if (mainFrame == null) return;
        java.awt.Color primary   = t.definition().iconPrimaryTint();
        java.awt.Color secondary = t.definition().iconSecondaryTint();
        java.util.List<java.awt.Image> icons =
                (primary != null && secondary != null)
                ? AppIcon.active.loadAllTinted(primary, secondary)
                : AppIcon.active.loadAll();
        if (!icons.isEmpty()) {
            mainFrame.setIconImages(icons);
        }
    }

    /**
     * Applies the Cancel button style for the given theme.
     * Themes can override {@link ThemeDefinition#cancelButtonStyle()} to supply
     * a theme-coherent "stop" colour; the default falls back to amber.
     */
    public static void applyCancelButtonStyle(Theme t) {
        String style = t.definition().cancelButtonStyle();
        if (style == null) style = ButtonStyles.CANCEL;
        if (controlPanel != null && "Cancel".equals(controlPanel.startButton.getText())) {
            controlPanel.startButton.putClientProperty("FlatLaf.style", style);
        }
        if (batchPanel != null) {
            batchPanel.applyCancelButtonStyle(style);
        }
    }



    /**
     * Handles progress and state updates from the SwingWorker 
     * and updates the progress bar accordingly.
     */
    public static class WorkerProgressListener implements PropertyChangeListener {
        @Override
        public void propertyChange(PropertyChangeEvent event) {
            long targetSize = App.targetBenchmarkTxSizeKb();
            
            switch (event.getPropertyName()) {
                case "progress" -> {
                    int value = (Integer) event.getNewValue();
                    long kbProcessed = value * targetSize / 100;
                    String progressText = String.format("%d / %d", kbProcessed, targetSize);
                    progressBar.setValue(value);
                    progressBar.setString(progressText);
                }
                case "state" -> {
                    String targetTxSize = String.valueOf(App.targetBenchmarkTxSizeKb());
                    switch ((StateValue)event.getNewValue()) {
                        case STARTED -> Gui.progressBar.setString("0 / " + targetTxSize);
                        case DONE -> { 
                            progressBar.setString(targetTxSize);
                            progressBar.setValue(100);
                        }
                    } // end inner switch
                }
            }
        }
    }
    
    public static void resetProgressBar() {
        progressBar.setString(String.valueOf(App.targetBenchmarkTxSizeKb()));
        progressBar.setValue(0);
    }
    
    public static void init() {
        theme.configureLaf();
        
        mainFrame = new MainFrame();

        // Embed the menu bar into the FlatLaf custom title bar (VS Code style) on
        // non-macOS only. On macOS the menu bar lives in the native system menu bar
        // at the top of the screen; embedding it here would conflict.
        if (!App.isMacOs()) {
            mainFrame.getRootPane().putClientProperty(
                    com.formdev.flatlaf.FlatClientProperties.MENU_BAR_EMBEDDED, true);
        }

        // Apply branding icon to the window title bar and taskbar, tinted for the
        // current theme if the theme supplies tint colors.
        applyIconToWindow(theme);

        if (runPanel != null) {
            runPanel.hideFirstColumn();
        }
        selFrame = new SelectDriveFrame();

        // Establish chart base style for the current LAF *before* loading the saved palette.
        // Without this, any palette applied in loadPropertiesConfig() (e.g. Old Glory
        // in Dark mode) would run against an uninitialized chart outer background and
        // a null foregroundColor, producing invisible or clashing colors on startup.
        updateChartPanelStyle();

        // Themes with hard-linked chart palettes apply their own chart
        // colors first; loadPropertiesConfig() will skip palette.apply()
        // for these themes (see GraphPaletteMenu.syncFromModel()).
        theme.applyLinkedPalette();

        mainFrame.loadPropertiesConfig();
        if (theme.hasLinkedPalette()) {
            mainFrame.getGraphPaletteMenu().setAllItemsEnabled(false);
        }

        // Theme-specific title bar text (FlatLaf client property).
        Color titleFg = theme.definition().titleBarForeground();
        if (titleFg != null) {
            mainFrame.getRootPane().putClientProperty(
                "JRootPane.titleBarForeground", titleFg);
        }
        mainFrame.setLocationRelativeTo(null);
        progressBar = mainFrame.getProgressBar();
        // Apply theme-specific progress bar color directly on startup.
        Color pbFg = theme.definition().progressBarForeground();
        if (progressBar != null && pbFg != null) {
            progressBar.setForeground(pbFg);
        }
        // Seed the progress bar string with the initial target KB total.
        updateProgress();
        // Apply the saved theme's Start button colour now that the control
        // panel exists. Without this, the button always opens GitHub-green
        // because BenchmarkControlPanel seeds DEFAULT_START in its constructor.
        applyStartButtonStyle(theme);
        applyCancelButtonStyle(theme);

        // On macOS, replace the default system-provided About dialog (which shows
        // the Java runtime info) with our own branded dialog.
        if (App.isMacOs() && java.awt.Desktop.isDesktopSupported()) {
            var desktop = java.awt.Desktop.getDesktop();
            if (desktop.isSupported(java.awt.Desktop.Action.APP_ABOUT)) {
                desktop.setAboutHandler(e ->
                        javax.swing.SwingUtilities.invokeLater(Gui::showAboutDialog));
            }
        }
    }

    /**
     * Shows the JDiskMark About dialog.
     * Called from the Help menu on all platforms, and from the macOS
     * system menu bar About handler registered in {@link #init()}.
     */
    public static void showAboutDialog() {
        ThemeDefinition def = theme.definition();
        java.awt.Color primary   = def.iconPrimaryTint();
        java.awt.Color secondary = def.iconSecondaryTint();
        javax.swing.ImageIcon icon = (primary != null && secondary != null && def.tintAboutIcon())
                ? AppIcon.active.loadSizeTinted(128, primary, secondary)
                : AppIcon.active.loadSize(128);

        // Build an HTML panel so the website URL is a clickable hyperlink.
        String url = "https://www.jdiskmark.net";
        boolean hasSystemId = App.systemId != null && !App.systemId.isBlank();
        String systemIdDisplay = hasSystemId ? App.systemId : "(unavailable)";
        String html = "<html><body style='font-family:sans-serif;font-size:11px'>"
                + "<b>" + App.APP_NAME + " " + App.VERSION + "</b><br>"
                + "JVM: " + App.jdk + "<br>"
                + "OS:&nbsp; " + UtilOs.formatOsDisplay(App.os, App.osLabel) + "<br>"
                + "System ID: "
                + (hasSystemId
                        ? "<a href='#select-system-id' style='text-decoration:none'><code>" + systemIdDisplay + "</code></a>"
                              + " <a href='#copy-system-id' style='text-decoration:none'>\u29C9</a>"
                        : "<code>" + systemIdDisplay + "</code>")
                + "<br><br>"
                + "<span style='color:gray;font-size:10px'>"
                + "FlatLaf " + App.buildProp("lib.flatlaf")
                + " &middot; JFreeChart " + App.buildProp("lib.jfreechart")
                + " &middot; Hibernate " + App.buildProp("lib.hibernate") + "<br>"
                + "Derby " + App.buildProp("lib.derby")
                + " &middot; Picocli " + App.buildProp("lib.picocli")
                + " &middot; smartctl " + App.buildProp("lib.smartctl")
                + "</span><br><br>"
                + "<a href='" + url + "'>" + url + "</a>"
                + "</body></html>";

        javax.swing.JEditorPane msgPane = new javax.swing.JEditorPane("text/html", html);
        msgPane.setEditable(false);
        msgPane.setOpaque(false);
        msgPane.setCursor(java.awt.Cursor.getDefaultCursor());
        msgPane.setCaret(new javax.swing.text.DefaultCaret() {
            @Override public void paint(java.awt.Graphics g) { }
            @Override public boolean isVisible() { return false; }
            @Override public boolean isSelectionVisible() { return true; }
        });
        msgPane.addHyperlinkListener(e -> {
            if (e.getEventType() == javax.swing.event.HyperlinkEvent.EventType.ENTERED) {
                if ("#copy-system-id".equals(e.getDescription())) {
                    msgPane.setToolTipText("Copy System ID to clipboard");
                } else if ("#select-system-id".equals(e.getDescription())) {
                    msgPane.setToolTipText("Click to select System ID");
                }
            } else if (e.getEventType() == javax.swing.event.HyperlinkEvent.EventType.EXITED) {
                msgPane.setToolTipText(null);
            } else if (e.getEventType() == javax.swing.event.HyperlinkEvent.EventType.ACTIVATED) {
                if ("#copy-system-id".equals(e.getDescription())) {
                    var clipboard = java.awt.Toolkit.getDefaultToolkit().getSystemClipboard();
                    clipboard.setContents(new java.awt.datatransfer.StringSelection(App.systemId), null);
                    showCopiedToast(msgPane);
                } else if ("#select-system-id".equals(e.getDescription())) {
                    javax.swing.text.Element el = e.getSourceElement();
                    if (el != null) {
                        msgPane.select(el.getStartOffset(), el.getEndOffset());
                    }
                } else {
                    try {
                        java.awt.Desktop.getDesktop().browse(new java.net.URI(url));
                    } catch (IOException | URISyntaxException | RuntimeException ex) {
                        App.msg("Could not open browser: " + ex.getMessage());
                    }
                }
            }
        });

        javax.swing.JOptionPane.showMessageDialog(
                mainFrame, msgPane, "About " + App.APP_NAME,
                javax.swing.JOptionPane.PLAIN_MESSAGE, icon);
    }

    /**
     * Shows a brief "Copied!" toast near the given component, auto-dismissing
     * after 1.5 seconds.
     */
    public static void showCopiedToast(java.awt.Component relativeTo) {
        java.awt.Window ancestor = javax.swing.SwingUtilities.getWindowAncestor(relativeTo);
        javax.swing.JWindow toast = new javax.swing.JWindow(ancestor);
        javax.swing.JLabel label = new javax.swing.JLabel(" \u2713 System ID copied to clipboard ",
                javax.swing.SwingConstants.CENTER);
        label.setOpaque(true);
        label.setBackground(new Color(60, 60, 60));
        label.setForeground(Color.WHITE);
        label.setFont(label.getFont().deriveFont(Font.PLAIN, 11f));
        label.setBorder(javax.swing.BorderFactory.createCompoundBorder(
                javax.swing.BorderFactory.createLineBorder(new Color(80, 80, 80)),
                javax.swing.BorderFactory.createEmptyBorder(4, 8, 4, 8)));
        toast.add(label);
        toast.pack();

        try {
            java.awt.Point loc = relativeTo.getLocationOnScreen();
            toast.setLocation(loc.x + relativeTo.getWidth() / 2 - toast.getWidth() / 2,
                    loc.y + relativeTo.getHeight() + 4);
        } catch (java.awt.IllegalComponentStateException ex) {
            toast.setLocationRelativeTo(ancestor);
        }
        toast.setVisible(true);

        javax.swing.Timer timer = new javax.swing.Timer(1500, _ -> toast.dispose());
        timer.setRepeats(false);
        timer.start();
    }
    /**
     * #117 Shows the one-time first-run consent dialog for portal sharing.
     * Fires when {@link App#portalConsentAsked} is {@code false}. After the user
     * responds the flag is set to {@code true} and persisted so the dialog
     * never appears again.
     */
    public static void promptFirstRunPortalConsent() {
        String message = "<html><body style='width:380px'>"
                + "<b>Help us make smarter hardware decisions!</b><br><br>"
                + "Sharing benchmark results with our community portal (jdiskmark.net) "
                + "will help us measure real-world storage performance and identify "
                + "reliability trends across drives and platforms.<br><br>"
                + "What's shared:"
                + "<ul>"
                + "<li>Performance metrics (speeds, IOPS, latency) and hardware context (CPU, drive, OS).</li>"
                + "<li>An anonymous device fingerprint — no name or account required.</li>"
                + "</ul>"
                + "<i>You can change this at any time via the Sharing tab.</i>"
                + "</body></html>";
        int choice = javax.swing.JOptionPane.showConfirmDialog(
                mainFrame,
                new javax.swing.JLabel(message),
                "Share Benchmark Results?",
                javax.swing.JOptionPane.YES_NO_OPTION,
                javax.swing.JOptionPane.QUESTION_MESSAGE);
        App.portalConsentAsked = true; // mark as answered regardless of choice
        if (choice == javax.swing.JOptionPane.YES_OPTION) {
            App.sharePortal = true;
            App.msg("Portal upload enabled — thank you for sharing!");
        } else {
            App.sharePortal = false;
            App.msg("Portal upload declined. You can enable it later via the Sharing tab.");
        }
        App.saveConfig(); // persist consent flag and choice immediately
        if (mainFrame != null) {
            mainFrame.loadPropertiesConfig();
        }
    }

    /**
     * Offers a one-click prompt to re-enable portal upload when it was active
     * in the previous session. Called after the main window is visible so the
     * dialog has a proper parent.
     */
    public static void promptResumePortalUpload() {
        int choice = javax.swing.JOptionPane.showConfirmDialog(
                mainFrame,
                "Portal upload was enabled in your last session.\nResume uploading benchmarks to "
                        + Portal.getUploadUrl() + "?",
                "Resume Portal Upload?",
                javax.swing.JOptionPane.YES_NO_OPTION,
                javax.swing.JOptionPane.QUESTION_MESSAGE);
        if (choice == javax.swing.JOptionPane.YES_OPTION) {
            App.sharePortal = true;
            App.msg("Portal upload resumed.");
        } else {
            App.sharePortal = false;
            App.sharePortalPreviouslyEnabled = false;
            App.msg("Portal upload not resumed.");
            App.saveConfig();
        }
        if (mainFrame != null) {
            mainFrame.loadPropertiesConfig();
        }
    }

    public static void updateChartPanelStyle() {
        // correct the parenthesis from being below vertical centering
        chart.getTitle().setFont(new Font("Verdana", Font.BOLD, 17));
        
        foregroundColor = UIManager.getColor("Label.foreground");
        if (foregroundColor == null) foregroundColor = Color.LIGHT_GRAY;
        
        setChartTitleBasePaint(foregroundColor);
        Color bgColor = UIManager.getColor("Panel.background");
        chart.setBackgroundPaint(bgColor);
        
        // Style the Axis (Labels and Tick Marks)
        
        // Bandwidth Axis (Left)
        bwAxis.setLabelPaint(foregroundColor);
        bwAxis.setTickLabelPaint(foregroundColor);
        bwAxis.setTickMarkPaint(foregroundColor);
        // Latency Axis (Right)
        msAxis.setLabelPaint(foregroundColor);
        msAxis.setTickLabelPaint(foregroundColor);
        msAxis.setTickMarkPaint(foregroundColor);
        // Sample Axis (Bottom)
        sampleAxis.setLabelPaint(foregroundColor);
        sampleAxis.setTickLabelPaint(foregroundColor);
        sampleAxis.setTickMarkPaint(foregroundColor);

        // Style all legend variants (combined single-row + split Write/Read rows)
        Color panelBg = UIManager.getColor("Panel.background");
        Color legendBg = (panelBg != null)
                ? new Color(panelBg.getRed(), panelBg.getGreen(), panelBg.getBlue(), 200)
                : null;
        BlockBorder legendBorder = new BlockBorder(new Color(80, 80, 80));
        for (LegendTitle leg : new LegendTitle[]{combinedLegend, writeLegend, readLegend}) {
            if (leg == null) continue;
            leg.setItemPaint(foregroundColor);
            if (legendBg != null) leg.setBackgroundPaint(legendBg);
            leg.setFrame(legendBorder);
        }
        updateBadgeThemeColors();
    }
    
    public static javax.swing.JPanel createChartPanel() {
        
        wSeries = new XYSeries("Write Sample");
        wAvgSeries = new XYSeries("Write Trend");
        wMaxSeries = new XYSeries("Write Max");
        wMinSeries = new XYSeries("Write Min");
        wDrvAccess = new XYSeries("Write Latency");
        
        rSeries = new XYSeries("Read Sample");
        rAvgSeries = new XYSeries("Read Trend");
        rMaxSeries = new XYSeries("Read Max");
        rMinSeries = new XYSeries("Read Min");
        rDrvAccess = new XYSeries("Read Latency");
        
        wUpperBand = new XYSeries("Write Upper Band");
        wLowerBand = new XYSeries("Write Lower Band");
        rUpperBand = new XYSeries("Read Upper Band");
        rLowerBand = new XYSeries("Read Lower Band");
        
        // primary dataset mapped against the bw axis
        XYSeriesCollection bwDataset = new XYSeriesCollection();
        bwDataset.addSeries(wSeries);
        bwDataset.addSeries(wAvgSeries);
        bwDataset.addSeries(wMaxSeries);
        bwDataset.addSeries(wMinSeries);
        bwDataset.addSeries(rSeries);
        bwDataset.addSeries(rAvgSeries);
        bwDataset.addSeries(rMaxSeries);
        bwDataset.addSeries(rMinSeries);
        
        // secondary dataset mapped against ns to show disk access time
        XYSeriesCollection msDataset = new XYSeriesCollection();
        msDataset.addSeries(wDrvAccess);
        msDataset.addSeries(rDrvAccess);
        
        // volatility band datasets (separate for write and read)
        XYSeriesCollection wBandDataset = new XYSeriesCollection();
        wBandDataset.addSeries(wUpperBand);
        wBandDataset.addSeries(wLowerBand);
        XYSeriesCollection rBandDataset = new XYSeriesCollection();
        rBandDataset.addSeries(rUpperBand);
        rBandDataset.addSeries(rLowerBand);
        
        // setup plot
        XYPlot plot = new XYPlot();
        plot.setBackgroundPaint(Color.DARK_GRAY.darker());
        plot.setOutlinePaint(Color.WHITE);
        plot.setDataset(0, bwDataset);
        plot.setDataset(1, msDataset);
        plot.setDataset(2, wBandDataset);
        plot.setDataset(3, rBandDataset);
        
        //customize the plot with renderers and axis
        bwRenderer = new XYLineAndShapeRenderer(true, false);
        bwRenderer.setDrawSeriesLineAsPath(true);
        msRenderer = new XYLineAndShapeRenderer(true, false);
        
        // disable lines and enable shapes
        msRenderer.setSeriesLinesVisible(0, false);
        msRenderer.setSeriesLinesVisible(1, false);
        Shape s0 = new Rectangle2D.Double(-2.0, -2.0, 4.0, 4.0);
        Shape s1 = new Rectangle2D.Double(-2.0, -2.0, 4.0, 4.0);
        msRenderer.setSeriesShape(0, s0);
        msRenderer.setSeriesShape(1, s1);
        msRenderer.setSeriesShapesVisible(0, true);
        msRenderer.setSeriesShapesVisible(1, true);
        
        // link renderers to the plot
        plot.setRenderer(0, bwRenderer);
        plot.setRenderer(1, msRenderer);
        
        // volatility band renderers (translucent filled regions)
        wBandRenderer = new XYDifferenceRenderer(new Color(200, 200, 200, 50),
                new Color(200, 200, 200, 50), false);
        wBandRenderer.setSeriesPaint(0, new Color(200, 200, 200, 0));
        wBandRenderer.setSeriesPaint(1, new Color(200, 200, 200, 0));
        wBandRenderer.setSeriesStroke(0, new java.awt.BasicStroke(0.5f));
        wBandRenderer.setSeriesStroke(1, new java.awt.BasicStroke(0.5f));
        wBandRenderer.setSeriesVisibleInLegend(0, false);
        wBandRenderer.setSeriesVisibleInLegend(1, false);
        rBandRenderer = new XYDifferenceRenderer(new Color(200, 200, 200, 50),
                new Color(200, 200, 200, 50), false);
        rBandRenderer.setSeriesPaint(0, new Color(200, 200, 200, 0));
        rBandRenderer.setSeriesPaint(1, new Color(200, 200, 200, 0));
        rBandRenderer.setSeriesStroke(0, new java.awt.BasicStroke(0.5f));
        rBandRenderer.setSeriesStroke(1, new java.awt.BasicStroke(0.5f));
        rBandRenderer.setSeriesVisibleInLegend(0, false);
        rBandRenderer.setSeriesVisibleInLegend(1, false);
        plot.setRenderer(2, wBandRenderer);
        plot.setRenderer(3, rBandRenderer);
        
        // y axis on the left
        bwAxis = new NumberAxis("Bandwidth (MB/s)");
        bwAxis.setAutoRangeIncludesZero(false);
        
        // y axis on the right
        msAxis = new NumberAxis("Latency (ms)");
        msAxis.setAutoRange(true);
        msAxis.setAutoRangeIncludesZero(false);
        
        // x axis on the bottom
        sampleAxis = new NumberAxis();
        sampleAxis.setNumberFormatOverride(NumberFormat.getNumberInstance());
        sampleAxis.setAutoRangeIncludesZero(false);
        
        // link the axis to the plot
        plot.setRangeAxis(0, bwAxis);
        plot.setRangeAxis(1, msAxis);
        plot.setDomainAxis(sampleAxis);
        
        // configure the locations
        plot.setDomainAxisLocation(AxisLocation.BOTTOM_OR_RIGHT);
        plot.setRangeAxisLocation(0, AxisLocation.TOP_OR_LEFT);
        plot.setRangeAxisLocation(1, AxisLocation.BOTTOM_OR_RIGHT);
        
        // add gap between the plot area and axis so they are detached
        plot.setAxisOffset(new RectangleInsets(3, 3, 3, 3));
        
        // Map the data to the appropriate axis
        plot.mapDatasetToRangeAxis(0, 0);
        plot.mapDatasetToRangeAxis(1, 1);
        plot.mapDatasetToRangeAxis(2, 0);
        plot.mapDatasetToRangeAxis(3, 0);
        
        chart = new JFreeChart("", null , plot, false);

        // Build a two-row legend: Write items on one line, Read items below.
        // Each LegendTitle uses a filtered LegendItemSource that picks items
        // whose series key starts with "Write" or "Read" respectively.
        LegendItemSource writeSource = () -> {
            LegendItemCollection col = new LegendItemCollection();
            for (int ds = 0; ds < plot.getDatasetCount(); ds++) {
                var r = plot.getRenderer(ds);
                if (r == null) continue;
                var items = r.getLegendItems();
                for (int i = 0; i < items.getItemCount(); i++) {
                    LegendItem it = items.get(i);
                    if (it.getLabel().startsWith("Write")) col.add(it);
                }
            }
            return col;
        };
        LegendItemSource readSource = () -> {
            LegendItemCollection col = new LegendItemCollection();
            for (int ds = 0; ds < plot.getDatasetCount(); ds++) {
                var r = plot.getRenderer(ds);
                if (r == null) continue;
                var items = r.getLegendItems();
                for (int i = 0; i < items.getItemCount(); i++) {
                    LegendItem it = items.get(i);
                    if (it.getLabel().startsWith("Read")) col.add(it);
                }
            }
            return col;
        };
        combinedLegend = new LegendTitle(plot);
        combinedLegend.setPosition(RectangleEdge.BOTTOM);
        combinedLegend.setMargin(new RectangleInsets(0, 0, 0, 0));
        writeLegend = new LegendTitle(writeSource);
        writeLegend.setPosition(RectangleEdge.BOTTOM);
        writeLegend.setMargin(new RectangleInsets(0, 0, 0, 0));
        writeLegend.setVisible(false);
        readLegend = new LegendTitle(readSource);
        readLegend.setPosition(RectangleEdge.BOTTOM);
        readLegend.setMargin(new RectangleInsets(0, 0, 0, 0));
        readLegend.setVisible(false);
        chart.addSubtitle(combinedLegend);
        chart.addSubtitle(writeLegend);
        chart.addSubtitle(readLegend);
        
        updateChartPanelStyle();
        
        ChartPanel rawChartPanel = new ChartPanel(chart) {
            // Only way to set the size of chart panel
            // ref: http://www.jfree.org/phpBB2/viewtopic.php?p=75516
            @Override
            public Dimension getPreferredSize() {
                return new Dimension(500, 325);
            }
        };
        
        rawChartPanel.addChartMouseListener(new ChartMouseListener() {
            private long lastClickTime = 0;
            @Override
            public void chartMouseClicked(ChartMouseEvent event) {
                long currentTime = System.currentTimeMillis();
                if (currentTime - lastClickTime < 500) { // Check for double click
                    /* TODO: implement Detect click on chart title area */
                    //Rectangle2D titleArea = chart.getTitle().getBounds();
                    //boolean isInTitleArea = titleArea.contains(event.getTrigger().getX(), event.getTrigger().getY());
                    //if (isInTitleArea) {
                    // open selection dialog
                        browseLocation();
                    //}
                }
                lastClickTime = currentTime;
            }

            @Override
            public void chartMouseMoved(ChartMouseEvent cme) {
                // no action
            }
        });
        updateLegendAndAxis();

        // chart badge strip (priority order: most → least interpretively important)
        directIoLabel   = makeBadge();
        writeSyncLabel  = makeBadge();
        sectorLabel     = makeBadge();
        ioEngineLabel   = makeBadge();
        multiFileLabel  = makeBadge();
        renderModeLabel = makeBadge();
        refreshChartBadges();

        // ordered list: priority order (most → least interpretively important)
        chartBadgeList = new ArrayList<>(List.of(
                directIoLabel, writeSyncLabel, sectorLabel,
                ioEngineLabel, multiFileLabel, renderModeLabel));

        // topPanel: override getPreferredSize() so the badge strip never drives the container
        // wider than the chart panel below it. Width=0 means BorderLayout NORTH takes the
        // container's width (set by CENTER) rather than expanding to fit all badges.
        javax.swing.JPanel topPanel = new javax.swing.JPanel(new FlowLayout(FlowLayout.CENTER, 4, 2)) {
            @Override
            public java.awt.Dimension getPreferredSize() {
                return new java.awt.Dimension(0, super.getPreferredSize().height);
            }
        };
        topPanel.setOpaque(false);
        for (javax.swing.JLabel badge : chartBadgeList) topPanel.add(badge);
        chartBadgeTopPanel = topPanel;
        topPanel.setVisible(showBadges); // apply persisted setting

        // re-evaluate on every window resize
        topPanel.addComponentListener(new java.awt.event.ComponentAdapter() {
            @Override
            public void componentResized(java.awt.event.ComponentEvent e) {
                fitBadgesToOneRow(topPanel);
            }
        });

        javax.swing.JPanel chartWrapper = new javax.swing.JPanel(new BorderLayout());
        chartWrapper.setOpaque(false);
        chartWrapper.add(topPanel, BorderLayout.NORTH);
        chartWrapper.add(rawChartPanel, BorderLayout.CENTER);

        chartPanel = (ChartPanel) rawChartPanel;
        return chartWrapper;
    }

    /**
     * Shows or hides the chart badge strip. When hidden, BorderLayout reclaims
     * the NORTH slot and the chart panel expands to fill the full height.
     * @param visible show on UI
     */
    public static void setChartBadgesVisible(boolean visible) {
        if (chartBadgeTopPanel == null) return;
        chartBadgeTopPanel.setVisible(visible);
        // revalidate the parent so BorderLayout recalculates slot sizes
        java.awt.Container parent = chartBadgeTopPanel.getParent();
        if (parent != null) {
            parent.revalidate();
            parent.repaint();
        }
    }

    /**
     * Shows badges left-to-right until the next one would overflow the panel width,
     * then hides all remaining. Uses Toolkit FontMetrics so badge widths are correct
     * even before the components have been painted for the first time.
     */
    private static void fitBadgesToOneRow(javax.swing.JPanel topPanel) {
        if (chartBadgeList == null) return;
        FlowLayout fl = (FlowLayout) topPanel.getLayout();
        int hgap = fl.getHgap();
        java.awt.Insets ins = topPanel.getInsets();
        // Subtract panel insets AND FlowLayout's own leading margin (one hgap on the left)
        int available = topPanel.getWidth() - ins.left - ins.right - hgap;
        if (available <= 0) return; // not yet laid out — skip until a real width arrives
        int used = 0;
        boolean overflowed = false;
        for (javax.swing.JLabel badge : chartBadgeList) {
            if (overflowed) {
                badge.setVisible(false);
                continue;
            }
            // Measure text width without relying on a rendered peer.
            // TextLayout uses the font's own metrics via a scratch FontRenderContext.
            java.awt.font.FontRenderContext frc = new java.awt.font.FontRenderContext(null, false, false);
            int textWidth = (badge.getText().isEmpty()) ? 0
                    : (int) Math.ceil(new java.awt.font.TextLayout(badge.getText(), badge.getFont(), frc).getAdvance());
            java.awt.Insets bi = badge.getInsets();
            int badgeWidth = textWidth + bi.left + bi.right;
            int needed = badgeWidth + (used > 0 ? hgap : 0);
            if (used + needed <= available) {
                badge.setVisible(true);
                used += needed;
            } else {
                badge.setVisible(false);
                overflowed = true;
            }
        }
    }

    /** Creates a badge label with shared styling. */
    private static javax.swing.JLabel makeBadge() {
        javax.swing.JLabel lbl = new javax.swing.JLabel() {
            @Override public boolean isOpaque() { return false; }
            @Override protected void paintComponent(java.awt.Graphics g) {
                g.setColor(getBackground());
                g.fillRect(0, 0, getWidth(), getHeight());
                super.paintComponent(g);
            }
        };
        lbl.setFont(new Font("SansSerif", Font.BOLD, 11));
        lbl.setForeground(BADGE_DEFAULT_FG);
        lbl.setBackground(BADGE_DEFAULT_BG);
        lbl.setBorder(javax.swing.BorderFactory.createEmptyBorder(2, 6, 2, 6));
        return lbl;
    }

    /**
     * Refreshes all chart badge labels to reflect the current App settings.
     * Badges that differ from the last-run config are highlighted amber.
     * Safe to call from any thread — posts to the EDT if needed.
     */
    public static void refreshChartBadges() {
        if (directIoLabel == null) return;
        Runnable update = () -> {
            directIoLabel.setText("Direct IO: "   + (App.directEnable    ? "On" : "Off"));
            writeSyncLabel.setText("Write Sync: " + (App.writeSyncEnable  ? "On" : "Off"));
            sectorLabel.setText("Sector: "        + App.sectorAlignment.display.split(" \\(")[0]);
            ioEngineLabel.setText("Engine: "      + App.ioEngine.toString().split(" ")[0]);
            multiFileLabel.setText("Multi-File: " + (App.multiFile ? "On" : "Off"));
            renderModeLabel.setText("Render: "     + App.rmOption.toString());
            applyBadgeHighlights();
        };
        if (javax.swing.SwingUtilities.isEventDispatchThread()) {
            update.run();
        } else {
            javax.swing.SwingUtilities.invokeLater(update);
        }
    }

    /** Syncs the Direct IO and Multi-File menu items after a runtime change. */
    public static void syncIoOptionMenus() {
        if (mainFrame == null) return;
        javax.swing.SwingUtilities.invokeLater(mainFrame::syncIoOptionMenus);
    }

    /** Starts auto-adjust tracking for a new run, clearing the previous run's marks. */
    public static void resetAutoAdjusted(Benchmark run) {
        autoRun = run;
        directIoAutoReason = null;
    }

    /** Marks the Direct IO badge as changed automatically, with the reason as tooltip. */
    public static void markDirectIoAuto(String reason) {
        directIoAutoValue = App.directEnable;
        directIoAutoReason = reason;
        refreshChartBadges();
    }

    /** Returns the auto reason if it applies to the shown run and the value is unchanged. */
    private static String activeAutoReason(String reason, boolean autoValue, boolean current) {
        boolean shownRun = App.benchmark == null || App.benchmark == autoRun;
        return (reason != null && shownRun && autoValue == current) ? reason : null;
    }

    /**
     * Compares each badge field against App.benchmark.config (the last completed run)
     * and sets amber background on any badge whose current value differs.
     * Badges changed automatically by the runner are shown teal unless stale.
     * Also drives the chart subtitle and control-panel row highlights.
     * Must be called on the EDT.
     */
    private static void applyBadgeHighlights() {
        if (directIoLabel == null) return; // badges not created yet
        refreshCacheDropNotice();
        String directAuto = activeAutoReason(directIoAutoReason, directIoAutoValue, App.directEnable);
        BenchmarkConfig lr = (App.benchmark != null) ? App.benchmark.getConfig() : null;
        if (lr == null) { // no completed run to compare; only auto marks apply
            setBadgeStaleReturn(directIoLabel, false, directAuto);
            return;
        }
        boolean anyStale = false;
        anyStale |= setBadgeStaleReturn(directIoLabel,   App.directEnable    != Boolean.TRUE.equals(lr.getDirectIoEnabled()), directAuto);
        anyStale |= setBadgeStaleReturn(writeSyncLabel,  App.writeSyncEnable != Boolean.TRUE.equals(lr.getWriteSyncEnabled()));
        anyStale |= setBadgeStaleReturn(sectorLabel,     App.sectorAlignment != lr.getSectorAlignment());
        anyStale |= setBadgeStaleReturn(ioEngineLabel,   App.ioEngine        != lr.getIoEngine());
        anyStale |= setBadgeStaleReturn(multiFileLabel,  App.multiFile       != Boolean.TRUE.equals(lr.getMultiFileEnabled()));
        anyStale |= setBadgeStaleReturn(renderModeLabel, App.rmOption        != App.benchmark.getRenderMode());
        setChartModifiedIndicator(anyStale);
        // sync control-panel row highlights too
        if (controlPanel != null) controlPanel.showSettingsDrift();
    }

    private static boolean setBadgeStaleReturn(javax.swing.JLabel badge, boolean stale) {
        return setBadgeStaleReturn(badge, stale, null);
    }

    private static boolean setBadgeStaleReturn(javax.swing.JLabel badge, boolean stale, String autoReason) {
        boolean auto = !stale && autoReason != null;
        badge.setBackground(stale ? BADGE_STALE_BG : auto ? BADGE_AUTO_BG : BADGE_DEFAULT_BG);
        badge.setToolTipText(auto ? autoReason : null);
        if (stale) {
            badge.setForeground(BADGE_STALE_FG);
        } else if (auto) {
            badge.setForeground(BADGE_AUTO_FG);
        } else {
            ThemeDefinition def = theme.definition();
            if (def.cycleBadgeColors() && chartBadgeList != null) {
                int idx = chartBadgeList.indexOf(badge);
                badge.setForeground(idx % 2 == 0 ? def.badgeEvenFg() : def.badgeOddFg());
            } else {
                badge.setForeground(BADGE_DEFAULT_FG);
            }
        }
        return stale;
    }

    /**
     * Returns true if any badge setting differs from App.benchmark.config.
     * Used by BenchmarkControlPanel to combine badge + row staleness for the subtitle.
     */
    public static boolean isAnyBadgeStale() {
        if (App.benchmark == null) return false;
        BenchmarkConfig lr = App.benchmark.getConfig();
        return App.directEnable    != Boolean.TRUE.equals(lr.getDirectIoEnabled())
            || App.writeSyncEnable != Boolean.TRUE.equals(lr.getWriteSyncEnabled())
            || App.sectorAlignment != lr.getSectorAlignment()
            || App.ioEngine        != lr.getIoEngine()
            || App.multiFile       != Boolean.TRUE.equals(lr.getMultiFileEnabled())
            || App.rmOption        != App.benchmark.getRenderMode();
    }

    /**
     * Refreshes badge labels from nullable stored values (e.g. a loaded benchmark).
     * Any null value is rendered as "—" to indicate the data was not recorded.
     * Safe to call from any thread.
     */
    private static void refreshChartBadges(Boolean directIo, Boolean writeSync,
                                          App.SectorAlignment sector, RenderFrequencyMode renderMode,
                                          App.IoEngine ioEngine, Boolean multiFile) {
        if (directIoLabel == null) return;
        Runnable update = () -> {
            directIoLabel.setText("Direct IO: "   + (directIo  != null ? (directIo  ? "On" : "Off") : "—"));
            writeSyncLabel.setText("Write Sync: " + (writeSync != null ? (writeSync ? "On" : "Off") : "—"));
            String sectorText = sector != null ? sector.display.split(" \\(")[0] : "—";
            sectorLabel.setText("Sector: " + sectorText);
            String engineText = ioEngine != null ? ioEngine.toString().split(" ")[0] : "—";
            ioEngineLabel.setText("Engine: " + engineText);
            multiFileLabel.setText("Multi-File: " + (multiFile != null ? (multiFile ? "On" : "Off") : "—"));
            renderModeLabel.setText("Render: " + (renderMode != null ? renderMode.toString() : "—"));
        };
        if (javax.swing.SwingUtilities.isEventDispatchThread()) {
            update.run();
        } else {
            javax.swing.SwingUtilities.invokeLater(update);
        }
    }
    
    public static BenchmarkControlPanel createControlPanel() {
        controlPanel = new BenchmarkControlPanel();
        return controlPanel;
    }
    
    public static void addWriteSample(Sample s) {
        wSeries.add(s.getSampleNum(), s.getBwMbSec());
        wAvgSeries.add(s.getSampleNum(), s.getAvg());
        if (showMaxMin) {
            wMaxSeries.add(s.getSampleNum(), s.getMax());
            wMinSeries.add(s.getSampleNum(), s.getMin());
        }
        if (showVolatilityBand && s.getStdDev() > 0) {
            double upper = s.getAvg() + App.BAND_K * s.getStdDev();
            double lower = Math.max(0, s.getAvg() - App.BAND_K * s.getStdDev());
            wUpperBand.add(s.getSampleNum(), upper);
            wLowerBand.add(s.getSampleNum(), lower);
        }
        if (showDriveAccess) {
            wDrvAccess.add(s.getSampleNum(), s.getAccessTimeMs());
        }
        controlPanel.refreshWriteMetrics();
    }
    
    public static void addReadSample(Sample s) {
        rSeries.add(s.getSampleNum(), s.getBwMbSec());
        rAvgSeries.add(s.getSampleNum(), s.getAvg());
        if (showMaxMin) {
            rMaxSeries.add(s.getSampleNum(), s.getMax());
            rMinSeries.add(s.getSampleNum(), s.getMin());
        }
        if (showVolatilityBand && s.getStdDev() > 0) {
            double upper = s.getAvg() + App.BAND_K * s.getStdDev();
            double lower = Math.max(0, s.getAvg() - App.BAND_K * s.getStdDev());
            rUpperBand.add(s.getSampleNum(), upper);
            rLowerBand.add(s.getSampleNum(), lower);
        }
        if (showDriveAccess) {
            rDrvAccess.add(s.getSampleNum(), s.getAccessTimeMs());
        }
        controlPanel.refreshReadMetrics();
    }
    
    public static void resetBenchmarkData() {
        wSeries.clear();
        rSeries.clear();
        wAvgSeries.clear();
        rAvgSeries.clear();
        wMaxSeries.clear();
        rMaxSeries.clear();
        wMinSeries.clear();
        rMinSeries.clear();
        wDrvAccess.clear();
        rDrvAccess.clear();
        wUpperBand.clear();
        wLowerBand.clear();
        rUpperBand.clear();
        rLowerBand.clear();
        progressBar.setValue(0);
        controlPanel.refreshReadMetrics();
        controlPanel.refreshWriteMetrics();
        // empty chart — nothing left to be stale against
        runOnEdt(() -> {
            displayedTitle = null;
            if (driveChanged) {
                setDriveChanged(false);
                setChartModifiedIndicator(settingsStale);
            }
        });
    }

    public static void lockSampleAxis(int numSamples) {
        int start = App.nextSampleNumber;
        sampleAxis.setAutoRange(false);
        sampleAxis.setRange(start, start + numSamples - 1);
    }

    public static void unlockSampleAxis() {
        sampleAxis.setAutoRange(true);
    }
    
    public static void updateBandColors() {
        if (wBandRenderer == null || rBandRenderer == null) return;
        Color wTrend = (Color) bwRenderer.getSeriesPaint(1);
        Color rTrend = (Color) bwRenderer.getSeriesPaint(5);
        Color wFill = new Color(wTrend.getRed(), wTrend.getGreen(), wTrend.getBlue(), 50);
        Color rFill = new Color(rTrend.getRed(), rTrend.getGreen(), rTrend.getBlue(), 50);
        Color wEdge = new Color(wTrend.getRed(), wTrend.getGreen(), wTrend.getBlue(), 100);
        Color rEdge = new Color(rTrend.getRed(), rTrend.getGreen(), rTrend.getBlue(), 100);
        wBandRenderer.setPositivePaint(wFill);
        wBandRenderer.setNegativePaint(wFill);
        wBandRenderer.setSeriesPaint(0, wEdge);
        wBandRenderer.setSeriesPaint(1, wEdge);
        rBandRenderer.setPositivePaint(rFill);
        rBandRenderer.setNegativePaint(rFill);
        rBandRenderer.setSeriesPaint(0, rEdge);
        rBandRenderer.setSeriesPaint(1, rEdge);
    }
    
    public static void updateLegendAndAxis() {
        bwRenderer.setSeriesVisibleInLegend(0, App.hasWriteOperation());
        bwRenderer.setSeriesVisibleInLegend(1, App.hasWriteOperation());
        bwRenderer.setSeriesVisibleInLegend(2, App.hasWriteOperation() && showMaxMin);
        bwRenderer.setSeriesVisibleInLegend(3, App.hasWriteOperation() && showMaxMin);
        bwRenderer.setSeriesVisibleInLegend(4, App.hasReadOperation());
        bwRenderer.setSeriesVisibleInLegend(5, App.hasReadOperation());
        bwRenderer.setSeriesVisibleInLegend(6, App.hasReadOperation() && showMaxMin);
        bwRenderer.setSeriesVisibleInLegend(7, App.hasReadOperation() && showMaxMin);

        msRenderer.setSeriesVisibleInLegend(0, App.hasWriteOperation() && showDriveAccess);
        msRenderer.setSeriesVisibleInLegend(1, App.hasReadOperation() && showDriveAccess);
        
        boolean splitLegend = showMaxMin && App.hasWriteOperation() && App.hasReadOperation();
        combinedLegend.setVisible(!splitLegend);
        writeLegend.setVisible(splitLegend && App.hasWriteOperation());
        readLegend.setVisible(splitLegend && App.hasReadOperation());

        msAxis.setVisible(showDriveAccess);
        
        wBandRenderer.setDefaultSeriesVisible(showVolatilityBand && App.hasWriteOperation());
        rBandRenderer.setDefaultSeriesVisible(showVolatilityBand && App.hasReadOperation());
    }

    // update for a specific benchmark
    public static void updateLegendAndAxis(Benchmark b) {
        boolean hasWrite = b.getConfig().hasWriteOperation();
        boolean hasRead = b.getConfig().hasReadOperation();
        bwRenderer.setSeriesVisibleInLegend(0, hasWrite);
        bwRenderer.setSeriesVisibleInLegend(1, hasWrite);
        bwRenderer.setSeriesVisibleInLegend(2, hasWrite && showMaxMin);
        bwRenderer.setSeriesVisibleInLegend(3, hasWrite && showMaxMin);
        bwRenderer.setSeriesVisibleInLegend(4, hasRead);
        bwRenderer.setSeriesVisibleInLegend(5, hasRead);
        bwRenderer.setSeriesVisibleInLegend(6, hasRead && showMaxMin);
        bwRenderer.setSeriesVisibleInLegend(7, hasRead && showMaxMin);
        
        msRenderer.setSeriesVisibleInLegend(0, hasWrite && showDriveAccess);
        msRenderer.setSeriesVisibleInLegend(1, hasRead && showDriveAccess);
        
        boolean splitLegend = showMaxMin && hasWrite && hasRead;
        combinedLegend.setVisible(!splitLegend);
        writeLegend.setVisible(splitLegend && hasWrite);
        readLegend.setVisible(splitLegend && hasRead);

        msAxis.setVisible(showDriveAccess);
        
        wBandRenderer.setDefaultSeriesVisible(showVolatilityBand && hasWrite);
        rBandRenderer.setDefaultSeriesVisible(showVolatilityBand && hasRead);
    }
    
    // update for a specific operation
    public static void updateLegendAndAxis(BenchmarkOperation o) {
        boolean isWriteTest = o.getIoMode() == IOMode.WRITE;
        boolean isReadTest = o.getIoMode() == IOMode.READ;
        bwRenderer.setSeriesVisibleInLegend(0, isWriteTest);
        bwRenderer.setSeriesVisibleInLegend(1, isWriteTest);
        bwRenderer.setSeriesVisibleInLegend(2, isWriteTest && showMaxMin);
        bwRenderer.setSeriesVisibleInLegend(3, isWriteTest && showMaxMin);
        bwRenderer.setSeriesVisibleInLegend(4, isReadTest);
        bwRenderer.setSeriesVisibleInLegend(5, isReadTest);
        bwRenderer.setSeriesVisibleInLegend(6, isReadTest && showMaxMin);
        bwRenderer.setSeriesVisibleInLegend(7, isReadTest && showMaxMin);
        
        msRenderer.setSeriesVisibleInLegend(0, isWriteTest && showDriveAccess);
        msRenderer.setSeriesVisibleInLegend(1, isReadTest && showDriveAccess);
        
        boolean splitLegend = showMaxMin && isWriteTest && isReadTest;
        combinedLegend.setVisible(!splitLegend);
        writeLegend.setVisible(splitLegend && isWriteTest);
        readLegend.setVisible(splitLegend && isReadTest);

        msAxis.setVisible(showDriveAccess);
        
        wBandRenderer.setDefaultSeriesVisible(showVolatilityBand && isWriteTest);
        rBandRenderer.setDefaultSeriesVisible(showVolatilityBand && isReadTest);
    }
    
    private static final Logger SMART_LOG = Logger.getLogger(Gui.class.getName());

    /** Latest drive title lookup; older lookups are discarded (EDT only). */
    private static int driveTitleGeneration = 0;

    /**
     * Refreshes the drive panel and the chart drive title. Safe to call from
     * any thread.
     */
    static public void updateDiskInfo() {
        if (drivePanel != null) {
            drivePanel.refresh();
        }
        updateDriveTitle();
    }

    /**
     * Looks up the selected drive's title (model, partition, usage) off the
     * EDT, then updates the chart title and drive-changed indicator. Safe to
     * call from any thread.
     */
    public static void updateDriveTitle() {
        runOnEdt(() -> {
            int generation = ++driveTitleGeneration;
            new javax.swing.SwingWorker<String, Void>() {
                @Override
                protected String doInBackground() {
                    return App.getDriveInfo();
                }

                @Override
                protected void done() {
                    if (generation != driveTitleGeneration || chart == null) return;
                    String currentTitle;
                    try {
                        currentTitle = get();
                    } catch (InterruptedException | ExecutionException ex) {
                        SMART_LOG.log(Level.WARNING, "drive title lookup failed", ex);
                        return;
                    }
                    boolean changed = displayedTitle != null
                            && !driveIdentity(displayedTitle).equals(driveIdentity(currentTitle));
                    // back on the plotted run's drive: restore its title so usage matches the data
                    chart.getTitle().setText((displayedTitle != null && !changed) ? displayedTitle : currentTitle);
                    setDriveChanged(changed);
                    setChartModifiedIndicator(settingsStale);
                }
            }.execute();
        });

        // SMART data is fetched lazily via runSmart(), which is called
        // by the "Run SMART" button in SmartPanel and optionally after each
        // benchmark when "Run SMART with Benchmark" is enabled.
    }

    /**
     * Selects the first tab in {@link #mainTabPane} whose title equals
     * {@code tabTitle}.  No-op if the pane is null or no matching tab exists.
     *
     * @param tabTitle the exact tab label to select, e.g. {@code "Benchmark"}
     */
    public static void selectMainTab(String tabTitle) {
        if (mainTabPane == null) return;
        for (int i = 0; i < mainTabPane.getTabCount(); i++) {
            if (tabTitle.equals(mainTabPane.getTitleAt(i))) {
                mainTabPane.setSelectedIndex(i);
                return;
            }
        }
    }

    /**
     * Asks how to proceed when Direct I/O would keep the test files locked
     * until JDiskMark exits (#257). Called from the benchmark thread; closing
     * the dialog cancels the benchmark.
     */
    public static BenchmarkRunner.DirectLockChoice askDirectLockChoice(String location, String fileSystem) {
        final BenchmarkRunner.DirectLockChoice[] choice = { BenchmarkRunner.DirectLockChoice.CANCEL };
        String onDrives = fileSystem != null ? "on " + fileSystem + " drives" : "on this drive";
        Runnable ask = () -> {
            String message = """
                    Direct I/O works on %s, but %s Java keeps Direct I/O
                    test files locked until JDiskMark is closed (Windows only; NTFS
                    drives are not affected). The test data can't be deleted after
                    the run. Later runs on this drive use a new test folder, and
                    JDiskMark offers a restart if free space runs out.

                    Keep Direct I/O: run as configured. The test data is removed
                        when JDiskMark closes. Not asked again for this drive.
                    Use Buffered I/O: turn Direct I/O off. The disk cache must be
                        cleared before READ (automatic when running as admin).
                    Cancel Benchmark: don't run.
                    """.formatted(location, onDrives);
            Object[] options = { "Keep Direct I/O", "Use Buffered I/O", "Cancel Benchmark" };
            int result = JOptionPane.showOptionDialog(mainFrame, message,
                    "Direct I/O Locks Test Files" + (fileSystem != null ? " on " + fileSystem : ""),
                    JOptionPane.DEFAULT_OPTION,
                    JOptionPane.WARNING_MESSAGE, null, options, options[0]);
            choice[0] = switch (result) {
                case 0 -> BenchmarkRunner.DirectLockChoice.KEEP;
                case 1 -> BenchmarkRunner.DirectLockChoice.BUFFERED;
                default -> BenchmarkRunner.DirectLockChoice.CANCEL;
            };
        };
        try {
            if (javax.swing.SwingUtilities.isEventDispatchThread()) {
                ask.run();
            } else {
                javax.swing.SwingUtilities.invokeAndWait(ask);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (java.lang.reflect.InvocationTargetException e) {
            Logger.getLogger(Gui.class.getName()).log(Level.WARNING, "Direct I/O lock dialog failed", e);
        }
        return choice[0];
    }

    /** Explains, after the first run that kept Direct I/O on a drive, why the test data is still there (#257). */
    public static void showDirectLockKeptNotice(File dataDir) {
        if (mainFrame == null) return;
        JOptionPane.showMessageDialog(mainFrame, """
                The test data in %s is still locked by Java because Direct I/O
                was kept on this drive. It is removed when JDiskMark closes.

                You can keep benchmarking this drive: each run uses a new test
                folder. The locked data still takes up space, so JDiskMark offers
                a restart if the drive runs out of free space.
                """.formatted(dataDir), "Test Data Locked", JOptionPane.INFORMATION_MESSAGE);
    }

    /**
     * Asks once, before a batch, how to handle Direct I/O on drives where Java
     * keeps the test files locked until exit (#268). Must be called on the EDT.
     *
     * @return the choice for the whole batch; CANCEL when the dialog is closed
     */
    public static BenchmarkRunner.DirectLockChoice askBatchDirectLockChoice(List<String> drives) {
        String message = """
                Direct I/O is on, and these drives use FAT32 or exFAT:
                    %s

                On Windows, Java keeps Direct I/O test files on such drives locked
                until JDiskMark is closed (NTFS is not affected). Choose how the
                batch should handle them; other drives are not affected.

                Keep Direct I/O: each run uses a new test folder; the test data
                    is removed when JDiskMark closes. Runs are skipped if a drive
                    runs out of free space.
                Use Buffered I/O: turn Direct I/O off on these drives. The disk
                    cache must be cleared before READ (automatic as admin).
                Cancel Batch: don't start.
                """.formatted(String.join("\n    ", drives));
        Object[] options = { "Keep Direct I/O", "Use Buffered I/O", "Cancel Batch" };
        int result = JOptionPane.showOptionDialog(mainFrame, message, "Direct I/O Locks Test Files",
                JOptionPane.DEFAULT_OPTION, JOptionPane.WARNING_MESSAGE, null, options, options[0]);
        return switch (result) {
            case 0 -> BenchmarkRunner.DirectLockChoice.KEEP;
            case 1 -> BenchmarkRunner.DirectLockChoice.BUFFERED;
            default -> BenchmarkRunner.DirectLockChoice.CANCEL;
        };
    }

    /**
     * Offers to restart JDiskMark when a drive is out of space only because of
     * Direct I/O test data Java keeps locked until exit (#268). Must be called
     * on the EDT while no benchmark is running.
     */
    public static void offerRestartForLockedData(File location, String required, String available) {
        String message = """
                There isn't enough free space on %s for this benchmark.
                    Required : %s
                    Available: %s
                    Locked   : %s of earlier Direct I/O test data

                Because of a bug in Java (JDK), Direct I/O test files on FAT32 and
                exFAT drives stay locked until JDiskMark closes, so their space
                can't be freed while it is running.
                Details: https://github.com/JDiskMark/jdm-java/issues/260

                Restart JDiskMark to remove the locked test data and free the space.
                Your settings and saved results are kept.
                """.formatted(location, required, available, LockedTestData.describe(location));
        Object[] options = { "Restart JDiskMark", "Cancel" };
        int result = JOptionPane.showOptionDialog(mainFrame, message, "Locked Test Data Is Using Space",
                JOptionPane.DEFAULT_OPTION, JOptionPane.WARNING_MESSAGE, null, options, options[0]);
        if (result == 0) {
            App.restart();
        }
    }

    /**
     * Selects the first tab in the bottom {@link #bottomTabPane} whose title
     * equals {@code tabTitle}.  No-op if the pane is null or no match exists.
     *
     * @param tabTitle the exact tab label, e.g. {@code "Benchmarks"} or
     *                 {@code "SMART Reports"}
     */
    public static void selectBottomTab(String tabTitle) {
        if (bottomTabPane == null) return;
        for (int i = 0; i < bottomTabPane.getTabCount(); i++) {
            if (tabTitle.equals(bottomTabPane.getTitleAt(i))) {
                bottomTabPane.setSelectedIndex(i);
                return;
            }
        }
    }

    /**
     * Fetches fresh SMART data for the current drive in a background thread
     * and populates the SMART panel when done.Triggers the pkexec password
 prompt on the very first call (or after the privileged shell dies).<p>Safe to call from the EDT; the privileged I/O runs off-thread.
     * Called by the "Run SMART" button in {@link SmartPanel} and by
     * {@link org.metricus.jdm.core.BenchmarkRunner} when "Run SMART with Benchmark" is enabled.
     */
    static public void runSmart() {
        
        if (!App.isSmartSupported()) {
            App.msg("SMART is not available in this packaging context");
            return;
        }

        // On Windows, if not already admin, escalation will trigger a UAC prompt.
        if (App.isWindows() && !App.isAdmin && smartPanel != null) {
            smartPanel.setStatus("A Windows security (UAC) prompt will appear to authorise SMART access...");
        }
        
        if (smartPanel == null || App.locationDir == null) {
            App.msg("smartPanel and locationDir must first be initialized");
            return;
        }

        // USB-attached drives commonly fail SMART queries in the current Linux
        // implementation.  Detect early so we can give the user a clear
        // message without launching a privileged shell and waiting for smartctl to fail.
        if (App.isLinux()) {
            String busType = UtilsLinux.getBusType(App.locationDir.toPath());
            if ("USB".equalsIgnoreCase(busType)) {
                smartPanel.clear();
                smartPanel.setStatus(
                        "SMART diagnostics are not available for USB-attached drives.");
                return;
            }
        }

        // A live query is starting — we are no longer viewing a stored snapshot.
        viewingSnapshot = false;
        final File locDir = App.locationDir;
        // Single-element array so doInBackground() can share the device name
        // with done() without a field (anonymous SwingWorker limitation).
        final String[] deviceRef = {null};
        new javax.swing.SwingWorker<Smart, Void>() {
            @Override
            protected Smart doInBackground() {
                try {
                    Path path = locDir.toPath();
                    if (App.isLinux()) {
                        String partition = UtilsLinux.getPartitionFromFilePath(path);
                        List<String> devices =
                                UtilsLinux.getDeviceNamesFromPartition(partition);
                        if (devices == null || devices.isEmpty()) {
                            SMART_LOG.log(Level.WARNING, "runSmart: no device for {0}", locDir);
                            return null;
                        }
                        deviceRef[0] = devices.get(0);
                    } else if (App.isMacOs()) {
                        String partitionPath = UtilsMac.getDeviceFromPath(path);
                        deviceRef[0] = UtilsMac.getWholeDeviceName(partitionPath);
                        if (deviceRef[0] == null) {
                            SMART_LOG.log(Level.WARNING, "runSmart: no device for {0}", locDir);
                            return null;
                        }
                    } else if (App.isWindows()) {
                        String driveLetter = UtilsWin.getDriveLetter(path);
                        String driveNum = UtilsWin.getPhysicalDriveNumber(driveLetter);
                        if (driveNum != null) {
                            deviceRef[0] = "pd" + driveNum;
                        }
                    }
                    if (deviceRef[0] == null) {
                        SMART_LOG.log(Level.WARNING, "runSmart: no device for {0}", locDir);
                        return null;
                    }
                    if (!App.isWindows()) {
                        if (Smart.process == null || !Smart.process.isAlive()) {
                            Smart.startPrivilegedShell();
                            Smart.startHeartbeat();
                        }
                    }
                    return Smart.getSmart(deviceRef[0]);
                } catch (IOException ex) {
                    SMART_LOG.log(Level.WARNING, "runSmart: SMART fetch failed", ex);
                    return null;
                }
            }

            @Override
            protected void done() {
                try {
                    Smart data = get();
                    String device = deviceRef[0];
                    if (data != null) {
                        // Store for the Save Snapshot button
                        lastSmartData = data;
                        lastSmartDeviceName = device;
                        smartPanel.populate(data);
                        smartPanel.onDataLoaded(device != null ? device : "unknown");
                    } else {
                        lastSmartData = null;
                        lastSmartDeviceName = null;
                        smartPanel.clear();
                        // Give the user a specific hint on Windows
                        if (App.isWindows()) {
                            String hint = App.isAdmin
                                    ? "SMART data unavailable — ensure smartctl is installed (smartmontools.org)."
                                    : "SMART access was cancelled or failed — accept the UAC prompt to read SMART data.";
                            smartPanel.setStatus(hint);
                        }
                    }
                } catch (InterruptedException | ExecutionException ex) {
                    SMART_LOG.log(Level.WARNING, "runSmart: panel update failed", ex);
                }
            }
        }.execute();
    }

    /**
     * Loads a stored {@link SmartSnapshot} into the SMART tab and switches
     * focus to it.  Sets {@link #viewingSnapshot} to {@code true}.
     *
     * <p>If the snapshot contains a {@code rawJson} CLOB (saved with the
     * current schema), the full {@link Smart} object is re-parsed so that
     * every section of the SMART tab (ATA attributes, NVMe device details,
     * endurance, etc.) is replayed exactly as it appeared live.  For older
     * snapshots without {@code rawJson}, the scalar-only fallback path is
     * used instead.
     *
     * <p>Always disables the Save button and stamps the status label with the
     * snapshot's capture timestamp via {@link SmartPanel#onSnapshotLoaded}.
     *
     * @param snap the snapshot to display (must not be null)
     */
    static public void loadSnapshot(SmartSnapshot snap) {
        if (snap == null || smartPanel == null) return;
        viewingSnapshot = true;

        String rawJson = snap.getRawJson();
        if (rawJson != null) {
            // Full replay — re-parse the original smartctl JSON
            try {
                Smart smart = Smart.fromJson(rawJson);
                smartPanel.populate(smart);
            } catch (IOException | RuntimeException ex) {
                SMART_LOG.log(Level.WARNING,
                        "loadSnapshot: rawJson parse failed, falling back to scalars", ex);
                smartPanel.populateFromSnapshot(snap);
            }
        } else {
            // Legacy snapshot — scalar fields only
            smartPanel.populateFromSnapshot(snap);
        }

        // Always override toolbar state: read-only view, show capture time
        smartPanel.onSnapshotLoaded(snap);

        // Switch focus to the SMART tab
        if (mainTabPane != null) {
            for (int i = 0; i < mainTabPane.getTabCount(); i++) {
                if (Tabs.TOP_SMART.equals(mainTabPane.getTitleAt(i))) {
                    mainTabPane.setSelectedIndex(i);
                    break;
                }
            }
        }
    }

    /**
     * Saves the most recently fetched SMART data as a {@link SmartSnapshot}
     * in the Derby database. Called by the "Save Snapshot" button in
     * {@link SmartPanel}. No-op if no data has been loaded yet.
     */
    static public void saveCurrentSmartData() {
        if (lastSmartData == null || lastSmartDeviceName == null) {
            App.msg("No SMART data to save — run a SMART session first.");
            return;
        }
        try {
            SmartSnapshot.save(lastSmartData, lastSmartDeviceName);
            if (smartPanel != null) smartPanel.onDataSaved();
            App.msg("SMART snapshot saved for /dev/" + lastSmartDeviceName + ".");
            // Switch to SMART Reports tab — ChangeListener fires refresh() automatically.
            // Row auto-selection is omitted: sort order may vary, making index-based
            // selection unreliable. Can be revisited with ID-based lookup if needed.
            if (smartReportsPanel != null) smartReportsPanel.refresh();
            selectBottomTab(Tabs.BOTTOM_SMART_REPORTS);
        } catch (Exception ex) {
            SMART_LOG.log(Level.WARNING, "saveCurrentSmartData: failed", ex);
            App.err("Failed to save SMART snapshot: " + ex.getMessage());
        }
    }
    
    /**
     * GH-2 need solution for dropping catch
     * @return false if the cache could not be cleared
     */
    static public boolean dropCache() {
        if (App.isLinux()) {
            if (App.isRoot) {
                // GH-2 automate catch dropping
                UtilsLinux.flushDataToDrive();
                return UtilsLinux.dropWriteCache();
            }
            UtilOs.CacheDropResult linuxResult = UtilOs.dropCacheElevated();
            refreshCacheDropNotice();
            switch (linuxResult) {
                case CLEARED -> { return true; }
                case DENIED -> { return false; }
                case UNAVAILABLE -> {
                    /* Revised the drop_caches command so it works. - JSL 2024-01-16 */
                    String message = """
                            Run JDiskMark with sudo to automatically clear the disk cache.
                            
                            For a valid READ benchmark please clear the disk cache now 
                            by using: \"sudo sh -c \'sync; echo 1 > /proc/sys/vm/drop_caches\'\".
                            
                            Press OK to continue when disk cache has been dropped.""";
                    JOptionPane.showMessageDialog(mainFrame, 
                            message, "Clear Disk Cache Now",
                            JOptionPane.PLAIN_MESSAGE);
                }
            }
        } else if (App.isMacOs()) {
            if (App.isRoot) {
                // GH-2 automate catch dropping
                UtilsMac.flushDataToDrive();
                return UtilsMac.dropWriteCache();
            }
            UtilOs.CacheDropResult macResult = UtilOs.dropCacheElevated();
            refreshCacheDropNotice();
            switch (macResult) {
                case CLEARED -> { return true; }
                case DENIED -> { return false; }
                case UNAVAILABLE -> {
                    String message = """
                            For valid READ benchmarks please clear the disk cache.

                            Removable drives can be disconnected and reconnected.

                            sudo purge

                            Press OK to continue when disk cache has been cleared.""";
                    JOptionPane.showMessageDialog(mainFrame, 
                            message, "Clear Disk Cache Now",
                            JOptionPane.PLAIN_MESSAGE);
                }
            }
        } else if (App.isWindows()) {
            File emptyStandbyListExe = new File(".\\" + App.ESBL_EXE);
            if (!emptyStandbyListExe.exists()) {
                // jpackage windows relative environment
                emptyStandbyListExe = new File(".\\app\\" + App.ESBL_EXE);
            }
            if (App.verbose) {
                System.out.println("emptyStandbyListExe.exist=" + emptyStandbyListExe.exists());
            }
            if (App.isAdmin && emptyStandbyListExe.exists()) {
                // GH-2 drop cahe, delays in place of flushing cache
                try { Thread.sleep(1300); } catch (InterruptedException ex) {}
                UtilsWin.emptyStandbyList(emptyStandbyListExe);
                try { Thread.sleep(700); } catch (InterruptedException ex) {}
            } else  if (App.isAdmin && !emptyStandbyListExe.exists()) {
                String message = """
                        Unable to find EmptyStandbyList.exe. This must be
                        present in the install directory for the disk cache
                        to be automatically cleared.
                        
                        For valid READ benchmarks please clear the disk cache by
                        using EmptyStandbyList.exe or RAMMap.exe utilities.

                        Press OK to continue when disk cache has been cleared.
                        """;
                JOptionPane.showMessageDialog(mainFrame, 
                        message, "Missing Disk Cache Utility",
                        JOptionPane.WARNING_MESSAGE);
                
            } else {
                // not admin: clear through the elevated SMART agent, UAC once per session (#258)
                UtilOs.CacheDropResult winResult = UtilOs.dropCacheElevated();
                refreshCacheDropNotice();
                if (winResult == UtilOs.CacheDropResult.CLEARED) return true;
                if (winResult == UtilOs.CacheDropResult.DENIED) return false;
                // UNAVAILABLE: no installed agent or EmptyStandbyList.exe, ask the user
                String message = """
                        Run JDiskMark as admin to automatically clear the disk cache.

                        For valid READ benchmarks please clear the disk cache by
                        using EmptyStandbyList.exe or RAMMap.exe utilities.

                        Press OK to continue when disk cache has been cleared.""";
                String devHint = SmartEscalation.untrustedAgentHint();
                if (devHint != null) message += "\n\n" + devHint;
                JOptionPane.showMessageDialog(mainFrame, 
                        message, "Clear Disk Cache Now",
                        JOptionPane.PLAIN_MESSAGE);
            }
        } else {
            String message = "Unrecognized OS: " + App.osName() + "\n" +
                    """
                    For valid READ benchmarks please clear the disk cache now.

                    Removable drives can be disconnected and reconnected.

                    Press OK to continue when disk cache has been cleared.""";
            JOptionPane.showMessageDialog(mainFrame,
                    message, "Clear Disk Cache Now",
                    JOptionPane.PLAIN_MESSAGE);
        }
        return true;
    }
    
    static public void loadBenchmark(Benchmark benchmark) {
        resetBenchmarkData();
        setDisplayedBenchmarkTitle(benchmark);

        updateLegendAndAxis(benchmark);
        
        // benchmark data
        App.benchmarkType = benchmark.getConfig().getBenchmarkType();
        App.numOfBlocks = benchmark.getConfig().getNumBlocks();
        App.numOfSamples = benchmark.getConfig().getNumSamples();
        App.blockSizeKb = (int)(benchmark.getConfig().getBlockSize() / App.KILOBYTE);
        App.blockSequence = benchmark.getConfig().getBlockOrder();
        App.numOfThreads = benchmark.getConfig().getNumThreads();
        App.activeProfile = benchmark.getConfig().getProfile();
        // IO engine / options settings (mirrors what the badges already display)
        if (benchmark.getConfig().getIoEngine() != null) App.ioEngine = benchmark.getConfig().getIoEngine();
        if (benchmark.getConfig().getSectorAlignment() != null) App.sectorAlignment = benchmark.getConfig().getSectorAlignment();
        if (benchmark.getConfig().getWriteSyncEnabled() != null) App.writeSyncEnable = Boolean.TRUE.equals(benchmark.getConfig().getWriteSyncEnabled());
        if (benchmark.getConfig().getDirectIoEnabled() != null) App.directEnable = Boolean.TRUE.equals(benchmark.getConfig().getDirectIoEnabled());
        if (benchmark.getConfig().getMultiFileEnabled() != null) App.multiFile = Boolean.TRUE.equals(benchmark.getConfig().getMultiFileEnabled());
        // render mode is stored on the Benchmark itself, not in BenchmarkConfig
        App.rmOption = benchmark.getRenderMode();
        mainFrame.syncFromModel();
        // sync AdvancedOptionsFrame if it has already been opened (preserve lazy-init)
        if (advancedFrame != null) advancedFrame.syncFromModel();
        // set as the active benchmark so stale-badge comparisons have a baseline
        App.benchmark = benchmark;
        // clear any stale highlights — the newly loaded benchmark IS the current baseline
        clearAllStaleHighlights();
        // override badges with the values recorded at run time (— if absent in older records)
        refreshChartBadges(benchmark.getConfig().getDirectIoEnabled(), benchmark.getConfig().getWriteSyncEnabled(),
                           benchmark.getConfig().getSectorAlignment(), benchmark.getRenderMode(),
                           benchmark.getConfig().getIoEngine(), benchmark.getConfig().getMultiFileEnabled());
        runOnEdt(Gui::applyBadgeHighlights);
        
        // operation data
        for (BenchmarkOperation operation : benchmark.getOperations()) {
            
            ArrayList<Sample> samples = operation.getSamples();
            for (Sample s : samples) {
                switch (operation.getIoMode()) {
                    case READ -> addReadSample(s);
                    case WRITE -> addWriteSample(s);
                }
            }
            switch (operation.getIoMode()) {
                case READ -> {
                    App.rAvg = operation.getBandwidth();
                    App.rMax = operation.getMax();
                    App.rMin = operation.getMin();
                    App.rAcc = operation.getLatency();
                    App.rIops = operation.getIops();
                    controlPanel.refreshReadMetrics();                
                }
                case WRITE -> {
                    App.wAvg = operation.getBandwidth();
                    App.wMax = operation.getMax();
                    App.wMin = operation.getMin();
                    App.wAcc = operation.getLatency();
                    App.wIops = operation.getIops();
                    controlPanel.refreshWriteMetrics();
                }
            }
        }
        resetProgressBar();
    }
    
    static public void loadOperation(BenchmarkOperation operation) {        
        Benchmark benchmark = operation.getBenchmark();
        resetBenchmarkData();
        updateLegendAndAxis(operation);
        setDisplayedBenchmarkTitle(benchmark);
        ArrayList<Sample> samples = operation.getSamples();
        for (Sample s : samples) {
            switch (operation.getIoMode()) {
                case READ -> addReadSample(s);
                case WRITE -> addWriteSample(s);
            }
        }
        App.benchmarkType = benchmark.getConfig().getBenchmarkType();
        App.numOfBlocks = operation.getNumBlocks();
        App.numOfSamples = operation.getNumSamples();
        App.blockSizeKb = (int)(operation.getBlockSize() / App.KILOBYTE);
        App.blockSequence = operation.getBlockOrder();
        App.numOfThreads = operation.getNumThreads();
        // IO engine / options settings (mirrors what the badges already display)
        if (benchmark.getConfig().getIoEngine() != null) App.ioEngine = benchmark.getConfig().getIoEngine();
        if (benchmark.getConfig().getSectorAlignment() != null) App.sectorAlignment = benchmark.getConfig().getSectorAlignment();
        if (benchmark.getConfig().getWriteSyncEnabled() != null) App.writeSyncEnable = Boolean.TRUE.equals(benchmark.getConfig().getWriteSyncEnabled());
        if (benchmark.getConfig().getDirectIoEnabled() != null) App.directEnable = Boolean.TRUE.equals(benchmark.getConfig().getDirectIoEnabled());
        if (benchmark.getConfig().getMultiFileEnabled() != null) App.multiFile = Boolean.TRUE.equals(benchmark.getConfig().getMultiFileEnabled());
        // render mode is stored on the Benchmark itself, not in BenchmarkConfig
        App.rmOption = benchmark.getRenderMode();
        mainFrame.syncFromModel();
        // sync AdvancedOptionsFrame if it has already been opened (preserve lazy-init)
        if (advancedFrame != null) advancedFrame.syncFromModel();
        // set as the active benchmark so stale-badge comparisons have a baseline
        App.benchmark = benchmark;
        // clear any stale highlights — the newly loaded benchmark IS the current baseline
        clearAllStaleHighlights();
        // override badges with the values recorded at run time (— if absent in older records)
        refreshChartBadges(benchmark.getConfig().getDirectIoEnabled(), benchmark.getConfig().getWriteSyncEnabled(),
                           benchmark.getConfig().getSectorAlignment(), benchmark.getRenderMode(),
                           benchmark.getConfig().getIoEngine(), benchmark.getConfig().getMultiFileEnabled());
        runOnEdt(Gui::applyBadgeHighlights);
        switch (operation.getIoMode()) {
            case READ -> {
                App.rAvg = operation.getBandwidth();
                App.rMax = operation.getMax();
                App.rMin = operation.getMin();
                App.rAcc = operation.getLatency();
                App.rIops = operation.getIops();
                controlPanel.refreshReadMetrics();                
            }
            case WRITE -> {
                App.wAvg = operation.getBandwidth();
                App.wMax = operation.getMax();
                App.wMin = operation.getMin();
                App.wAcc = operation.getLatency();
                App.wIops = operation.getIops();
                controlPanel.refreshWriteMetrics();
            }
        }
        resetProgressBar();
    }

    public static void browseLocation() {
        if (selFrame != null && selFrame.isShowing()) {
            selFrame.toFront();
            selFrame.requestFocus();
            return;
        }
        selFrame = new SelectDriveFrame();
        if (App.locationDir != null && App.locationDir.exists()) {
            selFrame.setInitDir(App.locationDir);
        }
        selFrame.setLocationRelativeTo(mainFrame);
        selFrame.setVisible(true);
    }
    
    // reload the graph
    public static void singleOpTrigReloadGraph() {
        if (Gui.showSingleOp && App.operation != null) {
            Gui.loadOperation(App.operation);
        } else {
            if (App.benchmark != null) {
                Gui.loadBenchmark(App.benchmark);
            }
        }
    }
}
