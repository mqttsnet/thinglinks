package com.mqttsnet.thinglinks.video.service.stream;

import cn.hutool.core.util.StrUtil;
import cn.hutool.crypto.SecureUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.basic.utils.ArgumentAssert;
import com.mqttsnet.thinglinks.video.dto.device.config.VideoDeviceProtocolConfig;
import com.mqttsnet.thinglinks.video.dto.media.VideoMediaServerResultDTO;
import com.mqttsnet.thinglinks.video.dto.media.stream.StreamInfo;
import com.mqttsnet.thinglinks.video.enumeration.stream.InviteSessionTypeEnum;
import com.mqttsnet.thinglinks.video.service.stream.StreamInfoService;
import com.mqttsnet.thinglinks.video.service.anytenant.ZlmMediaServerOpenAnyTenantService;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceService;
import com.mqttsnet.thinglinks.video.service.media.VideoMediaServerService;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import com.mqttsnet.thinglinks.video.utils.clock.VideoStatusEventClock;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import com.baomidou.dynamic.datasource.annotation.DS;
import com.mqttsnet.thinglinks.common.constant.DsConstant;
import org.springframework.stereotype.Service;

import java.util.Optional;

/**
 * RTSP 主动拉流业务服务。
 * <p>
 * 平台对 accessProtocol = RTSP 的设备不通过 SIP 信令协商 SDP，而是直接把设备提供的 RTSP URL
 * 通过 ZLMediaKit 的 {@code addStreamProxy} 注册为拉流代理：ZLM 主动从摄像头拉 RTSP，
 * 落地为 RTMP / HTTP-FLV / HLS / WebRTC 等多协议供浏览器播放。
 *
 * <p>与 GB28181 的 {@code PlayService} 区别：
 * <ul>
 *   <li>无 SsrcTransaction 会话：ZLM 内部管理代理流，平台只缓存 {@link StreamInfo}</li>
 *   <li>streamId 稳定哈希：同一设备同通道多次点播复用同一路流，避免重复代理</li>
 *   <li>URL 优先级：{@code protocol_config.streamSource.url} > {@code host/port + streamPath + auth}</li>
 * </ul>
 *
 * @author mqttsnet
 * @since 2026-04-25
 */
@Slf4j
@Service
@RequiredArgsConstructor
@DS(DsConstant.BASE_TENANT)
public class RtspPlayService {

    /**
     * 拉流代理独立成 "proxy" app，不与国标推流的 "rtp" 混用。
     *
     * <p>混用过一段时间，代价是播放鉴权失灵：on_play 对 app=rtp 的判据是
     * 「这路流在 SSRC 池里分配过」，而拉流代理由平台让 ZLM 主动去拉，全程没有 SSRC，
     * 于是必然被拒——现象是接口返回了播放地址，一拉就 401。
     * 分开之后两种来源各用各的授权来源，判据不再互相冒充。
     */
    private static final String DEFAULT_APP = "proxy";

    private final VideoDeviceService videoDeviceService;
    private final VideoMediaServerService videoMediaServerService;
    private final ZlmMediaServerOpenAnyTenantService zlmMediaServerOpenAnyTenantService;
    private final StreamInfoService streamInfoService;
    private final RtspSourceUrlBuilder rtspSourceUrlBuilder;

    /**
     * 发起 RTSP 实时拉流。
     *
     * @param deviceIdentification  设备编号
     * @param channelIdentification 通道编号（RTSP 单通道设备可空，缺省用 deviceIdentification）
     * @return 构建好的流信息（含多协议播放 URL）
     */
    public StreamInfo play(String deviceIdentification, String channelIdentification) {
        ArgumentAssert.notBlank(deviceIdentification, "设备编号不能为空");
        VideoDeviceResultVO device = Optional.ofNullable(videoDeviceService.getByDeviceIdentification(deviceIdentification))
                .orElseThrow(() -> BizException.wrap("RTSP 设备不存在: " + deviceIdentification));
        String rtspUrl = rtspSourceUrlBuilder.build(device);
        if (StrUtil.isBlank(rtspUrl)) {
            throw BizException.wrap("RTSP 设备未配置有效拉流地址: " + deviceIdentification);
        }
        return proxyUrl(deviceIdentification, channelIdentification, rtspUrl,
                InviteSessionTypeEnum.PLAY.getValue());
    }

