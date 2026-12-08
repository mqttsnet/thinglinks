package com.mqttsnet.thinglinks.video.gb28181.platform;

import com.alibaba.fastjson2.JSON;
import com.mqttsnet.basic.cache.lock.DistributedLock;
import com.mqttsnet.basic.context.ContextConstants;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.video.dto.gb28181.cache.PlatformRegisterOwnerCache;
import com.mqttsnet.thinglinks.video.dto.gb28181.cache.PlatformRegisterRuntimeCache;
import com.mqttsnet.thinglinks.video.entity.platform.VideoPlatform;
import com.mqttsnet.thinglinks.video.gb28181.TenantSipConfigProvider;
import com.mqttsnet.thinglinks.video.gb28181.event.subscribe.SipSubscribe;
import com.mqttsnet.thinglinks.video.gb28181.transmit.SIPSender;
import com.mqttsnet.thinglinks.video.manager.platform.VideoPlatformManager;
import com.mqttsnet.thinglinks.video.service.platform.VideoPlatformService;
import gov.nist.javax.sip.message.SIPResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.slf4j.MDC;

import javax.sip.ResponseEvent;
import javax.sip.header.CSeqHeader;
import javax.sip.header.CallIdHeader;
import javax.sip.header.ExpiresHeader;
import javax.sip.header.FromHeader;
import javax.sip.header.WWWAuthenticateHeader;
import javax.sip.message.Request;
import javax.sip.message.Response;
import java.net.InetAddress;
import java.lang.reflect.Constructor;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PlatformRegisterServiceTest {

    private static final long PLATFORM_ID = 71L;
    private static final long TENANT_ID = 3101L;
    private static final long ORG_ID = 4101L;
    private static final String CALL_ID = "register-71@127.0.0.1";
    private final Map<Long, CombinedRegisterFixture> cacheStore = new ConcurrentHashMap<>();
    private final Map<Long, PlatformRegisterOwnerCache> ownerStore = new ConcurrentHashMap<>();
    private final Map<Long, PlatformRegisterRuntimeCache> runtimeStore = new ConcurrentHashMap<>();
    private final Map<Long, VideoPlatform> databaseStore = new ConcurrentHashMap<>();
    private final AtomicReference<Long> tenantSeenOnRegisteredWrite = new AtomicReference<>();
    private final AtomicReference<Long> organizationSeenOnRegisteredWrite = new AtomicReference<>();

    private PlatformCascadeCommander commander;
    private SIPSender sipSender;
    private VideoPlatformManager manager;
    private VideoPlatformService platformService;
    private DistributedLock distributedLock;
    private TenantSipConfigProvider tenantSipConfigProvider;
    private PlatformRegisterService service;
    private CallIdHeader callIdHeader;
    private VideoPlatform platform;

    @BeforeEach
    void setUp() {
        ContextUtil.remove();
        MDC.clear();
        ContextUtil.setTenantId(TENANT_ID);
        ContextUtil.setCurrentCompanyId(ORG_ID);
        ContextUtil.setCurrentDeptId(ORG_ID);
        commander = mock(PlatformCascadeCommander.class);
        sipSender = mock(SIPSender.class);
        manager = mock(VideoPlatformManager.class);
        platformService = mock(VideoPlatformService.class);
        distributedLock = mock(DistributedLock.class);
        tenantSipConfigProvider = mock(TenantSipConfigProvider.class);
        lenient().when(distributedLock.lock(any(String.class), anyLong(), anyInt(), anyLong())).thenReturn(true);
        lenient().when(distributedLock.releaseLock(any(String.class))).thenReturn(true);
        callIdHeader = mock(CallIdHeader.class);
        lenient().when(callIdHeader.getCallId()).thenReturn(CALL_ID);
        lenient().when(sipSender.getNewCallIdHeader("10.0.0.10", "UDP")).thenReturn(callIdHeader);
        lenient().when(commander.resolveRegisterExpires(any(VideoPlatform.class))).thenReturn(3600);
        lenient().when(commander.keepalive(any(VideoPlatform.class))).thenReturn(true);

        lenient().when(manager.getRegisterOwnerCache(anyLong())).thenAnswer(invocation ->
                Optional.ofNullable(ownerStore.get(invocation.getArgument(0))));
        lenient().when(manager.listAllRegisterOwners()).thenAnswer(invocation -> new ArrayList<>(ownerStore.values()));
        lenient().doAnswer(invocation -> {
            Long platformId = invocation.getArgument(0);
            PlatformRegisterOwnerCache owner = invocation.getArgument(1);
            ownerStore.put(platformId, owner);
            mergeOwner(owner);
            return null;
        }).when(manager).putRegisterOwnerCache(anyLong(), any(PlatformRegisterOwnerCache.class));
        lenient().doAnswer(invocation -> {
            Long platformId = invocation.getArgument(0);
            ownerStore.remove(platformId);
            if (!runtimeStore.containsKey(platformId)) {
                cacheStore.remove(platformId);
            }
            return null;
        }).when(manager).removeRegisterOwnerCache(anyLong());

        lenient().when(manager.getRegisterRuntimeCache(anyLong())).thenAnswer(invocation ->
                Optional.ofNullable(runtimeStore.get(invocation.getArgument(0))));
        lenient().when(manager.listAllRegisterRuntimes()).thenAnswer(invocation -> new ArrayList<>(runtimeStore.values()));
        lenient().doAnswer(invocation -> {
            Long platformId = invocation.getArgument(0);
            PlatformRegisterRuntimeCache runtime = invocation.getArgument(1);
            runtimeStore.put(platformId, runtime);
            mergeRuntime(runtime);
            if (runtime.getState() == PlatformRegisterRuntimeCache.RegistrationState.REGISTERED) {
                tenantSeenOnRegisteredWrite.set(ContextUtil.getTenantId());
                organizationSeenOnRegisteredWrite.set(ContextUtil.getCurrentCompanyId());
            }
            return null;
        }).when(manager).putRegisterRuntimeCache(anyLong(), any(PlatformRegisterRuntimeCache.class));
        lenient().doAnswer(invocation -> {
            Long platformId = invocation.getArgument(0);
            runtimeStore.remove(platformId);
            if (!ownerStore.containsKey(platformId)) {
                cacheStore.remove(platformId);
            }
            return null;
        }).when(manager).removeRegisterRuntimeCache(anyLong());

        platform = VideoPlatform.builder()
                .enable(true)
                .serverGbId("34020000002000000001")
                .serverGbDomain("3402000000")
                .serverIp("192.0.2.10")
                .serverPort(5060)
                .deviceGbId("34020000002000000002")
                .transport("UDP")
                .sipIp("10.0.0.10")
                .sipPort(5060)
                .registerExpires(3600)
                .username("cascade-user")
                .password("cascade-password")
                .createdOrgId(ORG_ID)
                .build();
        platform.setId(PLATFORM_ID);
        databaseStore.put(PLATFORM_ID, platform);
        lenient().when(platformService.getById(anyLong())).thenAnswer(invocation ->
                databaseStore.get(invocation.getArgument(0)));
        service = constructService(distributedLock);
    }

    @AfterEach
    void tearDown() {
        ContextUtil.remove();
        MDC.clear();
    }

    @Test
    void serviceDropsTheClassLevelDatasourceBoundaryAndInjectsTheProxiedPlatformService() {
        assertTrue(Arrays.stream(PlatformRegisterService.class.getConstructors())
                        .anyMatch(constructor -> Arrays.asList(constructor.getParameterTypes())
                                .contains(VideoPlatformService.class)),
                "tenant-scoped database access must enter datasource AOP through an injected Spring-proxied VideoPlatformService");
        assertFalse(Arrays.stream(PlatformRegisterService.class.getAnnotations())
                        .anyMatch(annotation -> annotation.annotationType().getName()
                                .equals("com.baomidou.dynamic.datasource.annotation.DS")),
                "scheduled/callback entry cannot select a tenant datasource at class entry");
    }

    @Test
    void startRejectsMissingTenantBeforeAnyCacheOrNetworkSideEffect() {
        ContextUtil.remove();
        clearInvocations(manager, commander, sipSender, platformService);

        assertThrows(IllegalStateException.class, () -> service.startCascade(platform));

        verify(manager, never()).putRegisterOwnerCache(anyLong(), any());
        verify(manager, never()).putRegisterRuntimeCache(anyLong(), any());
        verify(commander, never()).registerAsync(any(), any(), any(), anyLong());
        verify(sipSender, never()).getNewCallIdHeader(any(), any());
    }



    @Test
    void ownerWriteFailurePreventsRuntimeAndNetworkSend() {
        IllegalStateException redisFailure = new IllegalStateException("synthetic owner hSet failure");
        doThrow(redisFailure).when(manager).putRegisterOwnerCache(eq(PLATFORM_ID), any());

        IllegalStateException thrown = assertThrows(IllegalStateException.class,
                () -> service.startCascade(platform));

        assertSame(redisFailure, thrown);
        verify(manager, never()).putRegisterRuntimeCache(anyLong(), any());
        verify(commander, never()).registerAsync(any(), any(), any(), anyLong());
    }

    @Test
    void startLockTimeoutIsObservableBeforeAnyDatabaseCacheOrNetworkSideEffect() {
        when(distributedLock.lock(any(String.class), anyLong(), anyInt(), anyLong()))
                .thenReturn(false);
        clearInvocations(manager, commander, sipSender, platformService);

        RuntimeException failure = assertThrows(RuntimeException.class,
                () -> service.startCascade(platform));

        assertFalse(String.valueOf(failure.getMessage()).contains("secret"));
        verify(platformService, never()).getById(anyLong());
        verify(manager, never()).putRegisterOwnerCache(anyLong(), any());
        verify(manager, never()).putRegisterRuntimeCache(anyLong(), any());
        verify(commander, never()).registerAsync(any(), any(), any(), anyLong());
        verify(sipSender, never()).getNewCallIdHeader(any(), any());
    }

    @Test
    void refreshContinuesAfterFirstOwnerLockTimeoutThenThrowsSanitizedAggregate() {
        long secondPlatformId = 72L;
        long secondOrgId = ORG_ID + 1L;
        VideoPlatform secondPlatform = platform.toBuilder()
                .serverGbId("34020000002000000072")
                .sipIp("10.0.0.72")
                .createdOrgId(secondOrgId)
                .build();
        secondPlatform.setId(secondPlatformId);
        databaseStore.put(secondPlatformId, secondPlatform);
        PlatformRegisterOwnerCache firstOwner = ownerFor(platform);
        PlatformRegisterOwnerCache secondOwner = ownerFor(secondPlatform);
        ownerStore.put(PLATFORM_ID, firstOwner);
        ownerStore.put(secondPlatformId, secondOwner);
        when(manager.listAllRegisterOwners()).thenReturn(List.of(firstOwner, secondOwner));
        when(distributedLock.lock(any(String.class), anyLong(), anyInt(), anyLong()))
                .thenReturn(false, true);
        CallIdHeader secondCallId = callId("register-72@127.0.0.1");
        when(sipSender.getNewCallIdHeader("10.0.0.72", "UDP")).thenReturn(secondCallId);
        CompletableFuture<SipSubscribe.EventResult<?>> secondFuture = new CompletableFuture<>();
        when(commander.registerAsync(eq(secondPlatform), eq(secondCallId), any(), eq(1L)))
                .thenReturn(secondFuture);

        RuntimeException aggregate = assertThrows(RuntimeException.class,
                service::refreshRegistrations);

        assertFalse(String.valueOf(aggregate.getMessage()).contains("secret"));
        verify(platformService, never()).getById(PLATFORM_ID);
        verify(platformService).getById(secondPlatformId);
        verify(commander).registerAsync(eq(secondPlatform), eq(secondCallId), any(), eq(1L));
        assertEquals(PlatformRegisterRuntimeCache.RegistrationState.PENDING,
                runtimeStore.get(secondPlatformId).getState());
    }

    @Test
    void refreshProcessesTheSecondOrganizationAfterTheFirstPollutesAndFailsThenRestoresCaller() {
        long secondPlatformId = 72L;
        long secondOrgId = ORG_ID + 1L;
        VideoPlatform secondPlatform = platform.toBuilder()
                .serverGbId("34020000002000000072")
                .sipIp("10.0.0.72")
                .createdOrgId(secondOrgId)
                .build();
        secondPlatform.setId(secondPlatformId);
        databaseStore.put(secondPlatformId, secondPlatform);
        ownerStore.put(PLATFORM_ID, ownerFor(platform));
        ownerStore.put(secondPlatformId, ownerFor(secondPlatform));
        CallIdHeader secondCallId = callId("register-72@127.0.0.1");
        when(sipSender.getNewCallIdHeader("10.0.0.72", "UDP"))
                .thenReturn(secondCallId);

        List<List<Long>> databaseScopes = new ArrayList<>();
        AtomicReference<String> secondToken = new AtomicReference<>();
        AtomicReference<String> secondPollution = new AtomicReference<>();
        when(platformService.getById(anyLong())).thenAnswer(invocation -> {
            Long requestedId = invocation.getArgument(0);
            databaseScopes.add(List.of(ContextUtil.getTenantId(),
                    ContextUtil.getCurrentCompanyId(), ContextUtil.getCurrentDeptId()));
            if (PLATFORM_ID == requestedId) {
                ContextUtil.setToken("first-owner-pollution");
                ContextUtil.setCurrentCompanyId(999_999L);
                MDC.put("owner-pollution", "must-not-leak");
                throw new IllegalStateException("secret-first-owner-failure");
            }
            secondToken.set(ContextUtil.getToken());
            secondPollution.set(MDC.get("owner-pollution"));
            return databaseStore.get(requestedId);
        });
        CompletableFuture<SipSubscribe.EventResult<?>> secondFuture = new CompletableFuture<>();
        when(commander.registerAsync(eq(secondPlatform), any(CallIdHeader.class), any(), eq(1L)))
                .thenReturn(secondFuture);

        ContextUtil.setTenantId(999L);
        ContextUtil.setCurrentCompanyId(998L);
        ContextUtil.setCurrentDeptId(997L);
        ContextUtil.setToken("caller-token");
        MDC.clear();
        MDC.put("caller-mdc", "preserve");
        Map<String, String> callerContext = new HashMap<>(ContextUtil.getLocalMap());
        Map<String, String> callerMdc = new HashMap<>(MDC.getCopyOfContextMap());

        RuntimeException aggregate = assertThrows(RuntimeException.class, service::refreshRegistrations);

        assertEquals(List.of(
                List.of(TENANT_ID, ORG_ID, ORG_ID),
                List.of(TENANT_ID, secondOrgId, secondOrgId)), databaseScopes);
        verify(commander).registerAsync(eq(secondPlatform), any(CallIdHeader.class), any(), eq(1L));
        assertEquals(PlatformRegisterRuntimeCache.RegistrationState.PENDING,
                runtimeStore.get(secondPlatformId).getState());
        assertNull(secondToken.get());
        assertNull(secondPollution.get());
        assertEquals(callerContext, ContextUtil.getLocalMap());
        assertEquals(callerMdc, MDC.getCopyOfContextMap());
        assertFalse(String.valueOf(aggregate.getMessage()).contains("secret-first-owner-failure"));
    }

    @Test
    void refreshRemovesOwnerAndRuntimeWhenTheDatabaseRowIsMissing() {
        putOwnerAndRuntime(ownerFor(platform), registeredRuntime(PLATFORM_ID, "198.51.100.27"));
        databaseStore.remove(PLATFORM_ID);

        service.refreshRegistrations();

        assertFalse(ownerStore.containsKey(PLATFORM_ID));
        assertFalse(runtimeStore.containsKey(PLATFORM_ID));
        verify(commander, never()).registerAsync(any(), any(), any(), anyLong());
        verify(commander, never()).keepalive(any());
    }

    @Test
    void refreshRemovesOwnerAndRuntimeWhenTheDatabaseRowIsDisabled() {
        putOwnerAndRuntime(ownerFor(platform), registeredRuntime(PLATFORM_ID, "198.51.100.27"));
        platform.setEnable(false);

        service.refreshRegistrations();

        assertFalse(ownerStore.containsKey(PLATFORM_ID));
        assertFalse(runtimeStore.containsKey(PLATFORM_ID));
        verify(commander, never()).registerAsync(any(), any(), any(), anyLong());
    }


    @Test
    void keepaliveLoadsDatabaseAndSendsInsideOwnerScopeWithoutLeakingCallerOrToken() {
        putOwnerAndRuntime(ownerFor(platform), registeredRuntime(PLATFORM_ID, "198.51.100.27"));
        AtomicReference<List<Object>> databaseScope = new AtomicReference<>();
        AtomicReference<List<Object>> networkScope = new AtomicReference<>();
        when(platformService.getById(PLATFORM_ID)).thenAnswer(invocation -> {
            databaseScope.set(currentIdentity());
            return platform;
        });
        doAnswer(invocation -> {
            networkScope.set(currentIdentity());
            return true;
        }).when(commander).keepalive(platform);

        installCallerState();
        Map<String, String> callerContext = new HashMap<>(ContextUtil.getLocalMap());
        Map<String, String> callerMdc = new HashMap<>(MDC.getCopyOfContextMap());

        service.sendKeepalives();

        assertEquals(Arrays.asList(TENANT_ID, ORG_ID, ORG_ID, null), databaseScope.get());
        assertEquals(Arrays.asList(TENANT_ID, ORG_ID, ORG_ID, null), networkScope.get());
        verify(manager).touchRegisterRuntimeTtl();
        assertEquals(callerContext, ContextUtil.getLocalMap());
        assertEquals(callerMdc, MDC.getCopyOfContextMap());
    }

    @Test
    void keepaliveFailureContinuesLaterOwnerTouchesOnlySuccessThenThrowsSanitizedAggregate() {
        long secondPlatformId = 72L;
        long secondOrgId = ORG_ID + 1L;
        VideoPlatform secondPlatform = platform.toBuilder()
                .serverGbId("34020000002000000072")
                .sipIp("10.0.0.72")
                .createdOrgId(secondOrgId)
                .build();
        secondPlatform.setId(secondPlatformId);
        databaseStore.put(secondPlatformId, secondPlatform);
        PlatformRegisterOwnerCache firstOwner = ownerFor(platform);
        PlatformRegisterOwnerCache secondOwner = ownerFor(secondPlatform);
        putOwnerAndRuntime(firstOwner, registeredRuntime(PLATFORM_ID, "198.51.100.27"));
        putOwnerAndRuntime(secondOwner, registeredRuntime(secondPlatformId, "198.51.100.28"));
        when(manager.listAllRegisterOwners()).thenReturn(List.of(firstOwner, secondOwner));
        doAnswer(invocation -> {
            ContextUtil.setToken("first-owner-secret-pollution");
            ContextUtil.setCurrentCompanyId(999_999L);
            MDC.put("keepalive-pollution", "must-not-leak");
            return false;
        }).when(commander).keepalive(platform);
        AtomicReference<List<Object>> secondScope = new AtomicReference<>();
        AtomicReference<String> secondPollution = new AtomicReference<>();
        doAnswer(invocation -> {
            secondScope.set(currentIdentity());
            secondPollution.set(MDC.get("keepalive-pollution"));
            return true;
        }).when(commander).keepalive(secondPlatform);

        installCallerState();
        Map<String, String> callerContext = new HashMap<>(ContextUtil.getLocalMap());
        Map<String, String> callerMdc = new HashMap<>(MDC.getCopyOfContextMap());

        RuntimeException aggregate = assertThrows(RuntimeException.class, service::sendKeepalives);

        verify(commander).keepalive(platform);
        verify(commander).keepalive(secondPlatform);
        verify(manager, times(1)).touchRegisterRuntimeTtl();
        assertEquals(Arrays.asList(TENANT_ID, secondOrgId, secondOrgId, null), secondScope.get());
        assertNull(secondPollution.get());
        assertEquals(callerContext, ContextUtil.getLocalMap());
        assertEquals(callerMdc, MDC.getCopyOfContextMap());
        assertFalse(String.valueOf(aggregate.getMessage()).contains("secret"));
    }

    @Test
    void matchingResponseLoadsDatabaseAndMutatesRuntimeInsideOwnerScopeThenRestoresCaller() throws Exception {
        PlatformRegisterRuntimeCache pending = pendingRuntime(PLATFORM_ID, CALL_ID, "response-from", 1L, 3600);
        putOwnerAndRuntime(ownerFor(platform), pending);
        AtomicReference<List<Object>> databaseScope = new AtomicReference<>();
        when(platformService.getById(PLATFORM_ID)).thenAnswer(invocation -> {
            databaseScope.set(currentIdentity());
            return platform;
        });
        installCallerState();
        Map<String, String> callerContext = new HashMap<>(ContextUtil.getLocalMap());
        Map<String, String> callerMdc = new HashMap<>(MDC.getCopyOfContextMap());

        service.handleRegisterResponse(response(CALL_ID, 1L, "response-from",
                Response.OK, "198.51.100.27", 5060, null, 120));

        assertEquals(Arrays.asList(TENANT_ID, ORG_ID, ORG_ID, null), databaseScope.get());
        assertEquals(PlatformRegisterRuntimeCache.RegistrationState.REGISTERED,
                runtimeStore.get(PLATFORM_ID).getState());
        assertEquals(ORG_ID, organizationSeenOnRegisteredWrite.get());
        assertEquals(callerContext, ContextUtil.getLocalMap());
        assertEquals(callerMdc, MDC.getCopyOfContextMap());
    }

    @Test
    void futureFailureUsesTheCapturedOwnerScopeAndDoesNotReadCallbackAmbientContext() {
        CompletableFuture<SipSubscribe.EventResult<?>> future = startWithPendingFuture();
        AtomicReference<List<Object>> callbackScope = new AtomicReference<>();
        when(manager.getRegisterOwnerCache(PLATFORM_ID)).thenAnswer(invocation -> {
            callbackScope.set(currentIdentity());
            return Optional.ofNullable(ownerStore.get(PLATFORM_ID));
        });
        installCallerState();
        Map<String, String> callerContext = new HashMap<>(ContextUtil.getLocalMap());
        Map<String, String> callerMdc = new HashMap<>(MDC.getCopyOfContextMap());

        future.completeExceptionally(new TimeoutException("secret-callback-failure"));

        assertEquals(Arrays.asList(TENANT_ID, ORG_ID, ORG_ID, null), callbackScope.get());
        assertEquals(PlatformRegisterRuntimeCache.RegistrationState.RETRY_WAIT,
                runtimeStore.get(PLATFORM_ID).getState());
        assertEquals(callerContext, ContextUtil.getLocalMap());
        assertEquals(callerMdc, MDC.getCopyOfContextMap());
    }

    @Test
    void unauthorizedRetryReloadsCurrentDatabaseCredentialsWithoutCachingThem() throws Exception {
        CompletableFuture<SipSubscribe.EventResult<?>> first = startWithPendingFuture();
        PlatformRegisterRuntimeCache initial = runtimeStore.get(PLATFORM_ID);
        VideoPlatform changedCredentials = copyPlatform(platform, PLATFORM_ID, ORG_ID,
                "db-current-user", "db-current-secret");
        databaseStore.put(PLATFORM_ID, changedCredentials);
        WWWAuthenticateHeader challenge = mock(WWWAuthenticateHeader.class);
        CompletableFuture<SipSubscribe.EventResult<?>> authenticated = new CompletableFuture<>();
        ArgumentCaptor<VideoPlatform> credentialCarrier = ArgumentCaptor.forClass(VideoPlatform.class);
        when(commander.registerWithAuthAsync(credentialCarrier.capture(), any(CallIdHeader.class),
                eq(initial.getFromTag()), eq(2L), eq(challenge), eq(3600))).thenReturn(authenticated);

        first.complete(eventResult(response(CALL_ID, 1L, initial.getFromTag(),
                Response.UNAUTHORIZED, null, null, challenge)));

        assertEquals("db-current-user", credentialCarrier.getValue().getUsername());
        assertEquals("db-current-secret", credentialCarrier.getValue().getPassword());
        PlatformRegisterRuntimeCache retried = runtimeStore.get(PLATFORM_ID);
        assertEquals(CALL_ID, retried.getCallId());
        assertEquals(initial.getFromTag(), retried.getFromTag());
        assertEquals(2L, retried.getCseq());
        assertFalse(JSON.toJSONString(ownerStore.get(PLATFORM_ID)).contains("db-current-secret"));
        assertFalse(JSON.toJSONString(retried).contains("db-current-secret"));
        assertFalse(JSON.toJSONString(ownerStore.get(PLATFORM_ID)).contains("cascade-password"));
        assertFalse(JSON.toJSONString(retried).contains("cascade-password"));
    }

    @Test
    void runtimeOrphanCannotAuthorizeKeepaliveOrLateOkResponse() throws Exception {
        PlatformRegisterRuntimeCache orphan = pendingRuntime(
                PLATFORM_ID, CALL_ID, "orphan-from", 1L, 3600);
        runtimeStore.put(PLATFORM_ID, orphan);
        mergeRuntime(orphan);

        assertFalse(service.isRegistered(PLATFORM_ID));
        assertFalse(service.isRegisteredPeer(PLATFORM_ID, "198.51.100.27"));
        service.sendKeepalives();
        service.handleRegisterResponse(response(orphan.getCallId(), orphan.getCseq(), orphan.getFromTag(),
                Response.OK, "198.51.100.27", 5060, null, 120));

        verify(commander, never()).keepalive(any());
        assertFalse(ownerStore.containsKey(PLATFORM_ID));
        PlatformRegisterRuntimeCache afterLateOk = runtimeStore.get(PLATFORM_ID);
        assertTrue(afterLateOk == null
                        || afterLateOk.getState() == PlatformRegisterRuntimeCache.RegistrationState.PENDING,
                "orphan may be deleted, but a late response must never promote it to REGISTERED");
        assertFalse(service.isRegistered(PLATFORM_ID));
    }

    @Test
    void malformedOwnerIdentityCannotAuthorizeARegisteredRuntime() {
        for (Long invalidTenantId : new Long[]{null, 0L}) {
            PlatformRegisterOwnerCache malformedOwner = ownerFor(platform);
            malformedOwner.setTenantId(invalidTenantId);
            putOwnerAndRuntime(malformedOwner, registeredRuntime(PLATFORM_ID, "198.51.100.27"));

            assertFalse(service.isRegistered(PLATFORM_ID));
            assertFalse(service.isRegisteredPeer(PLATFORM_ID, "198.51.100.27"));
        }
    }

    /** 组织归属是可空字段，不参与身份判定：没有组织的归属照样能授权已注册的运行态。 */
    @Test
    void ownerIdentityWithoutOrganizationStillAuthorizesARegisteredRuntime() {
        for (Long organizationId : new Long[]{null, 0L}) {
            PlatformRegisterOwnerCache owner = ownerFor(platform);
            owner.setCreatedOrgId(organizationId);
            putOwnerAndRuntime(owner, registeredRuntime(PLATFORM_ID, "198.51.100.27"));

            assertTrue(service.isRegistered(PLATFORM_ID));
            assertTrue(service.isRegisteredPeer(PLATFORM_ID, "198.51.100.27"));
        }
    }

    @Test
    void normalBusinessPathsUseOnlyOwnerAndRuntimeCacheApis() throws Exception {
        CompletableFuture<SipSubscribe.EventResult<?>> future = new CompletableFuture<>();
        when(commander.registerAsync(eq(platform), any(CallIdHeader.class), any(), eq(1L)))
                .thenReturn(future);
        clearInvocations(manager);

        service.startCascade(platform);
        service.getCallId(PLATFORM_ID);
        service.isRegistered(PLATFORM_ID);
        service.isRegisteredPeer(PLATFORM_ID, "198.51.100.27");
        service.removeCallId(PLATFORM_ID);
        service.refreshRegistrations();
        service.sendKeepalives();
        service.stopCascade(PLATFORM_ID);
        future.completeExceptionally(new TimeoutException("late failure after stop"));
        service.handleRegisterResponse(response(CALL_ID, 1L, "late-from",
                Response.OK, "198.51.100.27", 5060, null, 120));

        verify(manager, atLeastOnce()).getRegisterOwnerCache(anyLong());
        verify(manager, atLeastOnce()).getRegisterRuntimeCache(anyLong());
    }

    @Test
    void startStoresPendingBeforeSendingAndIsNotRegistered() {
        CompletableFuture<SipSubscribe.EventResult<?>> pending = new CompletableFuture<>();
        when(commander.registerAsync(eq(platform), eq(callIdHeader), any(String.class), eq(1L)))
                .thenAnswer(invocation -> {
                    CombinedRegisterFixture cached = cacheStore.get(PLATFORM_ID);
                    assertNotNull(cached, "PENDING must be persisted before the network send");
                    assertEquals(PlatformRegisterRuntimeCache.RegistrationState.PENDING, cached.getState());
                    assertFalse(service.isRegistered(PLATFORM_ID));
                    return pending;
                });

        service.startCascade(platform);

        CombinedRegisterFixture cached = cacheStore.get(PLATFORM_ID);
        assertEquals(PlatformRegisterRuntimeCache.RegistrationState.PENDING, cached.getState());
        assertEquals(CALL_ID, cached.getCallId());
        assertEquals(1L, cached.getCseq());
        assertNotNull(cached.getFromTag());
        assertNotNull(cached.getNextRetryAt());
        assertTrue(cached.getNextRetryAt() > System.currentTimeMillis());
        assertNull(cached.getRegisteredAt());
        assertNull(cached.getExpiresAt());
        assertFalse(service.isRegistered(PLATFORM_ID));

        PlatformRegisterOwnerCache owner = ownerStore.get(PLATFORM_ID);
        PlatformRegisterRuntimeCache runtime = runtimeStore.get(PLATFORM_ID);
        assertNotNull(owner);
        assertNotNull(runtime);
        assertEquals(ORG_ID, owner.getCreatedOrgId());
        assertEquals(PlatformRegisterRuntimeCache.RegistrationState.PENDING, runtime.getState());
        assertEquals(3600, runtime.getRequestedExpires());
        assertFalse(JSON.toJSONString(owner).contains("cascade-password"));
        assertFalse(JSON.toJSONString(runtime).contains("cascade-password"));
        InOrder writesBeforeSend = inOrder(manager, commander);
        writesBeforeSend.verify(manager).putRegisterOwnerCache(eq(PLATFORM_ID), any());
        writesBeforeSend.verify(manager).putRegisterRuntimeCache(eq(PLATFORM_ID), any());
        writesBeforeSend.verify(commander).registerAsync(eq(platform), eq(callIdHeader), any(), eq(1L));
    }

    @Test
    void pendingCacheWriteFailureFailsClosedBeforeAnyRegisterIsSent() {
        IllegalStateException redisFailure = new IllegalStateException("synthetic Redis hSet failure");
        doThrow(redisFailure).when(manager).putRegisterRuntimeCache(eq(PLATFORM_ID), any());

        IllegalStateException thrown = assertThrows(IllegalStateException.class,
                () -> service.startCascade(platform));

        assertSame(redisFailure, thrown);
        verify(commander, never()).registerAsync(any(), any(), any(), anyLong());
        assertTrue(ownerStore.containsKey(PLATFORM_ID),
                "owner is the durable desired-state decision and remains available for refresh self-heal");
        assertFalse(runtimeStore.containsKey(PLATFORM_ID));
    }

    @Test
    void stopRejectsAnotherTenantBeforeDatabaseDeleteOrNetworkSideEffects() {
        putOwnerAndRuntime(ownerFor(platform), registeredRuntime(PLATFORM_ID, "198.51.100.27"));
        ContextUtil.setTenantId(TENANT_ID + 1L);
        clearInvocations(manager, commander, platformService, sipSender);

        assertThrows(IllegalStateException.class, () -> service.stopCascade(PLATFORM_ID));

        assertTrue(ownerStore.containsKey(PLATFORM_ID));
        assertTrue(runtimeStore.containsKey(PLATFORM_ID));
        verify(platformService, never()).getById(anyLong());
        verify(manager, never()).removeRegisterOwnerCache(anyLong());
        verify(manager, never()).removeRegisterRuntimeCache(anyLong());
        verify(commander, never()).unregister(any(), any());
        verify(sipSender, never()).getNewCallIdHeader(any(), any());
    }


    @Test
    void stopDoesNotDeleteARuntimeOrphanWithoutAnAuthorizingOwner() {
        PlatformRegisterRuntimeCache orphan = registeredRuntime(PLATFORM_ID, "198.51.100.27");
        runtimeStore.put(PLATFORM_ID, orphan);
        mergeRuntime(orphan);
        clearInvocations(manager, commander, platformService, sipSender);

        assertThrows(IllegalStateException.class, () -> service.stopCascade(PLATFORM_ID));

        assertTrue(runtimeStore.containsKey(PLATFORM_ID));
        verify(platformService, never()).getById(anyLong());
        verify(manager, never()).removeRegisterOwnerCache(anyLong());
        verify(manager, never()).removeRegisterRuntimeCache(anyLong());
        verify(commander, never()).unregister(any(), any());
    }

    @Test
    void stopDeleteFailureDoesNotSendUnregisterOrClaimTheRegistrationStopped() {
        CombinedRegisterFixture registered = CombinedRegisterFixture.builder()
                .platformId(PLATFORM_ID)
                .tenantId(TENANT_ID)
                .serverGbId(platform.getServerGbId())
                .transport("UDP")
                .sipIp("10.0.0.10")
                .state(PlatformRegisterRuntimeCache.RegistrationState.REGISTERED)
                .remoteIp("198.51.100.27")
                .expiresAt(System.currentTimeMillis() + 60_000L)
                .build();
        putCombinedCache(registered);
        IllegalStateException redisFailure = new IllegalStateException("synthetic Redis hDel failure");
        doThrow(redisFailure).when(manager).removeRegisterOwnerCache(PLATFORM_ID);

        IllegalStateException thrown = assertThrows(IllegalStateException.class,
                () -> service.stopCascade(PLATFORM_ID));

        assertSame(redisFailure, thrown);
        assertSame(registered, cacheStore.get(PLATFORM_ID));
        assertTrue(service.isRegistered(PLATFORM_ID));
        verify(commander, never()).unregister(any(), any());
    }

    @Test
    void stopSurfacesRuntimeDeleteFailureAfterOwnerDecisionAndLeavesAFailClosedOrphan() {
        CombinedRegisterFixture registered = CombinedRegisterFixture.builder()
                .platformId(PLATFORM_ID)
                .tenantId(TENANT_ID)
                .serverGbId(platform.getServerGbId())
                .transport("UDP")
                .sipIp("10.0.0.10")
                .state(PlatformRegisterRuntimeCache.RegistrationState.REGISTERED)
                .remoteIp("198.51.100.27")
                .expiresAt(System.currentTimeMillis() + 60_000L)
                .build();
        putCombinedCache(registered);
        IllegalStateException redisFailure = new IllegalStateException("synthetic runtime hDel failure");
        doThrow(redisFailure).when(manager).removeRegisterRuntimeCache(PLATFORM_ID);

        IllegalStateException thrown = assertThrows(IllegalStateException.class,
                () -> service.stopCascade(PLATFORM_ID));

        assertSame(redisFailure, thrown);
        assertFalse(ownerStore.containsKey(PLATFORM_ID), "owner removal is the stop decision point");
        assertTrue(runtimeStore.containsKey(PLATFORM_ID), "failed runtime delete leaves an orphan only");
        assertFalse(service.isRegistered(PLATFORM_ID), "runtime alone must fail closed");
    }

    @Test
    void unauthorizedRetriesSameDialogWithIncrementedCseqAndRealChallenge() throws Exception {
        CompletableFuture<SipSubscribe.EventResult<?>> first = startWithPendingFuture();
        CombinedRegisterFixture initial = cacheStore.get(PLATFORM_ID);
        WWWAuthenticateHeader challenge = mock(WWWAuthenticateHeader.class);
        CompletableFuture<SipSubscribe.EventResult<?>> authenticated = new CompletableFuture<>();
        when(commander.registerWithAuthAsync(eq(platform), any(CallIdHeader.class),
                eq(initial.getFromTag()), eq(2L), eq(challenge), eq(3600))).thenReturn(authenticated);

        first.complete(eventResult(response(CALL_ID, 1L, initial.getFromTag(),
                Response.UNAUTHORIZED, null, null, challenge)));

        CombinedRegisterFixture retried = cacheStore.get(PLATFORM_ID);
        ArgumentCaptor<CallIdHeader> retriedCallId = ArgumentCaptor.forClass(CallIdHeader.class);
        verify(commander).registerWithAuthAsync(eq(platform), retriedCallId.capture(),
                eq(initial.getFromTag()), eq(2L), eq(challenge), eq(3600));
        assertEquals(CALL_ID, retriedCallId.getValue().getCallId());
        assertEquals(CALL_ID, retried.getCallId());
        assertEquals(initial.getFromTag(), retried.getFromTag());
        assertEquals(2L, retried.getCseq());
        assertTrue(retried.isAuthorizationRetried());
        assertEquals(PlatformRegisterRuntimeCache.RegistrationState.PENDING, retried.getState());
        assertFalse(service.isRegistered(PLATFORM_ID));
    }

    @Test
    void matchingOkRecordsActualPeerAndAcceptedExpiryThenBecomesRegistered() throws Exception {
        CompletableFuture<SipSubscribe.EventResult<?>> first = startWithPendingFuture();
        long before = System.currentTimeMillis();

        first.complete(eventResult(response(CALL_ID, 1L, cacheStore.get(PLATFORM_ID).getFromTag(),
                Response.OK, "198.51.100.27", 15060, null, 120)));

        CombinedRegisterFixture registered = cacheStore.get(PLATFORM_ID);
        assertEquals(PlatformRegisterRuntimeCache.RegistrationState.REGISTERED, registered.getState());
        assertEquals("198.51.100.27", registered.getRemoteIp());
        assertEquals(15060, registered.getRemotePort());
        assertEquals(120, registered.getEffectiveExpires());
        assertTrue(registered.getRegisteredAt() >= before);
        assertEquals(registered.getRegisteredAt() + 120_000L, registered.getExpiresAt());
        assertTrue(service.isRegistered(PLATFORM_ID));
        assertEquals(TENANT_ID, tenantSeenOnRegisteredWrite.get());
    }

    @Test
    void authenticatedOkCompletesTheIncrementedTransaction() throws Exception {
        CompletableFuture<SipSubscribe.EventResult<?>> first = startWithPendingFuture();
        CombinedRegisterFixture initial = cacheStore.get(PLATFORM_ID);
        WWWAuthenticateHeader challenge = mock(WWWAuthenticateHeader.class);
        CompletableFuture<SipSubscribe.EventResult<?>> authenticated = new CompletableFuture<>();
        when(commander.registerWithAuthAsync(eq(platform), any(CallIdHeader.class),
                eq(initial.getFromTag()), eq(2L), eq(challenge), eq(3600))).thenReturn(authenticated);

        first.complete(eventResult(response(CALL_ID, 1L, initial.getFromTag(),
                Response.UNAUTHORIZED, "198.51.100.27", 5060, challenge)));
        authenticated.complete(eventResult(response(CALL_ID, 2L, initial.getFromTag(),
                Response.OK, "198.51.100.27", 5060, null, 300)));

        CombinedRegisterFixture registered = cacheStore.get(PLATFORM_ID);
        assertEquals(PlatformRegisterRuntimeCache.RegistrationState.REGISTERED, registered.getState());
        assertEquals(2L, registered.getCseq());
        assertEquals(300, registered.getEffectiveExpires());
        assertTrue(service.isRegistered(PLATFORM_ID));
    }

    @Test
    void authenticatedRetryKeepsTheInitialRequestedExpiryAfterDbConfigurationChanges()
            throws Exception {
        CompletableFuture<SipSubscribe.EventResult<?>> first = startWithPendingFuture();
        CombinedRegisterFixture initial = cacheStore.get(PLATFORM_ID);
        WWWAuthenticateHeader challenge = mock(WWWAuthenticateHeader.class);
        CompletableFuture<SipSubscribe.EventResult<?>> authenticated = new CompletableFuture<>();
        platform.setRegisterExpires(7200);
        lenient().when(commander.resolveRegisterExpires(platform)).thenReturn(7200);
        when(commander.registerWithAuthAsync(eq(platform), any(CallIdHeader.class),
                eq(initial.getFromTag()), eq(2L), eq(challenge), eq(3600)))
                .thenReturn(authenticated);

        first.complete(eventResult(response(CALL_ID, 1L, initial.getFromTag(),
                Response.UNAUTHORIZED, "198.51.100.27", 5060, challenge)));
        authenticated.complete(eventResult(response(CALL_ID, 2L, initial.getFromTag(),
                Response.OK, "198.51.100.27", 5060, null, null)));

        verify(commander).registerWithAuthAsync(eq(platform), any(CallIdHeader.class),
                eq(initial.getFromTag()), eq(2L), eq(challenge), eq(3600));
        CombinedRegisterFixture registered = cacheStore.get(PLATFORM_ID);
        assertEquals(3600, registered.getEffectiveExpires());
        assertEquals(registered.getRegisteredAt() + 3_600_000L, registered.getExpiresAt());
    }

    @Test
    void repeatedUnauthorizedAfterOneAuthAttemptIsFinalAndClearsState() throws Exception {
        CompletableFuture<SipSubscribe.EventResult<?>> first = startWithPendingFuture();
        CombinedRegisterFixture initial = cacheStore.get(PLATFORM_ID);
        WWWAuthenticateHeader challenge = mock(WWWAuthenticateHeader.class);
        CompletableFuture<SipSubscribe.EventResult<?>> authenticated = new CompletableFuture<>();
        when(commander.registerWithAuthAsync(eq(platform), any(CallIdHeader.class),
                eq(initial.getFromTag()), eq(2L), eq(challenge), eq(3600))).thenReturn(authenticated);

        first.complete(eventResult(response(CALL_ID, 1L, initial.getFromTag(),
                Response.UNAUTHORIZED, "198.51.100.27", 5060, challenge)));
        authenticated.complete(eventResult(response(CALL_ID, 2L, initial.getFromTag(),
                Response.UNAUTHORIZED, "198.51.100.27", 5060, challenge)));

        assertRetryWaitClean();
        assertFalse(service.isRegistered(PLATFORM_ID));
    }

    @Test
    void okWithoutRegistrarExpiryFallsBackToTheLifetimeActuallyRequested() throws Exception {
        CompletableFuture<SipSubscribe.EventResult<?>> first = startWithPendingFuture();
        platform.setRegisterExpires(7200);
        lenient().when(commander.resolveRegisterExpires(platform)).thenReturn(7200);

        first.complete(eventResult(response(CALL_ID, 1L, cacheStore.get(PLATFORM_ID).getFromTag(),
                Response.OK, "198.51.100.27", 5060, null, null)));

        CombinedRegisterFixture registered = cacheStore.get(PLATFORM_ID);
        assertEquals(3600, registered.getEffectiveExpires());
        assertEquals(registered.getRegisteredAt() + 3_600_000L, registered.getExpiresAt());
    }

    @Test
    void wrongCallIdOrCseqCannotMutatePendingTransaction() throws Exception {
        startWithPendingFuture();
        CombinedRegisterFixture pending = cacheStore.get(PLATFORM_ID);

        service.handleRegisterResponse(response("other-call-id", 1L, pending.getFromTag(),
                Response.OK, "203.0.113.8", 5060, null, 90));
        service.handleRegisterResponse(response(CALL_ID, 9L, pending.getFromTag(),
                Response.OK, "203.0.113.8", 5060, null, 90));

        assertSame(pending, cacheStore.get(PLATFORM_ID));
        assertEquals(PlatformRegisterRuntimeCache.RegistrationState.PENDING, pending.getState());
        assertNull(pending.getRemoteIp());
        assertFalse(service.isRegistered(PLATFORM_ID));
        verify(commander, never()).registerWithAuthAsync(
                any(), any(), any(), anyLong(), any(), anyInt());
    }

    @Test
    void expiredRegistrationIsNotRegistered() throws Exception {
        CompletableFuture<SipSubscribe.EventResult<?>> first = startWithPendingFuture();
        first.complete(eventResult(response(CALL_ID, 1L, cacheStore.get(PLATFORM_ID).getFromTag(),
                Response.OK, "198.51.100.27", 5060, null, 120)));
        CombinedRegisterFixture expired = cacheStore.get(PLATFORM_ID);
        expired.setExpiresAt(System.currentTimeMillis() - 1);
        putCombinedCache(expired);

        assertFalse(service.isRegistered(PLATFORM_ID));
    }

    @Test
    void registeredPeerMatchesExactIpv4BytesAndRejectsWrongOrUnsafeInputs() {
        putRegisteredPeer("198.51.100.27");

        assertTrue(service.isRegisteredPeer(PLATFORM_ID, "198.51.100.27"));
        assertFalse(service.isRegisteredPeer(PLATFORM_ID, "198.51.100.28"));
        assertFalse(service.isRegisteredPeer(PLATFORM_ID, "registrar.example.com"));
        assertFalse(service.isRegisteredPeer(PLATFORM_ID, "0.0.0.0"));
        assertFalse(service.isRegisteredPeer(PLATFORM_ID, null));
    }

    @Test
    void registeredPeerNormalizesIpv6TextAndIpv4MappedAddressesByBytes() {
        putRegisteredPeer("2001:db8:0:0:0:0:0:27");
        assertTrue(service.isRegisteredPeer(PLATFORM_ID, "2001:db8::27"));
        assertFalse(service.isRegisteredPeer(PLATFORM_ID, "::"));

        putRegisteredPeer("::ffff:192.0.2.27");
        assertTrue(service.isRegisteredPeer(PLATFORM_ID, "192.0.2.27"));
        assertTrue(service.isRegisteredPeer(PLATFORM_ID, "::ffff:c000:21b"));
    }

    @Test
    void peerMatchStillRequiresAnUnexpiredRegisteredSnapshot() {
        putRegisteredPeer("198.51.100.27");
        runtimeStore.get(PLATFORM_ID).setExpiresAt(System.currentTimeMillis() - 1L);

        assertFalse(service.isRegisteredPeer(PLATFORM_ID, "198.51.100.27"));
    }

    @Test
    void registeredPeerCacheReadFailureFailsClosedAndStillReleasesTheLock() {
        putOwnerAndRuntime(ownerFor(platform), registeredRuntime(PLATFORM_ID, "198.51.100.27"));
        doThrow(new IllegalStateException("synthetic Redis hGet failure"))
                .when(manager).getRegisterOwnerCache(PLATFORM_ID);

        assertFalse(service.isRegisteredPeer(PLATFORM_ID, "198.51.100.27"));

        verify(distributedLock).releaseLock(any(String.class));
    }

    @Test
    void finalFailureAndTimeoutCleanOnlyTheTransactionWhileStopCannotBeRevived() throws Exception {
        CompletableFuture<SipSubscribe.EventResult<?>> failed = startWithPendingFuture();
        failed.complete(eventResult(response(CALL_ID, 1L, cacheStore.get(PLATFORM_ID).getFromTag(),
                Response.FORBIDDEN, "198.51.100.27", 5060, null, null)));
        assertRetryWaitClean();
        assertFalse(service.isRegistered(PLATFORM_ID));

        CompletableFuture<SipSubscribe.EventResult<?>> timedOut = startWithPendingFuture();
        timedOut.completeExceptionally(new TimeoutException("synthetic timeout"));
        assertRetryWaitClean();

        CompletableFuture<SipSubscribe.EventResult<?>> pending = startWithPendingFuture();
        assertFalse(pending.isDone());
        when(sipSender.getNewCallIdHeader("10.0.0.10", "UDP")).thenReturn(callIdHeader);
        service.stopCascade(PLATFORM_ID);
        assertNull(cacheStore.get(PLATFORM_ID));
        verify(commander).unregister(any(VideoPlatform.class), eq(callIdHeader));
        pending.completeExceptionally(new TimeoutException("late timeout after explicit stop"));
        assertNull(cacheStore.get(PLATFORM_ID), "late completion must not resurrect a stopped cascade");
    }

    @Test
    void retryWaitHonorsDeadlineThenStartsANewPendingTransaction() throws Exception {
        CompletableFuture<SipSubscribe.EventResult<?>> failed = startWithPendingFuture();
        failed.complete(eventResult(response(CALL_ID, 1L, cacheStore.get(PLATFORM_ID).getFromTag(),
                Response.FORBIDDEN, "198.51.100.27", 5060, null, null)));
        CombinedRegisterFixture retry = assertRetryWaitClean();
        clearInvocations(commander);

        service.refreshRegistrations();
        verify(commander, never()).registerAsync(any(), any(), any(), anyLong());
        assertEquals(PlatformRegisterRuntimeCache.RegistrationState.RETRY_WAIT,
                cacheStore.get(PLATFORM_ID).getState());

        retry.setNextRetryAt(System.currentTimeMillis() - 1L);
        putCombinedCache(retry);
        CompletableFuture<SipSubscribe.EventResult<?>> reattempt = new CompletableFuture<>();
        when(commander.registerAsync(any(VideoPlatform.class), eq(callIdHeader),
                any(String.class), eq(1L))).thenReturn(reattempt);

        service.refreshRegistrations();

        verify(commander).registerAsync(any(VideoPlatform.class), eq(callIdHeader),
                any(String.class), eq(1L));
        CombinedRegisterFixture pending = cacheStore.get(PLATFORM_ID);
        assertEquals(PlatformRegisterRuntimeCache.RegistrationState.PENDING, pending.getState());
        assertEquals(CALL_ID, pending.getCallId());
        assertNotNull(pending.getNextRetryAt());
        assertTrue(pending.getNextRetryAt() > System.currentTimeMillis());
    }

    @Test
    void pendingSchedulerWaitsForDeadlineThenReplacesAttemptAndIgnoresOldFuture() {
        CompletableFuture<SipSubscribe.EventResult<?>> oldFuture = startWithPendingFuture();
        CombinedRegisterFixture oldPending = cacheStore.get(PLATFORM_ID);
        clearInvocations(commander);

        service.refreshRegistrations();
        verify(commander, never()).registerAsync(any(), any(), any(), anyLong());
        assertSame(oldPending, cacheStore.get(PLATFORM_ID));

        oldPending.setNextRetryAt(System.currentTimeMillis() - 1L);
        putCombinedCache(oldPending);
        CallIdHeader replacementCallId = mock(CallIdHeader.class);
        when(replacementCallId.getCallId()).thenReturn("register-timeout-retry@127.0.0.1");
        when(sipSender.getNewCallIdHeader("10.0.0.10", "UDP")).thenReturn(replacementCallId);
        CompletableFuture<SipSubscribe.EventResult<?>> replacementFuture = new CompletableFuture<>();
        when(commander.registerAsync(any(VideoPlatform.class), eq(replacementCallId),
                any(String.class), eq(1L))).thenReturn(replacementFuture);

        service.refreshRegistrations();

        CombinedRegisterFixture replacement = cacheStore.get(PLATFORM_ID);
        assertEquals(PlatformRegisterRuntimeCache.RegistrationState.PENDING, replacement.getState());
        assertEquals("register-timeout-retry@127.0.0.1", replacement.getCallId());
        assertTrue(replacement.getNextRetryAt() > System.currentTimeMillis());
        oldFuture.completeExceptionally(new TimeoutException("old attempt completed after replacement"));
        assertSame(replacement, cacheStore.get(PLATFORM_ID));
        assertEquals(PlatformRegisterRuntimeCache.RegistrationState.PENDING, replacement.getState());
    }

    @Test
    void lateFailureFromReplacedAttemptCannotMoveTheNewAttemptToRetryWait() {
        CompletableFuture<SipSubscribe.EventResult<?>> oldAttempt = startWithPendingFuture();
        CallIdHeader newCallId = mock(CallIdHeader.class);
        when(newCallId.getCallId()).thenReturn("register-72@127.0.0.1");
        when(sipSender.getNewCallIdHeader("10.0.0.10", "UDP")).thenReturn(newCallId);
        CompletableFuture<SipSubscribe.EventResult<?>> newAttempt = new CompletableFuture<>();
        when(commander.registerAsync(eq(platform), eq(newCallId), any(String.class), eq(1L)))
                .thenReturn(newAttempt);

        service.startCascade(platform);
        CombinedRegisterFixture current = cacheStore.get(PLATFORM_ID);
        assertEquals("register-72@127.0.0.1", current.getCallId());
        assertEquals(PlatformRegisterRuntimeCache.RegistrationState.PENDING, current.getState());

        oldAttempt.completeExceptionally(new TimeoutException("late failure from replaced transaction"));

        assertSame(current, cacheStore.get(PLATFORM_ID));
        assertEquals(PlatformRegisterRuntimeCache.RegistrationState.PENDING, current.getState());
        assertEquals("register-72@127.0.0.1", current.getCallId());
    }

    @Test
    void keepaliveRechecksUnderLockAndNeverWritesAStaleTraversalSnapshot() {
        CombinedRegisterFixture staleRegistered = CombinedRegisterFixture.builder()
                .platformId(PLATFORM_ID)
                .tenantId(TENANT_ID)
                .state(PlatformRegisterRuntimeCache.RegistrationState.REGISTERED)
                .remoteIp("198.51.100.27")
                .expiresAt(System.currentTimeMillis() + 60_000L)
                .build();
        CombinedRegisterFixture currentPending = CombinedRegisterFixture.builder()
                .platformId(PLATFORM_ID)
                .tenantId(TENANT_ID)
                .state(PlatformRegisterRuntimeCache.RegistrationState.PENDING)
                .callId("newer-call-id")
                .fromTag("newer-from-tag")
                .cseq(1L)
                .nextRetryAt(System.currentTimeMillis() + 30_000L)
                .build();
        putCombinedCache(currentPending);
        when(manager.listAllRegisterOwners()).thenReturn(List.of(toOwner(staleRegistered)));
        clearInvocations(manager, commander);

        service.sendKeepalives();

        verify(commander, never()).keepalive(any());
        verify(manager, never()).touchRegisterRuntimeTtl();
        verify(manager, never()).putRegisterRuntimeCache(anyLong(), any());
        assertSame(currentPending, cacheStore.get(PLATFORM_ID));
    }

    @Test
    void validKeepaliveTouchesOnlyHashTtl() {
        CombinedRegisterFixture registered = CombinedRegisterFixture.builder()
                .platformId(PLATFORM_ID)
                .tenantId(TENANT_ID)
                .serverGbId(platform.getServerGbId())
                .state(PlatformRegisterRuntimeCache.RegistrationState.REGISTERED)
                .remoteIp("198.51.100.27")
                .expiresAt(System.currentTimeMillis() + 60_000L)
                .build();
        putCombinedCache(registered);
        clearInvocations(manager, commander);

        service.sendKeepalives();

        verify(commander).keepalive(any(VideoPlatform.class));
        verify(manager).touchRegisterRuntimeTtl();
        verify(manager, never()).putRegisterRuntimeCache(anyLong(), any());
        assertSame(registered, cacheStore.get(PLATFORM_ID));
    }

    @Test
    void twoSchedulersSerializeAndOnlyOneCanReplaceTheSameDueSnapshot() throws Exception {
        CombinedRegisterFixture retry = CombinedRegisterFixture.builder()
                .platformId(PLATFORM_ID)
                .tenantId(TENANT_ID)
                .serverGbId(platform.getServerGbId())
                .serverGbDomain(platform.getServerGbDomain())
                .serverIp(platform.getServerIp())
                .serverPort(platform.getServerPort())
                .deviceGbId(platform.getDeviceGbId())
                .transport("UDP")
                .sipIp("10.0.0.10")
                .sipPort(5060)
                .registerExpires(3600)
                .state(PlatformRegisterRuntimeCache.RegistrationState.RETRY_WAIT)
                .nextRetryAt(System.currentTimeMillis() - 1L)
                .build();
        putCombinedCache(retry);
        CountDownLatch bothTraversalsCaptured = new CountDownLatch(2);
        when(manager.listAllRegisterOwners()).thenAnswer(invocation -> {
            bothTraversalsCaptured.countDown();
            if (!bothTraversalsCaptured.await(3, TimeUnit.SECONDS)) {
                throw new AssertionError("both schedulers did not capture the due snapshot");
            }
            return List.of(toOwner(retry));
        });

        DistributedLock sharedLock = mock(DistributedLock.class);
        ReentrantLock processLock = new ReentrantLock();
        CountDownLatch blockedContender = new CountDownLatch(1);
        when(sharedLock.lock(any(String.class), anyLong(), anyInt(), anyLong())).thenAnswer(invocation -> {
            if (!processLock.tryLock()) {
                blockedContender.countDown();
                processLock.lock();
            }
            return true;
        });
        when(sharedLock.releaseLock(any(String.class))).thenAnswer(invocation -> {
            processLock.unlock();
            return true;
        });
        PlatformRegisterService firstInstance = constructService(sharedLock);
        PlatformRegisterService secondInstance = constructService(sharedLock);
        CompletableFuture<SipSubscribe.EventResult<?>> pendingFuture = new CompletableFuture<>();
        CountDownLatch firstSendEntered = new CountDownLatch(1);
        CountDownLatch allowFirstSendToReturn = new CountDownLatch(1);
        when(commander.registerAsync(any(VideoPlatform.class), eq(callIdHeader),
                any(String.class), eq(1L))).thenAnswer(invocation -> {
                    firstSendEntered.countDown();
                    if (!allowFirstSendToReturn.await(3, TimeUnit.SECONDS)) {
                        throw new AssertionError("first scheduler send was not released");
                    }
                    return pendingFuture;
                });
        clearInvocations(commander);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> firstRun = pool.submit(firstInstance::refreshRegistrations);
            Future<?> secondRun = pool.submit(secondInstance::refreshRegistrations);
            assertTrue(firstSendEntered.await(3, TimeUnit.SECONDS));
            assertTrue(blockedContender.await(3, TimeUnit.SECONDS));
            allowFirstSendToReturn.countDown();
            firstRun.get(5, TimeUnit.SECONDS);
            secondRun.get(5, TimeUnit.SECONDS);
        } finally {
            allowFirstSendToReturn.countDown();
            pool.shutdownNow();
        }

        verify(commander, times(1)).registerAsync(any(VideoPlatform.class), eq(callIdHeader),
                any(String.class), eq(1L));
        CombinedRegisterFixture pending = cacheStore.get(PLATFORM_ID);
        assertEquals(PlatformRegisterRuntimeCache.RegistrationState.PENDING, pending.getState());
        assertEquals(CALL_ID, pending.getCallId());
    }

    @Test
    void duplicateOkIsIdempotent() throws Exception {
        startWithPendingFuture();
        CombinedRegisterFixture pending = cacheStore.get(PLATFORM_ID);
        ResponseEvent ok = response(CALL_ID, 1L, pending.getFromTag(), Response.OK,
                "198.51.100.27", 5060, null, 120);

        service.handleRegisterResponse(ok);
        CombinedRegisterFixture first = cacheStore.get(PLATFORM_ID);
        long registeredAt = first.getRegisteredAt();
        long expiresAt = first.getExpiresAt();
        Thread.sleep(2L);
        service.handleRegisterResponse(ok);

        CombinedRegisterFixture duplicate = cacheStore.get(PLATFORM_ID);
        assertEquals(registeredAt, duplicate.getRegisteredAt());
        assertEquals(expiresAt, duplicate.getExpiresAt());
        assertEquals("198.51.100.27", duplicate.getRemoteIp());
    }

    @Test
    void asyncCallbackRestoresCallingThreadTenantContext() throws Exception {
        CompletableFuture<SipSubscribe.EventResult<?>> first = startWithPendingFuture();
        String fromTag = cacheStore.get(PLATFORM_ID).getFromTag();
        ContextUtil.setTenantId(9999L);

        first.complete(eventResult(response(CALL_ID, 1L, fromTag, Response.OK,
                "198.51.100.27", 5060, null, 120)));

        assertEquals(TENANT_ID, tenantSeenOnRegisteredWrite.get(),
                "response mutation must execute under the platform tenant");
        assertEquals(9999L, ContextUtil.getTenantId(),
                "completion must restore the thread context it temporarily replaced");
    }

    private PlatformRegisterOwnerCache ownerFor(VideoPlatform value) {
        return PlatformRegisterOwnerCache.builder()
                .platformId(value.getId())
                .tenantId(TENANT_ID)
                .createdOrgId(value.getCreatedOrgId())
                .serverGbId(value.getServerGbId())
                .serverGbDomain(value.getServerGbDomain())
                .serverIp(value.getServerIp())
                .serverPort(value.getServerPort())
                .deviceGbId(value.getDeviceGbId())
                .transport(value.getTransport())
                .sipIp(value.getSipIp())
                .sipPort(value.getSipPort())
                .expires(value.getExpires())
                .registerExpires(value.getRegisterExpires())
                .build();
    }

    private PlatformRegisterRuntimeCache pendingRuntime(Long platformId, String callId,
                                                        String fromTag, long cseq,
                                                        int requestedExpires) {
        return PlatformRegisterRuntimeCache.builder()
                .platformId(platformId)
                .callId(callId)
                .fromTag(fromTag)
                .cseq(cseq)
                .state(PlatformRegisterRuntimeCache.RegistrationState.PENDING)
                .nextRetryAt(System.currentTimeMillis() + 30_000L)
                .requestedExpires(requestedExpires)
                .build();
    }

    private PlatformRegisterRuntimeCache registeredRuntime(Long platformId, String remoteIp) {
        return PlatformRegisterRuntimeCache.builder()
                .platformId(platformId)
                .callId(CALL_ID)
                .fromTag("registered-from")
                .cseq(1L)
                .state(PlatformRegisterRuntimeCache.RegistrationState.REGISTERED)
                .requestedExpires(3600)
                .registeredAt(System.currentTimeMillis())
                .expiresAt(System.currentTimeMillis() + 60_000L)
                .effectiveExpires(60)
                .remoteIp(remoteIp)
                .remotePort(5060)
                .build();
    }

    private void putOwnerAndRuntime(PlatformRegisterOwnerCache owner,
                                    PlatformRegisterRuntimeCache runtime) {
        ownerStore.put(owner.getPlatformId(), owner);
        runtimeStore.put(runtime.getPlatformId(), runtime);
        mergeOwner(owner);
        mergeRuntime(runtime);
    }

    private CallIdHeader callId(String value) {
        CallIdHeader header = mock(CallIdHeader.class);
        when(header.getCallId()).thenReturn(value);
        return header;
    }

    private void installCallerState() {
        ContextUtil.remove();
        ContextUtil.setTenantId(999L);
        ContextUtil.setCurrentCompanyId(998L);
        ContextUtil.setCurrentDeptId(997L);
        ContextUtil.setToken("caller-token");
        MDC.clear();
        MDC.put("caller-mdc", "preserve");
    }

    private List<Object> currentIdentity() {
        return Arrays.asList(ContextUtil.getTenantId(), ContextUtil.getCurrentCompanyId(),
                ContextUtil.getCurrentDeptId(), ContextUtil.getToken());
    }

    private VideoPlatform copyPlatform(VideoPlatform source, Long id, Long organizationId,
                                       String username, String password) {
        VideoPlatform copy = source.toBuilder()
                .createdOrgId(organizationId)
                .username(username)
                .password(password)
                .build();
        copy.setId(id);
        return copy;
    }

    private PlatformRegisterService constructService(DistributedLock lock) {
        Constructor<?> constructor = Arrays.stream(PlatformRegisterService.class.getConstructors())
                .filter(candidate -> Arrays.asList(candidate.getParameterTypes())
                        .contains(VideoPlatformManager.class))
                .max((left, right) -> Integer.compare(left.getParameterCount(), right.getParameterCount()))
                .orElseThrow(() -> new AssertionError("PlatformRegisterService constructor is missing"));
        Object[] arguments = Arrays.stream(constructor.getParameterTypes())
                .map(type -> dependency(type, lock))
                .toArray();
        try {
            return (PlatformRegisterService) constructor.newInstance(arguments);
        } catch (ReflectiveOperationException reflectionFailure) {
            throw new AssertionError("PlatformRegisterService constructor could not be invoked", reflectionFailure);
        }
    }

    private Object dependency(Class<?> type, DistributedLock lock) {
        if (type == PlatformCascadeCommander.class) {
            return commander;
        }
        if (type == SIPSender.class) {
            return sipSender;
        }
        if (type == TenantSipConfigProvider.class) {
            return tenantSipConfigProvider;
        }
        if (type == VideoPlatformManager.class) {
            return manager;
        }
        if (type == VideoPlatformService.class) {
            return platformService;
        }
        if (type == DistributedLock.class) {
            return lock;
        }
        throw new AssertionError("Unexpected PlatformRegisterService dependency: " + type.getName());
    }

    /**
     * Keeps legacy combined-cache state-machine fixtures executable while owner and runtime state
     * are modeled separately. The split-cache contract assertions below still reject every
     * production invocation of the legacy Manager API.
     */
    private void putCombinedCache(CombinedRegisterFixture cache) {
        cacheStore.put(cache.getPlatformId(), cache);
        ownerStore.put(cache.getPlatformId(), toOwner(cache));
        runtimeStore.put(cache.getPlatformId(), toRuntime(cache));
    }

    private PlatformRegisterOwnerCache toOwner(CombinedRegisterFixture cache) {
        VideoPlatform database = databaseStore.get(cache.getPlatformId());
        Long organizationId = database == null ? ORG_ID : database.getCreatedOrgId();
        return PlatformRegisterOwnerCache.builder()
                .platformId(cache.getPlatformId())
                .tenantId(cache.getTenantId())
                .createdOrgId(organizationId)
                .serverGbId(cache.getServerGbId())
                .serverGbDomain(cache.getServerGbDomain())
                .serverIp(cache.getServerIp())
                .serverPort(cache.getServerPort())
                .deviceGbId(cache.getDeviceGbId())
                .transport(cache.getTransport())
                .sipIp(cache.getSipIp())
                .sipPort(cache.getSipPort())
                .expires(cache.getExpires())
                .registerExpires(cache.getRegisterExpires())
                .build();
    }

    private PlatformRegisterRuntimeCache toRuntime(CombinedRegisterFixture cache) {
        return PlatformRegisterRuntimeCache.builder()
                .platformId(cache.getPlatformId())
                .callId(cache.getCallId())
                .fromTag(cache.getFromTag())
                .cseq(cache.getCseq())
                .authorizationRetried(cache.isAuthorizationRetried())
                .state(cache.getState())
                .nextRetryAt(cache.getNextRetryAt())
                .requestedExpires(cache.getRegisterExpires())
                .registeredAt(cache.getRegisteredAt())
                .expiresAt(cache.getExpiresAt())
                .effectiveExpires(cache.getEffectiveExpires())
                .remoteIp(cache.getRemoteIp())
                .remotePort(cache.getRemotePort())
                .build();
    }

    private void mergeOwner(PlatformRegisterOwnerCache owner) {
        CombinedRegisterFixture cache = cacheStore.computeIfAbsent(owner.getPlatformId(), ignored ->
                CombinedRegisterFixture.builder().platformId(owner.getPlatformId()).build());
        cache.setTenantId(owner.getTenantId());
        cache.setServerGbId(owner.getServerGbId());
        cache.setServerGbDomain(owner.getServerGbDomain());
        cache.setServerIp(owner.getServerIp());
        cache.setServerPort(owner.getServerPort());
        cache.setDeviceGbId(owner.getDeviceGbId());
        cache.setTransport(owner.getTransport());
        cache.setSipIp(owner.getSipIp());
        cache.setSipPort(owner.getSipPort());
        cache.setExpires(owner.getExpires());
        cache.setRegisterExpires(owner.getRegisterExpires());
    }

    private void mergeRuntime(PlatformRegisterRuntimeCache runtime) {
        CombinedRegisterFixture cache = cacheStore.computeIfAbsent(runtime.getPlatformId(), ignored ->
                CombinedRegisterFixture.builder().platformId(runtime.getPlatformId()).build());
        cache.setCallId(runtime.getCallId());
        cache.setFromTag(runtime.getFromTag());
        cache.setCseq(runtime.getCseq());
        cache.setAuthorizationRetried(runtime.isAuthorizationRetried());
        cache.setState(runtime.getState() == null ? null
                : PlatformRegisterRuntimeCache.RegistrationState.valueOf(runtime.getState().name()));
        cache.setNextRetryAt(runtime.getNextRetryAt());
        cache.setRegisterExpires(runtime.getRequestedExpires());
        cache.setRegisteredAt(runtime.getRegisteredAt());
        cache.setExpiresAt(runtime.getExpiresAt());
        cache.setEffectiveExpires(runtime.getEffectiveExpires());
        cache.setRemoteIp(runtime.getRemoteIp());
        cache.setRemotePort(runtime.getRemotePort());
    }

    private CompletableFuture<SipSubscribe.EventResult<?>> startWithPendingFuture() {
        CompletableFuture<SipSubscribe.EventResult<?>> future = new CompletableFuture<>();
        when(commander.registerAsync(eq(platform), eq(callIdHeader), any(String.class), eq(1L)))
                .thenReturn(future);
        service.startCascade(platform);
        return future;
    }

    private void putRegisteredPeer(String remoteIp) {
        putCombinedCache(CombinedRegisterFixture.builder()
                .platformId(PLATFORM_ID)
                .tenantId(TENANT_ID)
                .state(PlatformRegisterRuntimeCache.RegistrationState.REGISTERED)
                .remoteIp(remoteIp)
                .expiresAt(System.currentTimeMillis() + 60_000L)
                .build());
    }

    private CombinedRegisterFixture assertRetryWaitClean() {
        CombinedRegisterFixture retry = cacheStore.get(PLATFORM_ID);
        assertNotNull(retry);
        assertEquals(PlatformRegisterRuntimeCache.RegistrationState.RETRY_WAIT, retry.getState());
        assertNull(retry.getCallId());
        assertNull(retry.getFromTag());
        assertNull(retry.getCseq());
        assertFalse(retry.isAuthorizationRetried());
        assertNull(retry.getRegisteredAt());
        assertNull(retry.getExpiresAt());
        assertNull(retry.getEffectiveExpires());
        assertNull(retry.getRemoteIp());
        assertNull(retry.getRemotePort());
        assertNotNull(retry.getNextRetryAt());
        assertEquals(platform.getServerGbId(), retry.getServerGbId(),
                "desired platform snapshot must survive a failed transaction");
        return retry;
    }

    private SipSubscribe.EventResult<ResponseEvent> eventResult(ResponseEvent event) {
        return new SipSubscribe.EventResult<>(event);
    }

    private ResponseEvent response(String callId, long cseq, String fromTag, int status,
                                   String remoteIp, Integer remotePort,
                                   WWWAuthenticateHeader challenge) throws Exception {
        return response(callId, cseq, fromTag, status, remoteIp, remotePort, challenge, null);
    }

    private ResponseEvent response(String callId, long cseq, String fromTag, int status,
                                   String remoteIp, Integer remotePort,
                                   WWWAuthenticateHeader challenge, Integer expires) throws Exception {
        SIPResponse response = mock(SIPResponse.class);
        CallIdHeader callIdHeader = mock(CallIdHeader.class);
        CSeqHeader cSeqHeader = mock(CSeqHeader.class);
        FromHeader fromHeader = mock(FromHeader.class);
        when(callIdHeader.getCallId()).thenReturn(callId);
        when(cSeqHeader.getMethod()).thenReturn(Request.REGISTER);
        lenient().when(cSeqHeader.getSeqNumber()).thenReturn(cseq);
        lenient().when(fromHeader.getTag()).thenReturn(fromTag);
        when(response.getCallIdHeader()).thenReturn(callIdHeader);
        when(response.getCSeqHeader()).thenReturn(cSeqHeader);
        lenient().when(response.getFromHeader()).thenReturn(fromHeader);
        lenient().when(response.getStatusCode()).thenReturn(status);
        lenient().when(response.getReasonPhrase()).thenReturn("test-response");
        if (remoteIp != null) {
            lenient().when(response.getRemoteAddress()).thenReturn(InetAddress.getByName(remoteIp));
        }
        lenient().when(response.getRemotePort()).thenReturn(remotePort == null ? -1 : remotePort);
        if (challenge != null) {
            lenient().when(response.getHeader(WWWAuthenticateHeader.NAME)).thenReturn(challenge);
        }
        if (expires != null) {
            ExpiresHeader expiresHeader = mock(ExpiresHeader.class);
            lenient().when(expiresHeader.getExpires()).thenReturn(expires);
            lenient().when(response.getHeader(ExpiresHeader.NAME)).thenReturn(expiresHeader);
        }
        return new ResponseEvent(this, null, null, response);
    }

}
