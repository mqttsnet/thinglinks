package com.mqttsnet.thinglinks.video.manager.sip;

import com.mqttsnet.basic.cache.repository.CachePlusOps;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.thinglinks.video.dto.gb28181.cache.SipSubscribeCache;
import com.mqttsnet.thinglinks.video.dto.gb28181.cache.SipSubscribeOwnerContext;
import com.mqttsnet.thinglinks.video.gb28181.event.subscribe.SipSubscribe;
import com.mqttsnet.thinglinks.video.manager.sip.SipSubscribeManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.ArgumentCaptor;
import org.mockito.invocation.Invocation;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class SipSubscribeRegistrationIdentityTest {

    @AfterEach
    void clearContext() {
        ContextUtil.remove();
    }

    @Test
    void replacementSurvivesTheOldRegistrationCancellationAndTimeout() throws Exception {
        SipSubscribeManager manager = mock(SipSubscribeManager.class);
        SipSubscribe subscribe = new SipSubscribe(manager);
        install(81L, 8101L);
        CompletableFuture<SipSubscribe.EventResult<?>> oldFuture =
                subscribe.subscribe("replacement-call1", 30L);

        install(82L, 8201L);
        CompletableFuture<SipSubscribe.EventResult<?>> replacement =
                subscribe.subscribe("replacement-call1", 5_000L);
        assertTrue(oldFuture.isCancelled());
        assertTrue(subscribe.hasSubscribe("replacement-call1"));

        clearInvocations(manager);
        Thread.sleep(80L);
        assertTrue(subscribe.hasSubscribe("replacement-call1"));
        assertFalse(replacement.isDone());
        assertTrue(mockingDetails(manager).getInvocations().isEmpty(),
                "the old callback must not write or delete replacement Redis state");

        SipSubscribe.EventResult<Object> result = response("replacement-call");
        subscribe.complete("replacement-call1", result);
        assertSame(result, replacement.get(1, TimeUnit.SECONDS));
        Invocation terminal = onlyInvocation(manager, "writeResult");
        assertOwner(terminal.getArgument(0), 82L, 8201L);
    }

    @Test
    void concurrentTenantsKeepPendingAndResultBoundToTheirSendingOwner() throws Exception {
        SipSubscribeManager manager = mock(SipSubscribeManager.class);
        SipSubscribe subscribe = new SipSubscribe(manager);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            CompletableFuture<Void> first = CompletableFuture.runAsync(
                    () -> sendAndComplete(subscribe, start, 91L, 9101L, "tenant-a-call1"), executor);
            CompletableFuture<Void> second = CompletableFuture.runAsync(
                    () -> sendAndComplete(subscribe, start, 92L, 9201L, "tenant-b-call1"), executor);
            start.countDown();
            CompletableFuture.allOf(first, second).get(3, TimeUnit.SECONDS);

            assertInvocationOwner(manager, "writePending", "tenant-a-call1", 91L, 9101L);
            assertInvocationOwner(manager, "writeResult", "tenant-a-call1", 91L, 9101L);
            assertInvocationOwner(manager, "writePending", "tenant-b-call1", 92L, 9201L);
            assertInvocationOwner(manager, "writeResult", "tenant-b-call1", 92L, 9201L);
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void managerWritesExplicitOwnerToOneStableKeyWithoutReadingAmbientContext() {
        CachePlusOps cachePlusOps = mock(CachePlusOps.class);
        SipSubscribeManager manager = new SipSubscribeManager(cachePlusOps);
        SipSubscribeOwnerContext owner = new SipSubscribeOwnerContext(101L, 10101L);
        install(999L, 99901L);

        manager.writePending(owner, "manager-call1");
        WrittenCache pending = capture(cachePlusOps);
        assertEquals(101L, pending.cache().getTenantId());
        assertEquals(10101L, pending.cache().getCreatedOrgId());
        assertEquals("PENDING", pending.cache().getType());

        clearInvocations(cachePlusOps);
        ContextUtil.remove();
        manager.writeResult(owner, "manager-call1", "response", 200, "OK", "manager-call");
        WrittenCache result = capture(cachePlusOps);
        assertEquals(pending.key().getKey(), result.key().getKey());
        assertEquals(101L, result.cache().getTenantId());
        assertEquals(10101L, result.cache().getCreatedOrgId());
        assertEquals("response", result.cache().getType());
    }

    @Test
    void ownerAndSubscriptionInputsFailFastBeforeCreatingState() {
        assertThrows(IllegalArgumentException.class,
                () -> new SipSubscribeOwnerContext(null, 1L));

        SipSubscribe subscribe = new SipSubscribe(mock(SipSubscribeManager.class));
        install(1L, 10L);
        assertThrows(IllegalArgumentException.class, () -> subscribe.subscribe(" ", 100L));
        assertThrows(IllegalArgumentException.class, () -> subscribe.subscribe("valid-call1", 0L));
        assertTrue(subscribe.isEmpty());
    }

    private void sendAndComplete(SipSubscribe subscribe, CountDownLatch start,
                                 long tenantId, long organizationId, String key) {
        try {
            assertTrue(start.await(1, TimeUnit.SECONDS));
            install(tenantId, organizationId);
            CompletableFuture<SipSubscribe.EventResult<?>> future = subscribe.subscribe(key, 5_000L);
            ContextUtil.remove();
            SipSubscribe.EventResult<Object> result = response(key);
            subscribe.complete(key, result);
            assertSame(result, future.get(1, TimeUnit.SECONDS));
        } catch (Exception e) {
            throw new IllegalStateException("concurrent SIP test failed", e);
        } finally {
            ContextUtil.remove();
        }
    }

    private WrittenCache capture(CachePlusOps cachePlusOps) {
        ArgumentCaptor<CacheKey> key = ArgumentCaptor.forClass(CacheKey.class);
        ArgumentCaptor<Object> value = ArgumentCaptor.forClass(Object.class);
        verify(cachePlusOps).set(key.capture(), value.capture());
        return new WrittenCache(key.getValue(), (SipSubscribeCache) value.getValue());
    }

    private void assertInvocationOwner(Object mock, String methodName, String key,
                                       long tenantId, long organizationId) throws Exception {
        Invocation invocation = invocations(mock, methodName).stream()
                .filter(candidate -> key.equals(candidate.getArgument(1)))
                .findFirst()
                .orElseThrow();
        assertOwner(invocation.getArgument(0), tenantId, organizationId);
    }

    private Invocation onlyInvocation(Object mock, String methodName) {
        List<Invocation> invocations = invocations(mock, methodName);
        assertEquals(1, invocations.size());
        return invocations.getFirst();
    }

    private List<Invocation> invocations(Object mock, String methodName) {
        return mockingDetails(mock).getInvocations().stream()
                .filter(invocation -> invocation.getMethod().getName().equals(methodName))
                .map(invocation -> (Invocation) invocation)
                .toList();
    }

    private void assertOwner(Object owner, long tenantId, long organizationId) throws Exception {
        assertEquals(tenantId, owner.getClass().getMethod("tenantId").invoke(owner));
        assertEquals(organizationId, owner.getClass().getMethod("createdOrgId").invoke(owner));
    }

    private SipSubscribe.EventResult<Object> response(String callId) {
        SipSubscribe.EventResult<Object> result = new SipSubscribe.EventResult<>();
        result.type = SipSubscribe.EventResultType.response;
        result.statusCode = 200;
        result.msg = "OK";
        result.callId = callId;
        return result;
    }

    private void install(long tenantId, long organizationId) {
        ContextUtil.remove();
        ContextUtil.setTenantId(tenantId);
        ContextUtil.setCurrentCompanyId(organizationId);
        ContextUtil.setCurrentDeptId(organizationId);
    }

    private record WrittenCache(CacheKey key, SipSubscribeCache cache) {
    }
}
