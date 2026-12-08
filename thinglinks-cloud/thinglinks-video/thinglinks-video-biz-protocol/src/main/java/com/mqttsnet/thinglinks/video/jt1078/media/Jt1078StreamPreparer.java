package com.mqttsnet.thinglinks.video.jt1078.media;

import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.video.constants.VideoDeviceDefaults;
import com.mqttsnet.thinglinks.video.dto.media.VideoMediaServerResultDTO;
import com.mqttsnet.thinglinks.video.enumeration.stream.SsrcPrefixEnum;
import com.mqttsnet.thinglinks.video.media.common.MediaNodeService;
import com.mqttsnet.thinglinks.video.media.common.MediaNodeServiceFactory;
import com.mqttsnet.thinglinks.video.service.media.VideoMediaServerService;
import com.mqttsnet.thinglinks.video.service.stream.SsrcPoolService;
import com.mqttsnet.thinglinks.video.service.stream.VideoMediaServerConverter;
import com.mqttsnet.thinglinks.video.vo.query.media.VideoMediaServerPageQuery;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * Description:
 * 为 JT/T 1078 的一次取流准备流媒体侧资源。
 *
 * <p>做四件事并保证失败时全部回滚：选流媒体节点、分配 SSRC、在节点上开 RTP 接收端口、
 * 登记转推会话。
 *
 * <p><b>与 GB28181 的关键差异</b>：GB28181 是设备直接把流推给流媒体节点，
 * 平台只做信令；JT/T 1078 终端只会说 1078，流媒体节点不认这个格式，
 * 因此流必须先到平台、转封装为 PS 之后再推给节点。
 * 也就是说这里开出来的 RTP 端口是<b>平台转推的目的地</b>，而不是下发给终端的地址——
 * 下发给终端的是平台自己的媒体接入端口。两者混淆会让终端把 1078 裸流直接推给节点，
 * 节点收到后既不报错也出不了画面。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-07
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class Jt1078StreamPreparer {

    private final VideoMediaServerService videoMediaServerService;
    private final MediaNodeServiceFactory mediaNodeServiceFactory;
    private final SsrcPoolService ssrcPoolService;
    private final Jt1078StreamSessionRegistry streamSessionRegistry;

    /**
     * 准备一次取流所需的流媒体资源。
     *
     * @param simNumber           终端手机号
     * @param channelNo           逻辑通道号
     * @param mediaIdentification 设备上配置的流媒体节点标识，可为占位值 auto
     * @param prefix              SSRC 前缀，区分实时流与历史流
     * @return 已登记的转推会话
     */
    public Jt1078StreamSession prepare(String simNumber, int channelNo,
                                       String mediaIdentification, SsrcPrefixEnum prefix,
                                       String sessionType) {
        VideoMediaServerResultDTO mediaServer = resolveMediaServer(mediaIdentification);
        String nodeId = mediaServer.getMediaIdentification();

        ssrcPoolService.ensurePoolInitialized(nodeId);
        String ssrc = ssrcPoolService.allocateSsrc(nodeId, prefix, simNumber, String.valueOf(channelNo));
        if (ssrc == null || ssrc.isBlank()) {
            throw BizException.wrap("JT1078 分配 SSRC 失败: sim={}, channel={}", simNumber, channelNo);
        }
        // 流媒体侧以 SSRC 作为流标识，与 GB28181 的约定保持一致。
        String streamId = ssrc;
        boolean rtpServerCreated = false;
        try {
            MediaNodeService nodeService = mediaNodeServiceFactory.getServiceByType(mediaServer.getType());
            var nodeEntity = VideoMediaServerConverter.toEntity(mediaServer);
            // 端口传 0 表示由节点随机分配；tcpMode 0 表示以 UDP 收流，与转推方式一致。
            int rtpPort = nodeService.createRtpServer(nodeEntity, streamId, ssrc, 0, false, false, 0);
            if (rtpPort <= 0) {
                throw BizException.wrap("JT1078 在流媒体节点开启 RTP 接收失败: node={}, stream={}",
                        nodeId, streamId);
            }
            rtpServerCreated = true;

            Jt1078StreamSession session = new Jt1078StreamSession(
                    simNumber, channelNo, mediaServer.getHost(), rtpPort, toRtpSsrc(ssrc),
                    streamId, sessionType);
            streamSessionRegistry.register(session);
            log.info("[JT1078] 取流资源就绪: sim={}, ch={}, node={}, 转推目的地={}:{}, ssrc={}",
                    simNumber, channelNo, nodeId, mediaServer.getHost(), rtpPort, ssrc);
            return session;
        } catch (RuntimeException e) {
            // 任一步失败都要把已占用的资源还回去，否则 SSRC 与端口会持续泄漏。
            if (rtpServerCreated) {
                closeRtpServerQuietly(mediaServer, streamId);
            }
            ssrcPoolService.releaseSsrc(nodeId, ssrc);
            throw e;
        }
    }

    /**
     * 释放一次取流占用的资源。
     *
     * <p>无论转推会话是否还在，都尝试关闭节点端口并归还 SSRC——
     * 释放路径要能容忍重复调用，播放停止与终端掉线可能前后脚触发。
     *
     * @param simNumber           终端手机号
     * @param channelNo           逻辑通道号
     * @param mediaIdentification 流媒体节点标识
     */
    public void release(String simNumber, int channelNo, String mediaIdentification) {
        streamSessionRegistry.remove(simNumber, channelNo).ifPresent(session -> {
            VideoMediaServerResultDTO mediaServer = findMediaServerQuietly(mediaIdentification);
            if (mediaServer != null) {
                closeRtpServerQuietly(mediaServer, session.getStreamId());
                ssrcPoolService.releaseSsrc(mediaServer.getMediaIdentification(), session.getStreamId());
            }
            log.info("[JT1078] 取流资源已释放: sim={}, ch={}, stream={}",
                    simNumber, channelNo, session.getStreamId());
        });
    }

    /**
     * 选流媒体节点。
     *
     * <p>与实时点播的选节点规则一致：占位值 auto 表示点播时再选，
     * 直接拿字面量去查节点表会查不到，报成「无可用的流媒体服务器」。
     *
     * @param mediaIdentification 节点标识
     * @return 可用的流媒体节点
     */
    private VideoMediaServerResultDTO resolveMediaServer(String mediaIdentification) {
        return videoMediaServerService.resolveForStreaming(mediaIdentification);
    }

    private VideoMediaServerResultDTO findMediaServerQuietly(String mediaIdentification) {
        try {
            return resolveMediaServer(mediaIdentification);
        } catch (RuntimeException e) {
            log.warn("[JT1078] 释放资源时未能定位流媒体节点，跳过节点侧清理: node={}, 原因={}",
                    mediaIdentification, e.getMessage());
            return null;
        }
    }

    private void closeRtpServerQuietly(VideoMediaServerResultDTO mediaServer, String streamId) {
        try {
            MediaNodeService nodeService = mediaNodeServiceFactory.getServiceByType(mediaServer.getType());
            nodeService.closeRtpServer(VideoMediaServerConverter.toEntity(mediaServer), streamId);
        } catch (RuntimeException e) {
            log.warn("[JT1078] 关闭流媒体节点 RTP 接收失败，忽略: stream={}, 原因={}",
                    streamId, e.getMessage());
        }
    }

    /**
     * 把十进制 SSRC 字符串转为 RTP 头里的 32 位取值。
     *
     * <p>SSRC 最大可到十位十进制，超出 int 的正数范围，
     * 强转后可能为负数——这是正确的：RTP 头里的 SSRC 是无符号 32 位，
     * 只要位模式一致即可，接收端按无符号解释。
     *
     * @param ssrc 十进制 SSRC
     * @return RTP 头取值
     */
    static int toRtpSsrc(String ssrc) {
        return (int) Long.parseLong(ssrc);
    }
}
