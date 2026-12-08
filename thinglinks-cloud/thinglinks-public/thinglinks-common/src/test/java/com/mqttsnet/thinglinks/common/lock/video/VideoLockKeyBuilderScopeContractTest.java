package com.mqttsnet.thinglinks.common.lock.video;

import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.model.cache.CacheKey;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.LongFunction;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import static com.mqttsnet.thinglinks.common.lock.video.VideoLockKeyBuilder.Scope.GLOBAL_BY_IDENTITY;
import static com.mqttsnet.thinglinks.common.lock.video.VideoLockKeyBuilder.Scope.INTENTIONALLY_GLOBAL;
import static com.mqttsnet.thinglinks.common.lock.video.VideoLockKeyBuilder.Scope.TENANT_EXPLICIT;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Exhaustive governance contract for every public video lock-key factory. */
class VideoLockKeyBuilderScopeContractTest {

    private static final Map<String, VideoLockKeyBuilder.Scope> EXPECTED = Map.ofEntries(
            Map.entry("forRecordPlanExecute", GLOBAL_BY_IDENTITY),
            Map.entry("forRecordFileSave", TENANT_EXPLICIT),
            Map.entry("forSsrcReconcile", GLOBAL_BY_IDENTITY),
            Map.entry("forSsrcAdmin", GLOBAL_BY_IDENTITY),
            Map.entry("forChannelPlay", TENANT_EXPLICIT),
            Map.entry("forDeviceConfigWrite", TENANT_EXPLICIT),
            Map.entry("forDeviceSubscription", TENANT_EXPLICIT),
            Map.entry("forPlatformRegister", GLOBAL_BY_IDENTITY),
            Map.entry("forSipIdRegistration", INTENTIONALLY_GLOBAL),
            Map.entry("forSipTenantConfigCacheRefresh", INTENTIONALLY_GLOBAL),
            Map.entry("forHookCredential", GLOBAL_BY_IDENTITY),
            Map.entry("forSendRtpRegistry", TENANT_EXPLICIT),
            Map.entry("forSendRtpSession", TENANT_EXPLICIT),
            Map.entry("forSendRtpCleanup", TENANT_EXPLICIT),
            Map.entry("forSuperiorInvite", TENANT_EXPLICIT),
            Map.entry("forSendRtpPortPool", TENANT_EXPLICIT),
            Map.entry("forOutboundSsrcPoolMaintenance", TENANT_EXPLICIT),
            Map.entry("forOutboundSsrcLease", TENANT_EXPLICIT),
            Map.entry("forSendRtpPortLease", TENANT_EXPLICIT),
            Map.entry("forZlmHookCredentialLifecycle", TENANT_EXPLICIT),
            Map.entry("forAudioBroadcastSession", TENANT_EXPLICIT),
            Map.entry("forAudioBroadcastCleanup", TENANT_EXPLICIT),
            Map.entry("forCascadeRecordReconcile", INTENTIONALLY_GLOBAL),
            Map.entry("forAudioBroadcastReconcile", INTENTIONALLY_GLOBAL));

    @AfterEach
    void tearDown() {
        ContextUtil.remove();
    }

    @Test
    void everyFactoryHasExactlyTheFrozenScopeClassification() {
        Set<Method> factories = java.util.Arrays.stream(VideoLockKeyBuilder.class.getMethods())
                .filter(method -> Modifier.isPublic(method.getModifiers()))
                .filter(method -> Modifier.isStatic(method.getModifiers()))
                .filter(method -> method.getName().startsWith("for"))
                .filter(method -> method.getReturnType() == CacheKey.class)
                .collect(Collectors.toSet());

        assertEquals(EXPECTED.keySet(), factories.stream().map(Method::getName)
                .collect(Collectors.toSet()));
        for (Method factory : factories) {
            VideoLockKeyBuilder.LockScope declaration =
                    factory.getAnnotation(VideoLockKeyBuilder.LockScope.class);
            assertNotNull(declaration, "unclassified factory: " + factory.getName());
            assertEquals(EXPECTED.get(factory.getName()), declaration.value(), factory.getName());
            if (declaration.value() == TENANT_EXPLICIT) {
                assertEquals(long.class, factory.getParameterTypes()[0],
                        factory.getName() + " must declare tenant as its first parameter");
            }
        }
    }

    @Test
    void everyTenantFactoryRejectsMissingTenantAndSeparatesTwoTenants() {
        for (TenantFixture fixture : tenantFixtures()) {
            assertThrows(IllegalArgumentException.class, () -> fixture.factory().apply(0L),
                    fixture.name());
            assertNotEquals(fixture.factory().apply(11L).getKey(),
                    fixture.factory().apply(22L).getKey(), fixture.name());
        }
    }

