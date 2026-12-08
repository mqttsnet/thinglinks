package com.mqttsnet.thinglinks.video.service.support;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.mqttsnet.thinglinks.common.aspect.BaseLogAspect;
import com.mqttsnet.thinglinks.common.aspect.LampLogAspect;
import com.mqttsnet.thinglinks.common.properties.SystemProperties;
import com.mqttsnet.thinglinks.video.dto.media.VideoMediaServerResultDTO;
import com.mqttsnet.thinglinks.video.service.anytenant.ZlmMediaServerOpenAnyTenantService;
import com.mqttsnet.thinglinks.video.service.anytenant.impl.ZlmMediaServerOpenAnyTenantServiceImpl;
import com.mqttsnet.thinglinks.video.service.media.MediaNodeServerService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;
import org.springframework.aop.framework.Advised;
import org.springframework.aop.support.AopUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class LampVideoSensitiveProxyIntegrationTest {

    @Test
    void jdkAndCglibProxiesSuppressSecretUrlResultAndExceptionText() {
        String secret = "zlm-secret-must-not-log";
        String sourceToken = "source-url-token-must-not-log";
        String resultToken = "result-url-token-must-not-log";
        String exceptionToken = "exception-token-must-not-log";
        String wrapperExceptionToken = "wrapper-exception-token-must-not-log";
        LampLogAspect aspect = aspectWithArgumentsAndResultsEnabled();
        Logger baseLogger = (Logger) LoggerFactory.getLogger(BaseLogAspect.class);
        Logger aspectLogger = (Logger) LoggerFactory.getLogger(LampLogAspect.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        baseLogger.addAppender(appender);
        aspectLogger.addAppender(appender);
        try {
            MediaNodeServerService mediaNode = mock(MediaNodeServerService.class);
            ZlmMediaServerOpenAnyTenantService interfaceTarget =
                    new ZlmMediaServerOpenAnyTenantServiceImpl(mediaNode);
            VideoMediaServerResultDTO result = VideoMediaServerResultDTO.builder()
                    .mediaIdentification("zlm-main@41")
                    .secret(secret)
                    .build();
            when(mediaNode.checkMediaServerConfig("127.0.0.1", 80, secret))
                    .thenReturn(result);
            AspectJProxyFactory jdkFactory = new AspectJProxyFactory(interfaceTarget);
            jdkFactory.setInterfaces(ZlmMediaServerOpenAnyTenantService.class);
            jdkFactory.setProxyTargetClass(false);
            jdkFactory.addAspect(aspect);
            ZlmMediaServerOpenAnyTenantService jdkProxy = jdkFactory.getProxy();
            assertTrue(AopUtils.isJdkDynamicProxy(jdkProxy));
            assertTrue(((Advised) jdkProxy).getAdvisors().length > 1,
                    java.util.Arrays.toString(((Advised) jdkProxy).getAdvisors()));
            assertEquals(result, jdkProxy.checkMediaServerConfig("127.0.0.1", 80, secret));

            ZlmMediaServerOpenAnyTenantServiceImpl concreteTarget =
                    new ZlmMediaServerOpenAnyTenantServiceImpl(mediaNode);
            when(mediaNode.addStreamProxy(any(), anyString(), anyString(), anyString(),
                    anyBoolean(), anyBoolean(), anyString()))
                    .thenReturn("rtsp://result.example/live?token=" + resultToken);
            when(mediaNode.checkMediaServerConfig("127.0.0.2", 81, secret))
                    .thenThrow(new IllegalStateException("token=" + exceptionToken));
            when(mediaNode.getFfmpegCmd(result))
                    .thenThrow(new IllegalStateException("urlToken=" + wrapperExceptionToken));
            AspectJProxyFactory cglibFactory = new AspectJProxyFactory(concreteTarget);
            cglibFactory.setProxyTargetClass(true);
            cglibFactory.addAspect(aspect);
            ZlmMediaServerOpenAnyTenantService cglibProxy = cglibFactory.getProxy();
            assertTrue(AopUtils.isCglibProxy(cglibProxy));
            assertTrue(cglibProxy.addStreamProxy(result, "app", "stream",
                    "rtsp://source.example/live?token=" + sourceToken,
                    true, false, "0").contains(resultToken));
            assertThrows(IllegalStateException.class,
                    () -> cglibProxy.checkMediaServerConfig("127.0.0.2", 81, secret));
            assertNull(cglibProxy.getFfmpegCmd(result));

            String logs = appender.list.stream()
                    .map(ILoggingEvent::getFormattedMessage)
                    .reduce("", (left, right) -> left + "\n" + right);
            assertFalse(logs.contains(secret), logs);
            assertFalse(logs.contains(sourceToken), logs);
            assertFalse(logs.contains(resultToken), logs);
            assertFalse(logs.contains(exceptionToken), logs);
            assertFalse(logs.contains(wrapperExceptionToken), logs);
            assertTrue(logs.contains("ZlmMediaServerOpenAnyTenantService"), logs);
        } finally {
            baseLogger.detachAppender(appender);
            aspectLogger.detachAppender(appender);
            appender.stop();
        }
    }

    private static LampLogAspect aspectWithArgumentsAndResultsEnabled() {
        SystemProperties properties = new SystemProperties();
        properties.setRecordLampArgs(true);
        properties.setRecordLampResult(true);
        return new LampLogAspect(properties);
    }
}
