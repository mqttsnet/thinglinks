package com.mqttsnet.thinglinks.video.startup;

import com.mqttsnet.basic.cache.lock.DistributedLock;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.video.cache.TenantSipConfig;
import com.mqttsnet.thinglinks.video.cache.TenantSipConfigHolder;
import com.mqttsnet.thinglinks.video.dto.gb28181.cascade.CascadeRecordQuery;
import com.mqttsnet.thinglinks.video.gb28181.service.cascade.CascadeRecordInfoDispatchService;
import com.mqttsnet.thinglinks.video.manager.record.CascadeRecordQueryManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.MDC;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.LongStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CascadeRecordInfoReconcilerTest {

    @AfterEach
    void clear() {
        ContextUtil.remove();
        TenantSipConfigHolder.remove();
        MDC.clear();
    }

    @Test
    void oneTenantFailureDoesNotStarveNextAndPruneContextIsRestored() {
        CascadeRecordQueryManager queries = mock(CascadeRecordQueryManager.class);
        CascadeRecordInfoDispatchService dispatch = mock(CascadeRecordInfoDispatchService.class);
        CascadeRecordInfoReconciler reconciler = new CascadeRecordInfoReconciler(
                queries, dispatch, Runnable::run, alwaysAcquiring());
        CascadeRecordQuery query = query(42L, 420L);
        CascadeRecordQueryManager.TenantPage page = page(41L, 42L);
        when(queries.listTenantRegistrations(16)).thenReturn(page);
        when(queries.listDueForTenant(41L, 256)).thenThrow(new IllegalStateException("tenant A down"));
        when(queries.listDueForTenant(42L, 256)).thenReturn(List.of(
                new CascadeRecordQueryManager.DueDelivery(query, "a".repeat(64))));
        when(dispatch.submit(query, "a".repeat(64))).thenReturn(true);
        doAnswer(invocation -> {
            assertNotNull(ContextUtil.getTenantId());
            assertNull(TenantSipConfigHolder.get());
            assertNotNull(MDC.get(com.mqttsnet.basic.context.ContextConstants.TRACE_ID_HEADER));
            return 0;
        }).when(queries).pruneExpiredActiveQueries(anyInt());

        ContextUtil.setTenantId(999L);
        ContextUtil.setCurrentCompanyId(888L);
        TenantSipConfig previous = TenantSipConfig.builder().sipId("previous").build();
        TenantSipConfigHolder.set(previous);
        MDC.put("caller", "keep");
        reconciler.reconcile();

        verify(dispatch).submit(query, "a".repeat(64));
        assertEquals(999L, ContextUtil.getTenantId());
        assertEquals(888L, ContextUtil.getCurrentCompanyId());
        assertEquals("previous", TenantSipConfigHolder.get().getSipId());
        assertEquals("keep", MDC.get("caller"));
        verify(queries).retireTenantIfInactive(page.tenants().get(0));
        verify(queries).retireTenantIfInactive(page.tenants().get(1));
    }

    @Test
    void applicationRunnerOnlySubmitsRecoveryAndNeverReadsRedisOnStartupThread() {
        CascadeRecordQueryManager queries = mock(CascadeRecordQueryManager.class);
        CascadeRecordInfoDispatchService dispatch = mock(CascadeRecordInfoDispatchService.class);
        List<Runnable> queued = new ArrayList<>();
        CascadeRecordInfoReconciler reconciler = new CascadeRecordInfoReconciler(
                queries, dispatch, queued::add, alwaysAcquiring());
        when(queries.listTenantRegistrations(16))
                .thenReturn(new CascadeRecordQueryManager.TenantPage(List.of(), 0L));

        reconciler.run(null);

        assertEquals(1, queued.size());
        verifyNoInteractions(queries, dispatch);
        queued.removeFirst().run();
        verify(queries).listTenantRegistrations(16);
    }

    @Test
    void rejectedStartupSubmissionClearsCoalescingFenceForTheNextRound() {
        CascadeRecordQueryManager queries = mock(CascadeRecordQueryManager.class);
        CascadeRecordInfoDispatchService dispatch = mock(CascadeRecordInfoDispatchService.class);
        List<Runnable> queued = new ArrayList<>();
        AtomicInteger attempts = new AtomicInteger();
        Executor rejectOnce = task -> {
            if (attempts.getAndIncrement() == 0) {
                throw new RejectedExecutionException("full");
            }
            queued.add(task);
        };
        CascadeRecordInfoReconciler reconciler = new CascadeRecordInfoReconciler(
                queries, dispatch, rejectOnce, alwaysAcquiring());
        when(queries.listTenantRegistrations(16))
                .thenReturn(new CascadeRecordQueryManager.TenantPage(List.of(), 0L));

        reconciler.run(null);
        reconciler.scheduledReconcile();

        assertEquals(2, attempts.get());
        assertEquals(1, queued.size());
        queued.removeFirst().run();
        verify(queries).listTenantRegistrations(16);
    }

    @Test
    void stablePagedRegistryCoversMoreThanOneBatchWithoutSortingOrStarvation() {
        CascadeRecordQueryManager queries = mock(CascadeRecordQueryManager.class);
        CascadeRecordInfoDispatchService dispatch = mock(CascadeRecordInfoDispatchService.class);
        CascadeRecordInfoReconciler reconciler = new CascadeRecordInfoReconciler(
                queries, dispatch, Runnable::run, alwaysAcquiring());
        List<CascadeRecordQueryManager.TenantRegistration> first = registrations(17L, 32L);
        List<CascadeRecordQueryManager.TenantRegistration> second = registrations(1L, 16L);
        when(queries.listTenantRegistrations(16)).thenReturn(
                new CascadeRecordQueryManager.TenantPage(first, 32L),
                new CascadeRecordQueryManager.TenantPage(second, 32L));
        when(queries.listDueForTenant(org.mockito.ArgumentMatchers.anyLong(), anyInt()))
                .thenReturn(List.of());

        reconciler.reconcileRound();
        reconciler.reconcileRound();

        verify(queries, times(2)).listTenantRegistrations(16);
        for (long tenantId = 1L; tenantId <= 32L; tenantId++) {
            verify(queries).listDueForTenant(tenantId, 256);
        }
        verify(dispatch, never()).submit(
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyString());
    }

    private CascadeRecordQueryManager.TenantPage page(long... tenantIds) {
        List<CascadeRecordQueryManager.TenantRegistration> registrations =
                java.util.Arrays.stream(tenantIds)
                        .mapToObj(id -> new CascadeRecordQueryManager.TenantRegistration(id, id * 10L))
                        .toList();
        return new CascadeRecordQueryManager.TenantPage(registrations, registrations.size());
    }

    private List<CascadeRecordQueryManager.TenantRegistration> registrations(long first,
                                                                               long last) {
        return LongStream.rangeClosed(first, last)
                .mapToObj(id -> new CascadeRecordQueryManager.TenantRegistration(id, id * 10L))
                .toList();
    }

    private CascadeRecordQuery query(long tenant, long org) {
        return CascadeRecordQuery.builder().queryId("query").tenantId(tenant)
                .createdOrgId(org).downstreamSn("1").upstreamPlatformId(7L)
                .upstreamPlatformGbId("upper").initialRegisteredPeerIp("198.51.100.27")
                .upstreamSn("2").exposedChannelId("exposed")
                .downstreamDeviceId("device").downstreamChannelId("channel")
                .relationId(71L).relationDeviceChannelId(81L)
                .localSipId("local").localSipHost("198.51.100.8").localSipPort(5070)
                .localSipDomain("3402000000").localSipTransport("UDP")
                .upstreamGbVersion("2016").upstreamServerIp("198.51.100.27")
                .upstreamServerPort(5060).upstreamTransport("UDP")
                .createdAtEpochMillis(1L).expiresAtEpochMillis(2L).build();
    }

    /** 单副本场景的锁替身：总能拿到。跨副本互斥由 skipsTheRoundWhenAnotherNodeHoldsTheLock 覆盖。 */
    private static DistributedLock alwaysAcquiring() {
        DistributedLock lock = mock(DistributedLock.class);
        when(lock.lock(anyString(), anyLong(), anyInt(), anyLong())).thenReturn(true);
        when(lock.releaseLock(anyString())).thenReturn(true);
        return lock;
    }

    @Test
    void skipsTheRoundWhenAnotherNodeHoldsTheLock() {
        CascadeRecordQueryManager queries = mock(CascadeRecordQueryManager.class);
        CascadeRecordInfoDispatchService dispatch = mock(CascadeRecordInfoDispatchService.class);
        DistributedLock lock = mock(DistributedLock.class);
        when(lock.lock(anyString(), anyLong(), anyInt(), anyLong())).thenReturn(false);

        new CascadeRecordInfoReconciler(queries, dispatch, Runnable::run, lock).reconcile();

        // 拿不到锁必须什么都不做：多副本同时扫会对同一批 delivery 重复 dispatch
        verifyNoInteractions(queries, dispatch);
        verify(lock, never()).releaseLock(anyString());
    }

    @Test
    void releasesTheLockEvenWhenTheRoundFails() {
        CascadeRecordQueryManager queries = mock(CascadeRecordQueryManager.class);
        CascadeRecordInfoDispatchService dispatch = mock(CascadeRecordInfoDispatchService.class);
        DistributedLock lock = alwaysAcquiring();
        when(queries.listTenantRegistrations(anyInt()))
                .thenThrow(new IllegalStateException("synthetic registry failure"));

        new CascadeRecordInfoReconciler(queries, dispatch, Runnable::run, lock).reconcile();

        // 不释放就要等满 60 秒租期，期间整个集群都跑不了对账
        verify(lock).releaseLock(anyString());
    }
}
