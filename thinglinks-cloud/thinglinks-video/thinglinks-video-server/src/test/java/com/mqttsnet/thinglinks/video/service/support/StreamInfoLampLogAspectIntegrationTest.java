package com.mqttsnet.thinglinks.video.service.support;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.mqttsnet.thinglinks.common.aspect.BaseLogAspect;
import com.mqttsnet.thinglinks.common.aspect.LampLogAspect;
import com.mqttsnet.thinglinks.common.properties.SystemProperties;
import com.mqttsnet.thinglinks.video.dto.media.VideoMediaServerResultDTO;
import com.mqttsnet.thinglinks.video.dto.media.stream.StreamInfo;
import com.mqttsnet.thinglinks.video.gb28181.device.DeviceAdapterFactory;
import com.mqttsnet.thinglinks.video.gb28181.session.SsrcNegotiationService;
import com.mqttsnet.thinglinks.video.service.stream.StreamInfoService;
import com.mqttsnet.thinglinks.video.manager.stream.StreamInfoManager;
import com.mqttsnet.thinglinks.video.media.common.MediaNodeServiceFactory;
import com.mqttsnet.thinglinks.video.protocol.VendorProtocolAdapterFactory;
import com.mqttsnet.thinglinks.video.service.media.VideoMediaServerService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;
import org.springframework.aop.support.AopUtils;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

@ExtendWith(MockitoExtension.class)
class StreamInfoLampLogAspectIntegrationTest {

    @Test
    void unrelatedGbSessionServicesAreNotCapturedByTheStreamInfoPointcut() {
        SystemProperties properties = new SystemProperties();
        properties.setRecordLampArgs(true);
        properties.setRecordLampResult(true);
        LampLogAspect aspect = new LampLogAspect(properties);
        SsrcNegotiationService target = new SsrcNegotiationService(
                mock(DeviceAdapterFactory.class),
                mock(VendorProtocolAdapterFactory.class),
                mock(MediaNodeServiceFactory.class));
        AspectJProxyFactory factory = new AspectJProxyFactory(target);
        factory.setProxyTargetClass(true);
        factory.addAspect(aspect);
        SsrcNegotiationService proxy = factory.getProxy();

        Logger logger = (Logger) LoggerFactory.getLogger(BaseLogAspect.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            proxy.parse(null, null);
            String logs = appender.list.stream()
                    .map(ILoggingEvent::getFormattedMessage)
                    .reduce("", (left, right) -> left + "\n" + right);
            assertFalse(logs.contains("SsrcNegotiationService"), logs);
            assertFalse(logs.contains("args="), logs);
            assertFalse(logs.contains("result="), logs);
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }
    }

    @Test
    void cglibProxySuppressesFutureCredentialParametersAndTokenBearingUrlResults() {
        String publishToken = "stream-publish-token-must-not-log";
        SystemProperties properties = new SystemProperties();
        properties.setRecordLampArgs(true);
        properties.setRecordLampResult(true);
        LampLogAspect aspect = new LampLogAspect(properties);
        StreamInfoService target = new StreamInfoService(
                mock(StreamInfoManager.class), mock(VideoMediaServerService.class));
        AspectJProxyFactory factory = new AspectJProxyFactory(target);
        factory.setProxyTargetClass(true);
        factory.addAspect(aspect);
        StreamInfoService proxy = factory.getProxy();
        assertTrue(AopUtils.isCglibProxy(proxy));

        Logger logger = (Logger) LoggerFactory.getLogger(BaseLogAspect.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            VideoMediaServerResultDTO media = VideoMediaServerResultDTO.builder()
                    .mediaIdentification("zlm-main@41")
                    .streamHost("127.0.0.1")
                    .httpPort(80)
                    .build();
            StreamInfo result = proxy.buildStreamInfo(media, "device", "channel",
                    "talk", "stream", "publishToken=" + publishToken);
            assertTrue(result.getRtc().getUrl().contains(publishToken));

            String logs = appender.list.stream()
                    .map(ILoggingEvent::getFormattedMessage)
                    .reduce("", (left, right) -> left + "\n" + right);
            assertTrue(logs.contains("StreamInfoService"), logs);
            assertFalse(logs.contains(publishToken), logs);
            assertFalse(logs.contains("result="), logs);
            assertFalse(logs.contains("args="), logs);
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }
    }
}
