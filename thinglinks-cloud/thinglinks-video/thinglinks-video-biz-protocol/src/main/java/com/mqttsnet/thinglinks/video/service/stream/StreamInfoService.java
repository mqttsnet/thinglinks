package com.mqttsnet.thinglinks.video.service.stream;

import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.common.exception.code.BusinessExceptionCode;
import com.mqttsnet.thinglinks.video.dto.media.VideoMediaServerResultDTO;
import com.mqttsnet.thinglinks.video.dto.media.stream.StreamInfo;
import com.mqttsnet.thinglinks.video.dto.media.stream.StreamURL;
import com.mqttsnet.thinglinks.video.manager.stream.StreamInfoManager;
import com.mqttsnet.thinglinks.video.service.media.VideoMediaServerService;
import com.mqttsnet.thinglinks.video.service.support.ZlmHookMediaIdentityValidator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import com.baomidou.dynamic.datasource.annotation.DS;
import com.mqttsnet.thinglinks.common.constant.DsConstant;
import org.springframework.stereotype.Service;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URLEncoder;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Description:
 * 流信息业务服务。
 * 负责构建多协议流地址、流信息缓存管理。
 * <p>
 * 从流媒体服务器配置信息中提取端口，构建完整的多协议 URL：
 * RTMP/RTSP/HTTP-FLV/WebSocket-FLV/HLS/HTTP-TS/HTTP-FMP4/WebRTC
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-03-30
 */
@Slf4j
@Service
@RequiredArgsConstructor
@DS(DsConstant.BASE_TENANT)
public class StreamInfoService {

    private static final int MAX_STREAM_SEGMENT_LENGTH = 128;
    private static final int MAX_SESSION_ID_LENGTH = 128;
    private static final int MAX_PUBLISH_TOKEN_LENGTH = 256;
    private static final int MAX_HOST_LENGTH = 253;
    /** Kept in contract with ZlmHookAnyTenantController.MAX_PARAMS_LENGTH by a focused test. */
    static final int MAX_HOOK_PARAMS_LENGTH = 2048;
    private static final Pattern SAFE_STREAM_SEGMENT = Pattern.compile("[A-Za-z0-9_-]{1,128}");
    private static final Pattern SAFE_HOST_LABEL = Pattern.compile("[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?");
    private static final Pattern IPV6_LITERAL_CHARACTERS = Pattern.compile("[0-9A-Fa-f:]{2,45}");

    private final StreamInfoManager streamInfoManager;
    private final VideoMediaServerService videoMediaServerService;

    /**
     * 按 mediaIdentification 重新构建并刷新流信息缓存。
     * <p>统一入口：业务方只要给设备/通道/流类型 + 当前会话的 app/stream/callId，
     * 内部按最新 mediaServer 行（host / 端口）重算所有协议 URL，写回缓存并返回。
     * 用户在 UI 改了 ZLM host / 端口后，下一次播放就能立刻反映最新配置。
     *
     * @param mediaIdentification   流媒体服务器唯一标识（来自 device.mediaIdentification）
     * @param deviceIdentification  设备国标编号
     * @param channelIdentification 通道国标编号
     * @param streamType            流类型（play/playback/download）
     * @param app                   应用名
     * @param stream                流 ID
     * @param callId                SIP Call-ID
     * @return 用最新 mediaServer 配置构建出的 StreamInfo（已写入缓存）
     */
    public StreamInfo buildAndCacheStreamInfoByMediaId(String mediaIdentification,
                                                       String deviceIdentification,
                                                       String channelIdentification,
                                                       String streamType,
                                                       String app,
                                                       String stream,
                                                       String callId) {
        VideoMediaServerResultDTO mediaServer = videoMediaServerService.getVideoMediaServerResultDTO(mediaIdentification);
        if (mediaServer == null) {
            throw BizException.wrap("流媒体服务器不存在: " + mediaIdentification);
        }
        return buildAndCacheStreamInfo(mediaServer, deviceIdentification, channelIdentification, streamType, app, stream, callId);
    }

