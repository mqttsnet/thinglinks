package com.mqttsnet.thinglinks.video.service.stream;

import com.mqttsnet.thinglinks.video.constants.VideoDeviceDefaults;
import com.mqttsnet.thinglinks.video.dto.media.VideoMediaServerResultDTO;
import com.mqttsnet.thinglinks.video.service.media.VideoMediaServerService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 点播的选节点必须走 {@link VideoMediaServerService#resolveForStreaming}，不能自己再写一份。
 *
 * <p>选节点的语义（auto 占位、默认节点优先、心跳最近、绑定节点挂了换一台）由
 * {@code MediaServerStreamingResolutionTest} 覆盖。这里只钉住"不要各写各的"——
 * 之前实时点播、回放、下载、JT1078 各有一份，回放和下载那两份漏了 auto 占位判断，
 * 新注册的设备一律不可用。
 */
@ExtendWith(MockitoExtension.class)
class PlayServiceMediaNodeSelectionTest {

    private VideoMediaServerService mediaServerService;
    private PlayService playService;

    @BeforeEach
    void setUp() {
        mediaServerService = mock(VideoMediaServerService.class);
        playService = new PlayService(null, null, mediaServerService,
                null, null, null, null, null, null, null, null, null, null, null);
    }

    private VideoMediaServerResultDTO invokeGetMediaServer(String mediaIdentification) {
        return (VideoMediaServerResultDTO) ReflectionTestUtils.invokeMethod(
                playService, "getMediaServer", mediaIdentification);
    }

    @Test
    void selectionIsDelegatedToTheSharedResolver() {
        VideoMediaServerResultDTO picked = new VideoMediaServerResultDTO()
                .setMediaIdentification("zlm-a@1")
                .setOnlineStatus(true);
        when(mediaServerService.resolveForStreaming(VideoDeviceDefaults.MEDIA_IDENTIFICATION_AUTO))
                .thenReturn(picked);

        assertEquals("zlm-a@1",
                invokeGetMediaServer(VideoDeviceDefaults.MEDIA_IDENTIFICATION_AUTO)
                        .getMediaIdentification());

        // 自己查表就说明又抄了一份判据出来
        verify(mediaServerService, never()).getVideoMediaServerResultDTOList(any());
        verify(mediaServerService, never()).getVideoMediaServerResultDTO(anyString());
    }

    @Test
    void explicitIdentificationGoesThroughTheSameResolver() {
        VideoMediaServerResultDTO bound = new VideoMediaServerResultDTO()
                .setMediaIdentification("zlm-b@1")
                .setOnlineStatus(true);
        when(mediaServerService.resolveForStreaming("zlm-b@1")).thenReturn(bound);

        assertEquals("zlm-b@1", invokeGetMediaServer("zlm-b@1").getMediaIdentification());
    }
}
