package com.mqttsnet.thinglinks.video.service.stream.talk;

import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.common.exception.code.BusinessExceptionCode;
import com.mqttsnet.thinglinks.video.dto.gb28181.audio.AudioBroadcastSession;
import com.mqttsnet.thinglinks.video.dto.device.config.Gb28181DeviceConfig;
import com.mqttsnet.thinglinks.video.dto.device.config.VideoDeviceProtocolConfig;
import com.mqttsnet.thinglinks.video.dto.gb28181.sip.SsrcTransaction;
import com.mqttsnet.thinglinks.video.dto.media.VideoMediaServerResultDTO;
import com.mqttsnet.thinglinks.video.dto.media.stream.StreamInfo;
import com.mqttsnet.thinglinks.video.entity.media.VideoMediaServer;
import com.mqttsnet.thinglinks.video.enumeration.device.AccessProtocolEnum;
import com.mqttsnet.thinglinks.video.enumeration.media.VideoMediaServerTypeEnum;
import com.mqttsnet.thinglinks.video.enumeration.stream.InviteSessionTypeEnum;
import com.mqttsnet.thinglinks.video.gb28181.cmd.BroadcastCommander;
import com.mqttsnet.thinglinks.video.gb28181.service.talk.AudioTalkCleanupDispatcher;
import com.mqttsnet.thinglinks.video.gb28181.service.talk.AudioTalkCleanupService;
import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolAdapter;
import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolVersionResolver;
import com.mqttsnet.thinglinks.video.media.common.MediaNodeService;
import com.mqttsnet.thinglinks.video.media.common.MediaNodeServiceFactory;
import com.mqttsnet.thinglinks.video.service.device.VideoChannelService;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceService;
import com.mqttsnet.thinglinks.video.service.media.VideoMediaServerService;
import com.mqttsnet.thinglinks.video.gb28181.session.InviteSessionService;
import com.mqttsnet.thinglinks.video.service.stream.StreamInfoService;
import com.mqttsnet.thinglinks.video.service.stream.VideoMediaServerConverter;
import com.mqttsnet.thinglinks.common.utils.SensitiveLogSanitizer;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoChannelResultVO;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Objects;