    @Test
    void bothGlobalCategoriesIgnoreAmbientTenant() {
        for (GlobalFixture fixture : globalFixtures()) {
            ContextUtil.setTenantId(11L);
            String first = fixture.factory().get().getKey();
            ContextUtil.setTenantId(22L);
            assertEquals(first, fixture.factory().get().getKey(), fixture.name());
        }
    }

    private List<TenantFixture> tenantFixtures() {
        String media = "zlm-a@tenant";
        String ssrc = "0340100001";
        return List.of(
                new TenantFixture("forRecordFileSave",
                        tenant -> VideoLockKeyBuilder.forRecordFileSave(tenant, "same.mp4")),
                new TenantFixture("forChannelPlay",
                        tenant -> VideoLockKeyBuilder.forChannelPlay(tenant, "device", "channel")),
                new TenantFixture("forDeviceConfigWrite",
                        tenant -> VideoLockKeyBuilder.forDeviceConfigWrite(tenant, "device")),
                new TenantFixture("forDeviceSubscription",
                        tenant -> VideoLockKeyBuilder.forDeviceSubscription(tenant, "device", "Catalog")),
                new TenantFixture("forSendRtpRegistry",
                        VideoLockKeyBuilder::forSendRtpRegistry),
                new TenantFixture("forSendRtpSession",
                        tenant -> VideoLockKeyBuilder.forSendRtpSession(tenant, media, ssrc)),
                new TenantFixture("forSendRtpCleanup",
                        tenant -> VideoLockKeyBuilder.forSendRtpCleanup(tenant, media, ssrc)),
                new TenantFixture("forSuperiorInvite",
                        tenant -> VideoLockKeyBuilder.forSuperiorInvite(tenant, "call-id")),
                new TenantFixture("forSendRtpPortPool",
                        tenant -> VideoLockKeyBuilder.forSendRtpPortPool(tenant, media)),
                new TenantFixture("forOutboundSsrcPoolMaintenance",
                        tenant -> VideoLockKeyBuilder.forOutboundSsrcPoolMaintenance(tenant, media)),
                new TenantFixture("forOutboundSsrcLease",
                        tenant -> VideoLockKeyBuilder.forOutboundSsrcLease(tenant, media, ssrc)),
                new TenantFixture("forSendRtpPortLease",
                        tenant -> VideoLockKeyBuilder.forSendRtpPortLease(tenant, media, 31_000)),
                new TenantFixture("forZlmHookCredentialLifecycle",
                        tenant -> VideoLockKeyBuilder.forZlmHookCredentialLifecycle(tenant, media)),
                new TenantFixture("forAudioBroadcastSession",
                        tenant -> VideoLockKeyBuilder.forAudioBroadcastSession(tenant, "session")),
                new TenantFixture("forAudioBroadcastCleanup",
                        tenant -> VideoLockKeyBuilder.forAudioBroadcastCleanup(tenant, "session")));
    }

    private List<GlobalFixture> globalFixtures() {
        return List.of(
                new GlobalFixture("forRecordPlanExecute",
                        () -> VideoLockKeyBuilder.forRecordPlanExecute(9001L)),
                new GlobalFixture("forSsrcReconcile",
                        () -> VideoLockKeyBuilder.forSsrcReconcile("zlm-a@tenant")),
                new GlobalFixture("forSsrcAdmin",
                        () -> VideoLockKeyBuilder.forSsrcAdmin("zlm-a@tenant")),
                new GlobalFixture("forPlatformRegister",
                        () -> VideoLockKeyBuilder.forPlatformRegister(71L)),
                new GlobalFixture("forSipIdRegistration",
                        () -> VideoLockKeyBuilder.forSipIdRegistration("34020000002000000001")),
                new GlobalFixture("forSipTenantConfigCacheRefresh",
                        VideoLockKeyBuilder::forSipTenantConfigCacheRefresh),
                new GlobalFixture("forHookCredential",
                        () -> VideoLockKeyBuilder.forHookCredential("zlm-a@tenant")),
                new GlobalFixture("forCascadeRecordReconcile",
                        VideoLockKeyBuilder::forCascadeRecordReconcile),
                new GlobalFixture("forAudioBroadcastReconcile",
                        VideoLockKeyBuilder::forAudioBroadcastReconcile));
    }

    private record TenantFixture(String name, LongFunction<CacheKey> factory) {
    }

    private record GlobalFixture(String name, Supplier<CacheKey> factory) {
    }
}
