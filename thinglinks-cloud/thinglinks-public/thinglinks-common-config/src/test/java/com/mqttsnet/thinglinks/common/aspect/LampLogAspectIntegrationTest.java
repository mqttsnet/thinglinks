package com.mqttsnet.thinglinks.common.aspect;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.mqttsnet.thinglinks.common.config.CommonAutoConfiguration;
import com.mqttsnet.thinglinks.common.properties.SystemProperties;
import com.mqttsnet.thinglinks.common.service.fixture.OrdinaryLampService;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.reflect.MethodSignature;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.support.SimpleThreadScope;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class LampLogAspectIntegrationTest {

    @Test
    void aspectIsDisabledWhenRecordLampConfigurationIsMissingAndEnabledOnlyWhenTrue() {
        WebApplicationContextRunner runner = new WebApplicationContextRunner()
                .withInitializer(context -> context.getBeanFactory()
                        .registerScope("refresh", new SimpleThreadScope()))
                .withUserConfiguration(CommonAutoConfiguration.class);

        runner.run(context -> assertFalse(context.containsBean("getLampLogAspect")));
        runner.withPropertyValues("thinglinks.system.recordLamp=true")
                .run(context -> assertTrue(context.containsBean("getLampLogAspect")));
    }

    @Test
    void enabledAspectStillLogsOrdinaryNonSensitiveArgumentsAndResults() throws Throwable {
        SystemProperties properties = new SystemProperties();
        properties.setRecordLampArgs(true);
        properties.setRecordLampResult(true);
        LampLogAspect aspect = new LampLogAspect(properties);
        ProceedingJoinPoint joinPoint = mock(ProceedingJoinPoint.class);
        MethodSignature signature = mock(MethodSignature.class);
        when(joinPoint.getSignature()).thenReturn(signature);
        when(signature.getDeclaringType()).thenReturn(OrdinaryLampService.class);
        when(signature.getName()).thenReturn("echo");
        when(signature.getParameterTypes()).thenReturn(new Class<?>[]{String.class});
        when(joinPoint.getArgs()).thenReturn(new Object[]{"ordinary-value"});
        when(joinPoint.proceed()).thenReturn("echo:ordinary-value");
        Logger logger = (Logger) LoggerFactory.getLogger(BaseLogAspect.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            assertEquals("echo:ordinary-value", aspect.invoke(joinPoint));
            String logs = appender.list.stream()
                    .map(ILoggingEvent::getFormattedMessage)
                    .reduce("", (left, right) -> left + "\n" + right);
            assertTrue(logs.contains("args=") && logs.contains("ordinary-value"), logs);
            assertTrue(logs.contains("result=echo:ordinary-value"), logs);
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }
    }
}
