package com.mqttsnet.thinglinks.video.service.stream.talk;

import cn.hutool.core.util.NumberUtil;
import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.common.exception.code.BusinessExceptionCode;
import com.mqttsnet.thinglinks.video.config.gb28181.SipConfig;
import com.mqttsnet.thinglinks.video.dto.gb28181.audio.AudioBroadcastSession;
import com.mqttsnet.thinglinks.video.dto.media.VideoMediaServerResultDTO;
import com.mqttsnet.thinglinks.video.enumeration.device.AccessProtocolEnum;
import com.mqttsnet.thinglinks.video.enumeration.stream.InviteSessionTypeEnum;
import com.mqttsnet.thinglinks.video.enumeration.stream.SsrcPrefixEnum;
import com.mqttsnet.thinglinks.video.jt1078.cmd.Jt1078PlayCommander;
import com.mqttsnet.thinglinks.video.jt1078.config.Jt1078Config;
import com.mqttsnet.thinglinks.video.jt1078.media.Jt1078StreamPreparer;
import com.mqttsnet.thinglinks.video.jt1078.media.Jt1078StreamSession;
import com.mqttsnet.thinglinks.video.jt1078.media.Jt1078StreamSessionRegistry;
import com.mqttsnet.thinglinks.video.jt1078.media.Jt1078TalkDownlinkService;
import com.mqttsnet.thinglinks.video.manager.audio.AudioBroadcastManager;
import com.mqttsnet.thinglinks.video.manager.jt1078.Jt1078TalkEndpointManager;
import com.mqttsnet.thinglinks.video.service.device.VideoChannelService;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceService;
import com.mqttsnet.thinglinks.video.service.media.VideoMediaServerService;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoChannelResultVO;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.Objects;

