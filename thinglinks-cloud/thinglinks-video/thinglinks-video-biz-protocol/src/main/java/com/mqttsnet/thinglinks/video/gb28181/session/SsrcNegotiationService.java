package com.mqttsnet.thinglinks.video.gb28181.session;

import cn.hutool.core.util.StrUtil;
import com.mqttsnet.thinglinks.video.dto.gb28181.sip.Gb28181Sdp;
import com.mqttsnet.thinglinks.video.entity.media.VideoMediaServer;
import com.mqttsnet.thinglinks.video.gb28181.device.DeviceAdapter;
import com.mqttsnet.thinglinks.video.gb28181.device.DeviceAdapterFactory;
import com.mqttsnet.thinglinks.video.media.common.MediaNodeService;
import com.mqttsnet.thinglinks.video.media.common.MediaNodeServiceFactory;
import com.mqttsnet.thinglinks.video.protocol.VendorProtocolAdapter;
import com.mqttsnet.thinglinks.video.protocol.VendorProtocolAdapter.SdpParseResult;
import com.mqttsnet.thinglinks.video.protocol.VendorProtocolAdapterFactory;
import com.mqttsnet.thinglinks.video.utils.gb28181.SipUtils;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import gov.nist.javax.sip.message.SIPResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import javax.sdp.Connection;
import javax.sdp.MediaDescription;
import javax.sdp.SessionDescription;
import java.nio.charset.StandardCharsets;
import java.util.Vector;

