package com.mqttsnet.thinglinks.video.media.zlm;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.mqttsnet.thinglinks.video.entity.media.VideoMediaServer;
import com.mqttsnet.thinglinks.video.media.common.MediaApiResult;
import com.mqttsnet.thinglinks.video.media.common.MediaRestConfig;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DisplayName("ZlmRestClient sensitive logging tests")
class ZlmRestClientSensitiveLoggingTest {

    private static final String API = "getServerConfig";
    private static final String TEST_CREDENTIAL = "zlm-sensitive-value-9e71";

    private final Logger rootLogger = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
    private ListAppender<ILoggingEvent> logAppender;
    private HttpServer httpServer;

    @BeforeEach
    void captureLogs() {
        logAppender = new ListAppender<>();
        logAppender.start();
        rootLogger.addAppender(logAppender);
    }

    @AfterEach
    void tearDown() {
        if (httpServer != null) {
            httpServer.stop(0);
        }
        rootLogger.detachAppender(logAppender);
        logAppender.stop();
    }

    @Test
    @DisplayName("connection failure does not expose the request credential")
    void get_connectionFailure_doesNotLeakSecretInLogsOrResult() throws IOException {
        int closedPort = reserveThenCloseLocalPort();
        VideoMediaServer mediaServer = mediaServer(closedPort);

        MediaApiResult result = newClient().get(mediaServer, API, null);

        assertEquals(-1, result.getCode());
        assertSafeResultMessage(result);
        assertSafeLogs(null);
        assertRequestMetadataLogged(closedPort, null);
    }

    @Test
    @DisplayName("empty response logs metadata without the credential-bearing URL")
    void get_emptyResponse_logsOnlySafeMetadata() throws IOException {
        startServer(new byte[0]);
        int port = httpServer.getAddress().getPort();

        MediaApiResult result = newClient().get(mediaServer(port), API, null);

        assertEquals(-2, result.getCode());
        assertEquals("ZLM响应为空", result.getMsg());
        assertSafeLogs("");
        assertRequestMetadataLogged(port, 0);
    }

    @Test
    @DisplayName("invalid JSON does not expose the response body or request credential")
    void get_invalidJson_doesNotLogResponseBodyOrSecret() throws IOException {
        String responseBody = "not-json secret=" + TEST_CREDENTIAL + "\r\n"
                + "FULL_INVALID_RESPONSE_BODY_" + "x".repeat(512);
        byte[] responseBytes = responseBody.getBytes(StandardCharsets.UTF_8);
        startServer(responseBytes);
        int port = httpServer.getAddress().getPort();

        MediaApiResult result = newClient().get(mediaServer(port), API, null);

        assertEquals(-2, result.getCode());
        assertSafeResultMessage(result);
        assertSafeLogs(responseBody);
        assertRequestMetadataLogged(port, responseBytes.length);
    }

    @Test
    @DisplayName("API error sanitizes the remote message before retry logging")
    void get_apiError_sanitizesRemoteMessageBeforeRetryLogging() throws IOException {
        String remoteMessage = "upstream secret=" + TEST_CREDENTIAL + "\r\nforged-log-line";
        String responseBody = "{\"code\":401,\"msg\":\"upstream secret=" + TEST_CREDENTIAL
                + "\\r\\nforged-log-line\",\"detail\":\"FULL_API_ERROR_RESPONSE_BODY_"
                + "x".repeat(512) + "\"}";
        byte[] responseBytes = responseBody.getBytes(StandardCharsets.UTF_8);
        startServer(responseBytes);
        int port = httpServer.getAddress().getPort();

        MediaApiResult result = newClient().get(mediaServer(port), API, null);

        assertEquals(401, result.getCode());
        assertNotNull(result.getMsg());
        assertFalse(result.getMsg().contains(TEST_CREDENTIAL));
        assertFalse(result.getMsg().equals(remoteMessage));
        assertFalse(containsControlCharacter(result.getMsg()));
        assertTrue(result.getMsg().contains("***"));
        assertSafeLogs(responseBody);
        assertRequestMetadataLogged(port, responseBytes.length);
    }

    private ZlmRestClient newClient() {
        MediaRestConfig config = new MediaRestConfig();
        config.setConnectTimeout(500);
        config.setReadTimeout(500);
        config.setRetryMaxAttempts(0);
        config.setRetryInitialInterval(1L);
        config.setRetryMultiplier(1.0D);
        return new ZlmRestClient(config);
    }

    private VideoMediaServer mediaServer(int port) {
        return new VideoMediaServer()
                .setHost(InetAddress.getLoopbackAddress().getHostAddress())
                .setHttpPort(port)
                .setSecret(TEST_CREDENTIAL);
    }

    private int reserveThenCloseLocalPort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            return socket.getLocalPort();
        }
    }

    private void startServer(byte[] responseBody) throws IOException {
        httpServer = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        httpServer.createContext("/index/api/" + API, exchange -> respond(exchange, responseBody));
        httpServer.start();
    }

    private void respond(HttpExchange exchange, byte[] responseBody) throws IOException {
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=UTF-8");
        exchange.sendResponseHeaders(200, responseBody.length);
        try (var output = exchange.getResponseBody()) {
            output.write(responseBody);
        }
    }

    private void assertSafeResultMessage(MediaApiResult result) {
        assertNotNull(result.getMsg());
        assertFalse(result.getMsg().contains(TEST_CREDENTIAL));
        assertFalse(result.getMsg().contains("?secret="));
        assertFalse(containsControlCharacter(result.getMsg()));
    }

    private void assertSafeLogs(String fullResponseBody) {
        for (String message : formattedLogMessages()) {
            assertFalse(message.contains(TEST_CREDENTIAL), "credential leaked in log: " + message);
            assertFalse(message.contains("?secret="), "credential query leaked in log: " + message);
            assertFalse(containsControlCharacter(message), "control character leaked in log: " + message);
            if (fullResponseBody != null && !fullResponseBody.isEmpty()) {
                assertFalse(message.contains(fullResponseBody), "full response body leaked in log");
            }
        }
    }

    private void assertRequestMetadataLogged(int port, Integer responseLength) {
        String messages = String.join(" | ", formattedLogMessages());
        assertTrue(messages.contains("server=" + InetAddress.getLoopbackAddress().getHostAddress()));
        assertTrue(messages.contains("port=" + port));
        assertTrue(messages.contains("api=" + API));
        if (responseLength != null) {
            assertTrue(messages.contains("responseLength=" + responseLength));
        }
    }

    private List<String> formattedLogMessages() {
        return logAppender.list.stream()
                .map(ILoggingEvent::getFormattedMessage)
                .toList();
    }

    private boolean containsControlCharacter(String value) {
        return value.chars().anyMatch(Character::isISOControl);
    }
}
