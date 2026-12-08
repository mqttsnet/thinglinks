package com.mqttsnet.thinglinks.video.manager.platform;

import com.alibaba.fastjson2.JSON;
import com.mqttsnet.basic.cache.redis2.CacheResult;
import com.mqttsnet.basic.cache.repository.CachePlusOps;
import com.mqttsnet.basic.model.cache.CacheHashKey;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.thinglinks.video.manager.platform.impl.VideoPlatformManagerImpl;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.InOrder;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PlatformRegisterSplitStructureTest {

    private static final String OWNER =
            "com.mqttsnet.thinglinks.video.dto.gb28181.cache.PlatformRegisterOwnerCache";
    private static final String RUNTIME =
            "com.mqttsnet.thinglinks.video.dto.gb28181.cache.PlatformRegisterRuntimeCache";
    private static final String OWNER_BUILDER =
            "com.mqttsnet.thinglinks.common.cache.video.platform.PlatformRegisterOwnerCacheKeyBuilder";
    private static final String RUNTIME_BUILDER =
            "com.mqttsnet.thinglinks.common.cache.video.platform.PlatformRegisterRuntimeCacheKeyBuilder";

    @Test
    void ownerAndRuntimeDtosHaveExactFieldAllowlistsAndNeverSerializeCredentials()
            throws Exception {
        Class<?> owner = type(OWNER);
        Class<?> runtime = type(RUNTIME);
        assertEquals(Set.of("platformId", "tenantId", "createdOrgId", "serverGbId",
                        "serverGbDomain", "serverIp", "serverPort", "deviceGbId", "transport",
                        "sipIp", "sipPort", "expires", "registerExpires"), businessFields(owner));
        assertEquals(Set.of("platformId", "callId", "fromTag", "cseq", "authorizationRetried",
                        "state", "nextRetryAt", "requestedExpires", "registeredAt", "expiresAt",
                        "effectiveExpires", "remoteIp", "remotePort"), businessFields(runtime));
        assertEquals(Set.of("PENDING", "REGISTERED", "RETRY_WAIT"), enumConstants(runtime, "RegistrationState"));

        String knownSecret = "platform-register-known-secret";
        Object ownerValue = value(owner, Map.of("platformId", 71L, "serverGbId", "server", "username", knownSecret));
        Object runtimeValue = value(runtime, Map.of("platformId", 71L, "callId", "call", "password", knownSecret));
        assertFalse(JSON.toJSONString(ownerValue).contains(knownSecret));
        assertFalse(JSON.toJSONString(runtimeValue).contains(knownSecret));
    }

    @Test
    void ownerAndRuntimeKeysAreDistinctGlobalAndHaveTheirRequiredTtls() throws Exception {
        Object ownerBuilder = type(OWNER_BUILDER).getConstructor().newInstance();
        Object runtimeBuilder = type(RUNTIME_BUILDER).getConstructor().newInstance();
        assertNull(invoke(ownerBuilder, "getTenant"));
        assertNull(invoke(runtimeBuilder, "getTenant"));
        assertEquals("def_platform_register_owner", invoke(ownerBuilder, "getTable"));
        assertEquals("def_platform_register_runtime", invoke(runtimeBuilder, "getTable"));
        assertNull(invoke(ownerBuilder, "getExpire"));
        assertEquals(Duration.ofMinutes(10), invoke(runtimeBuilder, "getExpire"));
        assertNotEquals(invokeStatic(type(OWNER_BUILDER), "buildKey"),
                invokeStatic(type(RUNTIME_BUILDER), "buildKey"));
        CacheHashKey ownerField = (CacheHashKey) invokeStatic(type(OWNER_BUILDER), "buildHash", 71L);
        CacheHashKey runtimeField = (CacheHashKey) invokeStatic(type(RUNTIME_BUILDER), "buildHash", 71L);
        assertEquals("71", ownerField.getField());
        assertEquals("71", runtimeField.getField());
    }

    @Test
    void ownerWriteHsetsThenPersistsWhileRuntimeWriteNeverPersists() throws Exception {
        CachePlusOps ops = mock(CachePlusOps.class);
        VideoPlatformManagerImpl manager = new VideoPlatformManagerImpl(ops);
        Class<?> owner = type(OWNER);
        Class<?> runtime = type(RUNTIME);
        Object ownerValue = value(owner, Map.of("platformId", 71L, "tenantId", 41L, "createdOrgId", 4101L));
        Object runtimeValue = value(runtime, Map.of("platformId", 71L, "callId", "call"));

        invoke(manager, "putRegisterOwnerCache", 71L, ownerValue);
        InOrder ownerWriteOrder = inOrder(ops);
        ownerWriteOrder.verify(ops).hSet(any(CacheHashKey.class), eq(ownerValue), any(boolean[].class));
        ownerWriteOrder.verify(ops).persist(any(CacheKey.class));
        invoke(manager, "putRegisterRuntimeCache", 71L, runtimeValue);
        verify(ops).hSet(any(CacheHashKey.class), eq(runtimeValue), any(boolean[].class));
        verify(ops, never()).persist((CacheKey) invokeStatic(type(RUNTIME_BUILDER), "buildKey"));
    }

    @Test
    void ownerAndRuntimeRedisTransportFailuresPropagateInsteadOfReturningEmptySuccess() throws Exception {
        CachePlusOps ops = mock(CachePlusOps.class);
        VideoPlatformManagerImpl manager = new VideoPlatformManagerImpl(ops);
        Object ownerValue = value(type(OWNER), Map.of("platformId", 71L));
        Object runtimeValue = value(type(RUNTIME), Map.of("platformId", 71L));
        IllegalStateException hsetFailure = new IllegalStateException("synthetic hSet transport failure");
        doThrow(hsetFailure).when(ops).hSet(any(CacheHashKey.class), any(), any(boolean[].class));
        assertSame(hsetFailure, thrown(() -> invoke(manager, "putRegisterOwnerCache", 71L, ownerValue)));
        assertSame(hsetFailure, thrown(() -> invoke(manager, "putRegisterRuntimeCache", 71L, runtimeValue)));

        CachePlusOps persistOps = mock(CachePlusOps.class);
        VideoPlatformManagerImpl persistManager = new VideoPlatformManagerImpl(persistOps);
        IllegalStateException persistFailure = new IllegalStateException("synthetic persist transport failure");
        doThrow(persistFailure).when(persistOps).persist(any(CacheKey.class));
        assertSame(persistFailure,
                thrown(() -> invoke(persistManager, "putRegisterOwnerCache", 71L, ownerValue)));

        CachePlusOps deleteOps = mock(CachePlusOps.class);
        VideoPlatformManagerImpl deleteManager = new VideoPlatformManagerImpl(deleteOps);
        IllegalStateException deleteFailure = new IllegalStateException("synthetic hDel transport failure");
        doThrow(deleteFailure).when(deleteOps).hDel(any(CacheHashKey.class));
        assertSame(deleteFailure, thrown(() -> invoke(deleteManager, "removeRegisterOwnerCache", 71L)));
        assertSame(deleteFailure, thrown(() -> invoke(deleteManager, "removeRegisterRuntimeCache", 71L)));

        CachePlusOps listOps = mock(CachePlusOps.class);
        VideoPlatformManagerImpl listManager = new VideoPlatformManagerImpl(listOps);
        IllegalStateException listFailure = new IllegalStateException("synthetic hGetAll transport failure");
        doThrow(listFailure).when(listOps).hGetAll(any(CacheKey.class));
        assertSame(listFailure, thrown(() -> invoke(listManager, "listAllRegisterOwners")));
        assertSame(listFailure, thrown(() -> invoke(listManager, "listAllRegisterRuntimes")));

        CachePlusOps ttlOps = mock(CachePlusOps.class);
        VideoPlatformManagerImpl ttlManager = new VideoPlatformManagerImpl(ttlOps);
        IllegalStateException ttlFailure = new IllegalStateException("synthetic expire transport failure");
        doThrow(ttlFailure).when(ttlOps).expire(any(CacheKey.class));
        assertSame(ttlFailure, thrown(() -> invoke(ttlManager, "touchRegisterRuntimeTtl")));
    }

    @Test
    @SuppressWarnings("unchecked")
    void malformedHashFieldDoesNotHideTheLaterLegalOwnerOrRuntimeField() throws Exception {
        CachePlusOps ops = mock(CachePlusOps.class);
        VideoPlatformManagerImpl manager = new VideoPlatformManagerImpl(ops);
        Object owner = value(type(OWNER), Map.of("platformId", 71L, "tenantId", 41L, "createdOrgId", 4101L));
        Object runtime = value(type(RUNTIME), Map.of("platformId", 71L, "callId", "call-71"));
        CacheResult<Object> malformed = mock(CacheResult.class);
        CacheResult<Object> legalOwner = mock(CacheResult.class);
        CacheResult<Object> legalRuntime = mock(CacheResult.class);
        when(malformed.getRawValue()).thenReturn(new Object());
        when(legalOwner.getRawValue()).thenReturn(owner);
        when(legalRuntime.getRawValue()).thenReturn(runtime);
        when(ops.hGetAll(any(CacheKey.class))).thenReturn(
                Map.of("bad", malformed, "71", legalOwner),
                Map.of("bad", malformed, "71", legalRuntime));

        List<Object> owners = (List<Object>) invoke(manager, "listAllRegisterOwners");
        List<Object> runtimes = (List<Object>) invoke(manager, "listAllRegisterRuntimes");

        assertEquals(List.of(owner), owners);
        assertEquals(List.of(runtime), runtimes);
    }

    @Test
    @SuppressWarnings("unchecked")
    void hashFieldAndValuePlatformIdentityMustMatchOnWriteGetAndList() throws Exception {
        Object owner72 = value(type(OWNER), Map.of(
                "platformId", 72L, "tenantId", 41L, "createdOrgId", 4101L));
        Object runtime72 = value(type(RUNTIME), Map.of("platformId", 72L, "callId", "call-72"));

        CachePlusOps writeOps = mock(CachePlusOps.class);
        VideoPlatformManagerImpl writeManager = new VideoPlatformManagerImpl(writeOps);
        assertThrows(IllegalArgumentException.class,
                () -> invoke(writeManager, "putRegisterOwnerCache", 71L, owner72));
        assertThrows(IllegalArgumentException.class,
                () -> invoke(writeManager, "putRegisterRuntimeCache", 71L, runtime72));
        verify(writeOps, never()).hSet(any(CacheHashKey.class), any(), any(boolean[].class));

        CacheResult<Object> mismatch = mock(CacheResult.class);
        when(mismatch.getRawValue()).thenReturn(owner72);
        CachePlusOps getOps = mock(CachePlusOps.class);
        when(getOps.hGet(any(CacheHashKey.class))).thenReturn(mismatch);
        Optional<Object> read = (Optional<Object>) invoke(
                new VideoPlatformManagerImpl(getOps), "getRegisterOwnerCache", 71L);
        assertTrue(read.isEmpty());

        CacheResult<Object> mismatchRuntime = mock(CacheResult.class);
        when(mismatchRuntime.getRawValue()).thenReturn(runtime72);
        CachePlusOps listOps = mock(CachePlusOps.class);
        Map<Object, CacheResult<Object>> ownerEntries = new LinkedHashMap<>();
        ownerEntries.put("71", mismatch);
        ownerEntries.put(72L, mismatch);
        Map<Object, CacheResult<Object>> runtimeEntries = new LinkedHashMap<>();
        runtimeEntries.put("71", mismatchRuntime);
        runtimeEntries.put("72", mismatchRuntime);
        when(listOps.hGetAll(any(CacheKey.class))).thenReturn(ownerEntries, runtimeEntries);
        VideoPlatformManagerImpl listManager = new VideoPlatformManagerImpl(listOps);

        assertEquals(List.of(owner72), invoke(listManager, "listAllRegisterOwners"));
        assertEquals(List.of(runtime72), invoke(listManager, "listAllRegisterRuntimes"));
    }

    private Class<?> type(String name) throws ClassNotFoundException {
        return Class.forName(name);
    }

    private Set<String> businessFields(Class<?> type) {
        return java.util.Arrays.stream(type.getDeclaredFields())
                .filter(field -> !Modifier.isStatic(field.getModifiers()))
                .map(Field::getName)
                .collect(Collectors.toSet());
    }

    private Set<String> enumConstants(Class<?> type, String nestedName) {
        return java.util.Arrays.stream(type.getDeclaredClasses())
                .filter(candidate -> candidate.getSimpleName().equals(nestedName))
                .findFirst()
                .map(candidate -> java.util.Arrays.stream(candidate.getEnumConstants())
                        .map(Object::toString).collect(Collectors.toSet()))
                .orElseThrow();
    }

    private Object value(Class<?> type, Map<String, Object> values) throws Exception {
        Object value = type.getConstructor().newInstance();
        for (Map.Entry<String, Object> entry : values.entrySet()) {
            Method setter = java.util.Arrays.stream(type.getMethods())
                    .filter(method -> method.getName().equals("set" + capitalize(entry.getKey()))
                            && method.getParameterCount() == 1)
                    .findFirst().orElse(null);
            if (setter != null) {
                setter.invoke(value, entry.getValue());
            }
        }
        return value;
    }

    private Object invoke(Object target, String name, Object... args) throws Exception {
        Method method = java.util.Arrays.stream(target.getClass().getMethods())
                .filter(candidate -> candidate.getName().equals(name)
                        && candidate.getParameterCount() == args.length)
                .findFirst().orElseThrow();
        try {
            return method.invoke(target, args);
        } catch (InvocationTargetException wrapped) {
            throw rethrow(wrapped.getCause());
        }
    }

    private Object invokeStatic(Class<?> type, String name, Object... args) throws Exception {
        Method method = java.util.Arrays.stream(type.getMethods())
                .filter(candidate -> Modifier.isStatic(candidate.getModifiers())
                        && candidate.getName().equals(name)
                        && candidate.getParameterCount() == args.length)
                .findFirst().orElseThrow();
        return method.invoke(null, args);
    }

    private RuntimeException thrown(ThrowingRunnable action) {
        return assertThrows(RuntimeException.class, action::run);
    }

    private RuntimeException rethrow(Throwable cause) {
        if (cause instanceof RuntimeException runtime) {
            return runtime;
        }
        return new RuntimeException(cause);
    }

    private String capitalize(String value) {
        return Character.toUpperCase(value.charAt(0)) + value.substring(1);
    }

    @FunctionalInterface
    private interface ThrowingRunnable {
        void run() throws Exception;
    }
}
