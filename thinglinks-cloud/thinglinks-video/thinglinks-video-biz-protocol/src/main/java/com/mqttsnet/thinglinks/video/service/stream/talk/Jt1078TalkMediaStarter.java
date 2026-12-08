package com.mqttsnet.thinglinks.video.service.stream.talk;

import com.mqttsnet.thinglinks.video.dto.gb28181.audio.AudioBroadcastSession;
import com.mqttsnet.thinglinks.video.dto.media.VideoMediaServerResultDTO;
import com.mqttsnet.thinglinks.video.enumeration.device.AccessProtocolEnum;
import com.mqttsnet.thinglinks.video.dto.jt1078.Jt1078TalkEndpoint;
import com.mqttsnet.thinglinks.video.jt1078.media.Jt1078TalkDownlinkService;
import com.mqttsnet.thinglinks.video.manager.jt1078.Jt1078TalkEndpointManager;
import com.mqttsnet.thinglinks.video.service.media.VideoMediaServerService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * Description:
 * 车载终端的坐席音频下发：让流媒体节点把坐席音频发到「持有终端连接的那个副本」，
 * 由它转成 1078 写回终端。
 *
 * <p>本类<b>不依赖本副本持有终端连接</b>，只做一次节点 API 调用，目的地址取自会话里记的
 * 接收端点。集群里推流回调会被网关路由到任意副本，而终端的媒体连接只在某一个副本的内存里，
 * 两者常常不是同一个——把「开端口」和「接音源」分开正是为此：
 * 开端口由持有连接的副本在起播时完成并把地址写进会话，接音源谁处理回调谁做。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-10
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class Jt1078TalkMediaStarter implements TalkMediaStarter {

    private final Jt1078TalkDownlinkService downlinkService;
    private final VideoMediaServerService videoMediaServerService;
    private final Jt1078TalkEndpointManager talkEndpoints;

    @Override
    public String accessProtocol() {
        return AccessProtocolEnum.JT1078.getValue();
    }

    @Override
    public boolean start(AudioBroadcastSession session) {
        VideoMediaServerResultDTO mediaServer = resolveMediaServer(session);
        Jt1078TalkEndpoint endpoint = resolveEndpoint(session);
        if (mediaServer == null || endpoint == null) {
            return false;
        }
        downlinkService.attachSource(mediaServer, session.getApp(), session.getStream(),
                endpoint.getHost(), endpoint.getPort(), session.getSessionId());
        return true;
    }

    @Override
    public void stop(AudioBroadcastSession session) {
        VideoMediaServerResultDTO mediaServer = resolveMediaServer(session);
        Jt1078TalkEndpoint endpoint = resolveEndpoint(session);
        if (mediaServer != null && endpoint != null) {
            downlinkService.detachSource(mediaServer, session.getApp(), session.getStream(),
                    endpoint.getHost(), endpoint.getPort(), session.getSessionId());
        }
        talkEndpoints.unbind(session.getSessionId());
    }

    private Jt1078TalkEndpoint resolveEndpoint(AudioBroadcastSession session) {
        Jt1078TalkEndpoint endpoint = talkEndpoints.find(session.getSessionId()).orElse(null);
        if (endpoint == null) {
            // 起播时应当已由持有终端连接的副本登记；没有说明那一步失败，或登记已过期
            log.warn("[JT1078] 读不到对讲接收端点，无法让节点发送坐席音频: sessionId={}",
                    session.getSessionId());
        }
        return endpoint;
    }

    private VideoMediaServerResultDTO resolveMediaServer(AudioBroadcastSession session) {
        VideoMediaServerResultDTO mediaServer = videoMediaServerService
                .getVideoMediaServerResultDTO(session.getMediaIdentification());
        if (mediaServer == null) {
            log.warn("[JT1078] 对讲下发找不到流媒体节点: sessionId={}, mediaIdentification={}",
                    session.getSessionId(), session.getMediaIdentification());
        }
        return mediaServer;
    }
}
