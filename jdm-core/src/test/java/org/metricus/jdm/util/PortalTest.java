package org.metricus.jdm.util;

import org.metricus.jdm.util.Portal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for Portal URL construction.
 * These tests are headless-safe and make no network calls.
 */
class PortalTest {

    @BeforeEach
    void resetDefaults() {
        // Restore defaults before each test so tests don't bleed into each other
        Portal.uploadProtocol = Portal.HTTP;
        Portal.uploadResourceLocator = Portal.LOCAL_UPLOAD_LOCATOR;
    }

    @Test
    void getUploadUrl_defaultConfig_returnsLocalHttpUrl() {
        String url = Portal.getUploadUrl();
        assertEquals("http://localhost:5000/api/benchmarks/upload", url);
    }

    @Test
    void getUploadUrl_productionLocatorWithHttps_returnsProductionUrl() {
        Portal.uploadResourceLocator = Portal.PRODUCTION_UPLOAD_LOCATOR;
        Portal.uploadProtocol = Portal.HTTPS;
        assertEquals("https://www.jdiskmark.net/api/benchmarks/upload", Portal.getUploadUrl());
    }

    @Test
    void getUploadUrl_testLocatorWithHttps_returnsTestUrl() {
        Portal.uploadResourceLocator = Portal.TEST_UPLOAD_LOCATOR;
        Portal.uploadProtocol = Portal.HTTPS;
        assertEquals("https://test.jdiskmark.net/api/benchmarks/upload", Portal.getUploadUrl());
    }

    @Test
    void getUploadUrl_customProtocolAndLocator_concatenatesBoth() {
        Portal.uploadProtocol = "ftp://";
        Portal.uploadResourceLocator = "somehost:9000/api";
        assertEquals("ftp://somehost:9000/api", Portal.getUploadUrl());
    }

    @Test
    void getUploadHost_returnsAuthorityOfActiveTarget() {
        assertEquals("localhost:5000", Portal.getUploadHost());
        Portal.uploadProtocol = Portal.HTTPS;
        Portal.uploadResourceLocator = Portal.TEST_UPLOAD_LOCATOR;
        assertEquals("test.jdiskmark.net", Portal.getUploadHost());
        Portal.uploadResourceLocator = Portal.PRODUCTION_UPLOAD_LOCATOR;
        assertEquals("www.jdiskmark.net", Portal.getUploadHost());
    }

    @Test
    void hostOf_matchesTheUrlItWasGiven() {
        assertEquals("test.jdiskmark.net", Portal.hostOf("https://test.jdiskmark.net/api/benchmarks/upload"));
        assertEquals("localhost:5000", Portal.hostOf("http://localhost:5000/api/benchmarks/upload"));
    }

    @Test
    void isDuplicateResponse_onlyForPortalDuplicateFlag() {
        assertTrue(Portal.isDuplicateResponse("{\"_id\":\"abc\",\"duplicate\":true}"));
        assertFalse(Portal.isDuplicateResponse("{\"_id\":\"abc\",\"username\":\"anonymous\"}"));
        assertFalse(Portal.isDuplicateResponse(""));
        assertFalse(Portal.isDuplicateResponse("not json"));
        assertFalse(Portal.isDuplicateResponse(null));
    }
}
