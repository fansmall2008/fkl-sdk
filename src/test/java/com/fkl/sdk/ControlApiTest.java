package com.fkl.sdk;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fkl.sdk.TestServer.MockResponse;
import com.fkl.sdk.TestServer.RecordedRequest;
import com.fkl.sdk.exception.FkApiException;
import com.fkl.sdk.model.CommandResult;
import com.fkl.sdk.model.CommandResultResponse;
import com.fkl.sdk.model.HeartbeatRequest;
import com.fkl.sdk.model.HeartbeatResponse;
import com.fkl.sdk.model.MetaResponse;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ControlApiTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String HEARTBEAT_JSON = "{\"success\":true,\"serverTime\":1795681800000,\"protocol\":\"v1\"}";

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

    @Test
    void heartbeatReportsExtendedFields() throws Exception {
        server.handler(request -> MockResponse.json(200, HEARTBEAT_JSON));

        HeartbeatResponse response = client().heartbeat(HeartbeatRequest.builder()
                .agentVersion("0.2.0")
                .playableSystems(List.of("psx", "snes"))
                .runningGameId(101L)
                .build());

        assertEquals("v1", response.protocol());
        assertEquals(1795681800000L, response.serverTime());
        RecordedRequest request = server.lastRequest();
        assertEquals("POST", request.method());
        assertEquals("/api/agent/v1/heartbeat", request.path());
        assertEquals("Bearer fka_test", request.header("Authorization"));
        JsonNode body = JSON.readTree(request.body());
        assertEquals("0.2.0", body.get("agentVersion").asText());
        assertEquals(2, body.get("playableSystems").size());
        assertEquals("psx", body.get("playableSystems").get(0).asText());
        assertEquals("snes", body.get("playableSystems").get(1).asText());
        assertEquals(101L, body.get("runningGameId").asLong());
    }

    @Test
    void heartbeatClearRunningGameSendsExplicitNull() throws Exception {
        server.handler(request -> MockResponse.json(200, HEARTBEAT_JSON));

        client().heartbeat(HeartbeatRequest.builder()
                .playableSystems(List.of())
                .clearRunningGame()
                .build());

        JsonNode body = JSON.readTree(server.lastRequest().body());
        assertFalse(body.has("agentVersion"));
        assertTrue(body.get("playableSystems").isArray());
        assertEquals(0, body.get("playableSystems").size());
        assertTrue(body.has("runningGameId"));
        assertTrue(body.get("runningGameId").isNull());
    }

    @Test
    void heartbeatOmitsUnreportedFields() throws Exception {
        server.handler(request -> MockResponse.json(200, HEARTBEAT_JSON));

        client().heartbeat(HeartbeatRequest.builder().agentVersion("0.2.0").build());

        JsonNode body = JSON.readTree(server.lastRequest().body());
        assertEquals("0.2.0", body.get("agentVersion").asText());
        assertFalse(body.has("playableSystems"));
        assertFalse(body.has("runningGameId"));
    }

    @Test
    void legacyHeartbeatStringStillSupported() throws Exception {
        server.handler(request -> MockResponse.json(200, HEARTBEAT_JSON));

        client().heartbeat("0.2.0");
        JsonNode body = JSON.readTree(server.lastRequest().body());
        assertEquals("0.2.0", body.get("agentVersion").asText());
        assertFalse(body.has("playableSystems"));
        assertFalse(body.has("runningGameId"));

        client().heartbeat();
        assertEquals(0, server.lastRequest().body().length);
    }

    @Test
    void commandResultPostsStatusAndMessage() throws Exception {
        server.handler(request -> MockResponse.json(200,
                "{\"success\":true,\"commandId\":\"cmd_abc123\",\"status\":\"RUNNING\"}"));

        CommandResultResponse response = client().postCommandResult("cmd_abc123", CommandResult.running("RetroArch 已启动"));

        assertEquals("cmd_abc123", response.commandId());
        assertEquals("RUNNING", response.status());
        RecordedRequest request = server.lastRequest();
        assertEquals("POST", request.method());
        assertEquals("/api/agent/v1/control/cmd_abc123/result", request.path());
        assertEquals("Bearer fka_test", request.header("Authorization"));
        assertTrue(request.header("Content-Type").startsWith("application/json"));
        JsonNode body = JSON.readTree(request.body());
        assertEquals("RUNNING", body.get("status").asText());
        assertEquals("RetroArch 已启动", body.get("message").asText());
    }

    @Test
    void commandResultWithoutMessageOmitsMessageField() throws Exception {
        server.handler(request -> MockResponse.json(200,
                "{\"success\":true,\"commandId\":\"cmd_abc123\",\"status\":\"ACCEPTED\"}"));

        client().postCommandResult("cmd_abc123", CommandResult.accepted(null));

        JsonNode body = JSON.readTree(server.lastRequest().body());
        assertEquals("ACCEPTED", body.get("status").asText());
        assertFalse(body.has("message"));
    }

    @Test
    void commandResultMapsUnknownCommandError() {
        server.handler(request -> MockResponse.json(404,
                "{\"success\":false,\"code\":\"COMMAND_NOT_FOUND\",\"message\":\"unknown command\"}"));

        FkApiException error = assertThrows(FkApiException.class,
                () -> client().postCommandResult("cmd_missing", CommandResult.failed("x")));
        assertEquals(404, error.httpStatus());
        assertEquals("COMMAND_NOT_FOUND", error.code());
    }

    @Test
    void commandResultRejectsBlankCommandIdAndInvalidStatus() {
        assertThrows(IllegalArgumentException.class,
                () -> client().postCommandResult(" ", CommandResult.running(null)));
        assertThrows(IllegalArgumentException.class, () -> new CommandResult("DONE", null));
        assertThrows(IllegalArgumentException.class, () -> new CommandResult(null, null));
        assertTrue(server.requests().isEmpty());
    }

    @Test
    void metaReportsControlCapability() {
        server.handler(request -> MockResponse.json(200, """
                {"success":true,"protocol":"v1","server":{"name":"Frontend-Killer","version":"2.2"},
                 "serviceEnabled":true,
                 "capabilities":["platforms","games","gameFiles","bios","files","media","heartbeat","control","future"],
                 "libraryRevision":"2.2:g1:1:v0:0:p1","counts":{"platforms":1,"games":1,"variants":0},
                 "serverTime":1795681800000}"""));

        MetaResponse meta = client().meta();

        assertTrue(meta.hasCapability("control"));
        assertTrue(meta.hasCapability("future"));
        assertFalse(meta.hasCapability("streaming"));
    }

    @Test
    void metaWithoutControlCapability() {
        server.handler(request -> MockResponse.json(200, """
                {"success":true,"protocol":"v1","server":{"name":"Frontend-Killer","version":"2.1"},
                 "serviceEnabled":true,
                 "capabilities":["platforms","games","gameFiles","bios","files","media","heartbeat"],
                 "libraryRevision":"2.1:g1:1:v0:0:p1","counts":{"platforms":1,"games":1,"variants":0},
                 "serverTime":1795681800000}"""));

        assertFalse(client().meta().hasCapability("control"));
    }
}
