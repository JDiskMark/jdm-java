package org.metricus.jdm.model;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.time.LocalDateTime;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** The portal sync marker (#303) must not change the upload payload. */
class BenchmarkUploadMarkerTest {

    @Test
    void uploadMarker_isNotSerialized() {
        Benchmark b = new Benchmark();
        b.recordStartTime();
        b.setUploaded("test.jdiskmark.net", LocalDateTime.now());

        ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());
        ObjectNode json = mapper.valueToTree(b);

        assertFalse(json.has("uploadedAt"));
        assertFalse(json.has("uploadHost"));
        assertFalse(json.has("uploadedTo"));
        assertFalse(json.has("uploaded"));
    }
}
