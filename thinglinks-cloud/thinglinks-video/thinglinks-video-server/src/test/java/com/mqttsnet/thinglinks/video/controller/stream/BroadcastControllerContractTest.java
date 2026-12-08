package com.mqttsnet.thinglinks.video.controller.stream;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.video.service.stream.BroadcastService;
import com.mqttsnet.thinglinks.video.vo.result.stream.BroadcastStartResultVO;
import com.mqttsnet.thinglinks.video.vo.result.stream.BroadcastStatusResultVO;
import com.mqttsnet.thinglinks.video.vo.save.stream.BroadcastSaveVO;
import jakarta.validation.constraints.NotBlank;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.lang.annotation.Annotation;
import java.lang.reflect.Method;
import java.lang.reflect.Parameter;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class BroadcastControllerContractTest {

    @Test
    void endpointsExposeFrozenStructuredContract() throws Exception {
        Method start = BroadcastController.class.getMethod("start", BroadcastSaveVO.class);
        Method stop = BroadcastController.class.getMethod("stop",
                String.class, String.class, String.class);
        Method status = BroadcastController.class.getMethod("status", String.class);

        assertArrayEquals(new String[]{"/start"},
                start.getAnnotation(PostMapping.class).value());
        assertArrayEquals(new String[]{"/stop"},
                stop.getAnnotation(DeleteMapping.class).value());
        assertArrayEquals(new String[]{"/status"},
                status.getAnnotation(GetMapping.class).value());
        assertTrue(start.getGenericReturnType().getTypeName()
                .contains("BroadcastStartResultVO"));
        assertTrue(status.getGenericReturnType().getTypeName()
                .contains("BroadcastStatusResultVO"));
        assertTrue(stop.getGenericReturnType().getTypeName()
                .contains("java.lang.Boolean"));
        for (Parameter parameter : stop.getParameters()) {
            assertRequiredRequestParam(parameter);
        }
        assertRequiredRequestParam(status.getParameters()[0]);
    }

    @Test
    void controllerReturnsServicePayloadsAndPassesExactStopTuple() {
        BroadcastService service = mock(BroadcastService.class);
        BroadcastController controller = new BroadcastController(service);
        BroadcastStartResultVO startResult = BroadcastStartResultVO.builder()
                .sessionId("s-1")
                .build();
        BroadcastStatusResultVO statusResult = BroadcastStatusResultVO.builder()
                .sessionId("s-1")
                .status("Ready")
                .build();
        when(service.startBroadcast("device-1", "channel-1"))
                .thenReturn(startResult);
        when(service.getBroadcastStatus("s-1")).thenReturn(statusResult);
        when(service.stopBroadcast("s-1", "device-1", "channel-1"))
                .thenReturn(true);

        R<BroadcastStartResultVO> start = controller.start(
                BroadcastSaveVO.builder()
                        .deviceIdentification("device-1")
                        .channelIdentification("channel-1")
                        .build());
        R<BroadcastStatusResultVO> status = controller.status("s-1");
        R<Boolean> stop = controller.stop("s-1", "device-1", "channel-1");

        assertEquals(startResult, start.getData());
        assertEquals(statusResult, status.getData());
        assertEquals(Boolean.TRUE, stop.getData());
        verify(service).stopBroadcast("s-1", "device-1", "channel-1");
    }

    @Test
    void requestIdentifiersCannotInjectNewLogLines() {
        BroadcastService service = mock(BroadcastService.class);
        BroadcastController controller = new BroadcastController(service);
        String maliciousDevice = "device-1\r\nforged=true";
        String maliciousChannel = "channel-1\nforged=true";
        when(service.startBroadcast(maliciousDevice, maliciousChannel))
                .thenReturn(BroadcastStartResultVO.builder().sessionId("s-1").build());
        Logger logger = (Logger) LoggerFactory.getLogger(BroadcastController.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            controller.start(BroadcastSaveVO.builder()
                    .deviceIdentification(maliciousDevice)
                    .channelIdentification(maliciousChannel)
                    .build());
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }

        assertEquals(1, appender.list.size());
        String message = appender.list.get(0).getFormattedMessage();
        assertFalse(message.contains("\r"));
        assertFalse(message.contains("\n"));
    }

    private static void assertRequiredRequestParam(Parameter parameter) {
        RequestParam requestParam = parameter.getAnnotation(RequestParam.class);
        assertNotNull(requestParam);
        assertTrue(requestParam.required());
        assertNotNull(findAnnotation(parameter.getAnnotations(), NotBlank.class));
    }

    private static <T extends Annotation> T findAnnotation(Annotation[] annotations,
                                                            Class<T> type) {
        for (Annotation annotation : annotations) {
            if (type.isInstance(annotation)) {
                return type.cast(annotation);
            }
        }
        return null;
    }
}
