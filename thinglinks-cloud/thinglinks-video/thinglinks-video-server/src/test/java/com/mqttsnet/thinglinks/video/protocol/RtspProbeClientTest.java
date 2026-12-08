package com.mqttsnet.thinglinks.video.protocol;

import com.mqttsnet.thinglinks.video.enumeration.device.LivenessProbeResult;
import com.mqttsnet.thinglinks.video.service.stream.RtspProbeClient;
import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * RTSP 存活探测的分类判据。
 *
 * <p>与 ONVIF 那侧同构，两个方向的错都要钉住：
 * 设了密码的摄像机回 401 不能判离线；流媒体服务器对不存在的流回 404 或挂起不答，不能判在线。
 * 拿 mock 测不出来，必须真的起一个服务端收发一次。
 */
class RtspProbeClientTest {

    private final RtspProbeClient client = new RtspProbeClient();

    /** 流源回 401 Digest 挑战：它活着，只是要认证。 */
    @Test
    void unauthorizedResponseMeansAlive() throws Exception {
        try (ServerSocket server = new ServerSocket(0)) {
            respondWith(server, "RTSP/1.0 401 Unauthorized\r\nCSeq: 1\r\n"
                    + "WWW-Authenticate: Digest realm=\"camera\", nonce=\"abc\"\r\n\r\n");
            assertEquals(LivenessProbeResult.ALIVE, client.probe(url(server)),
                    "401 说明流源答了，必须判在线——判离线会把所有设了密码的摄像机刷掉");
        }
    }

    /** 流源给出 SDP：这路流在。 */
    @Test
    void okResponseMeansAlive() throws Exception {
        try (ServerSocket server = new ServerSocket(0)) {
            respondWith(server, "RTSP/1.0 200 OK\r\nCSeq: 1\r\nContent-Type: application/sdp\r\n\r\n");
            assertEquals(LivenessProbeResult.ALIVE, client.probe(url(server)));
        }
    }

    /** 流媒体服务器在，但这路流不在。 */
    @Test
    void streamNotFoundMeansUnreachable() throws Exception {
        try (ServerSocket server = new ServerSocket(0)) {
            respondWith(server, "RTSP/1.0 404 Stream Not Found\r\nCSeq: 1\r\n\r\n");
            assertEquals(LivenessProbeResult.UNREACHABLE, client.probe(url(server)),
                    "服务端在不等于这路流在");
        }
    }

    /**
     * 连上了但一直不答：判不可达。
     * <p>流媒体服务器对不存在的流会挂起 DESCRIBE 等流注册；能播放的流源都必须答 DESCRIBE。
     */
    @Test
    void connectedButSilentSourceIsUnreachable() throws Exception {
        try (ServerSocket server = new ServerSocket(0)) {
            acceptAndHold(server);
            assertEquals(LivenessProbeResult.UNREACHABLE, client.probe(url(server)),
                    "挂起不答说明拿不到这路流");
        }
    }

    /** 端口上其实是别的协议（例如端口映射落到了 HTTP 服务上）。 */
    @Test
    void nonRtspResponseMeansUnreachable() throws Exception {
        try (ServerSocket server = new ServerSocket(0)) {
            respondWith(server, "HTTP/1.1 502 Bad Gateway\r\nContent-Length: 0\r\n\r\n");
            assertEquals(LivenessProbeResult.UNREACHABLE, client.probe(url(server)));
        }
    }

    /** 请求用 DESCRIBE，且请求行不带凭据（它会原样进设备日志），查询串保留。 */
    @Test
    void describeRequestCarriesNoCredentials() throws Exception {
        try (ServerSocket server = new ServerSocket(0)) {
            CompletableFuture<String> requestLine = captureRequestLine(server,
                    "RTSP/1.0 200 OK\r\nCSeq: 1\r\n\r\n");
            client.probe("rtsp://admin:secret@127.0.0.1:" + server.getLocalPort() + "/live/ch1?subtype=1");

            String line = requestLine.get(5, TimeUnit.SECONDS);
            assertEquals("DESCRIBE rtsp://127.0.0.1:" + server.getLocalPort() + "/live/ch1?subtype=1 RTSP/1.0", line);
            assertFalse(line.contains("secret"), "请求行不能带口令");
        }
    }

    /** 端口上没有监听者：这才是最典型的不可达。 */
    @Test
    void closedPortMeansUnreachable() throws IOException {
        int port;
        try (ServerSocket socket = new ServerSocket(0)) {
            port = socket.getLocalPort();
        }
        assertEquals(LivenessProbeResult.UNREACHABLE,
                client.probe("rtsp://127.0.0.1:" + port + "/live"));
    }

    /** 地址缺失或不合法就不作判断，绝不当成离线。 */
    @Test
    void blankOrMalformedAddressIsSkipped() {
        assertEquals(LivenessProbeResult.SKIPPED, client.probe(null));
        assertEquals(LivenessProbeResult.SKIPPED, client.probe("   "));
        assertEquals(LivenessProbeResult.SKIPPED, client.probe("rtsp://"));
        assertEquals(LivenessProbeResult.SKIPPED, client.probe("not a uri at all"));
    }

    private static String url(ServerSocket server) {
        return "rtsp://127.0.0.1:" + server.getLocalPort() + "/live";
    }

    /** 起一个只答一次的假 RTSP 服务端。 */
    private static void respondWith(ServerSocket server, String response) {
        captureRequestLine(server, response);
    }

    /** 读出请求行后作答，把请求行交给调用方断言。 */
    private static CompletableFuture<String> captureRequestLine(ServerSocket server, String response) {
        CompletableFuture<String> requestLine = new CompletableFuture<>();
        Thread thread = new Thread(() -> {
            try (Socket accepted = server.accept()) {
                BufferedReader reader = new BufferedReader(
                        new InputStreamReader(accepted.getInputStream(), StandardCharsets.US_ASCII));
                requestLine.complete(reader.readLine());
                OutputStream out = accepted.getOutputStream();
                out.write(response.getBytes(StandardCharsets.US_ASCII));
                out.flush();
            } catch (IOException closed) {
                // 测试结束关闭 ServerSocket 会走到这里
                requestLine.completeExceptionally(closed);
            }
        });
        thread.setDaemon(true);
        thread.start();
        return requestLine;
    }

    /** 只接受连接、一个字节都不回，时长超过探测的读超时。 */
    private static void acceptAndHold(ServerSocket server) {
        Thread thread = new Thread(() -> {
            try (Socket accepted = server.accept()) {
                Thread.sleep(8000);
            } catch (IOException | InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        });
        thread.setDaemon(true);
        thread.start();
    }
}