    /**
     * 按给定地址起一路拉流代理。
     * <p>回放与实时预览的差别只在这个 URL：实时是设备的取流地址，回放是带时间的回放地址
     * （ONVIF Profile G 的 {@code GetReplayUri}，或厂商把时间写进 query 的回放 URL）。
     * ZLM 的 {@code addStreamProxy} 只认 URL，所以两者能共用同一条通路。
     *
     * @param deviceIdentification  设备标识
     * @param channelIdentification 通道标识
     * @param rtspUrl               拉流地址
     * @param sessionType           会话类型，见 {@link InviteSessionTypeEnum}
     * @return 流信息
     */
    public StreamInfo proxyUrl(String deviceIdentification, String channelIdentification,
                               String rtspUrl, String sessionType) {
        ArgumentAssert.notBlank(deviceIdentification, "设备编号不能为空");
        ArgumentAssert.notBlank(rtspUrl, "拉流地址不能为空");

        VideoDeviceResultVO device = Optional.ofNullable(videoDeviceService.getByDeviceIdentification(deviceIdentification))
                .orElseThrow(() -> BizException.wrap("RTSP 设备不存在: " + deviceIdentification));

        VideoMediaServerResultDTO mediaServer = resolveMediaServer(device);
        String effectiveChannel = StrUtil.blankToDefault(channelIdentification, deviceIdentification);
        String streamId = generateStreamId(deviceIdentification, effectiveChannel, sessionType);

        boolean alreadyReady = Optional.ofNullable(
                zlmMediaServerOpenAnyTenantService.isStreamReady(mediaServer, DEFAULT_APP, streamId)
        ).orElse(false);

        if (alreadyReady) {
            log.info("[RTSP拉流] 流已存在，复用: deviceIdentification={}, streamId={}",
                    deviceIdentification, streamId);
        } else {
            String rtpType = Optional.ofNullable(device.getProtocolConfig())
                    .map(VideoDeviceProtocolConfig::getStreamSource)
                    .map(VideoDeviceProtocolConfig.StreamSource::getRtpType)
                    .filter(StrUtil::isNotBlank)
                    // ZLM rtp_type: 0=TCP, 1=UDP, 2=组播。公网/跨网默认 TCP 最稳。
                    .orElse("0");

            String streamKey = zlmMediaServerOpenAnyTenantService.addStreamProxy(
                    mediaServer, DEFAULT_APP, streamId,
                    rtspUrl, Boolean.TRUE, Boolean.FALSE, rtpType);

            if (StrUtil.isBlank(streamKey)) {
                // ZLM 拉不动这路 RTSP：设备没应答、凭据不对或地址不通，这是「设备当前不可用」的硬证据。
                // 主动拉流设备不发心跳，心跳超时扫描又按协议整类跳过它们——不在这里落一次离线，
                // 它就会从建档那天起永远显示在线。
                markDeviceOffline(deviceIdentification);
                throw BizException.wrap("向流媒体服务器注册 RTSP 拉流失败，请检查设备可达性与凭据");
            }
            log.info("[RTSP拉流] addStreamProxy 成功: deviceIdentification={}, streamId={}, streamKey={}, rtpType={}",
                    deviceIdentification, streamId, streamKey, rtpType);
        }

        // 先登记再返回地址：调用方拿到地址就可能立刻起播，授权晚一步就是一次 401
        streamInfoService.authorizeProxyStream(
                mediaServer.getMediaIdentification(), DEFAULT_APP, streamId,
                deviceIdentification, effectiveChannel);

        StreamInfo streamInfo = streamInfoService.buildAndCacheStreamInfo(
                mediaServer, deviceIdentification, effectiveChannel,
                sessionType, DEFAULT_APP, streamId, null);
        log.info("[RTSP拉流] StreamInfo 就绪: deviceIdentification={}, channelIdentification={}, streamId={}, 会话={}",
                deviceIdentification, effectiveChannel, streamId, sessionType);
        return streamInfo;
    }

    /**
     * 停止 RTSP 拉流。删除 ZLM 端代理并清理本地流信息缓存。
     */
    public void stop(String deviceIdentification, String channelIdentification) {
        stop(deviceIdentification, channelIdentification, InviteSessionTypeEnum.PLAY.getValue());
    }

