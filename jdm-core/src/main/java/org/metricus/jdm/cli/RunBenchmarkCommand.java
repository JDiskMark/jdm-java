package org.metricus.jdm.cli;

import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine;
import picocli.CommandLine.Spec;
import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.concurrent.Callable;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.stream.Collectors;

import jdiskmark.App;
import org.metricus.jdm.model.Benchmark.BenchmarkType;
import org.metricus.jdm.model.Benchmark.BlockSequence;
import jdiskmark.App.IoEngine;
import org.metricus.jdm.model.BenchmarkProfile;
import org.metricus.jdm.core.BenchmarkRunner;
import org.metricus.jdm.core.GcDetector;


@Command(name = "run", description = "Starts a disk benchmark test with specified parameters.")
public class RunBenchmarkCommand implements Callable<Integer> {

    public static final String ANSI_HIDE_CURSOR = "\u001b[?25l";
    public static final String ANSI_SHOW_CURSOR = "\u001b[?25h";
    
    // --- PICOCLI INJECTION ---
    @Spec 
    CommandLine.Model.CommandSpec spec;
    
    // --- Profile selection ---
    
    @Option(names = {"-p", "--profile"},
        // This forces the help menu to show the actual Enum constants
        completionCandidates = ProfileCandidates.class, 
        description = "Profile: ${COMPLETION-CANDIDATES}. (Default: ${DEFAULT-VALUE})",
        defaultValue = "QUICK_TEST")
    BenchmarkProfile profile;

    // Helper class to provide the symbols to the help menu
    static class ProfileCandidates extends ArrayList<String> {
        ProfileCandidates() {
            super(Arrays.stream(BenchmarkProfile.values())
                        .map(Enum::name)
                        .collect(Collectors.toList())); 
        }
    }
    
    // --- Profile Workload Definition ---
    
@Option(names = {"-t", "--type"},
            completionCandidates = TypeCandidates.class,
            description = "Benchmark type: ${COMPLETION-CANDIDATES}. (Profile default used if not specified)",
            defaultValue = "WRITE")
    BenchmarkType benchmarkType;

    static class TypeCandidates extends ArrayList<String> {
        TypeCandidates() {
            super(Arrays.stream(BenchmarkType.values()).map(Enum::name).collect(Collectors.toList()));
        }
    }

    @Option(names = {"-T", "--threads"}, 
            description = "Number of threads to use for testing. (Profile default used if not specified)",
            defaultValue = "1")
    int numOfThreads;

    @Option(names = {"-o", "--order"}, 
            completionCandidates = OrderCandidates.class,
            description = "Block order: ${COMPLETION-CANDIDATES}. (Profile default used if not specified)",
            defaultValue = "SEQUENTIAL")
    BlockSequence blockSequence;

    static class OrderCandidates extends ArrayList<String> {
        OrderCandidates() {
            super(Arrays.stream(BlockSequence.values()).map(Enum::name).collect(Collectors.toList()));
        }
    }

    @Option(names = {"-b", "--blocks"},
            description = "Number of blocks/chunks per sample. (Profile default used if not specified)",
            defaultValue = "32")
    int numOfBlocks;

    @Option(names = {"-z", "--block-size"},
            description = "Size of a block/chunk in Kilobytes (KB). (Profile default used if not specified)",
            defaultValue = "512")
    int blockSizeKb;

    @Option(names = {"-n", "--samples"},
            description = "Total number of samples/files to write/read. (Profile default used if not specified)",
            defaultValue = "200")
    int numOfSamples;

    // --- Profile IO Strategy ---

    @Option(names = {"-i", "--io-engine"},
            completionCandidates = EngineCandidates.class,
            description = "I/O Engine: ${COMPLETION-CANDIDATES}. (Profile default used if not specified)",
            defaultValue = "MODERN")
    IoEngine ioEngine;

    static class EngineCandidates extends ArrayList<String> {
        EngineCandidates() {
            super(Arrays.stream(IoEngine.values()).map(Enum::name).collect(Collectors.toList()));
        }
    }

    @Option(names = {"-d", "--direct"},
            description = "Enable Direct I/O (bypass OS cache). Only works with MODERN engine.")
    boolean directEnable = false;

    @Option(names = {"--direct-lock"},
            description = "Windows FAT32/exFAT drives: what to do when Direct I/O would keep test files "
                    + "locked until JDiskMark exits: buffered (Direct I/O off; clear the disk "
                    + "cache before READ) or keep (keep Direct I/O; test data is removed on exit).")
    String directLock;

    @Option(names = {"-y", "--write-sync"},
            description = "Enable Write Sync (flush to disk).")
    boolean writeSyncEnable = false;

