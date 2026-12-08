package com.mqttsnet.thinglinks.video.service.device.impl;

import com.mqttsnet.thinglinks.video.service.group.VideoCatalogGroupSyncService;
import com.mqttsnet.basic.cache.lock.DistributedLock;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.video.cache.Jt1078TenantIndexCacheVO;
import com.mqttsnet.thinglinks.video.cache.VideoCacheDataHelper;
import com.mqttsnet.thinglinks.video.entity.device.VideoDevice;
import com.mqttsnet.thinglinks.video.enumeration.device.AccessProtocolEnum;
import com.mqttsnet.thinglinks.video.manager.device.VideoDeviceManager;
import com.mqttsnet.thinglinks.video.manager.jt1078.Jt1078TenantIndexManager;
import com.mqttsnet.thinglinks.video.service.device.VideoChannelService;
import com.mqttsnet.thinglinks.video.service.media.VideoMediaServerService;
import com.mqttsnet.thinglinks.video.service.support.VideoWriteTransactionExecutor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Collection;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Description:
 * 「终端手机号 → 租户」索引的逐租户重建。
 *
 * <p>重建的作用是补两种缺口：改造之前建的存量终端，以及绕过服务层写进去的数据。
 * 危险的地方在于这是一张全局表——写多了会踩到别的租户，写少了终端就注册不上。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-09
 */
@ExtendWith(MockitoExtension.class)
class Jt1078TenantIndexRefreshTest {

    private static final long TENANT_ID = 42L;
    private static final long OTHER_TENANT_ID = 77L;

    private final VideoDeviceManager manager = mock(VideoDeviceManager.class);
    private final Jt1078TenantIndexManager indexManager = mock(Jt1078TenantIndexManager.class);
    private VideoDeviceServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new VideoDeviceServiceImpl(
                mock(VideoMediaServerService.class),
                mock(VideoCacheDataHelper.class),
                mock(ApplicationEventPublisher.class),
                mock(VideoChannelService.class),
                mock(DistributedLock.class),
                mock(VideoWriteTransactionExecutor.class),
                indexManager,
                mock(VideoCatalogGroupSyncService.class),
                mock(com.mqttsnet.thinglinks.video.event.publisher.VideoDeviceEventPublisher.class));
        ReflectionTestUtils.setField(service, "superManager", manager);
        ContextUtil.setTenantId(TENANT_ID);
    }

    @AfterEach
    void clearContext() {
        ContextUtil.remove();
    }

    @Test
    void refreshRegistersEveryJt1078DeviceOfCurrentTenant() {
        when(manager.listByAccessProtocol(AccessProtocolEnum.JT1078.getValue()))
                .thenReturn(List.of(device("13800138000", 88L), device("13800138001", 88L)));
        when(indexManager.listAll()).thenReturn(Map.of());

        assertEquals(2, service.refreshJt1078TenantIndex());

        Map<String, Jt1078TenantIndexCacheVO> written = capturePutAll();
        assertEquals(TENANT_ID, written.get("13800138000").getTenantId());
        assertEquals(88L, written.get("13800138001").getCreatedOrgId());
    }

    @Test
    void refreshDropsIndexEntriesWhoseDeviceIsGone() {
        when(manager.listByAccessProtocol(AccessProtocolEnum.JT1078.getValue()))
                .thenReturn(List.of(device("13800138000", 88L)));
        when(indexManager.listAll()).thenReturn(Map.of(
                "13800138000", index("13800138000", TENANT_ID),
                "13800138009", index("13800138009", TENANT_ID)));

        service.refreshJt1078TenantIndex();

        ArgumentCaptor<Collection<String>> removed = ArgumentCaptor.forClass(Collection.class);
        verify(indexManager).removeAll(removed.capture());
        assertEquals(List.of("13800138009"), List.copyOf(removed.getValue()));
    }

    @Test
    void refreshNeverTouchesEntriesOwnedByAnotherTenant() {
        when(manager.listByAccessProtocol(AccessProtocolEnum.JT1078.getValue()))
                .thenReturn(List.of(device("13800138000", 88L)));
        when(indexManager.listAll()).thenReturn(Map.of(
                // 同一个手机号已经登记在别的租户名下
                "13800138000", index("13800138000", OTHER_TENANT_ID),
                // 别的租户的失效条目也不归本租户清
                "13900139000", index("13900139000", OTHER_TENANT_ID)));

        service.refreshJt1078TenantIndex();

        // 覆盖等于把对方在线的终端劫持到本租户库，宁可这台设备接不进来也不能改
        assertFalse(capturePutAll().containsKey("13800138000"));
        ArgumentCaptor<Collection<String>> removed = ArgumentCaptor.forClass(Collection.class);
        verify(indexManager).removeAll(removed.capture());
        assertTrue(removed.getValue().isEmpty());
    }

    @SuppressWarnings("unchecked")
    private Map<String, Jt1078TenantIndexCacheVO> capturePutAll() {
        ArgumentCaptor<Map<String, Jt1078TenantIndexCacheVO>> captor = ArgumentCaptor.forClass(Map.class);
        verify(indexManager).putAll(captor.capture());
        return captor.getValue();
    }

    private VideoDevice device(String simNumber, Long orgId) {
        return VideoDevice.builder()
                .deviceIdentification(simNumber)
                .accessProtocol(AccessProtocolEnum.JT1078.getValue())
                .createdOrgId(orgId)
                .build();
    }

    private Jt1078TenantIndexCacheVO index(String simNumber, Long tenantId) {
        return Jt1078TenantIndexCacheVO.builder()
                .simNumber(simNumber)
                .tenantId(tenantId)
                .build();
    }
}
