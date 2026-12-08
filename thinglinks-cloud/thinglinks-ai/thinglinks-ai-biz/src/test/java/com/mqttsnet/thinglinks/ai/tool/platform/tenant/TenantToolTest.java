package com.mqttsnet.thinglinks.ai.tool.platform.tenant;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.ai.vo.result.MyTenantResultVO;
import com.mqttsnet.thinglinks.system.facade.DefTenantFacade;
import com.mqttsnet.thinglinks.system.vo.result.tenant.DefTenantMcpResultVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * @author mqttsnet
 * @date 2026-08-16
 */
class TenantToolTest {

    private static final Long TENANT_ID = 1L;

    private DefTenantFacade facade;
    private TenantTool tool;

    @BeforeEach
    void setUp() {
        facade = mock(DefTenantFacade.class);
        tool = new TenantTool(facade);
        ContextUtil.setTenantId(TENANT_ID);
    }

    @AfterEach
    void tearDown() {
        ContextUtil.remove();
    }

    private static DefTenantMcpResultVO tenant() {
        return DefTenantMcpResultVO.builder()
                .id(TENANT_ID)
                .code("10000001")
                .name("某某科技有限公司")
                .provinceName("浙江省")
                .cityName("杭州市")
                .districtName("西湖区")
                .status("NORMAL")
                .state(Boolean.TRUE)
                .build();
    }

    @Test
    void 返回企业基本信息并拼接所在地() {
        when(facade.findSelf(TENANT_ID)).thenReturn(R.success(tenant()));

        MyTenantResultVO result = tool.currentTenant();

        assertEquals(TENANT_ID, result.getTenantId());
        assertEquals("某某科技有限公司", result.getName());
        assertEquals("浙江省杭州市西湖区", result.getLocation());
        assertTrue(result.getEnabled());
    }

    /**
     * 省市区可能只填了一部分，拼接不能拼出 null 字样
     */
    @Test
    void 所在地缺项时不拼出null() {
        when(facade.findSelf(anyLong())).thenReturn(R.success(
                DefTenantMcpResultVO.builder().id(TENANT_ID).provinceName("浙江省").build()));

        assertEquals("浙江省", tool.currentTenant().getLocation());
    }

    @Test
    void 所在地全空时为null() {
        when(facade.findSelf(anyLong())).thenReturn(R.success(
                DefTenantMcpResultVO.builder().id(TENANT_ID).build()));

        assertNull(tool.currentTenant().getLocation());
    }

    /**
     * 到期与否由服务端算好，模型不必也不该自行比较日期
     */
    @Test
    void 未过期时标记为false且给出剩余天数() {
        when(facade.findSelf(anyLong())).thenReturn(R.success(
                tenant().setExpirationTime(LocalDateTime.now().plusDays(30))));

        MyTenantResultVO result = tool.currentTenant();

        assertFalse(result.getExpired());
        assertEquals(29L, result.getDaysUntilExpiration());
    }

    @Test
    void 已过期时标记为true且天数为负() {
        when(facade.findSelf(anyLong())).thenReturn(R.success(
                tenant().setExpirationTime(LocalDateTime.now().minusDays(5))));

        MyTenantResultVO result = tool.currentTenant();

        assertTrue(result.getExpired());
        assertTrue(result.getDaysUntilExpiration() < 0);
    }

    /**
     * 不设到期时间表示长期有效，不能当成已过期
     */
    @Test
    void 无到期时间视为不过期() {
        when(facade.findSelf(anyLong())).thenReturn(R.success(tenant()));

        MyTenantResultVO result = tool.currentTenant();

        assertFalse(result.getExpired());
        assertNull(result.getDaysUntilExpiration());
    }

    /**
     * 上游降级不得表现为「查不到企业」，否则模型会下结论说企业不存在
     */
    @Test
    void 上游降级时抛出可识别的错误而非空对象() {
        when(facade.findSelf(anyLong())).thenReturn(R.timeout());

        RuntimeException e = assertThrows(RuntimeException.class, () -> tool.currentTenant());
        assertTrue(e.getMessage().contains("暂时不可用"), () -> "错误信息未体现上游不可用：" + e.getMessage());
    }

    @Test
    void 企业不存在时报错而非返回空对象() {
        when(facade.findSelf(anyLong())).thenReturn(R.success(null));

        assertThrows(RuntimeException.class, () -> tool.currentTenant());
    }

    /**
     * 租户缺失说明凭证链路没走通，不能带 null 去查
     */
    @Test
    void 租户缺失时不查上游() {
        ContextUtil.remove();

        assertThrows(RuntimeException.class, () -> tool.currentTenant());
        verify(facade, never()).findSelf(any());
    }
}
