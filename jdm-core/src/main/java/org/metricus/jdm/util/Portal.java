package org.metricus.jdm.util;

import org.metricus.jdm.model.SmartSnapshot;
import org.metricus.jdm.model.Batch;
import org.metricus.jdm.model.Benchmark;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

import org.metricus.jdm.App;

public class Portal {

    // protocols
    static public final String HTTP = "http://";
    static public final String HTTPS = "https://";
    // resource locators
    static public final String PRODUCTION_UPLOAD_LOCATOR = "www.jdiskmark.net/api/benchmarks/upload";
    static public final String TEST_UPLOAD_LOCATOR = "test.jdiskmark.net/api/benchmarks/upload";
    static public final String LOCAL_UPLOAD_LOCATOR = "localhost:5000/api/benchmarks/upload";
    // SMART upload path (substituted into the active locator at runtime)
    static public final String SMART_UPLOAD_PATH = "/api/smart/upload";
    static public final String BENCHMARK_UPLOAD_PATH = "/api/benchmarks/upload";
    // batch report upload path (#43); the portal endpoint may not exist yet
    static public final String BATCH_UPLOAD_PATH = "/api/batches/upload";

    static public String uploadResourceLocator = TEST_UPLOAD_LOCATOR;
    static public String uploadProtocol = HTTPS;

