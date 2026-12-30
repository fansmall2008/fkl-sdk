package com.fkl.sdk;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fkl.sdk.TestServer.MockResponse;
import com.fkl.sdk.TestServer.RecordedRequest;
import com.fkl.sdk.exception.FkApiException;
import com.fkl.sdk.exception.FkSdkException;
import com.fkl.sdk.model.BiosEntry;
import com.fkl.sdk.model.BinaryResponse;
import com.fkl.sdk.model.GameDetail;
import com.fkl.sdk.model.GameFileEntry;
import com.fkl.sdk.model.GameFileManifest;
import com.fkl.sdk.model.GamePage;
import com.fkl.sdk.model.Platform;
import com.fkl.sdk.model.PlatformBios;
import com.fkl.sdk.model.RegisterRequest;
import com.fkl.sdk.model.RegisterResponse;
import com.fkl.sdk.model.MetaResponse;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FkClientTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String META_JSON = """
            {"success":true,"protocol":"v1","server":{"name":"Frontend-Killer","version":"2.1"},
             "serviceEnabled":true,
             "capabilities":["platforms","games","gameFiles","bios","files","media","heartbeat"],
             "libraryRevision":"2.1:g1234:5678:v200:300:p10",
             "counts":{"platforms":10,"games":1234,"variants":200},
             "serverTime":1795681800000,"futureField":{"ignored":true}}""";

    private static TestServer server;

    @BeforeAll
    static void startServer() throws IOException {
        server = new TestServer();
    }

    @AfterAll
    static void stopServer() {
        server.close();
    }

    @BeforeEach
    void resetServer() {
        server.requests().clear();
        server.handler(null);
    }

    private static FkClient client() {
        return FkClient.builder()
                .baseUrl(server.url())
                .token("fka_test")
                .retryPolicy(RetryPolicy.none())
                .build();
    }

    private static FkClient fastRetryClient(int maxAttempts) {
        return FkClient.builder()
                .baseUrl(server.url())
                .token("fka_test")
                .retryPolicy(RetryPolicy.builder()
                        .maxAttempts(maxAttempts)
                        .baseDelayMillis(1)
                        .maxDelayMillis(5)
                        .build())
                .build();
    }

    @Test
    void registerSendsJsonAndParsesResponse() throws Exception {
        server.handler(request -> MockResponse.json(200, """
                {"success":true,"protocol":"v1",
                 "server":{"name":"Frontend-Killer","version":"2.1"},
                 "device":{"id":"dev_9f3a","name":"书房 PC","createdAt":"2026-12-26T08:30:00Z"},
                 "token":"fka_abc"}"""));

        FkClient anonymous = FkClient.builder().baseUrl(server.url()).retryPolicy(RetryPolicy.none()).build();
        RegisterResponse response = anonymous.register(
                new RegisterRequest("ABCD2345", "书房 PC", "windows", "x64", "DESKTOP-001", "0.1.0"));

        assertEquals("v1", response.protocol());
        assertEquals("2.1", response.server().version());
        assertEquals("dev_9f3a", response.device().id());
        assertEquals("fka_abc", response.token());

        RecordedRequest request = server.lastRequest();
        assertEquals("POST", request.method());
        assertEquals("/api/agent/v1/register", request.path());
        assertNull(request.header("Authorization"));
        assertTrue(request.header("Content-Type").startsWith("application/json"));
        JsonNode body = JSON.readTree(request.body());
        assertEquals("ABCD2345", body.get("pairCode").asText());
        assertEquals("windows", body.get("os").asText());
    }

    @Test
    void registerRequiresPairCode() {
        assertThrows(IllegalArgumentException.class,
                () -> client().register(new RegisterRequest(" ", null, null, null, null, null)));
        assertTrue(server.requests().isEmpty());
    }

    @Test
    void metaParsesResponseAndSendsBearer() {
        server.handler(request -> MockResponse.json(200, META_JSON));

        MetaResponse meta = client().meta();

        assertEquals("v1", meta.protocol());
        assertEquals("Frontend-Killer", meta.server().name());
        assertTrue(meta.serviceEnabled());
        assertEquals(7, meta.capabilities().size());
        assertEquals("2.1:g1234:5678:v200:300:p10", meta.libraryRevision());
        assertEquals(1234L, meta.counts().games());
        assertEquals(1795681800000L, meta.serverTime());

        RecordedRequest request = server.lastRequest();
        assertEquals("GET", request.method());
        assertEquals("/api/agent/v1/meta", request.path());
        assertEquals("Bearer fka_test", request.header("Authorization"));
    }

    @Test
    void missingTokenFailsBeforeAnyRequest() {
        FkClient anonymous = FkClient.builder().baseUrl(server.url()).retryPolicy(RetryPolicy.none()).build();
        assertFalse(anonymous.hasToken());
        assertThrows(FkSdkException.class, anonymous::meta);
        assertTrue(server.requests().isEmpty());
    }

    @Test
    void errorEnvelopeMapsToFkApiException() {
        server.handler(request -> MockResponse.json(401,
                "{\"success\":false,\"code\":\"TOKEN_REVOKED\",\"message\":\"token revoked\"}"));

        FkApiException error = assertThrows(FkApiException.class, () -> client().meta());
        assertEquals(401, error.httpStatus());
        assertEquals("TOKEN_REVOKED", error.code());
        assertEquals("token revoked", error.getMessage());
    }

    @Test
    void serviceDisabledMapsToFkApiException() {
        server.handler(request -> MockResponse.json(403,
                "{\"success\":false,\"code\":\"SERVICE_DISABLED\",\"message\":\"service disabled\"}"));

        FkApiException error = assertThrows(FkApiException.class, () -> client().meta());
        assertEquals(403, error.httpStatus());
        assertEquals("SERVICE_DISABLED", error.code());
    }

    @Test
    void retriesOn429And5xxThenSucceeds() {
        Deque<Integer> statuses = new ArrayDeque<>(List.of(429, 500, 200));
        server.handler(request -> {
            int status = statuses.poll();
            if (status == 200) {
                return MockResponse.json(200, META_JSON);
            }
            return MockResponse.json(status,
                    "{\"success\":false,\"code\":\"RATE_LIMITED\",\"message\":\"slow down\"}",
                    Map.of("Retry-After", "0"));
        });

        MetaResponse meta = fastRetryClient(3).meta();
        assertEquals("v1", meta.protocol());
        assertEquals(3, server.requests().size());
    }

    @Test
    void retriesExhaustedReturnsLastApiError() {
        server.handler(request -> MockResponse.json(500,
                "{\"success\":false,\"code\":\"INTERNAL_ERROR\",\"message\":\"boom\"}"));

        FkApiException error = assertThrows(FkApiException.class, () -> fastRetryClient(2).meta());
        assertEquals(500, error.httpStatus());
        assertEquals("INTERNAL_ERROR", error.code());
        assertEquals(2, server.requests().size());
    }

    @Test
    void registerIsNotRetried() {
        server.handler(request -> MockResponse.json(429,
                "{\"success\":false,\"code\":\"RATE_LIMITED\",\"message\":\"slow down\"}"));

        FkApiException error = assertThrows(FkApiException.class, () -> fastRetryClient(3)
                .register(new RegisterRequest("ABCD2345", null, null, null, null, null)));
        assertEquals("RATE_LIMITED", error.code());
        assertEquals(1, server.requests().size());
    }

    @Test
    void platformsParsesList() {
        server.handler(request -> MockResponse.json(200, """
                {"success":true,"platforms":[
                  {"id":3,"name":"PlayStation","system":"psx","systemId":57,"systemKey":"psx","gameCount":120,
                   "iconUrl":"/api/agent/v1/platforms/3/icon"},
                  {"id":4,"name":"Nintendo 64","system":"n64","systemId":2,"systemKey":null,"gameCount":30,"iconUrl":null}
                ]}"""));

        List<Platform> platforms = client().platforms();

        assertEquals(2, platforms.size());
        Platform first = platforms.get(0);
        assertEquals(3L, first.id());
        assertEquals("psx", first.systemKey());
        assertEquals(120L, first.gameCount());
        assertEquals("/api/agent/v1/platforms/3/icon", first.iconUrl());
        assertNull(platforms.get(1).systemKey());
        assertNull(platforms.get(1).iconUrl());
        assertEquals("/api/agent/v1/platforms", server.lastRequest().path());
    }

    @Test
    void platformBiosParsesEntries() {
        server.handler(request -> MockResponse.json(200, """
                {"success":true,"platformId":3,"systemKey":"psx","hasBiosTable":true,
                 "biosRequiredSatisfied":true,"missingRequired":[],
                 "entries":[{"file":"scph5501.bin","desc":"BIOS (US)","requirement":"required",
                   "md5":"490f666e1afb15b7362b406ed1cea246","region":"US","coreOnly":null,"alias":null,
                   "installed":true,"verification":"verified","sizeBytes":524288,
                   "fileMd5":"490f666e1afb15b7362b406ed1cea246",
                   "fileId":"eyJ0IjoiYiIsInMiOiJwc3giLCJmIjoic2NwaDU1MDEuYmluIn0"}]}"""));

        PlatformBios bios = client().platformBios(3);

        assertTrue(bios.hasBiosTable());
        assertTrue(bios.biosRequiredSatisfied());
        assertEquals("psx", bios.systemKey());
        assertTrue(bios.missingRequired().isEmpty());
        BiosEntry entry = bios.entries().get(0);
        assertEquals("scph5501.bin", entry.file());
        assertEquals("required", entry.requirement());
        assertEquals("verified", entry.verification());
        assertEquals(524288L, entry.sizeBytes());
        assertEquals("eyJ0IjoiYiIsInMiOiJwc3giLCJmIjoic2NwaDU1MDEuYmluIn0", entry.fileId());
        assertEquals("/api/agent/v1/platforms/3/bios", server.lastRequest().path());
    }

    @Test
    void gamesSendsQueryParameters() {
        server.handler(request -> MockResponse.json(200, """
                {"success":true,"page":2,"pageSize":50,"total":1234,"totalPages":25,
                 "games":[{"id":101,"name":"Chrono Cross","platformId":3,"platformName":"PlayStation",
                   "systemKey":"psx","fileName":"Chrono Cross (USA).chd","fileExists":true,
                   "coverUrl":"/api/agent/v1/media/101/box2d"}]}"""));

        GamePage page = client().games(3L, "chrono cross", 2, 50);

        assertEquals(2, page.page());
        assertEquals(50, page.pageSize());
        assertEquals(1234L, page.total());
        assertEquals(25, page.totalPages());
        assertEquals(1, page.games().size());
        assertEquals("Chrono Cross (USA).chd", page.games().get(0).fileName());
        assertEquals("/api/agent/v1/media/101/box2d", page.games().get(0).coverUrl());

        RecordedRequest request = server.lastRequest();
        assertEquals("/api/agent/v1/games", request.path());
        assertNotNull(request.query());
        assertTrue(request.query().contains("platformId=3"));
        assertTrue(request.query().contains("search=chrono+cross"));
        assertTrue(request.query().contains("page=2"));
        assertTrue(request.query().contains("pageSize=50"));
    }

    @Test
    void gameDetailParsesVersionsAndMedia() {
        server.handler(request -> MockResponse.json(200, """
                {"success":true,"game":{"id":101,"gameId":"psx-001","name":"Chrono Cross",
                 "translatedName":null,"desc":"...","translatedDesc":null,
                 "platformId":3,"platformName":"PlayStation","systemId":57,"systemKey":"psx",
                 "developer":"Square","publisher":"Square","genre":"RPG","players":"1",
                 "rating":0.85,"releaseDate":"1999-11-18","fileName":"Chrono Cross (USA).chd",
                 "multiFile":false,
                 "versions":[
                   {"format":"","label":"默认格式","fileName":"Chrono Cross (USA).chd","sizeBytes":601234567,"isDefault":true,"exists":true},
                   {"format":"chd","label":"CHD","fileName":"Chrono Cross (USA).chd","sizeBytes":412345678,"isDefault":false,"exists":true}],
                 "media":{"box2d":"/api/agent/v1/media/101/box2d","wheel":"/api/agent/v1/media/101/wheel",
                   "ss":"/api/agent/v1/media/101/ss"}}}"""));

        GameDetail detail = client().game(101);

        assertEquals(101L, detail.id());
        assertEquals("psx-001", detail.gameId());
        assertEquals(0.85, detail.rating());
        assertFalse(detail.multiFile());
        assertEquals(2, detail.versions().size());
        assertEquals("", detail.versions().get(0).format());
        assertTrue(detail.versions().get(0).isDefault());
        assertEquals("chd", detail.versions().get(1).format());
        assertEquals(3, detail.media().size());
        assertEquals("/api/agent/v1/media/101/box2d", detail.media().get("box2d"));
        assertEquals("/api/agent/v1/games/101", server.lastRequest().path());
    }

    @Test
    void gameFilesParsesManifestAndVersionQuery() {
        server.handler(request -> MockResponse.json(200, """
                {"success":true,"gameId":101,"version":"chd","versionLabel":"CHD","multiFile":false,
                 "files":[{"fileId":"eyJ0IjoiZyIsImciOjEwMSwidiI6IiIsImkiOjB9","role":"main",
                   "fileName":"Chrono Cross (USA).chd","relativePath":"Chrono Cross (USA).chd",
                   "sizeBytes":601234567,"modifiedAt":1795000000000,"md5":null,"crc32":null}]}"""));

        GameFileManifest manifest = client().gameFiles(101, "chd");

        assertEquals(101L, manifest.gameId());
        assertEquals("chd", manifest.version());
        assertEquals("CHD", manifest.versionLabel());
        assertFalse(manifest.multiFile());
        GameFileEntry entry = manifest.files().get(0);
        assertEquals("main", entry.role());
        assertEquals(601234567L, entry.sizeBytes());
        assertEquals(1795000000000L, entry.modifiedAt());
        assertNull(entry.md5());
        assertEquals("eyJ0IjoiZyIsImciOjEwMSwidiI6IiIsImkiOjB9", entry.fileId());

        RecordedRequest request = server.lastRequest();
        assertEquals("/api/agent/v1/games/101/files", request.path());
        assertTrue(request.query().contains("version=chd"));
    }

    @Test
    void conditionalBinaryRequestsSupport304() {
        byte[] icon = {1, 2, 3};
        server.handler(request -> {
            if ("\"v1\"".equals(request.header("If-None-Match"))) {
                return MockResponse.bytes(304, Map.of("ETag", "\"v1\""), new byte[0]);
            }
            return MockResponse.bytes(200,
                    Map.of("Content-Type", "image/png", "ETag", "\"v1\""), icon);
        });

        BinaryResponse first = client().getPlatformIcon(3, null);
        assertEquals(200, first.status());
        assertArrayEquals(icon, first.body());
        assertEquals("image/png", first.contentType());
        assertEquals("\"v1\"", first.etag());
        assertNull(server.lastRequest().header("If-None-Match"));
        assertEquals("/api/agent/v1/platforms/3/icon", server.lastRequest().path());

        BinaryResponse second = client().getPlatformIcon(3, first.etag());
        assertTrue(second.notModified());
        assertNull(second.body());
        assertEquals("\"v1\"", second.etag());
        assertEquals("\"v1\"", server.lastRequest().header("If-None-Match"));
    }

    @Test
    void mediaConditionalRequestTargetsMediaPath() {
        byte[] cover = {9, 8, 7};
        server.handler(request -> MockResponse.bytes(200,
                Map.of("Content-Type", "image/jpeg", "ETag", "\"m1\""), cover));

        BinaryResponse response = client().getMedia(101, "box2d", null);

        assertEquals(200, response.status());
        assertArrayEquals(cover, response.body());
        assertEquals("/api/agent/v1/media/101/box2d", server.lastRequest().path());
    }

    @Test
    void missingMediaMapsToFkApiException() {
        server.handler(request -> MockResponse.json(404,
                "{\"success\":false,\"code\":\"MEDIA_NOT_FOUND\",\"message\":\"no media\"}"));

        FkApiException error = assertThrows(FkApiException.class, () -> client().getMedia(101, "wheel", null));
        assertEquals(404, error.httpStatus());
        assertEquals("MEDIA_NOT_FOUND", error.code());
    }

    @Test
    void withTokenCreatesAuthorizedCopy() {
        server.handler(request -> MockResponse.json(200, META_JSON));

        FkClient original = client();
        FkClient other = original.withToken("fka_other");
        other.meta();
        assertEquals("Bearer fka_other", server.lastRequest().header("Authorization"));

        original.meta();
        assertEquals("Bearer fka_test", server.lastRequest().header("Authorization"));
    }

    @Test
    void baseUrlIsNormalized() {
        assertEquals(server.url() + "/api/agent/v1",
                FkClient.builder().baseUrl(server.url()).build().baseUrl());
        assertEquals(server.url() + "/api/agent/v1",
                FkClient.builder().baseUrl(server.url() + "/").build().baseUrl());
        assertEquals(server.url() + "/api/agent/v1",
                FkClient.builder().baseUrl(server.url() + "/api/agent/v1").build().baseUrl());
        assertThrows(IllegalArgumentException.class,
                () -> FkClient.builder().baseUrl("ftp://example.com").build());
        assertThrows(IllegalArgumentException.class,
                () -> FkClient.builder().baseUrl("  ").build());
    }
}