/**
 * Description:
 * 国标对讲的协议相关部分。
 *
 * <p>这里的代码是从 {@code BroadcastService} 原样搬过来的，判断顺序、错误码映射、TOCTOU 复核
 * 一处未改——拆分的目的是给别的协议让出位置，不是顺手重构国标。
 *
 * <p>国标对讲的两条硬前置：必须先有<b>恰好一路</b>在播的实时流（对讲复用它的媒体节点与会话身份），
 * 且通知设备走 SIP MESSAGE。这两条对车载终端都不成立，所以才要拆。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-10
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class Gb28181TalkStrategy implements TalkProtocolStrategy {

    private final VideoDeviceService videoDeviceService;
    private final VideoChannelService videoChannelService;
    private final BroadcastCommander broadcastCommander;
    private final InviteSessionService inviteSessionService;
    private final StreamInfoService streamInfoService;
    private final VideoMediaServerService videoMediaServerService;
    private final MediaNodeServiceFactory mediaNodeServiceFactory;
    private final GbProtocolVersionResolver gbProtocolVersionResolver;
    private final AudioTalkCleanupDispatcher cleanupDispatcher;

    @Override
    public String accessProtocol() {
        return AccessProtocolEnum.GB28181.getValue();
    }

    @Override
    public TalkPreparation prepare(String deviceIdentification, String channelIdentification) {
        VideoDeviceResultVO device = requireAvailableDevice(deviceIdentification);
        requireTalkChannel(deviceIdentification, channelIdentification);
        PlaySnapshot play = resolveExactReadyPlay(deviceIdentification, channelIdentification);
        return new Gb28181TalkPreparation(device, normalizedGbConfig(device), play);
    }

    @Override
    public VideoMediaServerResultDTO reconfirm(TalkPreparation preparation,
                                               String deviceIdentification,
                                               String channelIdentification) {
        Gb28181TalkPreparation initial = (Gb28181TalkPreparation) preparation;
        PlaySnapshot confirmedPlay = resolveExactReadyPlay(deviceIdentification, channelIdentification);
        if (!initial.play().sameIdentity(confirmedPlay)) {
            throw talkError(BusinessExceptionCode.VIDEO_TALK_REAL_PLAY_REQUIRED);
        }
        VideoDeviceResultVO confirmedDevice = requireAvailableDevice(deviceIdentification);
        requireTalkChannel(deviceIdentification, channelIdentification);
        if (!sameDevicePreflight(initial.device(), initial.gbConfig(), confirmedDevice)) {
            throw talkError(BusinessExceptionCode.VIDEO_TALK_DEVICE_NO_RESPONSE);
        }
        initial.confirm(confirmedDevice);
        return confirmedPlay.mediaServer();
    }

    @Override
    public void release(AudioBroadcastSession session) {
        // 没有 Call-ID 就没有可挂断的对话，提交上去只会被参数校验挡回来
        if (session == null || StrUtil.isBlank(session.getInviteCallId())) {
            return;
        }
        boolean remoteByeAccepted = session.getRemoteDialogCseq() > session.getOriginalInviteCseq();
        cleanupDispatcher.submit(new AudioTalkCleanupService.CleanupCommand(
                session.getSessionId(), session.getInviteCallId(), !remoteByeAccepted, false));
    }

    @Override
    public TalkNotifyOutcome notifyDevice(TalkPreparation preparation, AudioBroadcastSession session) {
        Gb28181TalkPreparation gb = (Gb28181TalkPreparation) preparation;
        VideoDeviceResultVO confirmedDevice = gb.confirmedDevice();
        GbProtocolAdapter adapter = gbProtocolVersionResolver.resolveAdapter(confirmedDevice);
        String transport = effectiveTransport(confirmedDevice);
        BroadcastCommander.BroadcastNotifyResult notifyResult = broadcastCommander.broadcastNotify(
                session.getDeviceIdentification(), session.getChannelIdentification(),
                confirmedDevice.getHost(), confirmedDevice.getPort(), transport,
                session.getBroadcastSn(), adapter);
        if (notifyResult == null || notifyResult.outcome() == null
                || notifyResult.outcome()
                == BroadcastCommander.BroadcastNotifyOutcome.DEFINITELY_NOT_SENT) {
            return TalkNotifyOutcome.DEFINITELY_NOT_SENT;
        }
        return notifyResult.outcome() == BroadcastCommander.BroadcastNotifyOutcome.UNKNOWN
                ? TalkNotifyOutcome.UNKNOWN : TalkNotifyOutcome.SENT;
    }

private VideoDeviceResultVO requireAvailableDevice(String deviceIdentification) {
        if (StrUtil.isBlank(deviceIdentification)) {
            throw talkError(BusinessExceptionCode.VIDEO_TALK_DEVICE_NO_RESPONSE);
        }
        VideoDeviceResultVO device = videoDeviceService
                .getByDeviceIdentification(deviceIdentification);
        if (device == null
                || !Objects.equals(deviceIdentification, device.getDeviceIdentification())
                || !Boolean.TRUE.equals(device.getOnlineStatus())) {
            throw talkError(BusinessExceptionCode.VIDEO_TALK_DEVICE_NO_RESPONSE);
        }
        return device;
    }

private void requireTalkChannel(String deviceIdentification,
                                    String channelIdentification) {
        if (StrUtil.isBlank(channelIdentification)) {
            throw talkError(BusinessExceptionCode.VIDEO_TALK_CHANNEL_UNSUPPORTED);
        }
        VideoChannelResultVO channel = videoChannelService
                .getByChannelIdentification(channelIdentification);
        if (channel == null
                || !Objects.equals(channelIdentification,
                channel.getChannelIdentification())
                || !Objects.equals(deviceIdentification, channel.getDeviceIdentification())
                || !Boolean.TRUE.equals(channel.getOnlineStatus())
                || !Boolean.TRUE.equals(channel.getTalkCapability())) {
            throw talkError(BusinessExceptionCode.VIDEO_TALK_CHANNEL_UNSUPPORTED);
        }
    }

private PlaySnapshot resolveExactReadyPlay(String deviceIdentification,
                                                String channelIdentification) {
        List<SsrcTransaction> matches = inviteSessionService
                .getAllTransactions(deviceIdentification).stream()
                .filter(Objects::nonNull)
                .filter(transaction -> InviteSessionTypeEnum.PLAY.equals(transaction.getType()))
                .filter(transaction -> Objects.equals(deviceIdentification,
                        transaction.getDeviceIdentification()))
                .filter(transaction -> Objects.equals(channelIdentification,
                        transaction.getChannelIdentification()))
                .limit(2)
                .toList();
        if (matches.size() != 1) {
            throw talkError(BusinessExceptionCode.VIDEO_TALK_REAL_PLAY_REQUIRED);
        }

        SsrcTransaction transaction = matches.get(0);
        StreamInfo streamInfo = streamInfoService.getStreamInfo(
                        deviceIdentification, channelIdentification,
                        InviteSessionTypeEnum.PLAY.getValue())
                .orElseThrow(() -> talkError(
                        BusinessExceptionCode.VIDEO_TALK_REAL_PLAY_REQUIRED));
        if (!samePlayProjection(transaction, streamInfo)) {
            throw talkError(BusinessExceptionCode.VIDEO_TALK_REAL_PLAY_REQUIRED);
        }

        String mediaIdentification = transaction.getMediaIdentification();
        if (StrUtil.isBlank(mediaIdentification)) {
            throw talkError(BusinessExceptionCode.VIDEO_MEDIA_SERVER_UNAVAILABLE);
        }
        VideoMediaServerResultDTO mediaServer = videoMediaServerService
                .getVideoMediaServerResultDTO(mediaIdentification);
        if (mediaServer == null
                || !Objects.equals(mediaIdentification, mediaServer.getMediaIdentification())
                || !Objects.equals(VideoMediaServerTypeEnum.ZLM.getValue(),
                mediaServer.getType())) {
            throw talkError(BusinessExceptionCode.VIDEO_MEDIA_SERVER_UNAVAILABLE);
        }

        boolean ready;
        try {
            VideoMediaServer mediaEntity = VideoMediaServerConverter.toEntity(mediaServer);
            MediaNodeService mediaNodeService = mediaNodeServiceFactory.getService(mediaEntity);
            ready = mediaNodeService.isStreamReady(
                    mediaEntity, transaction.getApp(), transaction.getStream());
        } catch (RuntimeException mediaFailure) {
            log.warn("校验实时预览媒体节点失败: mediaIdentification={}, errorType={}",
                    safeLog(mediaIdentification), mediaFailure.getClass().getName());
            throw talkError(BusinessExceptionCode.VIDEO_MEDIA_SERVER_UNAVAILABLE);
        }
        if (!ready) {
            throw talkError(BusinessExceptionCode.VIDEO_TALK_REAL_PLAY_REQUIRED);
        }

        return new PlaySnapshot(transaction.getCallId(), mediaIdentification,
                transaction.getApp(), transaction.getStream(),
                streamInfo.getCallId(), streamInfo.getServerId(),
                streamInfo.getApp(), streamInfo.getStream(), mediaServer);
    }

private static boolean samePlayProjection(SsrcTransaction transaction,
                                              StreamInfo streamInfo) {
        return StrUtil.isNotBlank(transaction.getCallId())
                && StrUtil.isNotBlank(transaction.getApp())
                && StrUtil.isNotBlank(transaction.getStream())
                && Objects.equals(transaction.getCallId(), streamInfo.getCallId())
                && Objects.equals(transaction.getMediaIdentification(), streamInfo.getServerId())
                && Objects.equals(transaction.getApp(), streamInfo.getApp())
                && Objects.equals(transaction.getStream(), streamInfo.getStream());
    }

private static Gb28181DeviceConfig normalizedGbConfig(VideoDeviceResultVO device) {
        VideoDeviceProtocolConfig protocolConfig = device.getProtocolConfig();
        return protocolConfig == null
                ? new VideoDeviceProtocolConfig().gb28181OrDefault()
                : protocolConfig.gb28181OrDefault();
    }

private static boolean sameDevicePreflight(VideoDeviceResultVO initial,
                                               Gb28181DeviceConfig initialGbConfig,
                                               VideoDeviceResultVO confirmed) {
        Gb28181DeviceConfig confirmedGbConfig = normalizedGbConfig(confirmed);
        return Objects.equals(initial.getDeviceIdentification(),
                confirmed.getDeviceIdentification())
                && Objects.equals(initial.getHost(), confirmed.getHost())
                && Objects.equals(initial.getPort(), confirmed.getPort())
                && Objects.equals(effectiveTransport(initial), effectiveTransport(confirmed))
                && Objects.equals(initialGbConfig.getBroadcastPushAfterAck(),
                confirmedGbConfig.getBroadcastPushAfterAck())
                && Objects.equals(initialGbConfig.getTalkUsePs(),
                confirmedGbConfig.getTalkUsePs());
    }

private static String effectiveTransport(VideoDeviceResultVO device) {
        return StrUtil.isNotBlank(device.getTransport()) ? device.getTransport() : "UDP";
    }


    private static String safeLog(String value) {
        return SensitiveLogSanitizer.sanitize(value);
    }

    private static BizException talkError(BusinessExceptionCode exceptionCode) {
        return BizException.wrap(exceptionCode.getCode(), exceptionCode.getMsg());
    }
}
