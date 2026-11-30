package org.metricus.jdm.cli;

import java.io.File;
import java.util.Scanner;
import org.metricus.jdm.App;
import org.metricus.jdm.os.SmartEscalation;
import picocli.CommandLine.Command;

import org.metricus.jdm.os.UtilsMac;
import org.metricus.jdm.os.UtilsLinux;
import org.metricus.jdm.os.UtilsWin;
import org.metricus.jdm.os.UtilOs;

@Command(name = "jdiskmark", mixinStandardHelpOptions = true,
        versionProvider = VersionProvider.class,
        description = "JDiskMark - Java Disk Benchmark Utility. Use 'run' to start a test.",
        subcommands = {
            RunBenchmarkCommand.class
        })
public class Cli {
    /**
     * @return false if the cache could not be cleared
     */
    static public boolean dropCache() {
        if (App.isLinux()) {
            if (App.isRoot) {
                // GH-2 automate catch dropping
                UtilsLinux.flushDataToDrive();
                return UtilsLinux.dropWriteCache();
            }
            switch (UtilOs.dropCacheElevated()) {
                case CLEARED -> { return true; }
                case DENIED -> { return false; }
                case UNAVAILABLE -> {
                    /* Revised the drop_caches command so it works. - JSL 2024-01-16 */
                    String message = """
                            \nRun JDiskMark with sudo to automatically clear the disk cache.
                            
                            For a valid READ benchmark please clear the disk cache now 
                            by using: \"sudo sh -c \'sync; echo 1 > /proc/sys/vm/drop_caches\'\".
                            
                            Press OK to continue when disk cache has been dropped.""";
                    System.out.println(message);
                    try (Scanner scanner = new Scanner(System.in)) {
                        // Block until Enter is pressed
                        scanner.nextLine();
                    } catch (java.util.NoSuchElementException ex) {
                        System.err.println("Input stream closed unexpectedly.");
                    }
                }
            }
        } else if (App.isMacOs()) {
            if (App.isRoot) {
                // GH-2 automate catch dropping
                UtilsMac.flushDataToDrive();
                return UtilsMac.dropWriteCache();
            }
            switch (UtilOs.dropCacheElevated()) {
                case CLEARED -> { return true; }
                case DENIED -> { return false; }
                case UNAVAILABLE -> {
                    String message = """
                            \nFor valid READ benchmarks please clear the disk cache.

                            Removable drives can be disconnected and reconnected.

                            run command `sudo purge`

                            Press OK to continue when disk cache has been cleared.""";
                    System.out.println(message);
                    try (Scanner scanner = new Scanner(System.in)) {
                        // Block until Enter is pressed
                        scanner.nextLine();
                    } catch (java.util.NoSuchElementException ex) {
                        System.err.println("Input stream closed unexpectedly.");
                    }
                }
            }
        } else if (App.isWindows()) {
            File emptyStandbyListExe = new File(".\\" + App.ESBL_EXE);
            if (!emptyStandbyListExe.exists()) {
                // jpackage windows relative environment
                emptyStandbyListExe = new File(".\\app\\" + App.ESBL_EXE);
            }
            if (App.verbose) {
                System.out.println("\nemptyStandbyListExe.exist=" + emptyStandbyListExe.exists());
            }
            if (App.isAdmin && emptyStandbyListExe.exists()) {
                // GH-2 drop cahe, delays in place of flushing cache
                try { Thread.sleep(1300); } catch (InterruptedException ex) {}
                UtilsWin.emptyStandbyList(emptyStandbyListExe);
                try { Thread.sleep(700); } catch (InterruptedException ex) {}
            } else  if (App.isAdmin && !emptyStandbyListExe.exists()) {
                String message = """
                        \nUnable to find EmptyStandbyList.exe. This must be
                        present in the install directory for the disk cache
                        to be automatically cleared.
                        
                        For valid READ benchmarks please clear the disk cache by
                        using EmptyStandbyList.exe or RAMMap.exe utilities.

                        Press OK to continue when disk cache has been cleared.
                        """;
                System.out.println(message);
                try (Scanner scanner = new Scanner(System.in)) {
                    // Block until Enter is pressed
                    scanner.nextLine();
                } catch (java.util.NoSuchElementException ex) {
                    System.err.println("Input stream closed unexpectedly.");
                }
            } else {
                // not admin: clear through the elevated SMART agent, UAC once per session (#258)
                UtilOs.CacheDropResult winResult = UtilOs.dropCacheElevated();
                if (winResult == UtilOs.CacheDropResult.CLEARED) return true;
                if (winResult == UtilOs.CacheDropResult.DENIED) return false;
                // UNAVAILABLE: no installed agent or EmptyStandbyList.exe, ask the user
                String message = """
                        \nRun JDiskMark as admin to automatically clear the disk cache.

                        For valid READ benchmarks please clear the disk cache by
                        using EmptyStandbyList.exe or RAMMap.exe utilities.

                        Press OK to continue when disk cache has been cleared.""";
                String devHint = SmartEscalation.untrustedAgentHint();
                if (devHint != null) message += "\n\n" + devHint;
                System.out.println(message);
                try (Scanner scanner = new Scanner(System.in)) {
                    // Block until Enter is pressed
                    scanner.nextLine();
                } catch (java.util.NoSuchElementException ex) {
                    System.err.println("Input stream closed unexpectedly.");
                }
            }
        } else {
            String message = "\nUnrecognized OS: " + App.osName() + "\n" +
                    """
                    For valid READ benchmarks please clear the disk cache now.

                    Removable drives can be disconnected and reconnected.

                    Press OK to continue when disk cache has been cleared.""";
            System.out.println(message);
            try (Scanner scanner = new Scanner(System.in)) {
                // Block until Enter is pressed
                scanner.nextLine();
            } catch (java.util.NoSuchElementException ex) {
                System.err.println("Input stream closed unexpectedly.");
            }
        }
        return true;
    }
}