    @Option(names = {"-a", "--alignment"},
            completionCandidates = AlignmentCandidates.class,
            description = "Sector alignment: ${COMPLETION-CANDIDATES}. (Profile default used if not specified)",
            defaultValue = "NONE")
    App.SectorAlignment sectorAlignment;

    static class AlignmentCandidates extends ArrayList<String> {
        AlignmentCandidates() {
            super(Arrays.stream(App.SectorAlignment.values()).map(Enum::name).collect(Collectors.toList()));
        }
    }

    @Option(names = {"-m", "--multi-file"},
            description = "Create a new file for every sample instead of using one large file.")
    boolean multiFile = false;
    
    // --- Environmental and Persistance ---
    
    @Option(names = {"-l", "--location"},
            description = "The directory path where test files will be created.",
            defaultValue = "${user.home}")
    File locationDir;
    
    @Option(names = {"-e", "--export"},
            description = "The output file to export benchmark results in json format.")
    File exportPath;

    @Option(names = {"-s", "--save"}, description = "Enable saving the benchmark results to the database.")
    boolean save = false;
    
    @Option(names = {"-c", "--clean"}, description = "Remove existing JDiskMark data directory before starting.")
    boolean autoRemoveData = false;

    // --- Utility and Diagnostics ---
    
    @Option(names = {"-h", "--help"}, usageHelp = true, description = "Display this help and exit.")
    boolean helpRequested;
    
    @Option(names = {"-v", "--verbose"}, description = "Enable detailed logging.")
    boolean verbose = false;

    @Option(names = {"-g", "--gc-retry"},
            description = "Retry a sample if a GC event is detected during measurement (up to 3 retries).")
    boolean gcRetryEnabled = false;

    // overrides to profile-controlled parameters
    private void applyOverrides(CommandLine.ParseResult pr) {
        // Workload Definition
        if (pr.hasMatchedOption("--type"))         App.benchmarkType = benchmarkType;
        if (pr.hasMatchedOption("--threads"))      App.numOfThreads = numOfThreads;
        if (pr.hasMatchedOption("--order"))        App.blockSequence = blockSequence;
        if (pr.hasMatchedOption("--blocks"))       App.numOfBlocks = numOfBlocks;
        if (pr.hasMatchedOption("--block-size"))   App.blockSizeKb = blockSizeKb;
        if (pr.hasMatchedOption("--samples"))      App.numOfSamples = numOfSamples;
        // IO Strategy
        if (pr.hasMatchedOption("--io-engine"))    App.ioEngine = ioEngine;
        if (pr.hasMatchedOption("--direct"))       App.directEnable = directEnable;
        if (pr.hasMatchedOption("--write-sync"))   App.writeSyncEnable = writeSyncEnable;
        if (pr.hasMatchedOption("--alignment"))    App.sectorAlignment = sectorAlignment;
        if (pr.hasMatchedOption("--multi-file"))   App.multiFile = multiFile;
    }
    
    @Override
    public Integer call() {
        if (helpRequested) {
            return 0; // Return 0 (Success) immediately after help is printed
        }
        try {
            // configure the profile
            System.out.println("loading profile: " + profile.getName());
            App.loadProfile(profile);
            // apply profile parameter overrides
            applyOverrides(spec.commandLine().getParseResult());
            if (directLock != null) {
                App.directLockChoice = switch (directLock.toLowerCase()) {
                    case "buffered" -> BenchmarkRunner.DirectLockChoice.BUFFERED;
                    case "keep" -> BenchmarkRunner.DirectLockChoice.KEEP;
                    default -> throw new CommandLine.ParameterException(spec.commandLine(),
                            "Invalid value for --direct-lock: '" + directLock
                                    + "' (expected buffered or keep)");
                };
            }
            // environment and persistance
            App.setLocationDir(locationDir);
            App.autoRemoveData = autoRemoveData;
            App.verbose = verbose;
            App.autoSave = save;
            App.exportPath = exportPath;
            GcDetector.gcRetryEnabled = gcRetryEnabled;

            // Initialization and Start
            if (App.verbose) {
                System.out.println("--- Starting JDiskMark Benchmark (CLI) ---");
            }
            
            App.init();
            
            if (App.verbose) {
                System.out.println(App.getConfigString());
                System.out.println("Benchmark initiated successfully. Starting execution...");
            }
            
            try {
                System.out.print(ANSI_HIDE_CURSOR);
                App.startBenchmark();
                App.waitBenchmarkDone();
            } finally {
                System.out.print(ANSI_SHOW_CURSOR);
            }
            return App.benchmark != null ? 0 : 1;
            
        } catch (RuntimeException e) {
            System.err.println("Error running benchmark: " + e.getMessage());
            Logger.getLogger(RunBenchmarkCommand.class.getName()).log(Level.SEVERE, "Trace:", e);
            return 1; // Failure exit code
        }
    }
}