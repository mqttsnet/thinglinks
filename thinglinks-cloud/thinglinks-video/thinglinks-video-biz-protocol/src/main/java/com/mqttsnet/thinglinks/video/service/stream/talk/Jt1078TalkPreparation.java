package com.mqttsnet.thinglinks.video.service.stream.talk;

import com.mqttsnet.thinglinks.video.dto.gb28181.audio.AudioBroadcastSession;
import com.mqttsnet.thinglinks.video.dto.media.VideoMediaServerResultDTO;
import com.mqttsnet.thinglinks.video.enumeration.device.AccessProtocolEnum;
import com.mqttsnet.thinglinks.video.jt1078.media.Jt1078StreamSession;
import com.mqttsnet.thinglinks.video.jt1078.media.Jt1078TalkDownlinkService;

/**
 * Description:
 * 车载终端对讲的准备结果。
 *
 * <p>比国标少得多：1078 不需要先有一路在播的实时流，也没有 SIP 会话身份要复用，
 * 只需要一条已经备好的转推会话——上行的车内声音靠它送到流媒体节点，
 * 下行的坐席声音也靠它写回终端。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-10
 */
public final class Jt1078TalkPreparation implements TalkPreparation {

    private final Jt1078StreamSession streamSession;
    private final VideoMediaServerResultDTO mediaServer;
    private final Jt1078TalkDownlinkService.ReceiveEndpoint receiveEndpoint;

    Jt1078TalkPreparation(Jt1078StreamSession streamSession, VideoMediaServerResultDTO mediaServer,
                          Jt1078TalkDownlinkService.ReceiveEndpoint receiveEndpoint) {
        this.streamSession = streamSession;
        this.mediaServer = mediaServer;
        this.receiveEndpoint = receiveEndpoint;
    }

    Jt1078StreamSession streamSession() {
        return streamSession;
    }

    Jt1078TalkDownlinkService.ReceiveEndpoint receiveEndpoint() {
        return receiveEndpoint;
    }

    @Override
    public String mediaIdentification() {
        return mediaServer.getMediaIdentification();
    }

    @Override
    public VideoMediaServerResultDTO mediaServer() {
        return mediaServer;
    }

    @Override
    public void applyTo(AudioBroadcastSession.AudioBroadcastSessionBuilder builder) {
        // talkUsePs / broadcastPushAfterAck 是国标专有的：下行由平台自己按 1078 格式写回终端，
        // 不经节点转发，那套 PS 开关无从谈起，保持默认不填。
        //
        // playCallId 会话模型要求非空（国标拿它记 SIP 会话身份）。1078 没有 SIP，
        // 但这个字段在排障时是「这路对讲对应哪条媒体会话」的线索，填转推会话键最贴近原意；
        // 留空会被会话校验直接挡下来，填死值则会让多路对讲在日志里分不开。
        // 接收端点不在这里写：新会话不许携带 invite 资源（localRtpHost/Port 被算在里面），
        // 校验会直接把会话挡回来。改成会话建好之后由 notifyDevice 走中立的绑定入口写入。
        builder.accessProtocol(AccessProtocolEnum.JT1078.getValue())
                .playCallId(streamSession.key());
    }
}
