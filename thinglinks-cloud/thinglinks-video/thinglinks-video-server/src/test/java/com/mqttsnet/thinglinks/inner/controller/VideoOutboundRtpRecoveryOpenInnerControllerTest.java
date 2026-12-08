package com.mqttsnet.thinglinks.inner.controller;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.video.gb28181.service.cascade.OutboundRtpSessionService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;

import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(OutputCaptureExtension.class)
class VideoOutboundRtpRecoveryOpenInnerControllerTest {

    @AfterEach
    void clearContext() {
        ContextUtil.remove();
    }

    @Test
    void positiveTenantExposesFrozenPostContractAndReturnsAcceptedCount() throws Exception {
        ContextUtil.setTenantId(42L);
        OutboundRtpSessionService recovery = mock(OutboundRtpSessionService.class);
        when(recovery.recoverCurrentTenantSessions()).thenReturn(3);
        VideoOutboundRtpRecoveryOpenInnerController controller =
                new VideoOutboundRtpRecoveryOpenInnerController(recovery);

        R<Integer> result = controller.recoverCurrentTenantSessions();

        assertTrue(result.getIsSuccess());
        assertEquals(3, result.getData());
        verify(recovery).recoverCurrentTenantSessions();
        assertEquals("/inner/videoOutboundRtpRecovery",
                VideoOutboundRtpRecoveryOpenInnerController.class
                        .getAnnotation(RequestMapping.class).value()[0]);
        Method method = VideoOutboundRtpRecoveryOpenInnerController.class
                .getMethod("recoverCurrentTenantSessions");
        assertEquals("/recover", method.getAnnotation(PostMapping.class).value()[0]);
        assertEquals(0, method.getParameterCount());
    }

    @Test
    void zeroAcceptedSessionsIsStillSuccess() {
        ContextUtil.setTenantId(42L);
        OutboundRtpSessionService recovery = mock(OutboundRtpSessionService.class);
        when(recovery.recoverCurrentTenantSessions()).thenReturn(0);

        R<Integer> result = new VideoOutboundRtpRecoveryOpenInnerController(recovery)
                .recoverCurrentTenantSessions();

        assertTrue(result.getIsSuccess());
        assertEquals(0, result.getData());
    }

    @Test
    void missingTenantFailsClosedWithoutCallingRecovery() {
        OutboundRtpSessionService recovery = mock(OutboundRtpSessionService.class);

        R<Integer> result = new VideoOutboundRtpRecoveryOpenInnerController(recovery)
                .recoverCurrentTenantSessions();

        assertFalse(result.getIsSuccess());
        assertEquals("出站RTP会话恢复失败", result.getMsg());
        verify(recovery, never()).recoverCurrentTenantSessions();
    }

    @Test
    void recoveryFailureReturnsStableFailureAndSanitizesLogs(CapturedOutput output) {
        ContextUtil.setTenantId(42L);
        OutboundRtpSessionService recovery = mock(OutboundRtpSessionService.class);
        when(recovery.recoverCurrentTenantSessions()).thenThrow(
                new IllegalStateException("{\"authSecret\":\"controller-secret\"}"));

        R<Integer> result = new VideoOutboundRtpRecoveryOpenInnerController(recovery)
                .recoverCurrentTenantSessions();

        assertFalse(result.getIsSuccess());
        assertEquals("出站RTP会话恢复失败", result.getMsg());
        assertTrue(output.getAll().contains("\"authSecret\":\"***\""));
        assertFalse(output.getAll().contains("controller-secret"));
    }
}
