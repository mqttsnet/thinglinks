package com.mqttsnet.thinglinks.iot.executor.service.jobhandler;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.system.entity.tenant.DefTenant;
import com.mqttsnet.thinglinks.system.service.tenant.DefTenantService;
import com.mqttsnet.thinglinks.video.facade.VideoJobHandlerFacade;
import com.xxl.job.core.context.XxlJobContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.MDC;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.when;

@ExtendWith({MockitoExtension.class, OutputCaptureExtension.class})
class VideoJobTest {

    @Mock
    private VideoJobHandlerFacade facade;
    @Mock
    private DefTenantService tenantService;

    private VideoJob job;

    @BeforeEach
    void setUp() {
        job = new VideoJob();
        ReflectionTestUtils.setField(job, "videoJobHandlerApi", facade);
        ReflectionTestUtils.setField(job, "defTenantService", tenantService);
    }

    @AfterEach
    void tearDown() {
        XxlJobContext.setXxlJobContext(null);
        ContextUtil.remove();
        MDC.clear();
    }

    @Test
    void facadeFailureDoesNotStarveLaterTenantAndMarksXxlJobFailed() {
        XxlJobContext context = jobContext();
        when(tenantService.findNormalTenant()).thenReturn(List.of(
                tenant(11L, "tenant-11"), tenant(22L, "tenant-22")));
        List<Long> invokedTenants = new ArrayList<>();
        when(facade.zlmMediaServerHeartbeat(anyLong())).thenAnswer(invocation -> {
            Long tenantId = invocation.getArgument(0);
            assertEquals(tenantId, ContextUtil.getTenantId());
            invokedTenants.add(tenantId);
            return tenantId == 11L ? R.fail("remote unavailable") : R.success();
        });

        job.zlmMediaServerHeartbeatJobHandler();

        assertEquals(List.of(11L, 22L), invokedTenants);
        assertEquals(XxlJobContext.HANDLE_CODE_FAIL, context.getHandleCode());
        assertNull(ContextUtil.getTenantId());
        assertNull(MDC.getCopyOfContextMap());
        verify(facade).zlmMediaServerHeartbeat(11L);
        verify(facade).zlmMediaServerHeartbeat(22L);
    }

    @Test
    void allSuccessfulTenantsMarkXxlJobSuccessfulAndClearContext() {
        XxlJobContext context = jobContext();
        when(tenantService.findNormalTenant()).thenReturn(List.of(tenant(11L, "tenant-11")));
        doReturn(R.success()).when(facade).zlmMediaServerHeartbeat(11L);

        job.zlmMediaServerHeartbeatJobHandler();

        assertEquals(XxlJobContext.HANDLE_CODE_SUCCESS, context.getHandleCode());
        assertNull(ContextUtil.getTenantId());
        assertNull(MDC.getCopyOfContextMap());
    }

    @Test
    void tenantExceptionIsSanitizedAndDoesNotStarveLaterTenant(CapturedOutput output) {
        XxlJobContext context = jobContext();
        when(tenantService.findNormalTenant()).thenReturn(List.of(
                tenant(11L, "tenant-11"), tenant(22L, "tenant-22")));
        when(facade.zlmMediaServerHeartbeat(anyLong()))
                .thenThrow(new IllegalStateException(
                        "Authorization: Bearer scheduler-secret "
                                + "rtsp://camera-user:camera-pass@198.51.100.7/live "
                                + "publishUrl=https://media.invalid/push?token=publish-secret"))
                .thenAnswer(invocation -> R.success());

        job.zlmMediaServerHeartbeatJobHandler();

        verify(facade).zlmMediaServerHeartbeat(11L);
        verify(facade).zlmMediaServerHeartbeat(22L);
        assertEquals(XxlJobContext.HANDLE_CODE_FAIL, context.getHandleCode());
        assertTrue(output.getAll().contains("type=IllegalStateException"));
        assertFalse(output.getAll().contains("Authorization"));
        assertFalse(output.getAll().contains("scheduler-secret"));
        assertFalse(output.getAll().contains("camera-user"));
        assertFalse(output.getAll().contains("camera-pass"));
        assertFalse(output.getAll().contains("publishUrl"));
        assertFalse(output.getAll().contains("publish-secret"));
    }

    private XxlJobContext jobContext() {
        XxlJobContext context = new XxlJobContext(1L, "", 0L, 0L, null, 0, 1);
        XxlJobContext.setXxlJobContext(context);
        return context;
    }

    private DefTenant tenant(Long id, String code) {
        DefTenant tenant = new DefTenant();
        tenant.setId(id);
        tenant.setCode(code);
        return tenant;
    }
}