/**
 * INVITE 2xx SDP 应答与设备 SSRC 协商服务。
 *
 * <p>平台分配的 SSRC/streamId 始终是会话资源身份；设备在 SDP {@code y=} 中返回的
 * SSRC 仅作为接收侧实际值记录。二者不一致时只修正媒体节点的 RTP 接收 SSRC，绝不
 * 改写平台 streamId，也不改变 SSRC 池的释放参数。</p>
 *
 * <p>厂商解析采用两层画像：先用 manufacturer + SIP User-Agent 选择设备适配器，
 * 再用归一化厂商名 + GB 版本选择协议适配器。厂商解析返回空、无效或抛异常时回退
 * 标准 SDP 解析；标准解析失败也不会让已经成功的 SIP 200 OK 变成业务失败。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SsrcNegotiationService {

    private final DeviceAdapterFactory deviceAdapterFactory;
    private final VendorProtocolAdapterFactory vendorProtocolAdapterFactory;
    private final MediaNodeServiceFactory mediaNodeServiceFactory;

    /** 设备 SDP 解析画像。 */
    public record DeviceSdpProfile(String manufacturer, String userAgent, String gbVersion) {

        /** 从设备当前持久化画像构建，缺失 GB 节点时使用其既有 2016 默认值。 */
        public static DeviceSdpProfile from(VideoDeviceResultVO device) {
            if (device == null) {
                return new DeviceSdpProfile(null, null, "2016");
            }
            String userAgent = device.getProtocolConfig() == null
                    ? null
                    : device.getProtocolConfig().getSipUserAgent();
            String gbVersion = device.getProtocolConfig() == null
                    ? "2016"
                    : device.getProtocolConfig().gb28181OrDefault().getGbVersion();
            return new DeviceSdpProfile(device.getManufacturer(), userAgent, gbVersion);
        }
    }

    /** 设备 SDP 中解析出的接收参数。 */
    public record ParsedAnswer(String deviceSsrc, String mediaHost, Integer mediaPort) {
    }

    /** 协商结果：effectiveSsrc 是媒体节点当前实际采用值，deviceSsrc 是设备原始返回值。 */
    public record InviteAnswer(String effectiveSsrc, String deviceSsrc,
                               String mediaHost, Integer mediaPort) {
    }

    /**
     * 解析设备的 SDP 应答。任何厂商/标准解析异常都收敛为空结果，不中断 2xx 主链路。
     */
    public ParsedAnswer parse(SIPResponse response, DeviceSdpProfile profile) {
        byte[] rawContent = response == null ? null : response.getRawContent();
        if (rawContent == null || rawContent.length == 0) {
            return emptyAnswer();
        }
        String sdpContent = new String(rawContent, StandardCharsets.UTF_8);
        if (StrUtil.isBlank(sdpContent)) {
            return emptyAnswer();
        }

        DeviceSdpProfile safeProfile = profile == null
                ? new DeviceSdpProfile(null, null, null)
                : profile;
        try {
            DeviceAdapter deviceAdapter = deviceAdapterFactory.getAdapter(
                    safeProfile.manufacturer(), safeProfile.userAgent());
            if (deviceAdapter != null && deviceAdapter.requiresCustomSdpParsing()) {
                VendorProtocolAdapter vendorAdapter = vendorProtocolAdapterFactory.getAdapter(
                        deviceAdapter.getManufacturer(), safeProfile.gbVersion());
                ParsedAnswer customAnswer = parseCustom(vendorAdapter, sdpContent);
                if (customAnswer != null) {
                    return customAnswer;
                }
            }
        } catch (Exception e) {
            log.warn("设备厂商 SDP 解析选择失败，回退标准解析: manufacturer={}, gbVersion={}, error={}",
                    safeProfile.manufacturer(), safeProfile.gbVersion(), e.getMessage());
        }
        return parseStandard(sdpContent);
    }

    /**
     * 比对平台与设备 SSRC；仅在确有差异时请求媒体节点修正接收 SSRC。
     */
    public InviteAnswer negotiate(SIPResponse response, VideoMediaServer mediaServer,
                                  String streamId, String platformSsrc,
                                  DeviceSdpProfile profile) {
        ParsedAnswer parsed = parse(response, profile);
        String deviceSsrc = StrUtil.trimToNull(parsed.deviceSsrc());
        String effectiveSsrc = platformSsrc;
        if (deviceSsrc != null && !ssrcEquivalent(platformSsrc, deviceSsrc)) {
            try {
                MediaNodeService mediaNodeService = mediaNodeServiceFactory.getServiceByType(mediaServer.getType());
                boolean updated = mediaNodeService.updateRtpServerSsrc(mediaServer, streamId, deviceSsrc);
                if (updated) {
                    effectiveSsrc = deviceSsrc;
                } else {
                    log.warn("媒体节点拒绝修正 RTP SSRC，保留平台值: mediaIdentification={}, streamId={}, platformSsrc={}, deviceSsrc={}",
                            mediaServer.getMediaIdentification(), streamId, platformSsrc, deviceSsrc);
                }
            } catch (Exception e) {
                log.warn("媒体节点修正 RTP SSRC 异常，保留平台值: mediaIdentification={}, streamId={}, platformSsrc={}, deviceSsrc={}, error={}",
                        mediaServer == null ? null : mediaServer.getMediaIdentification(), streamId,
                        platformSsrc, deviceSsrc, e.getMessage());
            }
        }
        return new InviteAnswer(effectiveSsrc, deviceSsrc, parsed.mediaHost(), parsed.mediaPort());
    }

    private ParsedAnswer parseCustom(VendorProtocolAdapter vendorAdapter, String sdpContent) {
        if (vendorAdapter == null) {
            return null;
        }
        try {
            SdpParseResult result = vendorAdapter.parseSdpResponse(sdpContent);
            if (result == null || !result.valid()) {
                log.warn("厂商 SDP 解析结果为空或无效，回退标准解析: adapter={}:{}",
                        vendorAdapter.getManufacturer(), vendorAdapter.getProtocolVersion());
                return null;
            }
            String customSsrc = normalizeSsrc(result.ssrc());
            if (StrUtil.isNotBlank(result.ssrc()) && customSsrc == null) {
                log.warn("厂商 SDP 返回非法 SSRC，回退标准解析: adapter={}:{}, ssrc={}",
                        vendorAdapter.getManufacturer(), vendorAdapter.getProtocolVersion(), result.ssrc());
                return null;
            }
            Integer port = result.port() > 0 ? result.port() : null;
            return new ParsedAnswer(customSsrc, StrUtil.trimToNull(result.ip()), port);
        } catch (Exception e) {
            log.warn("厂商 SDP 解析异常，回退标准解析: adapter={}:{}, error={}",
                    vendorAdapter.getManufacturer(), vendorAdapter.getProtocolVersion(), e.getMessage());
            return null;
        }
    }

    private ParsedAnswer parseStandard(String sdpContent) {
        try {
            Gb28181Sdp parsed = SipUtils.parseSDP(sdpContent);
            SessionDescription session = parsed.getBaseSdb();
            String mediaHost = null;
            Integer mediaPort = null;

            @SuppressWarnings("unchecked")
            Vector<MediaDescription> mediaDescriptions = session == null
                    ? null
                    : session.getMediaDescriptions(false);
            if (mediaDescriptions != null && !mediaDescriptions.isEmpty()) {
                MediaDescription mediaDescription = mediaDescriptions.firstElement();
                if (mediaDescription.getMedia() != null && mediaDescription.getMedia().getMediaPort() > 0) {
                    mediaPort = mediaDescription.getMedia().getMediaPort();
                }
                Connection mediaConnection = mediaDescription.getConnection();
                if (mediaConnection != null) {
                    mediaHost = StrUtil.trimToNull(mediaConnection.getAddress());
                }
            }
            if (mediaHost == null && session != null && session.getConnection() != null) {
                mediaHost = StrUtil.trimToNull(session.getConnection().getAddress());
            }
            return new ParsedAnswer(normalizeSsrc(parsed.getSsrc()), mediaHost, mediaPort);
        } catch (Exception e) {
            log.warn("标准 SDP 解析失败，忽略设备应答体并保留平台 SSRC: error={}", e.getMessage());
            return emptyAnswer();
        }
    }

    private boolean ssrcEquivalent(String platformSsrc, String deviceSsrc) {
        String platform = StrUtil.trimToNull(platformSsrc);
        String device = StrUtil.trimToNull(deviceSsrc);
        if (platform == null || device == null) {
            return false;
        }
        if (platform.equals(device)) {
            return true;
        }
        try {
            return Long.parseLong(platform) == Long.parseLong(device);
        } catch (NumberFormatException ignored) {
            return false;
        }
    }

        /** 设备 SSRC 必须是可比较的十进制值；保留原始前导零用于审计。 */
    private static String normalizeSsrc(String value) {
        String normalized = StrUtil.trimToNull(value);
        if (normalized == null || !normalized.chars().allMatch(Character::isDigit)) {
            return null;
        }
        try {
            Long.parseLong(normalized);
            return normalized;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static ParsedAnswer emptyAnswer() {
        return new ParsedAnswer(null, null, null);
    }
}
