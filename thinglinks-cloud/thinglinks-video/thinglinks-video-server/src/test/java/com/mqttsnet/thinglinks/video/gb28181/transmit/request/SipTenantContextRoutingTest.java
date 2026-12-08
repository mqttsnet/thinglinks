package com.mqttsnet.thinglinks.video.gb28181.transmit.request;

import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.context.ContextConstants;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.basic.cache.lock.DistributedLock;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.thinglinks.context.ContextAwareExecutor;
import com.mqttsnet.thinglinks.common.lock.video.VideoLockKeyBuilder;
import com.mqttsnet.thinglinks.video.cache.TenantSipConfig;
import com.mqttsnet.thinglinks.video.cache.TenantSipConfigCacheVO;
import com.mqttsnet.thinglinks.video.cache.TenantSipConfigHolder;
import com.mqttsnet.thinglinks.video.config.gb28181.SipConfig;
import com.mqttsnet.thinglinks.video.entity.device.VideoSipConfig;
import com.mqttsnet.thinglinks.video.gb28181.SipLayer;
import com.mqttsnet.thinglinks.video.gb28181.TenantSipConfigProvider;
import com.mqttsnet.thinglinks.video.gb28181.cmd.SipMessageBuilder;
import com.mqttsnet.thinglinks.video.manager.device.VideoSipConfigManager;
import com.mqttsnet.thinglinks.video.mapper.device.VideoSipConfigMapper;
import com.mqttsnet.thinglinks.video.service.device.impl.VideoSipConfigServiceImpl;
import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import gov.nist.javax.sip.message.SIPRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.test.util.ReflectionTestUtils;

