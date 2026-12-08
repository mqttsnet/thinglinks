package com.mqttsnet.thinglinks.ai.tool.platform.tenant;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.ai.vo.result.MyApplicationsResultVO;
import com.mqttsnet.thinglinks.system.facade.DefApplicationFacade;
import com.mqttsnet.thinglinks.system.vo.result.application.DefApplicationMcpResultVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.IntStream;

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
class ApplicationToolTest {

    private static final Long TENANT_ID = 1L;

    private DefApplicationFacade facade;
    private ApplicationTool tool;

    @BeforeEach
    void setUp() {
        facade = mock(DefApplicationFacade.class);
        tool = new ApplicationTool(facade);
        ContextUtil.setTenantId(TENANT_ID);
    }

    @AfterEach
    void tearDown() {
        ContextUtil.remove();
    }

    private static DefApplicationMcpResultVO app(String name) {
        return DefApplicationMcpResultVO.builder().id(1L).name(name).type("平台应用").build();
    }

    @Test
    void 返回应用清单与总数() {
        when(facade.listSelf(TENANT_ID)).thenReturn(R.success(List.of(app("设备管理"), app("规则引擎"))));

        MyApplicationsResultVO result = tool.currentApplications();

        assertEquals(2, result.getTotal());
        assertFalse(result.getTruncated());
        assertEquals("设备管理", result.getApplications().get(0).getName());
    }

    /**
     * 没开通任何应用是正常状态，返回空清单而不是报错
     */
    @Test
    void 没有应用时返回空清单() {
        when(facade.listSelf(anyLong())).thenReturn(R.success(List.of()));

        MyApplicationsResultVO result = tool.currentApplications();

        assertEquals(0, result.getTotal());
        assertTrue(result.getApplications().isEmpty());
    }

    @Test
    void 下游返回null视为空清单() {
        when(facade.listSelf(anyLong())).thenReturn(R.success(null));

        assertEquals(0, tool.currentApplications().getTotal());
    }

    /**
     * 截断要显式标记，且 total 给真实总数
     */
    @Test
    void 超出上限时截断并标记() {
        List<DefApplicationMcpResultVO> many = IntStream.range(0, 150)
                .mapToObj(i -> app("应用" + i)).toList();
        when(facade.listSelf(anyLong())).thenReturn(R.success(many));

        MyApplicationsResultVO result = tool.currentApplications();

        assertEquals(100, result.getApplications().size());
        assertEquals(150, result.getTotal());
        assertTrue(result.getTruncated());
    }

    /**
     * 应用级到期独立于企业到期，由服务端算好
     */
    @Test
    void 逐个应用计算是否过期() {
        when(facade.listSelf(anyLong())).thenReturn(R.success(List.of(
                app("已过期").setExpirationTime(LocalDateTime.now().minusDays(1)),
                app("未过期").setExpirationTime(LocalDateTime.now().plusDays(1)),
                app("不过期"))));

        List<MyApplicationsResultVO.Item> items = tool.currentApplications().getApplications();

        assertTrue(items.get(0).getExpired());
        assertFalse(items.get(1).getExpired());
        assertFalse(items.get(2).getExpired());
        assertNull(items.get(2).getExpirationTime());
    }

    /**
     * 上游降级不得回退成空清单——那和「一个应用都没开通」在模型眼里完全一样
     */
    @Test
    void 上游降级时抛出可识别的错误而非空清单() {
        when(facade.listSelf(anyLong())).thenReturn(R.timeout());

        RuntimeException e = assertThrows(RuntimeException.class, () -> tool.currentApplications());
        assertTrue(e.getMessage().contains("暂时不可用"), () -> "错误信息未体现上游不可用：" + e.getMessage());
    }

    @Test
    void 租户缺失时不查上游() {
        ContextUtil.remove();

        assertThrows(RuntimeException.class, () -> tool.currentApplications());
        verify(facade, never()).listSelf(any());
    }
}
