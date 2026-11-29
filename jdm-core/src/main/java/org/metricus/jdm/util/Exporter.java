package org.metricus.jdm.util;

import org.metricus.jdm.model.Benchmark;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.dataformat.yaml.YAMLGenerator;
import com.fasterxml.jackson.dataformat.yaml.YAMLMapper;
import com.fasterxml.jackson.dataformat.csv.CsvMapper;
import com.fasterxml.jackson.dataformat.csv.CsvSchema;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Map;
import jdiskmark.App;

/**
 * Writes benchmarks to JSON, YAML and CSV. Has no UI; the GUI export flow is
 * in {@code ui.ExportDialogs}.
 */
public class Exporter {
    
    public enum ExportFormat {
        JSON("json"),
        YAML("yml"),
        CSV("csv");
        private final String extension;
        ExportFormat(String extension) {
            this.extension = extension;
        }
        public String getExtension() {
            return extension;
        }
    }
    
    private static final TypeReference<Map<String, Object>> MAP_TYPE = 
            new TypeReference<Map<String, Object>>() {};

    private static final int MAX_MODEL_LENGTH = 20;
    
    /**
     * Serializes a Benchmark object to a JSON file.
     * @param benchmark The Benchmark object to serialize.
     * @param filePath The path to the output JSON file.
     * @throws IOException If an error occurs during file writing.
     */
    public static void writeBenchmarkToJson(Benchmark benchmark, String filePath) throws IOException {
        ObjectMapper mapper = new ObjectMapper();
        // Register the module for Java 8 Date/Time types (LocalDateTime, Duration)
        mapper.registerModule(new JavaTimeModule());
        // Configure for pretty printing
        mapper.enable(SerializationFeature.INDENT_OUTPUT);
        // Do not fail when properties are missing
        mapper.configure(SerializationFeature.FAIL_ON_EMPTY_BEANS, false);
        // Write the object to the file
        mapper.writeValue(new File(filePath), benchmark);
        
        App.msg("Successfully exported: " + filePath);
    }
    
    /**
     * Exports the given {@link Benchmark} to the specified file in the chosen format.
     * <p>
     * For {@link ExportFormat#JSON} and {@link ExportFormat#YAML}, this method uses a Jackson
     * {@link ObjectMapper} (or {@link YAMLMapper}) configured for Java time types and pretty
     * printing. For {@link ExportFormat#CSV}, it delegates to the CSV-specific export logic.
     *
     * @param benchmark  the benchmark data to export
     * @param fileToSave the target file where the benchmark will be written
     * @param format     the export format to use (JSON, YAML, or CSV)
     * @throws IOException if an error occurs while writing the benchmark to the file
     */
    public static void writeBenchmark(Benchmark benchmark, File fileToSave, ExportFormat format) throws IOException {

        // 1. Initialize mapper
        ObjectMapper mapper;
        switch(format) {
            case YAML -> {
                mapper = new YAMLMapper();
                // remove the "---" document start for a cleaner look
                ((YAMLMapper) mapper).disable(YAMLGenerator.Feature.WRITE_DOC_START_MARKER);
            }
            case CSV -> mapper = new CsvMapper();
            default -> mapper = new ObjectMapper(); // JSON mapper
        }
        
        // 2. Write the file
        String path = fileToSave.getAbsolutePath();
        if (format == ExportFormat.JSON || format == ExportFormat.YAML) {
            mapper.registerModule(new JavaTimeModule());
            mapper.enable(SerializationFeature.INDENT_OUTPUT);
            mapper.configure(SerializationFeature.FAIL_ON_EMPTY_BEANS, false);
            mapper.writeValue(fileToSave, benchmark);
        } else if (format == ExportFormat.CSV) {
            writeBenchmarkToCsv(mapper, benchmark, path);
        }
        App.msg("Successfully exported to: " + path);
    }
    
