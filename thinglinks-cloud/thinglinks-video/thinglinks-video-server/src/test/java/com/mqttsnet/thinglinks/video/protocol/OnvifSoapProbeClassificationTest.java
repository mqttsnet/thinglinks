package com.mqttsnet.thinglinks.video.protocol;

import com.mqttsnet.thinglinks.video.enumeration.device.LivenessProbeResult;
import com.mqttsnet.thinglinks.video.onvif.OnvifSoapClient;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * ONVIF 存活探测的分类判据。
 *
 * <p>探测要回答的是「设备在不在」，这里有两个方向的错都要钉住：
 * <ul>
 *   <li>把设备的 401 / SOAP Fault 判成离线 —— 改过密码、降过权限的摄像机会被整片刷成离线</li>
 *   <li>把中间层（代理、端口映射、内网穿透）的 502、404 页面判成在线 —— 设备早就不在了，页面上永远是绿的</li>
 * </ul>
 * 拿 mock 测不出这件事，必须真的起一个 HTTP 服务端收发一次。
 */
class OnvifSoapProbeClassificationTest {

    private static final String SOAP_OK = "<s:Envelope xmlns:s=\"http://www.w3.org/2003/05/soap-envelope\"><s:Body>"
            + "<tds:GetSystemDateAndTimeResponse xmlns:tds=\"http://www.onvif.org/ver10/device/wsdl\"/>"
            + "</s:Body></s:Envelope>";

    private static final String SOAP_FAULT = "<s:Envelope xmlns:s=\"http://www.w3.org/2003/05/soap-envelope\"><s:Body>"
            + "<s:Fault><s:Reason><s:Text>Sender not authorized</s:Text></s:Reason></s:Fault>"
            + "</s:Body></s:Envelope>";

    /** 设备正常应答。 */
    @Test
    void soapResponseMeansAlive() throws IOException {
        assertProbe(200, SOAP_OK, LivenessProbeResult.ALIVE, "设备正常应答");
    }

    /** 设备回 401：它在做 HTTP 认证，报文确实到过设备。 */
    @Test
    void unauthorizedResponseStillMeansTheDeviceIsAlive() throws IOException {
        assertProbe(401, SOAP_FAULT, LivenessProbeResult.ALIVE,
                "401 说明设备答了，必须判为在线——判成离线会把改过凭据的设备整片误杀");
    }

    /** 设备回 SOAP Fault（不管状态码）：说的是 ONVIF，设备是活的。 */
    @Test
    void soapFaultUnderServerErrorStillMeansAlive() throws IOException {
        assertProbe(500, SOAP_FAULT, LivenessProbeResult.ALIVE, "SOAP Fault 是设备在报错，不是设备不在");
    }

    /** 代理连不上设备时回的 502：那是代理在说话。 */
    @Test
    void gatewayErrorWithoutSoapMeansUnreachable() throws IOException {
        assertProbe(502, "", LivenessProbeResult.UNREACHABLE,
                "502 是中间层连不上上游，判在线的话设备会永远显示在线");
    }

    /** 端口映射或内网穿透落到了别的 HTTP 服务上：回 200 但不是 SOAP，后面没有 ONVIF 设备。 */
    @Test
    void nonSoapResponseMeansUnreachable() throws IOException {
        assertProbe(200, "<html><body>router login</body></html>", LivenessProbeResult.UNREACHABLE,
                "不是 SOAP 就不是设备应答");
    }

    /**
     * JVM 配了全局 HTTP 代理时，探测也必须直连设备。
     *
     * <p>{@code http.nonProxyHosts} 不认 CIDR，照系统代理例外抄来的 {@code 10.0.0.0/8} 挡不住局域网地址，
     * 请求一旦走了代理，设备在不在就全由代理的应答决定了。
     */
    @Test
    void probeBypassesJvmProxySettings() throws IOException {
        HttpServer device = soapServer(200, SOAP_OK);
        AtomicInteger proxyHits = new AtomicInteger();
        String[] keys = {"http.proxyHost", "http.proxyPort", "http.nonProxyHosts"};
        String[] saved = new String[keys.length];
        for (int i = 0; i < keys.length; i++) {
            saved[i] = System.getProperty(keys[i]);
        }
        try (ServerSocket proxy = new ServerSocket(0)) {
            answerEveryConnectionWith502(proxy, proxyHits);
            System.setProperty("http.proxyHost", "127.0.0.1");
            System.setProperty("http.proxyPort", String.valueOf(proxy.getLocalPort()));
            // 置空才会连回环地址也走代理（未设置时 JDK 默认豁免 localhost/127.*）
            System.setProperty("http.nonProxyHosts", "");

            assertEquals(LivenessProbeResult.ALIVE, new OnvifSoapClient().probe(xaddr(device)),
                    "请求必须直连设备，不能被代理的 502 顶替");
            assertEquals(0, proxyHits.get(), "代理不应收到任何连接");
        } finally {
            for (int i = 0; i < keys.length; i++) {
                if (saved[i] == null) {
                    System.clearProperty(keys[i]);
                } else {
                    System.setProperty(keys[i], saved[i]);
                }
            }
            device.stop(0);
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
                new OnvifSoapClient().probe("http://127.0.0.1:" + port + "/onvif/device_service"),
                "连接被拒才算不可达");
    }

    /** 地址缺失或不合法就不作判断，绝不当成离线，也绝不当成在线。 */
    @Test
    void blankOrMalformedAddressIsSkipped() {
        OnvifSoapClient client = new OnvifSoapClient();
        assertEquals(LivenessProbeResult.SKIPPED, client.probe(null));
        assertEquals(LivenessProbeResult.SKIPPED, client.probe("   "));
        assertEquals(LivenessProbeResult.SKIPPED, client.probe("http://bad host/onvif/device_service"));
    }

    private static void assertProbe(int status, String body, LivenessProbeResult expected, String message)
            throws IOException {
        HttpServer server = soapServer(status, body);
        try {
            assertEquals(expected, new OnvifSoapClient().probe(xaddr(server)), message);
        } finally {
            server.stop(0);
        }
    }

    private static HttpServer soapServer(int status, String body) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/onvif/device_service", exchange -> {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        server.start();
        return server;
    }

    private static String xaddr(HttpServer server) {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/onvif/device_service";
    }

    /** 假代理：来一个连接就回一个 502。 */
    private static void answerEveryConnectionWith502(ServerSocket proxy, AtomicInteger hits) {
        Thread thread = new Thread(() -> {
            while (!proxy.isClosed()) {
                try (Socket accepted = proxy.accept()) {
                    hits.incrementAndGet();
                    InputStream in = accepted.getInputStream();
                    in.read(new byte[1024]);
                    OutputStream out = accepted.getOutputStream();
                    out.write("HTTP/1.1 502 Bad Gateway\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                            .getBytes(StandardCharsets.US_ASCII));
                    out.flush();
                } catch (IOException ignored) {
                    // 测试结束关闭 ServerSocket 会走到这里
                }
            }
        });
        thread.setDaemon(true);
        thread.start();
    }
}
