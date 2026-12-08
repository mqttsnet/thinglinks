package com.mqttsnet.thinglinks.video.startup;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.system.entity.tenant.DefTenant;
import com.mqttsnet.thinglinks.system.facade.DefTenantFacade;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Description:
 * 取租户列表的重试语义。
 *
 * <p>钉住一条区分：<b>「依赖不可达」值得再等，「下游给了确定答复」不值得</b>。
 * 依赖服务可能晚于本服务完成注册，首轮取数会落到降级；一次性的启动任务错过即不再执行。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-13
 */
class TenantListLoaderTest {

    private final DefTenantFacade defTenantFacade = mock(DefTenantFacade.class);

    /** 退避间隔取 0，用例只验重试次数与判据，不验真实等待时长。 */
    private TenantListLoader loader(int maxRetries) {
        return new TenantListLoader(defTenantFacade, maxRetries, 0L, 1.0);
    }

    /** 熔断降级返回的就是 R.timeout()，那是依赖没起来，不是查询有结论。 */
    @Test
    @DisplayName("熔断降级后重试，拿到列表即返回")
    void retriesTimeoutThenSucceeds() {
        when(defTenantFacade.findAllTenant())
                .thenReturn(R.timeout())
                .thenReturn(R.timeout())
                .thenReturn(R.success(List.of(tenant(1L))));

        List<DefTenant> tenants = loader(4).loadAllTenants("用例");

        assertNotNull(tenants);
        assertEquals(1, tenants.size());
        verify(defTenantFacade, times(3)).findAllTenant();
    }

    /** 连接不上时 facade 直接抛，同样算依赖不可达。 */
    @Test
    @DisplayName("抛异常后重试，拿到列表即返回")
    void retriesRuntimeExceptionThenSucceeds() {
        when(defTenantFacade.findAllTenant())
                .thenThrow(new IllegalStateException("连接超时"))
                .thenReturn(R.success(List.of(tenant(1L))));

        assertNotNull(loader(4).loadAllTenants("用例"));

        verify(defTenantFacade, times(2)).findAllTenant();
    }

    /**
     * 业务失败是可达下游给出的确定答复，再问几遍还是同一个答案。
     * 这条同时保证已有用例不会被退避拖成慢用例。
     */
    @Test
    @DisplayName("业务失败不重试")
    void doesNotRetryBusinessFailure() {
        when(defTenantFacade.findAllTenant()).thenReturn(R.fail("下游不可用"));

        assertNull(loader(4).loadAllTenants("用例"));

        verify(defTenantFacade, times(1)).findAllTenant();
    }

    /**
     * 「查得到、恰好一个租户都没有」是成功响应带空列表，本来就不是失败路径。
     * 写反了的话，真·空租户环境每轮都要白白退避满次数。
     */
    @Test
    @DisplayName("空租户列表是成功结果，不重试")
    void emptyTenantListIsSuccess() {
        when(defTenantFacade.findAllTenant()).thenReturn(R.success(List.of()));

        List<DefTenant> tenants = loader(4).loadAllTenants("用例");

        assertNotNull(tenants);
        assertTrue(tenants.isEmpty());
        verify(defTenantFacade, times(1)).findAllTenant();
    }

    /** 一直取不到就放弃本轮，返回 null 让调用方跳过，绝不抛给调度线程。 */
    @Test
    @DisplayName("重试耗尽返回 null")
    void returnsNullAfterRetriesExhausted() {
        when(defTenantFacade.findAllTenant()).thenReturn(R.timeout());

        assertNull(loader(2).loadAllTenants("用例"));

        verify(defTenantFacade, times(3)).findAllTenant();
    }

    /** 响应为空按不可达处理——降级实现返回 null 时不能当成「没有租户」。 */
    @Test
    @DisplayName("响应为 null 按依赖不可达重试")
    void retriesNullResponse() {
        when(defTenantFacade.findAllTenant())
                .thenReturn(null)
                .thenReturn(R.success(List.of(tenant(1L))));

        assertNotNull(loader(4).loadAllTenants("用例"));

        verify(defTenantFacade, times(2)).findAllTenant();
    }

    /**
     * 停机时退避不能把关闭流程拖住：中断立刻放弃本轮，并且把中断标记还回去。
     */
    @Test
    @DisplayName("退避期间被中断则放弃本轮并保留中断标记")
    void interruptedBackoffAbortsAndKeepsFlag() {
        when(defTenantFacade.findAllTenant()).thenReturn(R.timeout());
        TenantListLoader loader = new TenantListLoader(defTenantFacade, 3, 60_000L, 2.0);

        Thread.currentThread().interrupt();
        try {
            assertNull(loader.loadAllTenants("用例"));
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }
        verify(defTenantFacade, times(1)).findAllTenant();
    }

    private static DefTenant tenant(Long id) {
        // setId 声明在父类 SuperEntity 上，链式调用拿到的是父类型，只能分两步写
        DefTenant tenant = new DefTenant();
        tenant.setId(id);
        return tenant;
    }
}