    // Keep the CSV logic separate since it requires flattening the nested arrays
    private static void writeBenchmarkToCsv(ObjectMapper mapper, Benchmark benchmark, String filePath) throws IOException {
        mapper.registerModule(new JavaTimeModule());

        // 1. Flatten samples and inject the ioMode from the parent operation
        // Convert Sample object to a Map so we can dynamically add the "ioMode" column
        var data = benchmark.getOperations().stream()
                .flatMap(op -> op.getSamples().stream().map(s -> {
                    java.util.Map<String, Object> row = mapper.convertValue(s, MAP_TYPE);
                    row.put("ioMode", op.getIoMode()); // Injects "READ" or "WRITE"
                    return row;
                }))
                .toList();

        // 2. Define the schema to match existing columns + the new ioMode
        CsvSchema schema = CsvSchema.builder()
                .addColumn("sn")      // Sample Number
                .addColumn("ioMode")  // IO Type
                .addColumn("bw")      // Bandwidth
                .addColumn("bt")      // Bandwidth Trend
                .addColumn("la")      // Latency
                .addColumn("lt")      // Latency Trend
                .addColumn("mn")      // Bandwidth Min
                .addColumn("mx")      // Bandwidth Max
                .build().withHeader();

        // 3. Write metadata header followed by the CSV data
        try (java.io.BufferedWriter writer = new java.io.BufferedWriter(new java.io.FileWriter(filePath, StandardCharsets.UTF_8))) {
            // Benchmark Parameter Summary
            writer.write("# JDiskMark " + App.VERSION + " Benchmark Summary\n");
            writer.write("# ---------------------------\n");
            writer.write("# Date: " + benchmark.getStartTimeString() + "\n");
            writer.write("# Model: " + benchmark.getDriveInfo().getDriveModel() + "\n");
            writer.write("# Profile: " + benchmark.getConfig().getProfile() + "\n");
            writer.write("# Type: " + benchmark.getConfig().getBenchmarkType() + "\n");
            writer.write("# Threads: " + benchmark.getConfig().getNumThreads() + "\n");
            writer.write("# Order: " + benchmark.getConfig().getBlockOrder() + "\n");
            writer.write("# Blocks: " + benchmark.getConfig().getNumBlocks() + "\n");
            writer.write("# BlockSize: " + benchmark.getConfig().getBlockSize() + "\n");
            writer.write("# Samples: " + benchmark.getConfig().getNumSamples() + "\n");
            
            // Operation Results Summary
            for (var op : benchmark.getOperations()) {
                writer.write(String.format("# %s Result: bw %.2f MB/s, lat %.2f ms, iops %s\n", 
                        op.getIoMode(), op.getBandwidth(), op.getLatency(), op.getIops()));
            }
            writer.write("# ---------------------------\n\n");
            
            // 4. Write the actual CSV data rows
            mapper.writer(schema).writeValue(writer, data);
        }
    }
    
    /**
     * Serializes a Benchmark object to a JSON String.
     * @param benchmark The Benchmark object to serialize.
     * @return The JSON string representation.
     * @throws IOException 
     */
    public static String convertBenchmarkToJsonString(Benchmark benchmark) throws IOException {
        ObjectMapper mapper = new ObjectMapper();
        mapper.registerModule(new JavaTimeModule());
        mapper.enable(SerializationFeature.INDENT_OUTPUT);
        mapper.configure(SerializationFeature.FAIL_ON_EMPTY_BEANS, false);
        return mapper.writeValueAsString(benchmark);
    }
    
    /**
     * Default export folder, {@code ~/Documents/JDiskMark}, created if missing.
     * @return the export folder
     */
    public static File defaultExportDir() {
        String userHome = System.getProperty("user.home");
        File exportDir = new File(userHome + File.separator + "Documents" + File.separator + "JDiskMark");
        if (!exportDir.exists()) {
            exportDir.mkdirs();
        }
        return exportDir;
    }

    /**
     * Default export file name, {@code jdm_<model>_<yyyy-MM-dd_HHmm>.<ext>}, with
     * the drive model sanitized and truncated to 20 characters.
     * @param benchmark the benchmark being exported
     * @param format the export format
     * @return the file name, without a directory
     */
    public static String defaultFileName(Benchmark benchmark, ExportFormat format) {
        String rawModel = benchmark.getDriveInfo().getDriveModel();
        if (rawModel == null || rawModel.isBlank()) rawModel = "unknown";
        String sanitizedModel = rawModel.trim()
                                .replaceAll("\\s+", ".")
                                .replaceAll("[^a-zA-Z0-9.]", "");
        String truncatedModel = sanitizedModel.substring(0, Math.min(sanitizedModel.length(), MAX_MODEL_LENGTH));
        truncatedModel = truncatedModel.replaceAll("^\\.+|\\.+$", "");
        String timeStamp = new SimpleDateFormat("yyyy-MM-dd_HHmm").format(new Date());
        return "jdm_" + truncatedModel + "_" + timeStamp + "." + format.getExtension();
    }

    /**
     * Appends the format's extension when {@code file} doesn't already end with it.
     * @param file the chosen file
     * @param format the export format
     * @return {@code file}, or a file with the extension appended
     */
    public static File withExtension(File file, ExportFormat format) {
        String path = file.getAbsolutePath();
        String ext = format.getExtension();
        if (!path.toLowerCase().endsWith("." + ext)) {
            return new File(path + "." + ext);
        }
        return file;
    }
}