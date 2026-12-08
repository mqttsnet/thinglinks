package com.mqttsnet.thinglinks.video.service.stream.talk;

import com.mqttsnet.thinglinks.video.dto.gb28181.audio.AudioBroadcastSession;
import com.mqttsnet.thinglinks.video.dto.media.VideoMediaServerResultDTO;

/**
 * Description:
 * 建对讲会话所需的协议相关快照。
 *
 * <p>每种协议自己定义实现类装自己的中间状态（国标装在播的实时流快照与设备配置，
 * 车载终端装转推会话），上层只认这里声明的三件事。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-10
 */
public interface TalkPreparation {

    /**
     * @return 本次对讲使用的流媒体节点标识
     */
    String mediaIdentification();

    /**
     * @return 本次对讲使用的流媒体节点
     */
    VideoMediaServerResultDTO mediaServer();

    /**
     * 把协议相关字段写进待创建的会话。
     *
     * <p>由各协议自己写，上层不需要知道 {@code talkUsePs}、{@code playCallId} 这类字段属于谁。
     *
     * @param builder 会话构造器
     */
    void applyTo(AudioBroadcastSession.AudioBroadcastSessionBuilder builder);
}