    /**
     * 停止指定会话类型的拉流。
     *
     * @param deviceIdentification  设备标识
     * @param channelIdentification 通道标识
     * @param sessionType           会话类型
     */
    public void stop(String deviceIdentification, String channelIdentification, String sessionType) {
        ArgumentAssert.notBlank(deviceIdentification, "设备编号不能为空");

        VideoDeviceResultVO device = videoDeviceService.getByDeviceIdentification(deviceIdentification);
        if (device == null) {
            log.warn("[RTSP拉流] 停止时设备不存在: {}", deviceIdentification);
            return;
        }

        String effectiveChannel = StrUtil.blankToDefault(channelIdentification, deviceIdentification);
        String streamId = generateStreamId(deviceIdentification, effectiveChannel, sessionType);
        String mediaIdentification = device.getMediaIdentification();

        if (StrUtil.isNotBlank(mediaIdentification)) {
            VideoMediaServerResultDTO mediaServer = videoMediaServerService.getVideoMediaServerResultDTO(mediaIdentification);
            if (mediaServer != null) {
                try {
                    zlmMediaServerOpenAnyTenantService.closeStreams(mediaServer, DEFAULT_APP, streamId);
                } catch (Exception e) {
                    log.warn("[RTSP拉流] closeStreams 失败: streamId={}, error={}", streamId, e.getMessage());
                }
                try {
                    zlmMediaServerOpenAnyTenantService.delStreamProxy(mediaServer, streamId);
                } catch (Exception e) {
                    log.warn("[RTSP拉流] delStreamProxy 失败: streamId={}, error={}", streamId, e.getMessage());
                }
            }
        }
        if (StrUtil.isNotBlank(mediaIdentification)) {
            streamInfoService.revokeProxyStream(mediaIdentification, DEFAULT_APP, streamId);
        }
        streamInfoService.removeStreamInfo(deviceIdentification, effectiveChannel, sessionType);
        log.info("[RTSP拉流] 已停止: deviceIdentification={}, streamId={}", deviceIdentification, streamId);
    }

    /**
     * 获取当前缓存的流信息（不触发新建流）。
     */
    public Optional<StreamInfo> getStreamInfo(String deviceIdentification, String channelIdentification) {
        return getStreamInfo(deviceIdentification, channelIdentification,
                InviteSessionTypeEnum.PLAY.getValue());
    }

    /**
     * 获取指定会话类型当前缓存的流信息（不触发新建流）。
     *
     * @param deviceIdentification  设备标识
     * @param channelIdentification 通道标识
     * @param sessionType           会话类型
     * @return 流信息
     */
    public Optional<StreamInfo> getStreamInfo(String deviceIdentification, String channelIdentification,
                                              String sessionType) {
        String effectiveChannel = StrUtil.blankToDefault(channelIdentification, deviceIdentification);
        return streamInfoService.getStreamInfo(deviceIdentification, effectiveChannel, sessionType);
    }

    private VideoMediaServerResultDTO resolveMediaServer(VideoDeviceResultVO device) {
        String mediaIdentification = device.getMediaIdentification();
        if (StrUtil.isBlank(mediaIdentification)) {
            throw BizException.wrap("RTSP 设备未绑定流媒体服务器: " + device.getDeviceIdentification());
        }
        VideoMediaServerResultDTO mediaServer = videoMediaServerService.getVideoMediaServerResultDTO(mediaIdentification);
        if (mediaServer == null) {
            throw BizException.wrap("未找到对应的流媒体服务器: mediaIdentification=" + mediaIdentification);
        }
        return mediaServer;
    }

    /**
     * 生成稳定 streamId：同设备同通道多次点播使用同一 stream，便于 ZLM 复用与清理。
     * <p>MD5 前 16 位足够避免冲突，整体短小便于日志排查。
     */
    private String generateStreamId(String deviceIdentification, String channelIdentification) {
        return generateStreamId(deviceIdentification, channelIdentification,
                InviteSessionTypeEnum.PLAY.getValue());
    }

    /**
     * 生成流 ID。会话类型参与取值：同一设备同一通道的实时预览与录像回放是两路流，
     * 共用一个 streamId 会让回放把正在看的实时画面顶掉。
     *
     * @param deviceIdentification  设备标识
     * @param channelIdentification 通道标识
     * @param sessionType           会话类型
     * @return 流 ID
     */
    /**
     * 拉流代理注册失败即置设备离线。
     *
     * <p>只在失败这一侧写，成功时不写在线：addStreamProxy 成功只说明 ZLM 接下了这个请求，
     * 不代表摄像机真的出流了。在线由流真正到达节点的回调来落（见 {@code RtspProxyLivenessListener}），
     * 那才是设备在干活的证据。
     *
     * @param deviceIdentification 设备编号
     */
    private void markDeviceOffline(String deviceIdentification) {
        try {
            videoDeviceService.updateDeviceLiveness(deviceIdentification, null, Boolean.FALSE,
                    VideoStatusEventClock.next());
        } catch (RuntimeException writeFailure) {
            // 置离线是旁路动作，它失败不能盖掉「拉流失败」这个真正要报给调用方的结果
            log.warn("[RTSP拉流] 置离线失败（不影响拉流失败本身的上报）: deviceIdentification={}, errorType={}",
                    deviceIdentification, writeFailure.getClass().getSimpleName());
        }
    }

    private String generateStreamId(String deviceIdentification, String channelIdentification,
                                    String sessionType) {
        String raw = deviceIdentification + "_" + channelIdentification + "_" + sessionType;
        return "rtsp_" + SecureUtil.md5(raw).substring(0, 16);
    }
}
