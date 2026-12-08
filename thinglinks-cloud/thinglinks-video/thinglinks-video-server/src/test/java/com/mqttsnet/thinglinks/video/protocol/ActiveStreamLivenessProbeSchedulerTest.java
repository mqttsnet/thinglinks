package com.mqttsnet.thinglinks.video.protocol;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.system.entity.tenant.DefTenant;
import com.mqttsnet.thinglinks.system.facade.DefTenantFacade;
import com.mqttsnet.thinglinks.video.manager.stream.LivenessProbeNodeIdentity;
import com.mqttsnet.thinglinks.video.manager.stream.LivenessProbeNodeManager;
import com.mqttsnet.thinglinks.video.service.device.ActiveStreamLivenessProbeService;
import com.mqttsnet.thinglinks.video.startup.ActiveStreamLivenessProbeScheduler;
import com.mqttsnet.thinglinks.video.startup.TenantListLoader;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Description:
 * 探测定时入口的分片认领时机。
 *
 * <p>约束：<b>注册等于认领一份设备，所以必须先确认自己这轮真能干活</b>。
 * 副本只要活着就注册的话，一个拿不到租户列表的副本会占着分片位空转，
 * 它名下那份设备整轮无人探测——集群看起来更大，实际覆盖更少。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-12
 */
class ActiveStreamLivenessProbeSchedulerTest {

    private static final String SELF_NODE = "host-a@10.0.0.1:18796";

    private final DefTenantFacade defTenantFacade = mock(DefTenantFacade.class);
    private final ActiveStreamLivenessProbeService probeService =
            mock(ActiveStreamLivenessProbeService.class);
    private final LivenessProbeNodeManager nodeManager = mock(LivenessProbeNodeManager.class);
    private final LivenessProbeNodeIdentity nodeIdentity = mock(LivenessProbeNodeIdentity.class);

    /** 正常情况下才认领分片，并且每个租户各探一轮。 */
    @Test
    @DisplayName("拿到租户后才注册并逐租户探测")
    void registersAfterTenantsResolved() {
        when(nodeIdentity.nodeId()).thenReturn(SELF_NODE);
        when(defTenantFacade.findAllTenant())
                .thenReturn(R.success(List.of(tenant(1L), tenant(2L))));

        scheduler().probeAllTenants();

        verify(nodeManager).register(SELF_NODE);
        verify(probeService, times(2)).probeCurrentTenant();
    }

    /**
     * 租户列表取不到时绝不能注册。
     *
     * <p>否则一个取不到租户、一台设备都探不了的副本会占着分片位，另一个副本只探一半，剩下那一半永远没人管。
     */
    @Test
    @DisplayName("租户列表失败时不认领分片")
    void doesNotRegisterWhenTenantLookupFails() {
        when(nodeIdentity.nodeId()).thenReturn(SELF_NODE);
        when(defTenantFacade.findAllTenant()).thenReturn(R.fail("下游不可用"));

        scheduler().probeAllTenants();

        verify(nodeManager, never()).register(anyString());
        verify(probeService, never()).probeCurrentTenant();
    }

    /** facade 直接抛异常时同样不注册——本轮干不了活就别占位。 */
    @Test
    @DisplayName("租户查询抛异常时不认领分片")
    void doesNotRegisterWhenTenantLookupThrows() {
        when(nodeIdentity.nodeId()).thenReturn(SELF_NODE);
        when(defTenantFacade.findAllTenant()).thenThrow(new IllegalStateException("连接超时"));

        scheduler().probeAllTenants();

        verify(nodeManager, never()).register(anyString());
        verify(probeService, never()).probeCurrentTenant();
    }

    /**
     * 熔断降级只说明依赖还没起来，不等于「没有租户」。退避重试之后拿到列表就照常认领分片。
     *
     * <p>依赖服务晚于本服务完成注册时，首轮调用会落到降级；此时应退避等待，而不是整轮既不探测也不注册。
     */
    @Test
    @DisplayName("依赖未就绪时退避重试，取到租户后仍认领分片")
    void retriesTransientLookupFailureThenRegisters() {
        when(nodeIdentity.nodeId()).thenReturn(SELF_NODE);
        when(defTenantFacade.findAllTenant())
                .thenReturn(R.timeout())
                .thenReturn(R.success(List.of(tenant(1L))));

        scheduler(new TenantListLoader(defTenantFacade, 1, 0L, 1.0)).probeAllTenants();

        verify(defTenantFacade, times(2)).findAllTenant();
        verify(nodeManager).register(SELF_NODE);
        verify(probeService).probeCurrentTenant();
    }

    private ActiveStreamLivenessProbeScheduler scheduler() {
        return scheduler(new TenantListLoader(defTenantFacade, 0, 0L, 1.0));
    }

    private ActiveStreamLivenessProbeScheduler scheduler(TenantListLoader tenantListLoader) {
        return new ActiveStreamLivenessProbeScheduler(tenantListLoader, probeService,
                nodeManager, nodeIdentity);
    }

    private static DefTenant tenant(Long id) {
        // setId 声明在父类 SuperEntity 上，链式调用拿到的是父类型，只能分两步写
        DefTenant tenant = new DefTenant();
        tenant.setId(id);
        return tenant;
    }
}
