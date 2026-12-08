package com.mqttsnet.thinglinks.video.startup;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.system.entity.tenant.DefTenant;
import com.mqttsnet.thinglinks.system.facade.DefTenantFacade;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceService;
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
 * 1078 终端索引重建在依赖未就绪时的行为。
 *
 * <p>这个调用点重建间隔长、首次延迟短，最容易在依赖尚未就绪时首轮落空；
 * 一旦落空，缺索引的终端在下一轮之前会持续被判为「平台无此终端」。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-13
 */
class Jt1078TenantIndexReconcilerTest {

    private final DefTenantFacade defTenantFacade = mock(DefTenantFacade.class);
    private final VideoDeviceService videoDeviceService = mock(VideoDeviceService.class);

    /** 依赖晚起来一会儿不该让终端白等十分钟。 */
    @Test
    @DisplayName("依赖未就绪时退避重试，取到租户后照常重建")
    void retriesTransientLookupFailureThenReconciles() {
        when(defTenantFacade.findAllTenant())
                .thenReturn(R.timeout())
                .thenReturn(R.success(List.of(tenant(1L), tenant(2L))));

        reconciler(1).reconcileAllTenants();

        verify(defTenantFacade, times(2)).findAllTenant();
        verify(videoDeviceService, times(2)).refreshJt1078TenantIndex();
    }

    /** 始终取不到就安静跳过本轮，不能把异常抛回调度线程。 */
    @Test
    @DisplayName("重试耗尽则跳过本轮")
    void skipsRoundWhenLookupKeepsFailing() {
        when(defTenantFacade.findAllTenant()).thenReturn(R.timeout());

        reconciler(1).reconcileAllTenants();

        verify(videoDeviceService, never()).refreshJt1078TenantIndex();
    }

    private Jt1078TenantIndexReconciler reconciler(int maxRetries) {
        return new Jt1078TenantIndexReconciler(
                new TenantListLoader(defTenantFacade, maxRetries, 0L, 1.0), videoDeviceService);
    }

    private static DefTenant tenant(Long id) {
        // setId 声明在父类 SuperEntity 上，链式调用拿到的是父类型，只能分两步写
        DefTenant tenant = new DefTenant();
        tenant.setId(id);
        return tenant;
    }
}
