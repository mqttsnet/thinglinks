package com.mqttsnet.thinglinks.video.service.stream;

import cn.hutool.core.util.StrUtil;
import com.mqttsnet.thinglinks.video.enumeration.device.LivenessProbeResult;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.Socket;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;

/**
 * Description:
 * RTSP 存活探测：向流地址发一条 {@code DESCRIBE}，看这路流还在不在。
 *
 * <p>RTSP 设备在平台里的身份就是一个流地址，所以要确认的是「这路流还在」，而不是「端口上有个 RTSP 服务」。
 * {@code OPTIONS} 回答不了前者：流媒体服务器、NVR、转发网关对任意路径的 {@code OPTIONS} 都回 200，
 * 流早就断了也照答不误。{@code DESCRIBE} 必须针对具体路径给出 SDP，
 * 是所有能播放的 RTSP 源都必须实现的命令；它不建会话（建会话的是 {@code SETUP}），不占推流资源。
 *
 * <p><b>判据：</b>
 * <ul>
 *   <li>2xx —— 在线：流源确认了这路流</li>
 *   <li>401 / 403 —— 在线：流源在，只是要凭据或拒绝了本平台。
 *       探测不带凭据，判离线会把所有设了密码的摄像机刷掉</li>
 *   <li>其余状态码（404 流不存在、454、5xx 等）—— 不可达</li>
 *   <li>连接被拒 / 超时 / 连上后读不到应答 / 回的不是 RTSP —— 不可达。
 *       流媒体服务器对不存在的流常常挂起 {@code DESCRIBE} 等流注册，读超时正是「流不在」</li>
 * </ul>
 * 连续失败到阈值才会真的判离线，偶发的慢应答不会造成状态抖动。
 *
 * <p>显式直连（{@link Proxy#NO_PROXY}），不吃 JVM 级的 SOCKS 代理配置：对端永远是流源本身。
 *
 * <p><b>日志只记 host:port，绝不记完整 URL</b>：RTSP 地址里嵌着用户名口令。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-12
 */
@Slf4j
@Component
public class RtspProbeClient {

    private static final int CONNECT_TIMEOUT_MS = 3000;

    /** 读不到应答会判不可达，给慢设备生成 SDP 留足时间。 */
    private static final int READ_TIMEOUT_MS = 3000;

    /**
     * 探测一个 RTSP 地址。
     *
     * @param rtspUrl 完整 RTSP 地址（可能含 user:pass，本方法不会把它落日志）
     * @return 探测结论
     */
    public LivenessProbeResult probe(String rtspUrl) {
        if (StrUtil.isBlank(rtspUrl)) {
            return LivenessProbeResult.SKIPPED;
        }
        URI uri;
        try {
            uri = new URI(rtspUrl.trim());
        } catch (URISyntaxException malformed) {
            // 地址本身就不合法，这是配置问题不是设备不在了
            log.debug("[RTSP 存活探测] 地址无法解析，跳过");
            return LivenessProbeResult.SKIPPED;
        }
        String host = uri.getHost();
        if (StrUtil.isBlank(host)) {
            log.debug("[RTSP 存活探测] 地址缺少主机名，跳过");
            return LivenessProbeResult.SKIPPED;
        }
        int port = uri.getPort() > 0 ? uri.getPort() : RtspSourceUrlBuilder.DEFAULT_RTSP_PORT;

        String statusLine;
        try (Socket socket = new Socket(Proxy.NO_PROXY)) {
            socket.connect(new InetSocketAddress(host, port), CONNECT_TIMEOUT_MS);
            socket.setSoTimeout(READ_TIMEOUT_MS);
            writeDescribe(socket, requestTarget(uri));
            statusLine = readStatusLine(socket);
        } catch (IOException unreachable) {
            log.debug("[RTSP 存活探测] 不可达: {}:{}, error={}", host, port, unreachable.getMessage());
            return LivenessProbeResult.UNREACHABLE;
        }

        int status = parseStatusCode(statusLine);
        if ((status >= 200 && status < 300) || status == 401 || status == 403) {
            log.debug("[RTSP 存活探测] 流源应答: {}:{} -> {}", host, port, statusLine);
            return LivenessProbeResult.ALIVE;
        }
        log.debug("[RTSP 存活探测] 流源未确认这路流，判为不可达: {}:{} -> {}", host, port, statusLine);
        return LivenessProbeResult.UNREACHABLE;
    }

    /**
     * 请求行里用不带凭据的地址：RTSP 请求行不该出现 userinfo，
     * 而且它会原样进设备日志。查询串要保留，有的流源靠它区分码流。
     */
    private String requestTarget(URI uri) {
        int port = uri.getPort() > 0 ? uri.getPort() : RtspSourceUrlBuilder.DEFAULT_RTSP_PORT;
        String path = StrUtil.isBlank(uri.getRawPath()) ? "/" : uri.getRawPath();
        String query = StrUtil.isBlank(uri.getRawQuery()) ? "" : "?" + uri.getRawQuery();
        return "rtsp://" + uri.getHost() + ":" + port + path + query;
    }

    private void writeDescribe(Socket socket, String requestTarget) throws IOException {
        String request = "DESCRIBE " + requestTarget + " RTSP/1.0\r\n"
                + "CSeq: 1\r\n"
                + "Accept: application/sdp\r\n"
                + "User-Agent: ThingLinks-LivenessProbe\r\n"
                + "\r\n";
        OutputStream out = socket.getOutputStream();
        out.write(request.getBytes(StandardCharsets.US_ASCII));
        out.flush();
    }

    /**
     * 读第一行。读超时以 {@link IOException} 抛出，由调用方判不可达。
     *
     * @return 状态行；对端直接关连接时为 null
     */
    private String readStatusLine(Socket socket) throws IOException {
        InputStream in = socket.getInputStream();
        StringBuilder line = new StringBuilder(64);
        for (int i = 0; i < 256; i++) {
            int read = in.read();
            if (read < 0 || read == '\n') {
                break;
            }
            if (read != '\r') {
                line.append((char) read);
            }
        }
        return line.isEmpty() ? null : line.toString();
    }

    /**
     * 从 {@code RTSP/1.0 200 OK} 里取状态码。
     *
     * @return 状态码；不是 RTSP 状态行时为 -1（例如端口上其实是个 HTTP 服务）
     */
    private int parseStatusCode(String statusLine) {
        if (statusLine == null || !statusLine.startsWith("RTSP/")) {
            return -1;
        }
        String[] parts = statusLine.split(" ", 3);
        if (parts.length < 2) {
            return -1;
        }
        try {
            return Integer.parseInt(parts[1].trim());
        } catch (NumberFormatException notNumber) {
            return -1;
        }
    }
}