    /**
     * 构建流信息并缓存
     *
     * @param mediaServer 流媒体服务器信息
     * @param deviceIdentification    设备国标编号
     * @param channelIdentification   通道国标编号
     * @param streamType  流类型（play/playback/download）
     * @param app         应用名
     * @param stream      流 ID
     * @param callId      SIP Call-ID
     * @return 构建好的流信息
     */
    public StreamInfo buildAndCacheStreamInfo(VideoMediaServerResultDTO mediaServer,
                                              String deviceIdentification, String channelIdentification,
                                              String streamType, String app, String stream,
                                              String callId) {
        StreamInfo streamInfo = buildStreamInfo(mediaServer, deviceIdentification, channelIdentification, app, stream, callId);
        streamInfoManager.put(deviceIdentification, channelIdentification, streamType, streamInfo);
        log.info("流信息构建并缓存: deviceIdentification={}, channelIdentification={}, streamType={}, app={}, stream={}",
                deviceIdentification, channelIdentification, streamType, app, stream);
        return streamInfo;
    }

    /**
     * 构建多协议流信息
     *
     * @param mediaServer 流媒体服务器信息
     * @param deviceIdentification    设备国标编号
     * @param channelIdentification   通道国标编号
     * @param app         应用名
     * @param stream      流 ID
     * @param callId      SIP Call-ID
     * @return 流信息
     */
    public StreamInfo buildStreamInfo(VideoMediaServerResultDTO mediaServer,
                                      String deviceIdentification, String channelIdentification,
                                      String app, String stream, String callId) {
        StreamInfo streamInfo = new StreamInfo();
        streamInfo.setApp(app);
        streamInfo.setStream(stream);
        streamInfo.setDeviceIdentification(deviceIdentification);
        streamInfo.setChannelIdentification(channelIdentification);
        streamInfo.setCallId(callId);
        streamInfo.setServerId(mediaServer.getMediaIdentification());

        String streamHost = StrUtil.isNotBlank(mediaServer.getStreamHost())
                ? mediaServer.getStreamHost() : mediaServer.getHost();
        streamInfo.setHost(streamHost);

        String callIdParam = StrUtil.isNotBlank(callId) ? "?callId=" + callId : "";

        int httpPort = Optional.ofNullable(mediaServer.getHttpPort()).orElse(0);
        int httpSslPort = Optional.ofNullable(mediaServer.getHttpSslPort()).orElse(0);
        int rtmpPort = Optional.ofNullable(mediaServer.getRtmpPort()).orElse(0);
        int rtmpSslPort = Optional.ofNullable(mediaServer.getRtmpSslPort()).orElse(0);
        int rtspPort = Optional.ofNullable(mediaServer.getRtspPort()).orElse(0);
        int rtspSslPort = Optional.ofNullable(mediaServer.getRtspSslPort()).orElse(0);
        int flvPort = Optional.ofNullable(mediaServer.getFlvPort()).orElse(httpPort);
        int flvSslPort = Optional.ofNullable(mediaServer.getFlvSslPort()).orElse(httpSslPort);
        int wsFlvPort = Optional.ofNullable(mediaServer.getWsFlvPort()).orElse(httpPort);
        int wsFlvSslPort = Optional.ofNullable(mediaServer.getWsFlvSslPort()).orElse(httpSslPort);

        // RTMP
        streamInfo.setRtmp(streamHost, rtmpPort, rtmpSslPort, app, stream, callIdParam);

        // RTSP
        streamInfo.setRtsp(streamHost, rtspPort, rtspSslPort, app, stream, callIdParam);

        // HTTP-FLV
        String flvFile = String.format("%s/%s.live.flv%s", app, stream, callIdParam);
        streamInfo.setFlv(streamHost, flvPort, flvSslPort, flvFile);

        // WebSocket-FLV
        streamInfo.setWsFlv(streamHost, wsFlvPort, wsFlvSslPort, flvFile);

        // HLS
        streamInfo.setHls(streamHost, httpPort, httpSslPort, app, stream, callIdParam);

        // HTTP-TS
        streamInfo.setTs(streamHost, httpPort, httpSslPort, app, stream, callIdParam);

        // HTTP-FMP4
        streamInfo.setFmp4(streamHost, httpPort, httpSslPort, app, stream, callIdParam);

        // WebRTC
        streamInfo.setRtc(streamHost, httpPort, httpSslPort, app, stream, callIdParam, true);

        return streamInfo;
    }

