package com.mqttsnet.thinglinks.video.jt1078.event.listener;

import com.mqttsnet.thinglinks.video.jt1078.event.publisher.Jt1078EventPublisher;
import com.mqttsnet.thinglinks.video.jt1078.event.source.Jt1078StreamReadyEventSource;
import com.mqttsnet.thinglinks.video.jt1078.media.Jt1078StreamSession;
import com.mqttsnet.thinglinks.video.jt1078.media.Jt1078StreamSessionRegistry;
import com.mqttsnet.thinglinks.video.media.server.event.media.MediaArrivalEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * Description:
 * 把「流媒体节点收到流」翻译成「JT1078 取流地址可用」。
 *
 * <p>这是 1078 点播链路的最后一环：终端推流 → 平台转封装成 PS → 推给流媒体节点 →
 * 节点回调说流到了 → 本监听器登记取流地址 → 等在接口上的点播请求拿到地址返回。
 * 少了这一环，前面每一步都正常，点播接口却只会等到超时，报「设备未推流」——
 * 排查方向会被带到终端和转封装上，而真正断的地方在这里。
 *
 * <p>国标不走这条路：它的取流地址在 INVITE 应答时就能算出来，不必等节点回调。
 * 1078 没有 SDP 协商，只能以节点的回调为准。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-09
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class Jt1078MediaArrivalListener {

    /** 平台转推给流媒体节点时用的应用名，与国标推流同一个 app。 */
    private static final String APP_RTP = "rtp";

    private final Jt1078StreamSessionRegistry streamSessionRegistry;

    private final Jt1078EventPublisher eventPublisher;

    /**
     * 流媒体节点上有流到达。
     *
     * <p>回调只带 app 与 stream，认不出终端和通道，靠平台起流时以 SSRC 作流标识登记的
     * 转推会话反查回来。查不到就是别的协议的流（国标推流也在 rtp 这个 app 下），直接放过。
     *
     * @param event 流到达事件
     */
    @EventListener
    public void onMediaArrival(MediaArrivalEvent event) {
        if (event == null || !APP_RTP.equals(event.getApp())) {
            return;
        }
        Optional<Jt1078StreamSession> found = streamSessionRegistry.findByStreamId(event.getStream());
        if (found.isEmpty()) {
            return;
        }
        Jt1078StreamSession session = found.get();
        String mediaIdentification = event.getMediaServer() == null
                ? null : event.getMediaServer().getMediaIdentification();
        eventPublisher.publishStreamReadyEvent(Jt1078StreamReadyEventSource.builder()
                .simNumber(session.getSimNumber())
                .channelNo(session.getChannelNo())
                .mediaIdentification(mediaIdentification)
                .app(event.getApp())
                .stream(event.getStream())
                .sessionType(session.getSessionType())
                .build());
        // 把节点认出来的编码一并记上：1078 是平台自己转封装的，出画面没声音这类问题，
        // 第一件要确认的事就是节点到底认出了几条轨——只记「流已到达」等于什么都没说。
        log.info("[JT1078] 流已到达流媒体节点: sim={}, ch={}, app={}, stream={}, node={}, 视频={}, 音频={}",
                session.getSimNumber(), session.getChannelNo(),
                event.getApp(), event.getStream(), mediaIdentification,
                event.getMediaInfo() == null ? null : event.getMediaInfo().getVideoCodec(),
                event.getMediaInfo() == null ? null : event.getMediaInfo().getAudioCodec());
    }
}
