package com.mqttsnet.thinglinks.video.service.stream.talk;

import com.mqttsnet.thinglinks.video.dto.gb28181.audio.AudioBroadcastSession;

/**
 * Description:
 * 坐席推流就绪之后，把音频送到设备的协议相关做法。
 *
 * <p>国标是让流媒体节点直接把 RTP 发给设备，平台不碰媒体字节，那套逻辑连着出站 SSRC 租约、
 * 发送端探测与一次性启动语义，留在国标自己的服务里没有搬动。
 * 别的协议（比如车载终端要求平台居中转成 1078 再写回同一条 TCP）通过本接口接入。
 *
 * <p>没有对应实现的协议按国标原路走——这是拆分不影响国标的关键：国标不需要实现本接口。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-10
 */
public interface TalkMediaStarter {

    /**
     * @return 本实现负责的接入协议取值
     */
    String accessProtocol();

    /**
     * 启动本会话的音频下发。
     *
     * @param session 已就绪的对讲会话
     * @return 启动成功返回 true
     */
    boolean start(AudioBroadcastSession session);

    /**
     * 停止本会话的音频下发；已停或从未启动都要能安全重入。
     *
     * @param session 对讲会话
     */
    void stop(AudioBroadcastSession session);
}
