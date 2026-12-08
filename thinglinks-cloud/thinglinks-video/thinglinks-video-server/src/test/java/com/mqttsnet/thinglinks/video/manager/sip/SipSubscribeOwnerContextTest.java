package com.mqttsnet.thinglinks.video.manager.sip;

import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.thinglinks.common.cache.video.sip.SipSubscribeCacheKeyBuilder;
import com.mqttsnet.thinglinks.video.dto.gb28181.cache.SipSubscribeCache;
import com.mqttsnet.thinglinks.video.gb28181.event.subscribe.SipSubscribe;
import com.mqttsnet.thinglinks.video.manager.sip.SipSubscribeManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.invocation.Invocation;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;

@ExtendWith(MockitoExtension.class)
class SipSubscribeOwnerContextTest {

    private static final String OWNER_TYPE =
            "com.mqttsnet.thinglinks.video.dto.gb28181.cache.SipSubscribeOwnerContext";

    @AfterEach
    void clearContext() {
        ContextUtil.remove();
    }

    @Test
    void ownerSnapshotAndCacheContainOnlyExplicitTenantOrganizationIdentity() throws Exception {
        Class<?> owner = Class.forName(OWNER_TYPE);
        assertTrue(owner.isRecord());
        assertEquals(Set.of("tenantId", "createdOrgId"),
                java.util.Arrays.stream(owner.getRecordComponents())
                        .map(component -> component.getName()).collect(Collectors.toSet()));
        assertFalse(java.util.Arrays.stream(owner.getDeclaredFields())
                .filter(field -> !Modifier.isStatic(field.getModifiers()))
                .map(Field::getName)
                .anyMatch(name -> name.toLowerCase().contains("token")));
        assertNotNull(owner.getConstructor(Long.class, Long.class));
        assertNotNull(SipSubscribeCache.class.getDeclaredField("createdOrgId"));

        assertNotNull(SipSubscribeManager.class.getMethod("writePending", owner, String.class));
        assertNotNull(SipSubscribeManager.class.getMethod("writeResult", owner, String.class,
                String.class, int.class, String.class, String.class));
        assertNotNull(SipSubscribeManager.class.getMethod("delete", owner, String.class));
    }

    @Test
    void completeUsesTheSendingOwnerAfterAmbientContextChangesAndCompletesBeforeRedis()
            throws Exception {
        SipSubscribeManager manager = mock(SipSubscribeManager.class);
        SipSubscribe subscribe = new SipSubscribe(manager);
        install(41L, 4101L);
        CompletableFuture<SipSubscribe.EventResult<?>> future = subscribe.subscribe("call-a1", 5_000L);
        Invocation pending = onlyInvocation(manager, "writePending");
        assertOwner(pending.getArgument(0), 41L, 4101L);

        install(42L, 4201L);
        SipSubscribe.EventResult<Object> result = result();
        subscribe.complete("call-a1", result);

        assertTrue(future.isDone());
        assertFalse(subscribe.hasSubscribe("call-a1"));
        Invocation terminal = onlyInvocation(manager, "writeResult");
        assertOwner(terminal.getArgument(0), 41L, 4101L);
        assertEquals("call-a1", terminal.getArgument(1));
    }

    @Test
    void timeoutUsesCapturedOwnerOnTheContextlessDelayThread() throws Exception {
        SipSubscribeManager manager = mock(SipSubscribeManager.class);
        SipSubscribe subscribe = new SipSubscribe(manager);
        install(51L, 5101L);
        CompletableFuture<SipSubscribe.EventResult<?>> future = subscribe.subscribe("call-timeout1", 20L);
        ContextUtil.remove();

        assertThrows(CompletionException.class, () -> future.orTimeout(2, TimeUnit.SECONDS).join());
        Invocation terminal = awaitInvocation(manager, "writeResult", 2_000L);

        assertOwner(terminal.getArgument(0), 51L, 5101L);
        assertEquals("call-timeout1", terminal.getArgument(1));
        assertFalse(subscribe.hasSubscribe("call-timeout1"));
    }

    @Test
    void cancelDeletesOnlyTheCapturedOwnerAndMissingRegistrationDoesNotTouchRedis()
            throws Exception {
        SipSubscribeManager manager = mock(SipSubscribeManager.class);
        SipSubscribe subscribe = new SipSubscribe(manager);
        install(61L, 6101L);
        CompletableFuture<SipSubscribe.EventResult<?>> future = subscribe.subscribe("call-cancel1", 5_000L);
        install(62L, 6201L);

        subscribe.cancel("call-cancel1");

        assertTrue(future.isCancelled());
        Invocation delete = onlyInvocation(manager, "delete");
        assertOwner(delete.getArgument(0), 61L, 6101L);
        assertEquals("call-cancel1", delete.getArgument(1));

        clearInvocations(manager);
        subscribe.cancel("unknown-call");
        assertTrue(mockingDetails(manager).getInvocations().isEmpty());
    }

    @Test
    void explicitTenantKeyIsStableAcrossAmbientChangesAndSeparatesTenants() throws Exception {
        var build = SipSubscribeCacheKeyBuilder.class.getMethod("build", Long.class, String.class);
        install(99L, 9901L);
        CacheKey firstPending = (CacheKey) build.invoke(null, 71L, "same-call1");
        ContextUtil.remove();
        CacheKey firstResult = (CacheKey) build.invoke(null, 71L, "same-call1");
        CacheKey secondTenant = (CacheKey) build.invoke(null, 72L, "same-call1");

        assertEquals(firstPending.getKey(), firstResult.getKey());
        assertNotEquals(firstPending.getKey(), secondTenant.getKey());
        assertTrue(hasSegment(firstPending.getKey(), "71"));
        assertTrue(hasSegment(secondTenant.getKey(), "72"));
        assertThrows(Exception.class, () -> build.invoke(null, 0L, "same-call1"));
    }

    private SipSubscribe.EventResult<Object> result() {
        SipSubscribe.EventResult<Object> result = new SipSubscribe.EventResult<>();
        result.type = SipSubscribe.EventResultType.response;
        result.statusCode = 200;
        result.msg = "OK";
        result.callId = "call-a";
        return result;
    }

    private void install(long tenantId, long organizationId) {
        ContextUtil.remove();
        ContextUtil.setTenantId(tenantId);
        ContextUtil.setCurrentCompanyId(organizationId);
        ContextUtil.setCurrentDeptId(organizationId);
        ContextUtil.setToken("synthetic-caller-token");
    }

    private Invocation onlyInvocation(Object mock, String methodName) {
        List<Invocation> invocations = invocations(mock, methodName);
        assertEquals(1, invocations.size(), methodName + " invocation count");
        return invocations.get(0);
    }

    private Invocation awaitInvocation(Object mock, String methodName, long timeoutMillis)
            throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMillis;
        while (System.currentTimeMillis() < deadline) {
            List<Invocation> invocations = invocations(mock, methodName);
            if (!invocations.isEmpty()) {
                assertEquals(1, invocations.size());
                return invocations.get(0);
            }
            Thread.sleep(10L);
        }
        throw new AssertionError("timed out waiting for " + methodName);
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
        assertFalse(owner.toString().contains("synthetic-caller-token"));
    }

    private boolean hasSegment(String key, String expected) {
        return java.util.Arrays.asList(key.split(":")).contains(expected);
    }
}
