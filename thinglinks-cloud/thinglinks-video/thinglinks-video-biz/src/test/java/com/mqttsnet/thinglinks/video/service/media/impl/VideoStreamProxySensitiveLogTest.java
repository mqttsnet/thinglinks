package com.mqttsnet.thinglinks.video.service.media.impl;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.mqttsnet.thinglinks.video.dto.media.VideoMediaServerResultDTO;
import com.mqttsnet.thinglinks.video.service.anytenant.ZlmMediaServerOpenAnyTenantService;
import com.mqttsnet.thinglinks.video.service.media.VideoMediaServerService;
import com.mqttsnet.thinglinks.video.vo.result.media.VideoStreamProxyResultVO;
import com.mqttsnet.thinglinks.video.vo.save.media.VideoStreamProxySaveVO;
import com.mqttsnet.thinglinks.video.vo.update.media.VideoStreamProxyUpdateVO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class VideoStreamProxySensitiveLogTest {

    @Test
    void entryAndSuccessLogsNeverContainCredentialBearingUrlsOrDerivedStreamKeys() {
        String sourceToken = "source-url-token-must-not-log";
        String destinationToken = "destination-path-token-must-not-log";
        String streamKeyToken = "zlm-stream-key-must-not-log";
        VideoMediaServerService mediaServers = mock(VideoMediaServerService.class);
        ZlmMediaServerOpenAnyTenantService zlm = mock(ZlmMediaServerOpenAnyTenantService.class);
        VideoStreamProxyServiceImpl service = new VideoStreamProxyServiceImpl(mediaServers, zlm);
        Logger logger = (Logger) LoggerFactory.getLogger(VideoStreamProxyServiceImpl.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            VideoStreamProxySaveVO invalidSave = VideoStreamProxySaveVO.builder()
                    .url("rtsp://source.example/live?token=" + sourceToken)
                    .srcUrl("rtmp://source.example/live?token=" + sourceToken)
                    .dstUrl("rtsp://destination.example/live?token=" + destinationToken)
                    .build();
            assertThrows(RuntimeException.class, () -> service.saveStreamProxy(invalidSave));

            VideoStreamProxyUpdateVO invalidUpdate = VideoStreamProxyUpdateVO.builder()
                    .url("rtsp://source.example/live?token=" + sourceToken)
                    .srcUrl("rtmp://source.example/live?token=" + sourceToken)
                    .dstUrl("rtsp://destination.example/live?token=" + destinationToken)
                    .build();
            assertThrows(RuntimeException.class, () -> service.updateStreamProxy(invalidUpdate));

            VideoMediaServerResultDTO media = VideoMediaServerResultDTO.builder()
                    .mediaIdentification("media-main@41")
                    .streamHost("127.0.0.1")
                    .rtspPort(554)
                    .build();
            when(mediaServers.getVideoMediaServerResultDTO("media-main@41")).thenReturn(media);
            when(zlm.isStreamReady(any(), anyString(), anyString())).thenReturn(false);
            when(zlm.addStreamProxy(any(), anyString(), anyString(), anyString(),
                    anyBoolean(), anyBoolean(), anyString())).thenReturn(streamKeyToken);
            VideoStreamProxyResultVO request = VideoStreamProxyResultVO.builder()
                    .mediaIdentification("media-main@41")
                    .proxyType("default")
                    .appId("app-" + destinationToken)
                    .streamIdentification("stream")
                    .url("rtsp://source.example/live?token=" + sourceToken)
                    .enableAudio(true)
                    .enableMp4(false)
                    .rtpType("0")
                    .build();

            VideoStreamProxyResultVO result = service.addStreamProxyToZlm(request);
            assertTrue(result.getDstUrl().contains(destinationToken));
            assertTrue(result.getStreamKey().contains(streamKeyToken));

            String logs = appender.list.stream()
                    .map(ILoggingEvent::getFormattedMessage)
                    .reduce("", (left, right) -> left + "\n" + right);
            assertTrue(logs.contains("saveStreamProxy requested"), logs);
            assertTrue(logs.contains("updateStreamProxy requested"), logs);
            assertTrue(logs.contains("添加流成功"), logs);
            assertFalse(logs.contains(sourceToken), logs);
            assertFalse(logs.contains(destinationToken), logs);
            assertFalse(logs.contains(streamKeyToken), logs);
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }
    }
}
