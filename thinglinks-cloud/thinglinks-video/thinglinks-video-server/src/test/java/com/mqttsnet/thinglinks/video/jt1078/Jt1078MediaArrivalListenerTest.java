package com.mqttsnet.thinglinks.video.jt1078;

import com.mqttsnet.thinglinks.video.dto.media.VideoMediaServerResultDTO;
import com.mqttsnet.thinglinks.video.jt1078.event.listener.Jt1078MediaArrivalListener;
import com.mqttsnet.thinglinks.video.jt1078.event.publisher.Jt1078EventPublisher;
import com.mqttsnet.thinglinks.video.jt1078.event.source.Jt1078StreamReadyEventSource;
import com.mqttsnet.thinglinks.video.jt1078.media.Jt1078StreamSession;
import com.mqttsnet.thinglinks.video.jt1078.media.Jt1078StreamSessionRegistry;
import com.mqttsnet.thinglinks.video.media.server.event.media.MediaArrivalEvent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * Description:
 * 「流媒体节点收到流」到「JT1078 取流地址可用」的这一环。
 *
 * <p>这一环一度根本没接上：监听器和等待方都在，中间没人发事件。表现是终端推流正常、
 * 转封装正常、节点也确实出流了，点播接口却只等到超时并报「设备未推流」。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-09
 */
@ExtendWith(MockitoExtension.class)
class Jt1078MediaArrivalListenerTest {

    private static final String SIM = "13800138000";
    private static final String STREAM_ID = "0000008627";

    private final Jt1078StreamSessionRegistry registry = new Jt1078StreamSessionRegistry();
    private final Jt1078EventPublisher publisher = mock(Jt1078EventPublisher.class);
    private final Jt1078MediaArrivalListener listener =
            new Jt1078MediaArrivalListener(registry, publisher);

    @Test
    void streamArrivalResolvesBackToTheTerminalAndChannel() {
        registry.register(session("play"));

        listener.onMediaArrival(event("rtp", STREAM_ID, "zlm-a@1"));

        ArgumentCaptor<Jt1078StreamReadyEventSource> captor =
                ArgumentCaptor.forClass(Jt1078StreamReadyEventSource.class);
        verify(publisher).publishStreamReadyEvent(captor.capture());
        Jt1078StreamReadyEventSource source = captor.getValue();
        assertEquals(SIM, source.getSimNumber());
        assertEquals(1, source.getChannelNo());
        assertEquals("rtp", source.getApp());
        assertEquals(STREAM_ID, source.getStream());
        assertEquals("zlm-a@1", source.getMediaIdentification());
        assertEquals("play", source.getSessionType());
    }

    @Test
    void playbackSessionKeepsItsOwnSessionType() {
        // 回放与实时的取流地址存在不同的键上，会话类型带错等待方就一直取不到
        registry.register(session("playback"));

        listener.onMediaArrival(event("rtp", STREAM_ID, "zlm-a@1"));

        ArgumentCaptor<Jt1078StreamReadyEventSource> captor =
                ArgumentCaptor.forClass(Jt1078StreamReadyEventSource.class);
        verify(publisher).publishStreamReadyEvent(captor.capture());
        assertEquals("playback", captor.getValue().getSessionType());
    }

    @Test
    void gb28181PushOnTheSameAppIsLeftAlone() {
        // 国标推流也在 rtp 这个 app 下，认不出来就会把别人的流当成 1078 的往下发
        registry.register(session("play"));

        listener.onMediaArrival(event("rtp", "34020000001320000001", "zlm-a@1"));

        verify(publisher, never()).publishStreamReadyEvent(any());
    }

    @Test
    void proxyAppIsNotJt1078() {
        registry.register(session("play"));

        listener.onMediaArrival(event("proxy", STREAM_ID, "zlm-a@1"));

        verify(publisher, never()).publishStreamReadyEvent(any());
    }

    private Jt1078StreamSession session(String sessionType) {
        return new Jt1078StreamSession(SIM, 1, "127.0.0.1", 30050, 0x2345, STREAM_ID, sessionType);
    }

    private MediaArrivalEvent event(String app, String stream, String mediaIdentification) {
        MediaArrivalEvent event = new MediaArrivalEvent(this);
        event.setApp(app);
        event.setStream(stream);
        VideoMediaServerResultDTO mediaServer = new VideoMediaServerResultDTO();
        mediaServer.setMediaIdentification(mediaIdentification);
        event.setMediaServer(mediaServer);
        return event;
    }
}