    /**
     * 构建浏览器向指定流媒体节点推音频的 WebRTC 地址。
     *
     * <p>端点路径与 {@code type=push} 语义必须继续由
     * {@link StreamInfo#setRtc(String, int, int, String, String, String, boolean)} 生成；
     * 本方法只校验节点与业务参数、编码附加查询值，并按 RTCS 优先策略选择结果。
     * 生产节点没有 HTTPS 端口时直接失败，只有精确回环主机才允许 HTTP 开发回退。
     *
     * @param mediaServer  后端已选定的流媒体节点
     * @param app          ZLM app
     * @param stream       ZLM stream
     * @param sessionId    对讲会话标识，仅进入查询串
     * @param publishToken 一次性推流凭据，仅进入查询串
     * @return 可直接交给浏览器的安全 WebRTC push URL
     */
    public String buildRtcPushUrl(VideoMediaServerResultDTO mediaServer,
                                  String app,
                                  String stream,
                                  String sessionId,
                                  String publishToken) {
        String streamHost = requireSafeStreamHost(mediaServer);
        requireSafeStreamSegment(app, "app");
        requireSafeStreamSegment(stream, "stream");
        String encodedSessionId = encodeQueryValue(
                requireQueryValue(sessionId, MAX_SESSION_ID_LENGTH, "sessionId"));
        String encodedPublishToken = encodeQueryValue(
                requireQueryValue(publishToken, MAX_PUBLISH_TOKEN_LENGTH, "publishToken"));

        int httpPort = requireValidPort(mediaServer.getHttpPort());
        int httpSslPort = requireValidPort(mediaServer.getHttpSslPort());
        if (httpPort == 0 && httpSslPort == 0) {
            throw mediaServerUnavailable();
        }

        String additionalQuery = "?sessionId=" + encodedSessionId
                + "&publishToken=" + encodedPublishToken;
        if (additionalQuery.length() > MAX_HOOK_PARAMS_LENGTH) {
            throw BizException.validFail("推流凭据编码后过长");
        }
        StreamInfo streamInfo = new StreamInfo();
        streamInfo.setRtc(streamHost, httpPort, httpSslPort,
                app, stream, additionalQuery, false);

        if (httpSslPort > 0) {
            return requireUrl(streamInfo.getRtcs());
        }
        if (!isExactLoopbackHost(streamHost)) {
            throw mediaServerUnavailable();
        }
        return requireUrl(streamInfo.getRtc());
    }

    private static String requireSafeStreamHost(VideoMediaServerResultDTO mediaServer) {
        if (mediaServer == null) {
            throw mediaServerUnavailable();
        }
        requireMediaIdentification(mediaServer.getMediaIdentification());
        String streamHost = StrUtil.isNotBlank(mediaServer.getStreamHost())
                ? mediaServer.getStreamHost() : mediaServer.getHost();
        if (streamHost == null || streamHost.isBlank() || streamHost.length() > MAX_HOST_LENGTH
                || !streamHost.equals(streamHost.trim()) || containsCrLf(streamHost)) {
            throw mediaServerUnavailable();
        }

        String ipv6Body = streamHost;
        if (streamHost.startsWith("[") && streamHost.endsWith("]")) {
            ipv6Body = streamHost.substring(1, streamHost.length() - 1);
        }
        if (ipv6Body.indexOf(':') >= 0) {
            if (!isValidIpv6Literal(ipv6Body)) {
                throw mediaServerUnavailable();
            }
            return "[" + ipv6Body.toLowerCase(Locale.ROOT) + "]";
        }

        String[] labels = streamHost.split("\\.", -1);
        for (String label : labels) {
            if (!SAFE_HOST_LABEL.matcher(label).matches()) {
                throw mediaServerUnavailable();
            }
        }
        return streamHost;
    }

    private static void requireMediaIdentification(String mediaIdentification) {
        try {
            ZlmHookMediaIdentityValidator.require(mediaIdentification);
        } catch (IllegalArgumentException invalidIdentity) {
            throw mediaServerUnavailable();
        }
    }