import javax.sip.SipFactory;
import javax.sip.header.CallIdHeader;
import java.util.List;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SipTenantContextRoutingTest {

    private static final long TENANT_ID = 42L;
    private static final long ORG_ID = 88L;
    private static final String SIP_ID = "34020000002000000999";
    private static final String DEVICE_ID = "34020000001110000001";

    @BeforeAll
    static void configureSipFactory() {
        SipFactory.getInstance().setPathName("gov.nist");
    }

    @AfterEach
    void clearContext() {
        ContextUtil.remove();
        TenantSipConfigHolder.remove();
    }

    @Test
    void cacheRefreshWithoutCompanyContextReadsAllEnabledOrganizationsInCurrentTenant() {
        VideoSipConfigManager manager = mock(VideoSipConfigManager.class);
        VideoSipConfig first = VideoSipConfig.builder()
                .sipId(SIP_ID)
                .sipDomain("3402000000")
                .status(1)
                .createdOrgId(ORG_ID)
                .build();
        VideoSipConfig second = VideoSipConfig.builder()
                .sipId("44030000002000000999")
                .sipDomain("4403000000")
                .status(1)
                .createdOrgId(99L)
                .build();
        when(manager.listEnabledForCacheRefresh()).thenReturn(List.of(first, second));
        when(manager.listSipConfigCaches()).thenReturn(Map.of(
                SIP_ID, cache(ORG_ID),
                "stale-current-tenant", TenantSipConfigCacheVO.builder()
                        .tenantId(TENANT_ID).createdOrgId(ORG_ID).sipId("stale-current-tenant").build(),
                "other-tenant", TenantSipConfigCacheVO.builder()
                        .tenantId(99L).createdOrgId(999L).sipId("other-tenant").build(),
                "legacy-unowned", TenantSipConfigCacheVO.builder()
                        .sipId("legacy-unowned").build()));
        DistributedLock lock = successfulLock();
        VideoSipConfigServiceImpl service = new VideoSipConfigServiceImpl();
        ReflectionTestUtils.setField(service, "superManager", manager);
        ReflectionTestUtils.setField(service, "distributedLock", lock);
        ContextUtil.setTenantId(TENANT_ID);
        assertNull(ContextUtil.getCurrentCompanyId());

        service.refreshTenantCache(TENANT_ID);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, TenantSipConfigCacheVO>> cached = ArgumentCaptor.forClass(Map.class);
        verify(manager).putSipConfigCaches(cached.capture());
        assertEquals(List.of(TENANT_ID, TENANT_ID),
                cached.getValue().values().stream().map(TenantSipConfigCacheVO::getTenantId).toList());
        assertEquals(List.of(ORG_ID, 99L),
                cached.getValue().values().stream().map(TenantSipConfigCacheVO::getCreatedOrgId).toList());
        @SuppressWarnings("unchecked")
        ArgumentCaptor<java.util.Collection<String>> removed = ArgumentCaptor.forClass(java.util.Collection.class);
        verify(manager).removeSipConfigCaches(removed.capture());
        assertEquals(Set.of("stale-current-tenant"), Set.copyOf(removed.getValue()));
        InOrder refreshOrder = org.mockito.Mockito.inOrder(manager);
        refreshOrder.verify(manager).listEnabledForCacheRefresh();
        refreshOrder.verify(manager).listSipConfigCaches();
        refreshOrder.verify(manager).removeSipConfigCaches(org.mockito.ArgumentMatchers.anyCollection());
        refreshOrder.verify(manager).putSipConfigCaches(anyMap());
        verify(manager).listEnabledForCacheRefresh();
        verify(manager, never()).listEnabled();
        verify(manager, never()).putSipConfigCache(anyString(), org.mockito.ArgumentMatchers.any());
        verify(lock).releaseLock(anyString());
    }

    @Test
    void cacheRefreshMapperAloneIgnoresTenantLineAndSqlExcludesDisabledOrDeletedRows() throws Exception {
        var method = VideoSipConfigMapper.class.getMethod("listEnabledForCacheRefresh");
        InterceptorIgnore ignore = method.getAnnotation(InterceptorIgnore.class);
        assertNotNull(ignore);
        assertEquals("true", ignore.tenantLine());

        try (var stream = Thread.currentThread().getContextClassLoader()
                .getResourceAsStream("mapper_video/base/VideoSipConfigMapper.xml")) {
            assertNotNull(stream);
            String xml = new String(stream.readAllBytes(), StandardCharsets.UTF_8)
                    .replaceAll("\\s+", " ")
                    .toLowerCase();
            assertTrue(xml.contains("<select id=\"listenabledforcacherefresh\""));
            assertTrue(xml.contains("where status = 1 and deleted = 0"));
        }
    }

    @Test
    void cacheRefreshRejectsTenantArgumentThatDoesNotMatchSelectedDatasource() {
        VideoSipConfigManager manager = mock(VideoSipConfigManager.class);
        VideoSipConfigServiceImpl service = new VideoSipConfigServiceImpl();
        ReflectionTestUtils.setField(service, "superManager", manager);
        ReflectionTestUtils.setField(service, "distributedLock", successfulLock());
        ContextUtil.setTenantId(TENANT_ID);

        assertThrows(BizException.class, () -> service.refreshTenantCache(99L));

        verifyNoInteractions(manager);
    }

    @Test
    void cacheRefreshRejectsBaseDatasourcePoolThatDoesNotMatchTenantHeader() {
        VideoSipConfigManager manager = mock(VideoSipConfigManager.class);
        VideoSipConfigServiceImpl service = new VideoSipConfigServiceImpl();
        ReflectionTestUtils.setField(service, "superManager", manager);
        DistributedLock lock = successfulLock();
        ReflectionTestUtils.setField(service, "distributedLock", lock);
        ContextUtil.setTenantId(TENANT_ID);
        ContextUtil.getLocalMap().put(ContextConstants.TENANT_BASE_POOL_NAME_HEADER, "99");

        assertThrows(BizException.class, () -> service.refreshTenantCache(TENANT_ID));

        verifyNoInteractions(manager);
        verifyNoInteractions(lock);
    }

    @Test
    void sameSipIdAlreadyOwnedByAnotherTenantFailsBeforeDeleteOrWrite() {
        VideoSipConfigManager manager = mock(VideoSipConfigManager.class);
        VideoSipConfig config = VideoSipConfig.builder()
                .sipId(SIP_ID).sipDomain("3402000000").status(1).createdOrgId(ORG_ID).build();
        when(manager.listEnabledForCacheRefresh()).thenReturn(List.of(config));
        when(manager.listSipConfigCaches()).thenReturn(Map.of(
                SIP_ID, TenantSipConfigCacheVO.builder()
                        .tenantId(99L).createdOrgId(999L).sipId(SIP_ID).build()));
        DistributedLock lock = successfulLock();
        VideoSipConfigServiceImpl service = new VideoSipConfigServiceImpl();
        ReflectionTestUtils.setField(service, "superManager", manager);
        ReflectionTestUtils.setField(service, "distributedLock", lock);
        ContextUtil.setTenantId(TENANT_ID);

        assertThrows(BizException.class, () -> service.refreshTenantCache(TENANT_ID));

        verify(manager, never()).removeSipConfigCaches(org.mockito.ArgumentMatchers.anyCollection());
        verify(manager, never()).putSipConfigCaches(anyMap());
        verify(lock).releaseLock(anyString());
    }

    @Test
    void sameSipIdWithUnknownLegacyOwnerCannotBeClaimedByTheCurrentTenant() {
        VideoSipConfigManager manager = mock(VideoSipConfigManager.class);
        VideoSipConfig config = VideoSipConfig.builder()
                .sipId(SIP_ID).sipDomain("3402000000").status(1).createdOrgId(ORG_ID).build();
        when(manager.listEnabledForCacheRefresh()).thenReturn(List.of(config));
        when(manager.listSipConfigCaches()).thenReturn(Map.of(
                SIP_ID, TenantSipConfigCacheVO.builder()
                        .sipId(SIP_ID).createdOrgId(ORG_ID).build()));
        DistributedLock lock = successfulLock();
        VideoSipConfigServiceImpl service = new VideoSipConfigServiceImpl();
        ReflectionTestUtils.setField(service, "superManager", manager);
        ReflectionTestUtils.setField(service, "distributedLock", lock);
        ContextUtil.setTenantId(TENANT_ID);

        assertThrows(BizException.class, () -> service.refreshTenantCache(TENANT_ID));

        verify(manager, never()).removeSipConfigCaches(org.mockito.ArgumentMatchers.anyCollection());
        verify(manager, never()).putSipConfigCaches(anyMap());
        verify(lock).releaseLock(anyString());
    }

    @Test
    void cacheRefreshPropagatesBatchWriteFailureAndReleasesLockOnTheSameThread() {
        VideoSipConfigManager manager = mock(VideoSipConfigManager.class);
        VideoSipConfig config = VideoSipConfig.builder()
                .sipId(SIP_ID).sipDomain("3402000000").status(1).createdOrgId(ORG_ID).build();
        when(manager.listEnabledForCacheRefresh()).thenReturn(List.of(config));
        when(manager.listSipConfigCaches()).thenReturn(Map.of());
        doThrow(new IllegalStateException("redis write failed"))
                .when(manager).putSipConfigCaches(anyMap());
        DistributedLock lock = mock(DistributedLock.class);
        AtomicReference<Thread> owner = new AtomicReference<>();
        when(lock.lock(anyString(), anyLong(), anyInt(), anyLong())).thenAnswer(invocation -> {
            owner.set(Thread.currentThread());
            return true;
        });
        when(lock.releaseLock(anyString())).thenAnswer(invocation -> {
            assertEquals(owner.get(), Thread.currentThread());
            return true;
        });
        VideoSipConfigServiceImpl service = new VideoSipConfigServiceImpl();
        ReflectionTestUtils.setField(service, "superManager", manager);
        ReflectionTestUtils.setField(service, "distributedLock", lock);
        ContextUtil.setTenantId(TENANT_ID);

        assertThrows(IllegalStateException.class, () -> service.refreshTenantCache(TENANT_ID));

        verify(lock).releaseLock(anyString());
    }

    @Test
    void globalSipCacheRefreshLockHasOneGlobalKeyAndBoundedLease() {
        CacheKey lock = VideoLockKeyBuilder.forSipTenantConfigCacheRefresh();

        assertTrue(lock.getKey().contains("video:lock:sipTenantConfig:refresh"));
        assertEquals(java.time.Duration.ofSeconds(120), lock.getExpire());
    }

    @Test
    void inboundSipRoutingSetsDatasourceColumnAndDeptContextBeforeAsyncQueries() throws Exception {
        TestProcessor processor = processor(cache(ORG_ID));

        processor.handlerTenantId(request());

        assertEquals(TENANT_ID, ContextUtil.getTenantId());
        assertEquals(ORG_ID, ContextUtil.getCurrentCompanyId());
        assertEquals(ORG_ID, ContextUtil.getCurrentDeptId());
        assertNotNull(TenantSipConfigHolder.get());
        assertEquals(SIP_ID, TenantSipConfigHolder.get().getSipId());

        ThreadPoolExecutor executor = (ThreadPoolExecutor) java.util.concurrent.Executors.newFixedThreadPool(1);
        try {
            ContextAwareExecutor contextAwareExecutor = new ContextAwareExecutor(executor);
            List<Long> workerContext = contextAwareExecutor.executeWithContext(() -> List.of(
                    ContextUtil.getTenantId(),
                    ContextUtil.getCurrentCompanyId(),
                    ContextUtil.getCurrentDeptId()), executor).get(3, TimeUnit.SECONDS);
            assertEquals(List.of(TENANT_ID, ORG_ID, ORG_ID), workerContext);
        } finally {
            executor.shutdownNow();
        }
    }


    private static TestProcessor processor(TenantSipConfigCacheVO cached) {
        TenantSipConfigProvider provider = mock(TenantSipConfigProvider.class);
        when(provider.resolveBySipId(SIP_ID)).thenReturn(Optional.of(cached));
        SipLayer sipLayer = mock(SipLayer.class);
        when(sipLayer.getMonitorIp()).thenReturn("192.0.2.10");
        SipConfig sipConfig = mock(SipConfig.class);
        lenient().when(sipConfig.getPort()).thenReturn(5060);
        TestProcessor processor = new TestProcessor();
        ReflectionTestUtils.setField(processor, "tenantSipConfigProvider", provider);
        ReflectionTestUtils.setField(processor, "sipLayer", sipLayer);
        ReflectionTestUtils.setField(processor, "sipConfig", sipConfig);
        return processor;
    }

    private static TenantSipConfigCacheVO cache(Long createdOrgId) {
        return TenantSipConfigCacheVO.builder()
                .tenantId(TENANT_ID)
                .createdOrgId(createdOrgId)
                .sipId(SIP_ID)
                .sipDomain("3402000000")
                .build();
    }

    private static DistributedLock successfulLock() {
        DistributedLock lock = mock(DistributedLock.class);
        lenient().when(lock.lock(anyString(), anyLong(), anyInt(), anyLong())).thenReturn(true);
        lenient().when(lock.releaseLock(anyString())).thenReturn(true);
        return lock;
    }

    private static SIPRequest request() throws Exception {
        CallIdHeader callId = SipFactory.getInstance().createHeaderFactory()
                .createCallIdHeader("tenant-context@192.0.2.20");
        TenantSipConfig sender = TenantSipConfig.builder()
                .sipId(DEVICE_ID)
                .domain("3402000000")
                .host("192.0.2.20")
                .port(5060)
                .build();
        return (SIPRequest) new SipMessageBuilder(null).buildMessageRequest(
                SIP_ID, "192.0.2.10", 5060, "UDP",
                "<Query><CmdType>Catalog</CmdType></Query>", callId, sender, "UTF-8");
    }

    private static final class TestProcessor extends SIPRequestProcessorParent {
    }
}
