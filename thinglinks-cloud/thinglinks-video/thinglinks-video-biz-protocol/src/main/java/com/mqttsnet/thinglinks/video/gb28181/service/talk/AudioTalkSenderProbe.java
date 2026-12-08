package com.mqttsnet.thinglinks.video.gb28181.service.talk;

import cn.hutool.core.util.StrUtil;
import com.baomidou.dynamic.datasource.annotation.DS;
import com.mqttsnet.thinglinks.common.constant.DsConstant;
import com.mqttsnet.thinglinks.video.dto.gb28181.SendRtpInfo;
import com.mqttsnet.thinglinks.video.dto.gb28181.audio.AudioBroadcastSession;
import com.mqttsnet.thinglinks.video.dto.media.VideoMediaServerResultDTO;
import com.mqttsnet.thinglinks.video.entity.media.VideoMediaServer;
import com.mqttsnet.thinglinks.video.enumeration.media.MediaServerCapabilityEnum;
import com.mqttsnet.thinglinks.video.media.common.MediaNodeService;
import com.mqttsnet.thinglinks.video.media.common.MediaNodeServiceFactory;
import com.mqttsnet.thinglinks.video.service.media.VideoMediaServerService;
import com.mqttsnet.thinglinks.video.service.stream.VideoMediaServerConverter;
import org.springframework.stereotype.Service;

import java.util.Objects;

/** Shared exact app/stream/SSRC probe for the frozen audio-talk sender owner. */
@Service
@DS(DsConstant.BASE_TENANT)
public class AudioTalkSenderProbe {

    private final VideoMediaServerService mediaServers;
    private final MediaNodeServiceFactory mediaFactory;

    public AudioTalkSenderProbe(VideoMediaServerService mediaServers,
                                MediaNodeServiceFactory mediaFactory) {
        this.mediaServers = Objects.requireNonNull(mediaServers, "mediaServers");
        this.mediaFactory = Objects.requireNonNull(mediaFactory, "mediaFactory");
    }

    public MediaNodeService.OutboundSenderState probe(AudioBroadcastSession session) {
        AudioBroadcastSession owner = Objects.requireNonNull(session, "session");
        VideoMediaServerResultDTO dto = mediaServers.getVideoMediaServerResultDTO(
                requireText(owner.getMediaIdentification(), "mediaIdentification"));
        if (dto == null || !Objects.equals(owner.getMediaIdentification(),
                dto.getMediaIdentification())
                || dto.isOffline() || StrUtil.isBlank(dto.getType())) {
            throw new IllegalStateException("audio media endpoint does not match frozen owner");
        }
        VideoMediaServer server = VideoMediaServerConverter.toEntity(dto);
        if (!Objects.equals(owner.getMediaIdentification(), server.getMediaIdentification())) {
            throw new IllegalStateException("audio media converter changed node identity");
        }
        MediaNodeService node = mediaFactory.getService(server);
        if (node == null || !node.checkServerOnline(server)
                || !node.supports(MediaServerCapabilityEnum.MEDIA_LIST)) {
            throw new IllegalStateException("audio media endpoint lacks sender probe capability");
        }
        MediaNodeService.OutboundSenderState state = node.inspectSendRtp(
                server, frozenSender(owner));
        return state == null ? MediaNodeService.OutboundSenderState.UNKNOWN : state;
    }

    public static SendRtpInfo frozenSender(AudioBroadcastSession session) {
        SendRtpInfo info = new SendRtpInfo();
        info.setMediaIdentification(session.getMediaIdentification());
        info.setServerId(session.getMediaIdentification());
        info.setApp(requireText(session.getApp(), "app"));
        info.setStream(requireText(session.getStream(), "stream"));
        info.setSsrc(requireText(session.getSsrc(), "ssrc"));
        info.setCallId(session.getInviteCallId());
        info.setResourceLeaseId(requireText(session.getSessionId(), "sessionId"));
        info.setLocalIp(session.getLocalRtpHost());
        info.setLocalPort(session.getLocalRtpPort());
        info.setHost(session.getRemoteRtpHost());
        info.setPort(session.getRemoteRtpPort());
        info.setPt(session.getPayloadType());
        info.setTcp(session.isTcp());
        info.setTcpActive(session.isTcpActive());
        info.setOnlyAudio(session.isOnlyAudio());
        info.setUsePs(session.isTalkUsePs());
        info.setTargetId(session.getDeviceIdentification());
        info.setChannelIdentification(session.getChannelIdentification());
        info.setSourceDeviceIdentification(session.getDeviceIdentification());
        info.setSourceChannelIdentification(session.getChannelIdentification());
        info.setSendToPlatform(false);
        return info;
    }

    private static String requireText(String value, String name) {
        if (StrUtil.isBlank(value)) throw new IllegalArgumentException(name + " must not be blank");
        return value;
    }

    }