    private static boolean isValidIpv6Literal(String value) {
        if (!IPV6_LITERAL_CHARACTERS.matcher(value).matches()) {
            return false;
        }
        try {
            InetAddress address = InetAddress.getByName(value);
            return address instanceof Inet6Address;
        } catch (UnknownHostException invalidLiteral) {
            return false;
        }
    }

    private static void requireSafeStreamSegment(String value, String fieldName) {
        if (value == null || value.length() > MAX_STREAM_SEGMENT_LENGTH
                || !SAFE_STREAM_SEGMENT.matcher(value).matches()) {
            throw BizException.validFail(fieldName + "格式非法");
        }
    }

    private static String requireQueryValue(String value, int maxLength, String fieldName) {
        if (value == null || value.isBlank() || value.length() > maxLength
                || containsWhitespaceOrControl(value)) {
            throw BizException.validFail(fieldName + "格式非法");
        }
        return value;
    }

    private static int requireValidPort(Integer port) {
        if (port == null || port == 0) {
            return 0;
        }
        if (port < 1 || port > 65_535) {
            throw mediaServerUnavailable();
        }
        return port;
    }

    private static String encodeQueryValue(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static String requireUrl(StreamURL streamUrl) {
        if (streamUrl == null || streamUrl.getUrl() == null) {
            throw mediaServerUnavailable();
        }
        return streamUrl.getUrl();
    }

    private static boolean isExactLoopbackHost(String streamHost) {
        return "localhost".equalsIgnoreCase(streamHost)
                || "127.0.0.1".equals(streamHost)
                || "[::1]".equalsIgnoreCase(streamHost);
    }

    private static boolean containsCrLf(String value) {
        return value.indexOf('\r') >= 0 || value.indexOf('\n') >= 0;
    }

    private static boolean containsWhitespaceOrControl(String value) {
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            if (Character.isWhitespace(character) || Character.isISOControl(character)) {
                return true;
            }
        }
        return false;
    }

    private static BizException mediaServerUnavailable() {
        return new BizException(BusinessExceptionCode.VIDEO_MEDIA_SERVER_UNAVAILABLE.getCode(),
                BusinessExceptionCode.VIDEO_MEDIA_SERVER_UNAVAILABLE.getMsg());
    }

    /**
     * 获取流信息
     *
     * @param deviceIdentification   设备国标编号
     * @param channelIdentification  通道国标编号
     * @param streamType 流类型
     * @return 流信息
     */
    /** 登记一路拉流代理的播放授权，详见 StreamInfoManager#authorizeProxyStream */
    public void authorizeProxyStream(String mediaIdentification, String appId, String streamIdentification,
                                     String deviceIdentification, String channelIdentification) {
        streamInfoManager.authorizeProxyStream(mediaIdentification, appId, streamIdentification,
                deviceIdentification, channelIdentification);
    }

    /** 这路代理流是不是平台起的 */
    public boolean isProxyStreamAuthorized(String mediaIdentification, String appId, String streamIdentification) {
        return streamInfoManager.isProxyStreamAuthorized(mediaIdentification, appId, streamIdentification);
    }

    /** 撤销拉流代理的播放授权 */
    public void revokeProxyStream(String mediaIdentification, String appId, String streamIdentification) {
        streamInfoManager.revokeProxyStream(mediaIdentification, appId, streamIdentification);
    }

    public Optional<StreamInfo> getStreamInfo(String deviceIdentification, String channelIdentification, String streamType) {
        return streamInfoManager.get(deviceIdentification, channelIdentification, streamType);
    }

    /**
     * 删除流信息
     *
     * @param deviceIdentification   设备国标编号
     * @param channelIdentification  通道国标编号
     * @param streamType 流类型
     */
    public void removeStreamInfo(String deviceIdentification, String channelIdentification, String streamType) {
        streamInfoManager.remove(deviceIdentification, channelIdentification, streamType);
    }

    /**
     * 获取设备的所有流信息
     *
     * @param deviceIdentification 设备国标编号
     * @return 流信息列表
     */
    public List<StreamInfo> getAllStreamInfos(String deviceIdentification) {
        return streamInfoManager.getAll(deviceIdentification);
    }
}
