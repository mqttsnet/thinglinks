package com.mqttsnet.thinglinks.video.startup;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.system.entity.tenant.DefTenant;
import com.mqttsnet.thinglinks.system.facade.DefTenantFacade;
import com.mqttsnet.thinglinks.video.media.common.MediaHeartbeatResult;
import com.mqttsnet.thinglinks.video.service.media.VideoMediaHeartbeatService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.MDC;
import org.slf4j.LoggerFactory;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ZlmStartupProbeRunnerTest {

    @AfterEach
    void tearDown() {
        ContextUtil.remove();
        MDC.clear();
    }

    @Test
    void runnerReturnsAfterSchedulingThenProbesEveryTenantWithScopedContext() throws Exception {
        DefTenantFacade tenantFacade = mock(DefTenantFacade.class);
        VideoMediaHeartbeatService heartbeatService = mock(VideoMediaHeartbeatService.class);
        AtomicReference<Runnable> scheduled = new AtomicReference<>();
        Executor capturingExecutor = scheduled::set;
        DefTenant first = tenant(11L);
        DefTenant second = tenant(22L);
        when(tenantFacade.findAllTenant()).thenAnswer(invocation -> {
            ContextUtil.set("lookup-context-mutation", "must-not-leak");
            MDC.put("lookup-mdc-mutation", "must-not-leak");
            return R.success(List.of(first, second));
        });
        doAnswer(invocation -> {
            Long tenantId = invocation.getArgument(0);
            assertEquals(tenantId, ContextUtil.getTenantId());
            assertNotNull(ContextUtil.getLogTraceId());
            if (tenantId == 11L) {
                return new MediaHeartbeatResult(2, 1, 1);
            }
            return new MediaHeartbeatResult(3, 3, 0);
        }).when(heartbeatService).zlmHeartbeat(org.mockito.ArgumentMatchers.anyLong());
        ContextUtil.setTenantId(99L);
        ContextUtil.setLogTraceId("original-trace");
        MDC.put("mdc-only", "original-mdc");
        Map<String, String> originalContext = new HashMap<>(ContextUtil.getLocalMap());
        Map<String, String> originalMdc = new HashMap<>(MDC.getCopyOfContextMap());
        ZlmStartupProbeRunner runner = new ZlmStartupProbeRunner(
                noRetryLoader(tenantFacade), heartbeatService, capturingExecutor);

        runner.run(null);

        verify(tenantFacade, never()).findAllTenant();
        Runnable task = scheduled.get();
        assertNotNull(task);
        Logger logger = (Logger) LoggerFactory.getLogger(ZlmStartupProbeRunner.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            assertDoesNotThrow(task::run);
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }
        verify(heartbeatService).zlmHeartbeat(11L);
        verify(heartbeatService).zlmHeartbeat(22L);
        String logs = appender.list.stream()
                .map(ILoggingEvent::getFormattedMessage)
                .reduce("", (left, right) -> left + "\n" + right);
        assertTrue(logs.contains("tenantId=11, processed=2, succeeded=1, failed=1"));
        assertTrue(logs.contains("tenantId=22, processed=3, succeeded=3, failed=0"));
        assertEquals(originalContext, new HashMap<>(ContextUtil.getLocalMap()));
        assertEquals(originalMdc, MDC.getCopyOfContextMap());
    }

    @Test
    void failedTenantLookupIsBestEffortAndDoesNotProbe() throws Exception {
        DefTenantFacade tenantFacade = mock(DefTenantFacade.class);
        VideoMediaHeartbeatService heartbeatService = mock(VideoMediaHeartbeatService.class);
        when(tenantFacade.findAllTenant()).thenReturn(R.timeout());
        ZlmStartupProbeRunner runner = new ZlmStartupProbeRunner(
                noRetryLoader(tenantFacade), heartbeatService, Runnable::run);

        assertDoesNotThrow(() -> runner.run(null));

        verify(heartbeatService, never()).zlmHeartbeat(org.mockito.ArgumentMatchers.anyLong());
    }

    @Test
    void unexpectedFirstTenantFailureDoesNotStarveSecondTenantAndRestoresCallerState()
            throws Exception {
        DefTenantFacade tenantFacade = mock(DefTenantFacade.class);
        VideoMediaHeartbeatService heartbeatService = mock(VideoMediaHeartbeatService.class);
        AtomicReference<Runnable> scheduled = new AtomicReference<>();
        when(tenantFacade.findAllTenant()).thenReturn(R.success(List.of(tenant(11L), tenant(22L))));
        doAnswer(invocation -> {
            Long tenantId = invocation.getArgument(0);
            assertEquals(tenantId, ContextUtil.getTenantId());
            if (tenantId == 11L) {
                MDC.put("failed-tenant-mutation", "must-not-leak");
                throw new IllegalStateException("synthetic first tenant failure");
            }
            return new MediaHeartbeatResult(1, 1, 0);
        }).when(heartbeatService).zlmHeartbeat(org.mockito.ArgumentMatchers.anyLong());
        ContextUtil.setTenantId(99L);
        ContextUtil.setLogTraceId("original-trace");
        MDC.put("caller-mdc", "original-mdc");
        Map<String, String> originalContext = new HashMap<>(ContextUtil.getLocalMap());
        Map<String, String> originalMdc = new HashMap<>(MDC.getCopyOfContextMap());
        ZlmStartupProbeRunner runner = new ZlmStartupProbeRunner(
                noRetryLoader(tenantFacade), heartbeatService, scheduled::set);

        runner.run(null);
        assertDoesNotThrow(scheduled.get()::run);

        verify(heartbeatService).zlmHeartbeat(11L);
        verify(heartbeatService).zlmHeartbeat(22L);
        assertEquals(originalContext, new HashMap<>(ContextUtil.getLocalMap()));
        assertEquals(originalMdc, MDC.getCopyOfContextMap());
    }

    @Test
    void rejectedBackgroundSubmissionNeverBlocksApplicationStartup() {
        ZlmStartupProbeRunner runner = new ZlmStartupProbeRunner(
                noRetryLoader(mock(DefTenantFacade.class)),
                mock(VideoMediaHeartbeatService.class),
                task -> {
                    throw new RejectedExecutionException("executor unavailable");
                });

        assertDoesNotThrow(() -> runner.run(null));
    }

    /** 重试语义由 TenantListLoaderTest 钉住；这里只验 runner 自身，所以不重试也不退避。 */
    private static TenantListLoader noRetryLoader(DefTenantFacade tenantFacade) {
        return new TenantListLoader(tenantFacade, 0, 0L, 1.0);
    }

    private DefTenant tenant(long id) {
        DefTenant tenant = new DefTenant();
        tenant.setId(id);
        return tenant;
    }
}