/**
 * Description:
 * 车载终端对讲的协议相关部分。
 *
 * <p>与国标的两条根本差异：
 * <ul>
 *   <li>不要求先有一路在播的实时流。国标对讲复用实时流的媒体节点与会话身份，1078 没有这个概念。</li>
 *   <li>通知设备发 0x9101（数据类型=2 双向对讲），不是 SIP MESSAGE。</li>
 * </ul>
 *
 * <p>本类只 import {@code video.jt1078.*}，不认识国标的任何类型——改这里波及不到国标，反之亦然。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-10
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class Jt1078TalkStrategy implements TalkProtocolStrategy {

    private final VideoDeviceService videoDeviceService;
    private final VideoChannelService videoChannelService;
    private final VideoMediaServerService videoMediaServerService;
    private final Jt1078StreamPreparer streamPreparer;
    private final Jt1078PlayCommander playCommander;
    private final Jt1078TalkDownlinkService downlinkService;
    private final AudioBroadcastManager broadcasts;
    private final Jt1078TalkEndpointManager talkEndpoints;
    private final Jt1078StreamSessionRegistry streamRegistry;
    private final Jt1078TalkMediaStarter mediaStarter;
    private final Jt1078Config jt1078Config;
    private final SipConfig sipConfig;

    @Override
    public String accessProtocol() {
        return AccessProtocolEnum.JT1078.getValue();
    }

    @Override
    public TalkPreparation prepare(String deviceIdentification, String channelIdentification) {
        VideoDeviceResultVO device = requireOnlineDevice(deviceIdentification);
        int channelNo = requireTalkChannel(deviceIdentification, channelIdentification);
        String mediaIdentification = device.getMediaIdentification();
        VideoMediaServerResultDTO mediaServer =
                videoMediaServerService.resolveForStreaming(mediaIdentification);
        if (mediaServer == null) {
            throw talkError(BusinessExceptionCode.VIDEO_MEDIA_SERVER_UNAVAILABLE);
        }
        // 先备好转推会话再下发指令：终端收到 0x9101 会立刻连上来推麦克风音频，
        // 会话没登记的话最初若干包会因为找不到目的地被丢掉；下行也要靠这条会话写回终端。
        Jt1078StreamSession streamSession = streamPreparer.prepare(
                deviceIdentification, channelNo, mediaServer.getMediaIdentification(),
                SsrcPrefixEnum.PLAY, InviteSessionTypeEnum.TALK.getValue());
        // 接收端口必须由「持有终端连接的这个副本」来开：下行只能写回终端上行用的那条 TCP。
        // 开在这里而不是等推流回调，是因为回调可能落到别的副本，那时已经开不出正确的端口了。
        Jt1078TalkDownlinkService.ReceiveEndpoint endpoint = downlinkService.openReceiver(streamSession);
        return new Jt1078TalkPreparation(streamSession, mediaServer, endpoint);
    }

    @Override
    public VideoMediaServerResultDTO reconfirm(TalkPreparation preparation,
                                               String deviceIdentification,
                                               String channelIdentification) {
        // 复核只重查设备与通道：1078 没有「在播实时流」这个前置，也就没有对应的快照要比对。
        requireOnlineDevice(deviceIdentification);
        requireTalkChannel(deviceIdentification, channelIdentification);
        return preparation.mediaServer();
    }

    @Override
    public TalkNotifyOutcome notifyDevice(TalkPreparation preparation, AudioBroadcastSession session) {
        Jt1078TalkPreparation jt1078 = (Jt1078TalkPreparation) preparation;
        String mediaIp = jt1078Config.resolveMediaIp(sipConfig.getPublicHost());
        Integer mediaPort = jt1078Config.getMediaPort();
        if (!StringUtils.hasText(mediaIp) || mediaPort == null || mediaPort <= 0) {
            // 没有终端可达的媒体地址就没法告诉它往哪推，指令发出去也是白发
            throw talkError(BusinessExceptionCode.VIDEO_MEDIA_SERVER_UNAVAILABLE);
        }
        // 先把「本副本在哪等音频」登记好，再下发指令：顺序反过来的话，终端已经开始推流，
        // 而坐席那边因为读不到端点永远接不上，只能等超时。
        talkEndpoints.bind(session.getSessionId(),
                jt1078.receiveEndpoint().host(), jt1078.receiveEndpoint().port());
        boolean sent = playCommander.startTalk(session.getDeviceIdentification(),
                jt1078.streamSession().getChannelNo(), mediaIp, mediaPort);
        if (!sent) {
            talkEndpoints.unbind(session.getSessionId());
            downlinkService.closeReceiver(jt1078.streamSession());
            return TalkNotifyOutcome.DEFINITELY_NOT_SENT;
        }
        // 1078 没有 INVITE/ACK 那样的回程握手：指令写进已建立的信令连接就等于送达。
        // 不在这里放行「设备就绪」，会话会一直停在等待态，到点被恢复任务当成设备没响应收走——
        // 现象是坐席刚要推流就被告知会话不存在。
        broadcasts.markDeviceReadyWithoutDialog(session.getSessionId());
        return TalkNotifyOutcome.SENT;
    }

    @Override
    public void discard(TalkPreparation preparation) {
        // 接收端口是在 prepare 里开的：会话没建成就没有人再来关它，
        // 一次失败的起播会白占一个 UDP 端口直到进程退出
        if (preparation instanceof Jt1078TalkPreparation jt1078) {
            downlinkService.closeReceiver(jt1078.streamSession());
        }
    }

    @Override
    public void release(AudioBroadcastSession session) {
        if (session == null) {
            return;
        }
        // 停节点发送、注销端点：只读 Redis 与节点 API，哪个副本都做得了
        mediaStarter.stop(session);
        // 接收端口与终端信令连接都只在「持有终端连接的那个副本」的内存里。
        // 停止请求落到别的副本时这里查不到，端口跟着那条连接一起收——不是错误，不用报。
        // 查的是「手机号 + 通道号」：会话里的 stream 是对讲流名，与转推会话的 streamId 是两回事，
        // 拿它去查永远查不到，现象是停止返回成功、端口不回收、终端也收不到停止指令。
        Integer channelNo = channelNoOrNull(session.getChannelIdentification());
        if (channelNo == null) {
            log.warn("[JT1078] 对讲收尾读不出通道号，跳过端口回收与停止指令: sessionId={}, channelIdentification={}",
                    session.getSessionId(), session.getChannelIdentification());
            return;
        }
        streamRegistry.find(session.getDeviceIdentification(), channelNo)
                .ifPresentOrElse(streamSession -> {
                    downlinkService.closeReceiver(streamSession);
                    playCommander.stopTalk(streamSession.getSimNumber(), streamSession.getChannelNo());
                }, () -> log.info("[JT1078] 本副本没有该对讲的终端连接，接收端口与停止指令交给持有方: sessionId={}",
                        session.getSessionId()));
    }


    /**
     * 从通道标识里取逻辑通道号。平台生成的是「手机号_通道号」，裸数字也认。
     *
     * @param channelIdentification 通道标识
     * @return 通道号；取不出或超出单字节范围时为 {@code null}
     */
    private static Integer channelNoOrNull(String channelIdentification) {
        if (StrUtil.isBlank(channelIdentification)) {
            return null;
        }
        String raw = channelIdentification.substring(channelIdentification.lastIndexOf('_') + 1);
        Integer channelNo = NumberUtil.parseInt(raw, null);
        return channelNo == null || channelNo < 1 || channelNo > 255 ? null : channelNo;
    }

    private VideoDeviceResultVO requireOnlineDevice(String deviceIdentification) {
        if (StrUtil.isBlank(deviceIdentification)) {
            throw talkError(BusinessExceptionCode.VIDEO_TALK_DEVICE_NO_RESPONSE);
        }
        VideoDeviceResultVO device = videoDeviceService.getByDeviceIdentification(deviceIdentification);
        if (device == null
                || !Objects.equals(deviceIdentification, device.getDeviceIdentification())
                || !Boolean.TRUE.equals(device.getOnlineStatus())) {
            throw talkError(BusinessExceptionCode.VIDEO_TALK_DEVICE_NO_RESPONSE);
        }
        return device;
    }

    /**
     * 校验通道并取出逻辑通道号。
     *
     * <p>不查 {@code talkCapability}：那是国标按通道上报的能力位，1078 的通道是平台按通道数
     * 生成的逻辑位，没有这个信息来源，硬查等于永远为假。
     *
     * @return 逻辑通道号
     */
    private int requireTalkChannel(String deviceIdentification, String channelIdentification) {
        if (StrUtil.isBlank(channelIdentification)) {
            throw talkError(BusinessExceptionCode.VIDEO_TALK_CHANNEL_UNSUPPORTED);
        }
        VideoChannelResultVO channel =
                videoChannelService.getByChannelIdentification(channelIdentification);
        if (channel == null
                || !Objects.equals(channelIdentification, channel.getChannelIdentification())
                || !Objects.equals(deviceIdentification, channel.getDeviceIdentification())
                || !Boolean.TRUE.equals(channel.getOnlineStatus())
                || channel.getChannelNo() == null) {
            throw talkError(BusinessExceptionCode.VIDEO_TALK_CHANNEL_UNSUPPORTED);
        }
        return channel.getChannelNo();
    }

    private static BizException talkError(BusinessExceptionCode exceptionCode) {
        return BizException.wrap(exceptionCode.getCode(), exceptionCode.getMsg());
    }
}
