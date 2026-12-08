package com.mqttsnet.thinglinks.video.startup;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.system.entity.tenant.DefTenant;
import com.mqttsnet.thinglinks.system.facade.DefTenantFacade;
import com.mqttsnet.thinglinks.video.service.onvif.OnvifAlarmSubscriptionService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Description:
 * ONVIF 告警订阅重建在依赖未就绪时的行为。
 *
 * <p>订阅端点只存在于本进程内存，这一轮跳过就意味着这段时间内设备告警没有接收方。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-13
 */
class OnvifAlarmSubscriptionReconcilerTest {

    private final DefTenantFacade defTenantFacade = mock(DefTenantFacade.class);
    private final OnvifAlarmSubscriptionService subscriptionService =
            mock(OnvifAlarmSubscriptionService.class);

    @Test
    @DisplayName("依赖未就绪时退避重试，取到租户后照常重建")
    void retriesTransientLookupFailureThenReconciles() {
        when(defTenantFacade.findAllTenant())
                .thenReturn(R.timeout())
                .thenReturn(R.success(List.of(tenant(1L), tenant(2L))));

        reconciler(1).reconcileAllTenants();

        verify(defTenantFacade, times(2)).findAllTenant();
        verify(subscriptionService, times(2)).reconcileSubscriptions();
    }

    /** 一个租户的设备问题不能影响其余租户——原有的逐租户隔离不能被改动破坏。 */
    @Test
    @DisplayName("单个租户失败不影响其余租户")
    void oneTenantFailureDoesNotStarveTheRest() {
        when(defTenantFacade.findAllTenant())
                .thenReturn(R.success(List.of(tenant(1L), tenant(2L))));
        when(subscriptionService.reconcileSubscriptions())
                .thenThrow(new IllegalStateException("设备不可达"))
                .thenReturn(1);

        reconciler(0).reconcileAllTenants();

        verify(subscriptionService, times(2)).reconcileSubscriptions();
    }

    @Test
    @DisplayName("重试耗尽则跳过本轮")
    void skipsRoundWhenLookupKeepsFailing() {
        when(defTenantFacade.findAllTenant()).thenReturn(R.timeout());

        reconciler(1).reconcileAllTenants();

        verify(subscriptionService, never()).reconcileSubscriptions();
    }

    private OnvifAlarmSubscriptionReconciler reconciler(int maxRetries) {
        return new OnvifAlarmSubscriptionReconciler(
                new TenantListLoader(defTenantFacade, maxRetries, 0L, 1.0), subscriptionService);
    }

    private static DefTenant tenant(Long id) {
        // setId 声明在父类 SuperEntity 上，链式调用拿到的是父类型，只能分两步写
        DefTenant tenant = new DefTenant();
        tenant.setId(id);
        return tenant;
    }
}