    // uploads run one at a time (PortalSync), so a server that accepts the
    // connection but never answers must not block the queue; timeouts surface
    // as HttpTimeoutException (an IOException) and the run stays local only
    static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);
    static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(60);

    private static HttpClient newClient() {
        return HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).build();
    }

    /**
     * True when the portal reports the run was already uploaded
     * ({@code 200 {"duplicate": true}}, jdm-web#104).
     */
    static boolean isDuplicateResponse(String body) {
        if (body == null || body.isBlank()) return false;
        try {
            return new ObjectMapper().readTree(body).path("duplicate").asBoolean(false);
        } catch (IOException e) {
            return false;
        }
    }

    public static String getUploadUrl() {
        return uploadProtocol + uploadResourceLocator;
    }

    /**
     * Host (with port when given) of the active upload target, e.g.
     * {@code test.jdiskmark.net}; recorded with each upload (#303).
     */
    public static String getUploadHost() {
        return hostOf(getUploadUrl());
    }

    /** Host (with port when given) of an upload URL, lower case. */
    public static String hostOf(String uploadUrl) {
        try {
            String authority = URI.create(uploadUrl).getAuthority();
            if (authority != null) return authority.toLowerCase();
        } catch (IllegalArgumentException ignored) {
            // fall through to the raw text
        }
        String rest = uploadUrl == null ? "" : uploadUrl.replaceFirst("^[a-zA-Z]+://", "");
        int slash = rest.indexOf('/');
        return (slash >= 0 ? rest.substring(0, slash) : rest).toLowerCase();
    }

    // Helper method to check connectivity to the host
    public static boolean isHostReachable(String host, int port) {
        try (Socket socket = new Socket()) {
            // Connect with a 2-second timeout
            socket.connect(new InetSocketAddress(host, port), 2000);
            return true;
        } catch (IOException e) {
            App.err("IO Exception " + e.getMessage());
            return false; // Host unreachable or port closed
        }
    }

    /** Uploads a benchmark; returns true when the portal accepted it (200/201). */
    public static boolean upload(Benchmark benchmark) {
        return upload(benchmark, getUploadUrl());
    }

    /**
     * Uploads a benchmark to {@code uploadUrl}, so a caller can record the same
     * target it sent to (#303); returns true when the portal accepted it.
     */
    public static boolean upload(Benchmark benchmark, String uploadUrl) {
        URI uploadUri = URI.create(uploadUrl);
        String host = uploadUri.getHost();
        int port = uploadUri.getPort() != -1 ? uploadUri.getPort()
                : "https".equalsIgnoreCase(uploadUri.getScheme()) ? 443 : 80;

        // Pre-upload check: attempt a short socket connect to verify the host is reachable.
        // This avoids the macOS Local Network permission dialog that InetAddress.getLocalHost()
        // would trigger unnecessarily — if there is no network the socket attempt will fail here.
        try {
            if (!isHostReachable(host, port)) {
                App.err("Target host " + host + " is unreachable.");
                return false;
            }
        } catch (SecurityException e) {
            // If a local firewall or security manager blocks the socket attempt
            App.err("Security Error: Connection blocked by local system - " + e.getMessage());
            return false;
        }

        ObjectMapper mapper = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);
        mapper.registerModule(new JavaTimeModule());
        String jsonBody;
        try {
            ObjectNode body = mapper.valueToTree(benchmark);
            body.put("startTimeString", benchmark.getStartTimeOffsetString());
            body.put("timeZone", benchmark.getStartTimeZoneId());
            jsonBody = mapper.writeValueAsString(body);
            HttpClient client = newClient();
            HttpRequest request = HttpRequest.newBuilder()
                    .timeout(REQUEST_TIMEOUT)
                    .uri(URI.create(uploadUrl))
                    .header("Content-Type", "application/json") // Essential for Express to see it
                    .header("Accept", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(jsonBody))
                    .build();

            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

            if (response.statusCode() == 201 || response.statusCode() == 200) {
                if (isDuplicateResponse(response.body())) {
                    App.msg("Benchmark already on " + uploadUrl + ", kept the existing copy.");
                } else {
                    App.msg("Benchmark uploaded successfully to " + uploadUrl);
                }
                return true;
            } else {
                App.err("Error uploading to " + uploadUrl);
                App.err("Upload failed. Status: " + response.statusCode());
                App.err("Server Response: " + response.body());
            }
        } catch (IOException | InterruptedException | IllegalArgumentException ex) {
            if (ex instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            App.err("Error uploading to " + uploadUrl);
            App.err("Error message: " + ex.getMessage(), ex);
        }
        return false;
    }

    /** Returns the upload URL for batch reports (#43), derived from the active benchmark locator. */
    public static String getBatchUploadUrl() {
        return uploadProtocol + uploadResourceLocator.replace(BENCHMARK_UPLOAD_PATH, BATCH_UPLOAD_PATH);
    }

    /**
     * Uploads a batch report (#43): the batch, its note and every run with its
     * status, error and duration; runs reference their benchmarks by id.
     * Returns true when the portal accepted it (200/201). A 404 means the
     * portal does not accept batch reports yet; the batch stays local only.
     */
    public static boolean uploadBatch(Batch batch, String uploadUrl) {
        URI uploadUri = URI.create(uploadUrl);
        String host = uploadUri.getHost();
        int port = uploadUri.getPort() != -1 ? uploadUri.getPort()
                : "https".equalsIgnoreCase(uploadUri.getScheme()) ? 443 : 80;
        try {
            if (!isHostReachable(host, port)) {
                App.err("Target host " + host + " is unreachable.");
                return false;
            }
        } catch (SecurityException e) {
            App.err("Security Error: Connection blocked by local system - " + e.getMessage());
            return false;
        }

        ObjectMapper mapper = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);
        mapper.registerModule(new JavaTimeModule());
        try {
            String jsonBody = mapper.writeValueAsString(batch);
            HttpRequest request = HttpRequest.newBuilder()
                    .timeout(REQUEST_TIMEOUT)
                    .uri(uploadUri)
                    .header("Content-Type", "application/json")
                    .header("Accept", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(jsonBody))
                    .build();
            HttpResponse<String> response = newClient().send(request, HttpResponse.BodyHandlers.ofString());
            int status = response.statusCode();
            if (status == 201 || status == 200) {
                App.msg(isDuplicateResponse(response.body())
                        ? "Batch report already on " + uploadUrl + ", kept the existing copy."
                        : "Batch report uploaded successfully to " + uploadUrl);
                return true;
            }
            if (status == 404) {
                App.msg("The portal at " + host + " does not accept batch reports yet;"
                        + " the batch report stays local only.");
                return false;
            }
            App.err("Error uploading batch report to " + uploadUrl);
            App.err("Upload failed. Status: " + status);
            App.err("Server Response: " + response.body());
        } catch (IOException | InterruptedException | IllegalArgumentException ex) {
            if (ex instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            App.err("Error uploading batch report to " + uploadUrl);
            App.err("Error message: " + ex.getMessage(), ex);
        }
        return false;
    }

    /** Returns the upload URL for SMART snapshots, derived from the active benchmark locator. */
    public static String getSmartUploadUrl() {
        String locator = uploadResourceLocator.replace(BENCHMARK_UPLOAD_PATH, SMART_UPLOAD_PATH);
        return uploadProtocol + locator;
    }

    /**
     * Returns a user-navigable portal URL — just the protocol + host, no API
     * path, and no port number (except localhost where the port is meaningful).
     * Reflects whichever endpoint is currently active (production/test/localhost).
     */
    public static String getPortalBrowseUrl() {
        java.net.URI uri = java.net.URI.create(getUploadUrl());
        String host = uri.getHost();
        if ("localhost".equalsIgnoreCase(host)) {
            int port = uri.getPort();
            return uploadProtocol + "localhost" + (port != -1 ? ":" + port : "");
        }
        return uploadProtocol + host;
    }

    public static void uploadSmart(SmartSnapshot snap) {
        String uploadUrl = getSmartUploadUrl();
        URI uploadUri = URI.create(uploadUrl);
        String host = uploadUri.getHost();
        // Default port: 443 for HTTPS, 80 for HTTP — matches what the server actually listens on.
        int port = uploadUri.getPort() != -1 ? uploadUri.getPort()
                : uploadProtocol.equals(HTTPS) ? 443 : 80;

        // Pre-upload check: use a short socket connect to verify the host is reachable.
        // Avoids InetAddress.getLocalHost() which triggers the macOS Local Network permission
        // dialog unnecessarily — consistent with upload().
        try {
            if (!isHostReachable(host, port)) {
                App.err("Target host " + host + " is unreachable.");
                return;
            }
        } catch (SecurityException e) {
            App.err("Security Error: Connection blocked by local system - " + e.getMessage());
            return;
        }

        ObjectMapper mapper = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);
        String jsonBody;
        try {
            jsonBody = mapper.writeValueAsString(snap);
            HttpClient client = newClient();
            HttpRequest request = HttpRequest.newBuilder()
                    .timeout(REQUEST_TIMEOUT)
                    .uri(URI.create(uploadUrl))
                    .header("Content-Type", "application/json")
                    .header("Accept", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(jsonBody))
                    .build();

            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

            if (response.statusCode() == 201 || response.statusCode() == 200) {
                App.msg("SMART snapshot uploaded successfully to " + uploadUrl);
            } else {
                App.err("Error uploading SMART snapshot to " + uploadUrl);
                App.err("Upload failed. Status: " + response.statusCode());
                App.err("Server Response: " + response.body());
            }
        } catch (IOException | InterruptedException ex) {
            App.err("Error uploading SMART snapshot to " + uploadUrl);
            App.err("Error message: " + ex.getMessage(), ex);
        }
    }
}
