package com.mqttsnet.thinglinks.video.gb28181.transmit.observer;

import com.mqttsnet.basic.context.ContextConstants;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.context.ContextAwareExecutor;
import com.mqttsnet.thinglinks.video.cache.TenantSipConfig;
import com.mqttsnet.thinglinks.video.cache.TenantSipConfigHolder;
import com.mqttsnet.thinglinks.video.gb28181.event.subscribe.SipSubscribe;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.MDC;

import javax.sip.RequestEvent;
import javax.sip.message.Request;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SIPProcessorObserverTenantContextTest {

    private static final String TEST_METHOD = "CONTEXT-BOUNDARY-TEST";

    @AfterEach
    void clearContext() {
        ContextUtil.remove();
        TenantSipConfigHolder.remove();
        MDC.clear();
    }

    @Test
    void requestBoundaryClearsStaleIdentityAndWorkerKeepsOnlyTheCapturedRequestContext() throws Exception {
        SIPProcessorObserver observer = new SIPProcessorObserver(mock(SipSubscribe.class), new com.mqttsnet.thinglinks.video.gb28181.session.SipDialogRegistry());
        ThreadPoolExecutor executor = (ThreadPoolExecutor) java.util.concurrent.Executors.newFixedThreadPool(1);
        ContextAwareExecutor contextExecutor = new ContextAwareExecutor(executor);
        CountDownLatch releaseWorker = new CountDownLatch(1);
        AtomicReference<CompletableFuture<List<Long>>> worker = new AtomicReference<>();
        ContextUtil.setTenantId(999L);
        ContextUtil.setCurrentCompanyId(777L);
        ContextUtil.setCurrentDeptId(666L);
        TenantSipConfigHolder.set(TenantSipConfig.builder().sipId("stale-sip-id").build());
        MDC.put("stale-mdc", "must-be-cleared");

        observer.addRequestProcessor(TEST_METHOD, event -> {
            assertNull(ContextUtil.getTenantId());
            assertNull(ContextUtil.getCurrentCompanyId());
            assertNull(ContextUtil.getCurrentDeptId());
            assertNull(TenantSipConfigHolder.get());
            assertNull(MDC.get("stale-mdc"));
            ContextUtil.setTenantId(42L);
            ContextUtil.setCurrentCompanyId(88L);
            ContextUtil.setCurrentDeptId(88L);
            TenantSipConfigHolder.set(TenantSipConfig.builder().sipId("request-sip-id").build());
            worker.set(contextExecutor.executeWithContext(() -> {
                try {
                    assertTrue(releaseWorker.await(3, TimeUnit.SECONDS));
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("worker interrupted", interrupted);
                }
                return List.of(ContextUtil.getTenantId(), ContextUtil.getCurrentCompanyId(),
                        ContextUtil.getCurrentDeptId());
            }, executor));
        });

        try {
            observer.processRequest(event(TEST_METHOD));

            assertSipIdentityCleared();
            releaseWorker.countDown();
            assertEquals(List.of(42L, 88L, 88L), worker.get().get(3, TimeUnit.SECONDS));
        } finally {
            releaseWorker.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void requestBoundaryClearsIdentityWhenProcessorThrows() {
        SIPProcessorObserver observer = new SIPProcessorObserver(mock(SipSubscribe.class), new com.mqttsnet.thinglinks.video.gb28181.session.SipDialogRegistry());
        observer.addRequestProcessor(TEST_METHOD, event -> {
            ContextUtil.setTenantId(42L);
            ContextUtil.setCurrentCompanyId(88L);
            ContextUtil.setCurrentDeptId(88L);
            TenantSipConfigHolder.set(TenantSipConfig.builder().sipId("request-sip-id").build());
            throw new IllegalStateException("synthetic processor failure");
        });

        assertThrows(IllegalStateException.class, () -> observer.processRequest(event(TEST_METHOD)));

        assertSipIdentityCleared();
    }

    private static RequestEvent event(String method) {
        Request request = mock(Request.class);
        when(request.getMethod()).thenReturn(method);
        RequestEvent event = mock(RequestEvent.class);
        when(event.getRequest()).thenReturn(request);
        return event;
    }

    private static void assertSipIdentityCleared() {
        assertNull(ContextUtil.getTenantId());
        assertNull(ContextUtil.getBasePoolNameHeader());
        assertNull(ContextUtil.getExtendPoolNameHeader());
        assertNull(ContextUtil.getCurrentCompanyId());
        assertNull(ContextUtil.getCurrentDeptId());
        assertNull(TenantSipConfigHolder.get());
        assertNull(MDC.get(ContextConstants.TENANT_ID_HEADER));
        assertNull(MDC.get(ContextConstants.CURRENT_COMPANY_ID_HEADER));
        assertNull(MDC.get(ContextConstants.CURRENT_DEPT_ID_HEADER));
    }
}
