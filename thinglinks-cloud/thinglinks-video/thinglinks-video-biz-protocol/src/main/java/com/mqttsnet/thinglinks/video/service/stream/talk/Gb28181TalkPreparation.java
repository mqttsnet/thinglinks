package com.mqttsnet.thinglinks.video.service.stream.talk;

import com.mqttsnet.thinglinks.video.dto.gb28181.audio.AudioBroadcastSession;
import com.mqttsnet.thinglinks.video.dto.device.config.Gb28181DeviceConfig;
import com.mqttsnet.thinglinks.video.dto.media.VideoMediaServerResultDTO;
import com.mqttsnet.thinglinks.video.enumeration.device.AccessProtocolEnum;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;

/**
 * Description:
 * 国标对讲的准备结果：在播实时流的快照 + 设备与国标配置。
 *
 * <p>复核阶段会把「复核后的设备」补进来——通知设备时必须用复核后的那份，
 * 用建会话前那份等于把 TOCTOU 窗口又打开了。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-10
 */
public final class Gb28181TalkPreparation implements TalkPreparation {

    private final VideoDeviceResultVO device;
    private final Gb28181DeviceConfig gbConfig;
    private final PlaySnapshot play;
    private volatile VideoDeviceResultVO confirmedDevice;

    Gb28181TalkPreparation(VideoDeviceResultVO device, Gb28181DeviceConfig gbConfig, PlaySnapshot play) {
        this.device = device;
        this.gbConfig = gbConfig;
        this.play = play;
        this.confirmedDevice = device;
    }

    VideoDeviceResultVO device() {
        return device;
    }

    Gb28181DeviceConfig gbConfig() {
        return gbConfig;
    }

    PlaySnapshot play() {
        return play;
    }

    void confirm(VideoDeviceResultVO confirmed) {
        this.confirmedDevice = confirmed;
    }

    VideoDeviceResultVO confirmedDevice() {
        return confirmedDevice;
    }

    @Override
    public String mediaIdentification() {
        return play.mediaIdentification();
    }

    @Override
    public VideoMediaServerResultDTO mediaServer() {
        return play.mediaServer();
    }

    @Override
    public void applyTo(AudioBroadcastSession.AudioBroadcastSessionBuilder builder) {
        builder.accessProtocol(AccessProtocolEnum.GB28181.getValue())
                .broadcastPushAfterAck(Boolean.TRUE.equals(gbConfig.getBroadcastPushAfterAck()))
                .talkUsePs(Boolean.TRUE.equals(gbConfig.getTalkUsePs()))
                .playCallId(play.callId());
    }
}
