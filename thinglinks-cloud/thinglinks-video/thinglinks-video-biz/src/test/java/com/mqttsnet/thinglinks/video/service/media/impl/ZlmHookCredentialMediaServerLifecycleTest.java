package com.mqttsnet.thinglinks.video.service.media.impl;

import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.video.dto.media.VideoMediaServerResultDTO;
import com.mqttsnet.thinglinks.video.entity.media.VideoMediaServer;
import com.mqttsnet.thinglinks.video.manager.hook.ZlmHookCredentialManager;
import com.mqttsnet.thinglinks.video.manager.media.VideoMediaServerManager;
import com.mqttsnet.thinglinks.video.media.common.MediaNodeServiceFactory;
import com.mqttsnet.thinglinks.video.service.anytenant.ZlmMediaServerOpenAnyTenantService;
import com.mqttsnet.thinglinks.video.service.support.ZlmHookTokenService;
import com.mqttsnet.thinglinks.video.service.support.ZlmHookCredentialLifecycleService;
import com.mqttsnet.thinglinks.video.vo.update.media.VideoMediaServerUpdateVO;
import com.mqttsnet.thinglinks.video.vo.save.media.VideoMediaServerSaveVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.function.Supplier;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ZlmHookCredentialMediaServerLifecycleTest {

    private static final long TENANT = 41L;
    private static final long ORG = 4101L;
    private static final String MEDIA = "zlm-a@41";
    private static final String NEW_MEDIA = "zlm-b@41";
    private static final String OLD_SECRET = "old-secret";
    private static final String NEW_SECRET = "new-secret";

    private VideoMediaServerManager mediaManager;
    private ZlmMediaServerOpenAnyTenantService openService;
    private ZlmHookCredentialManager credentialManager;
    private ZlmHookTokenService tokenService;
    private ZlmHookCredentialLifecycleService lifecycleService;
    private VideoMediaServerServiceImpl service;

    @BeforeEach
    void setUp() {
        mediaManager = mock(VideoMediaServerManager.class);
        openService = mock(ZlmMediaServerOpenAnyTenantService.class);
        credentialManager = mock(ZlmHookCredentialManager.class);
        lifecycleService = mock(ZlmHookCredentialLifecycleService.class);
        tokenService = new ZlmHookTokenService();
        service = new VideoMediaServerServiceImpl(
                openService, mock(MediaNodeServiceFactory.class), credentialManager,
                tokenService, lifecycleService,
                mock(org.springframework.context.ApplicationEventPublisher.class));
        lenient().when(lifecycleService.withLock(anyLong(), any(), any())).thenAnswer(invocation ->
                invocation.<Supplier<?>>getArgument(2).get());
        lenient().when(lifecycleService.withLocks(anyLong(), any(), any())).thenAnswer(invocation ->
                invocation.<Supplier<?>>getArgument(2).get());
        ReflectionTestUtils.setField(service, "superManager", mediaManager);
        ContextUtil.setTenantId(TENANT);
        ContextUtil.setCurrentCompanyId(ORG);
        ContextUtil.setCurrentDeptId(ORG);
    }

    @AfterEach
    void tearDown() {
        ContextUtil.remove();
    }

    @Test
    void updateInvalidatesOldTokenWithNewPendingBeforeTheDatabaseWrite() {
        VideoMediaServer existing = existing(MEDIA, OLD_SECRET);
        when(mediaManager.getById(1L)).thenReturn(existing);
        when(openService.checkMediaServerConfig("127.0.0.1", 80, NEW_SECRET))
                .thenReturn(checked(MEDIA));
        when(mediaManager.updateById(any())).thenReturn(true);
        String newToken = tokenService.deriveToken(NEW_SECRET, MEDIA);

        service.updateMediaServer(updateVo());

        InOrder order = inOrder(credentialManager, mediaManager);
        order.verify(credentialManager).putPending(MEDIA, TENANT, ORG, newToken);
        order.verify(mediaManager).updateById(any());
    }

    @Test
    void ordinaryUpdateWithTheSameCredentialKeepsTheActiveHookToken() {
        VideoMediaServer existing = existing(MEDIA, OLD_SECRET);
        when(mediaManager.getById(1L)).thenReturn(existing);
        when(openService.checkMediaServerConfig("127.0.0.1", 80, OLD_SECRET))
                .thenReturn(checked(MEDIA));
        when(mediaManager.updateById(any())).thenReturn(true);

        service.updateMediaServer(updateVo(OLD_SECRET));

        verifyNoInteractions(credentialManager);
        verify(mediaManager).updateById(any());
    }

    @Test
    void saveCreatesPendingCredentialAfterProbeAndBeforeDatabaseInsert() {
        when(openService.checkMediaServerConfig("127.0.0.1", 80, NEW_SECRET))
                .thenReturn(checked(MEDIA));
        when(mediaManager.save(any())).thenReturn(true);
        String token = tokenService.deriveToken(NEW_SECRET, MEDIA);

        service.saveMediaServer(saveVo());

        InOrder order = inOrder(credentialManager, mediaManager);
        order.verify(credentialManager).putPending(MEDIA, TENANT, ORG, token);
        order.verify(mediaManager).save(any());
    }

    @Test
    void saveWithoutAutoConfigStoresTheNodeWithAutoConfigEnabled() {
        when(openService.checkMediaServerConfig("127.0.0.1", 80, NEW_SECRET))
                .thenReturn(checked(MEDIA));
        when(mediaManager.save(any())).thenReturn(true);

        service.saveMediaServer(saveVo());

        // 不带这个字段保存时若落成关闭，心跳不会下发配置，派生的凭据永远激活不了
        ArgumentCaptor<VideoMediaServer> saved = ArgumentCaptor.forClass(VideoMediaServer.class);
        verify(mediaManager).save(saved.capture());
        assertEquals(Boolean.TRUE, saved.getValue().getAutoConfig());
    }

    @Test
    void zlmNodeCannotBeSavedWithAutoConfigDisabled() {
        VideoMediaServerSaveVO saveVO = saveVo();
        saveVO.setAutoConfig(false);

        assertThrows(BizException.class, () -> service.saveMediaServer(saveVO));

        verifyNoInteractions(credentialManager);
        verify(mediaManager, never()).save(any());
    }

    @Test
    void zlmNodeCannotBeUpdatedToAutoConfigDisabled() {
        VideoMediaServerUpdateVO updateVO = updateVo();
        updateVO.setAutoConfig(false);

        assertThrows(BizException.class, () -> service.updateMediaServer(updateVO));

        verifyNoInteractions(credentialManager);
        verify(mediaManager, never()).updateById(any());
    }

    @Test
    void changingMediaIdentificationRevokesOldOwnerThenCreatesNewPendingBeforeDbWrite() {
        VideoMediaServer existing = existing(MEDIA, OLD_SECRET);
        when(mediaManager.getById(1L)).thenReturn(existing);
        when(openService.checkMediaServerConfig("127.0.0.1", 80, NEW_SECRET))
                .thenReturn(checked(NEW_MEDIA));
        when(mediaManager.updateById(any())).thenReturn(true);
        String oldToken = tokenService.deriveToken(OLD_SECRET, MEDIA);
        String newToken = tokenService.deriveToken(NEW_SECRET, NEW_MEDIA);
        when(credentialManager.revoke(MEDIA, TENANT, ORG, oldToken)).thenReturn(true);

        service.updateMediaServer(updateVo());

        InOrder order = inOrder(credentialManager, mediaManager);
        order.verify(credentialManager).revoke(MEDIA, TENANT, ORG, oldToken);
        order.verify(credentialManager).putPending(NEW_MEDIA, TENANT, ORG, newToken);
        order.verify(mediaManager).updateById(any());
    }

    @Test
    void deleteRevokesExactCredentialBeforeDeletingDatabaseRow() {
        VideoMediaServer existing = existing(MEDIA, OLD_SECRET);
        when(mediaManager.getById(1L)).thenReturn(existing);
        when(mediaManager.removeById(1L)).thenReturn(true);
        String token = tokenService.deriveToken(OLD_SECRET, MEDIA);
        when(credentialManager.revoke(MEDIA, TENANT, ORG, token)).thenReturn(true);

        service.deleteMediaServer(1L);

        InOrder order = inOrder(credentialManager, mediaManager);
        order.verify(credentialManager).revoke(MEDIA, TENANT, ORG, token);
        order.verify(mediaManager).removeById(1L);
    }

    @Test
    void revokeMismatchOrRedisFailureFailsClosedBeforeDbMutation() {
        VideoMediaServer existing = existing(MEDIA, OLD_SECRET);
        when(mediaManager.getById(1L)).thenReturn(existing);
        String token = tokenService.deriveToken(OLD_SECRET, MEDIA);
        when(credentialManager.revoke(MEDIA, TENANT, ORG, token)).thenReturn(false);

        assertThrows(BizException.class, () -> service.deleteMediaServer(1L));
        verify(mediaManager, never()).removeById(1L);

        when(credentialManager.revoke(MEDIA, TENANT, ORG, token))
                .thenThrow(new IllegalStateException("redis unavailable"));
        assertThrows(IllegalStateException.class, () -> service.deleteMediaServer(1L));
        verify(mediaManager, never()).removeById(1L);
    }

    @Test
    void saveAndMediaChangingUpdateRejectDuplicateMediaInsideTheLifecycleLock() {
        VideoMediaServer conflict = existing(MEDIA, OLD_SECRET);
        conflict.setId(2L);
        when(openService.checkMediaServerConfig("127.0.0.1", 80, NEW_SECRET))
                .thenReturn(checked(MEDIA));
        when(mediaManager.getOwnerByMediaIdentification(MEDIA))
                .thenReturn(conflict);

        assertThrows(BizException.class, () -> service.saveMediaServer(saveVo()));
        verify(credentialManager, never()).putPending(any(), anyLong(), anyLong(), any());
        verify(mediaManager, never()).save(any());

        VideoMediaServer existing = existing(MEDIA, OLD_SECRET);
        VideoMediaServer targetConflict = existing(NEW_MEDIA, OLD_SECRET);
        targetConflict.setId(2L);
        when(mediaManager.getById(1L)).thenReturn(existing);
        when(openService.checkMediaServerConfig("127.0.0.1", 80, NEW_SECRET))
                .thenReturn(checked(NEW_MEDIA));
        when(mediaManager.getOwnerByMediaIdentification(NEW_MEDIA))
                .thenReturn(targetConflict);

        assertThrows(BizException.class, () -> service.updateMediaServer(updateVo()));
        verify(mediaManager, never()).updateById(any());
    }

    @Test
    void coldRedisCannotLetAnotherOrganizationClaimAnExistingDatabaseOwner() {
        ContextUtil.setCurrentCompanyId(ORG + 1);
        ContextUtil.setCurrentDeptId(ORG + 1);
        VideoMediaServer ownerA = existing(MEDIA, OLD_SECRET);
        when(openService.checkMediaServerConfig("127.0.0.1", 80, NEW_SECRET))
                .thenReturn(checked(MEDIA));
        when(mediaManager.getOwnerByMediaIdentification(MEDIA))
                .thenReturn(ownerA);

        assertThrows(BizException.class, () -> service.saveMediaServer(saveVo()));

        verifyNoInteractions(credentialManager);
        verify(mediaManager, never()).save(any());
    }

    @Test
    void anotherTenantSuffixIsRejectedBeforeOwnerLookupOrRedis() {
        when(openService.checkMediaServerConfig("127.0.0.1", 80, NEW_SECRET))
                .thenReturn(checked("zlm-a@42"));

        assertThrows(BizException.class, () -> service.saveMediaServer(saveVo()));

        verify(mediaManager, never())
                .getOwnerByMediaIdentification(any());
        verifyNoInteractions(credentialManager);
    }

    @Test
    void insertAndUpdateUniqueFailuresRevokeOnlyTheirNewPendingToken() {
        String newToken = tokenService.deriveToken(NEW_SECRET, MEDIA);
        when(openService.checkMediaServerConfig("127.0.0.1", 80, NEW_SECRET))
                .thenReturn(checked(MEDIA));
        when(mediaManager.save(any()))
                .thenThrow(new DuplicateKeyException("synthetic insert conflict"));
        when(credentialManager.revoke(MEDIA, TENANT, ORG, newToken)).thenReturn(true);

        assertThrows(DuplicateKeyException.class, () -> service.saveMediaServer(saveVo()));

        InOrder insertOrder = inOrder(credentialManager, mediaManager);
        insertOrder.verify(credentialManager).putPending(MEDIA, TENANT, ORG, newToken);
        insertOrder.verify(mediaManager).save(any());
        insertOrder.verify(credentialManager).revoke(MEDIA, TENANT, ORG, newToken);

        org.mockito.Mockito.clearInvocations(credentialManager, mediaManager, openService);
        VideoMediaServer existing = existing(MEDIA, OLD_SECRET);
        when(mediaManager.getById(1L)).thenReturn(existing);
        when(mediaManager.getOwnerByMediaIdentification(MEDIA))
                .thenReturn(existing);
        when(mediaManager.updateById(any()))
                .thenThrow(new DuplicateKeyException("synthetic update conflict"));

        assertThrows(DuplicateKeyException.class, () -> service.updateMediaServer(updateVo()));

        InOrder updateOrder = inOrder(credentialManager, mediaManager);
        updateOrder.verify(credentialManager).putPending(MEDIA, TENANT, ORG, newToken);
        updateOrder.verify(mediaManager).updateById(any());
        updateOrder.verify(credentialManager).revoke(MEDIA, TENANT, ORG, newToken);
    }

    @Test
    void failedMediaChangeRevokesNewPendingAndLeavesOldDatabaseTruthForHeartbeat() {
        VideoMediaServer existing = existing(MEDIA, OLD_SECRET);
        when(mediaManager.getById(1L)).thenReturn(existing);
        when(openService.checkMediaServerConfig("127.0.0.1", 80, NEW_SECRET))
                .thenReturn(checked(NEW_MEDIA));
        String oldToken = tokenService.deriveToken(OLD_SECRET, MEDIA);
        String newToken = tokenService.deriveToken(NEW_SECRET, NEW_MEDIA);
        when(credentialManager.revoke(MEDIA, TENANT, ORG, oldToken)).thenReturn(true);
        when(credentialManager.revoke(NEW_MEDIA, TENANT, ORG, newToken)).thenReturn(true);
        when(mediaManager.updateById(any()))
                .thenThrow(new DuplicateKeyException("synthetic media change conflict"));

        assertThrows(DuplicateKeyException.class, () -> service.updateMediaServer(updateVo()));

        InOrder order = inOrder(credentialManager, mediaManager);
        order.verify(credentialManager).revoke(MEDIA, TENANT, ORG, oldToken);
        order.verify(credentialManager).putPending(NEW_MEDIA, TENANT, ORG, newToken);
        order.verify(mediaManager).updateById(any());
        order.verify(credentialManager).revoke(NEW_MEDIA, TENANT, ORG, newToken);
        assertEquals(existing, mediaManager.getById(1L));
    }

    @Test
    void uncertainCompensationMismatchKeepsReplacementAndPreservesDatabaseFailure() {
        String token = tokenService.deriveToken(NEW_SECRET, MEDIA);
        when(openService.checkMediaServerConfig("127.0.0.1", 80, NEW_SECRET))
                .thenReturn(checked(MEDIA));
        DuplicateKeyException databaseFailure =
                new DuplicateKeyException("synthetic conflict after pending apply");
        when(mediaManager.save(any())).thenThrow(databaseFailure);
        when(credentialManager.revoke(MEDIA, TENANT, ORG, token)).thenReturn(false);

        DuplicateKeyException observed = assertThrows(
                DuplicateKeyException.class, () -> service.saveMediaServer(saveVo()));

        assertEquals(databaseFailure, observed);
        verify(credentialManager).revoke(MEDIA, TENANT, ORG, token);
    }

    @Test
    void falseDatabaseMutationResultsFailClosedInsteadOfReportingSuccess() {
        when(openService.checkMediaServerConfig("127.0.0.1", 80, NEW_SECRET))
                .thenReturn(checked(MEDIA));
        when(mediaManager.save(any())).thenReturn(false);
        assertThrows(BizException.class, () -> service.saveMediaServer(saveVo()));

        VideoMediaServer existing = existing(MEDIA, OLD_SECRET);
        when(mediaManager.getById(1L)).thenReturn(existing);
        when(mediaManager.updateById(any())).thenReturn(false);
        assertThrows(BizException.class, () -> service.updateMediaServer(updateVo()));

        String oldToken = tokenService.deriveToken(OLD_SECRET, MEDIA);
        when(credentialManager.revoke(MEDIA, TENANT, ORG, oldToken)).thenReturn(true);
        when(mediaManager.removeById(1L)).thenReturn(false);
        assertThrows(BizException.class, () -> service.deleteMediaServer(1L));
    }

    @Test
    void concurrentOrganizationsCannotBothSaveTheSameMediaIdentification() throws Exception {
        Object distributedMediaLock = new Object();
        doAnswer(invocation -> {
            synchronized (distributedMediaLock) {
                return invocation.<Supplier<?>>getArgument(2).get();
            }
        }).when(lifecycleService).withLock(anyLong(), any(), any());
        when(openService.checkMediaServerConfig("127.0.0.1", 80, NEW_SECRET))
                .thenReturn(checked(MEDIA));
        AtomicReference<VideoMediaServer> persisted = new AtomicReference<>();
        when(mediaManager.getOwnerByMediaIdentification(MEDIA))
                .thenAnswer(invocation -> persisted.get());
        when(mediaManager.save(any())).thenAnswer(invocation ->
                persisted.compareAndSet(null, existing(MEDIA, NEW_SECRET)));

        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Boolean>> results = List.of(
                    executor.submit(() -> attemptSaveForOrganization(start, ORG)),
                    executor.submit(() -> attemptSaveForOrganization(start, ORG + 1)));
            start.countDown();

            long successes = 0L;
            for (Future<Boolean> result : results) {
                successes += result.get() ? 1L : 0L;
            }
            org.junit.jupiter.api.Assertions.assertEquals(1L, successes);
            verify(credentialManager, times(1))
                    .putPending(org.mockito.ArgumentMatchers.eq(MEDIA),
                            org.mockito.ArgumentMatchers.eq(TENANT), anyLong(), any());
            verify(mediaManager, times(1)).save(any());
        } finally {
            executor.shutdownNow();
        }
    }

    private boolean attemptSaveForOrganization(CountDownLatch start, long orgId)
            throws InterruptedException {
        start.await();
        ContextUtil.setTenantId(TENANT);
        ContextUtil.setCurrentCompanyId(orgId);
        ContextUtil.setCurrentDeptId(orgId);
        try {
            service.saveMediaServer(saveVo());
            return true;
        } catch (BizException duplicate) {
            return false;
        } finally {
            ContextUtil.remove();
        }
    }

    private VideoMediaServerUpdateVO updateVo() {
        return updateVo(NEW_SECRET);
    }

    private VideoMediaServerUpdateVO updateVo(String secret) {
        return VideoMediaServerUpdateVO.builder()
                .id(1L)
                .appId("live")
                .name("zlm")
                .type("zlm")
                .host("127.0.0.1")
                .httpPort(80)
                .secret(secret)
                .build();
    }

    private VideoMediaServerSaveVO saveVo() {
        return VideoMediaServerSaveVO.builder()
                .appId("live")
                .name("zlm")
                .type("zlm")
                .host("127.0.0.1")
                .httpPort(80)
                .secret(NEW_SECRET)
                .build();
    }

    private VideoMediaServer existing(String media, String secret) {
        VideoMediaServer server = new VideoMediaServer()
                .setMediaIdentification(media)
                .setSecret(secret)
                .setCreatedOrgId(ORG)
                .setHost("127.0.0.1")
                .setHttpPort(80)
                .setType("zlm");
        server.setId(1L);
        return server;
    }

    private VideoMediaServerResultDTO checked(String media) {
        return VideoMediaServerResultDTO.builder()
                .mediaIdentification(media)
                .host("127.0.0.1")
                .httpPort(80)
                .secret(NEW_SECRET)
                .type("zlm")
                .createdOrgId(ORG)
                .build();
    }
}
