package com.mqttsnet.thinglinks.video.protocol;

import com.mqttsnet.thinglinks.video.dto.media.VideoMediaServerResultDTO;
import com.mqttsnet.thinglinks.video.dto.media.stream.StreamInfo;
import com.mqttsnet.thinglinks.video.service.stream.StreamInfoService;
import com.mqttsnet.thinglinks.video.jt1078.event.Jt1078StreamReadyEvent;
import com.mqttsnet.thinglinks.video.jt1078.event.listener.Jt1078StreamReadyEventListener;
import com.mqttsnet.thinglinks.video.jt1078.event.source.Jt1078StreamReadyEventSource;
import com.mqttsnet.thinglinks.video.service.media.VideoMediaServerService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 流就绪事件必须有监听方，否则取流地址永远回不来。
 * <p>
 * 这里钉住监听方的三条行为：把地址写进流信息缓存、会话类型按事件走（回放不能落到预览键上）、
 * 载荷缺 app/stream 时不写缓存——写进去只会得到一个指向不存在的流的地址。
 *
 * @author mqttsnet
 */
@ExtendWith(MockitoExtension.class)
class StreamReadyEventListenerTest {

    private static final String SIM = "13800138000";
    private static final String MEDIA_ID = "zlm-node-1";

    @Test
    void jt1078ListenerCachesTheStreamUnderTheSessionTypeCarriedByTheEvent() {
        StreamInfoService streamInfoService = mock(StreamInfoService.class);
        VideoMediaServerService mediaServers = mock(VideoMediaServerService.class);
        VideoMediaServerResultDTO node = new VideoMediaServerResultDTO();
        when(mediaServers.getVideoMediaServerResultDTO(MEDIA_ID)).thenReturn(node);
        when(streamInfoService.buildAndCacheStreamInfo(any(), anyString(), anyString(),
                anyString(), anyString(), anyString(), any())).thenReturn(new StreamInfo());

        new Jt1078StreamReadyEventListener(streamInfoService, mediaServers)
                .onStreamReady(new Jt1078StreamReadyEvent(Jt1078StreamReadyEventSource.builder()
                        .simNumber(SIM).channelNo(2).mediaIdentification(MEDIA_ID)
                        .app("rtp").stream("1078_2").sessionType("playback").build()));

        verify(streamInfoService).buildAndCacheStreamInfo(eq(node), eq(SIM), eq("2"),
                eq("playback"), eq("rtp"), eq("1078_2"), eq(null));
    }

    @Test
    void jt1078SessionTypeDefaultsToLivePreviewWhenTheAdapterOmitsIt() {
        assertEquals("play", Jt1078StreamReadyEventSource.builder().build().getSessionType());
    }

    @Test
    void jt1078ListenerSkipsCachingWhenThePayloadCarriesNoStreamIdentity() {
        StreamInfoService streamInfoService = mock(StreamInfoService.class);
        VideoMediaServerService mediaServers = mock(VideoMediaServerService.class);

        new Jt1078StreamReadyEventListener(streamInfoService, mediaServers)
                .onStreamReady(new Jt1078StreamReadyEvent(Jt1078StreamReadyEventSource.builder()
                        .simNumber(SIM).channelNo(2).mediaIdentification(MEDIA_ID).build()));

        verify(streamInfoService, never()).buildAndCacheStreamInfo(any(), anyString(), anyString(),
                anyString(), anyString(), anyString(), any());
    }

}
