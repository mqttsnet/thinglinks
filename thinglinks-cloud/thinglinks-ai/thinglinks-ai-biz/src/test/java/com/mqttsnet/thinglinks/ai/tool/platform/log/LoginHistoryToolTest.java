package com.mqttsnet.thinglinks.ai.tool.platform.log;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.ai.vo.result.MyLoginHistoryResultVO;
import com.mqttsnet.thinglinks.system.facade.DefLoginLogFacade;
import com.mqttsnet.thinglinks.system.vo.result.system.DefLoginLogHistoryMcpResultVO;
import com.mqttsnet.thinglinks.system.vo.result.system.DefLoginLogMcpResultVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * @author mqttsnet
 * @date 2026-08-16
 */
class LoginHistoryToolTest {

    private static final Long TENANT_ID = 1L;
    private static final Long USER_ID = 2L;
    private static final LocalDateTime SINCE = LocalDateTime.of(2026, 7, 17, 0, 0);
    private static final LocalDateTime CREATED = LocalDateTime.of(2026, 8, 16, 9, 30, 15);

    private DefLoginLogFacade facade;
    private LoginHistoryTool tool;

    @BeforeEach
    void setUp() {
        facade = mock(DefLoginLogFacade.class);
        tool = new LoginHistoryTool(facade);
        ContextUtil.setTenantId(TENANT_ID);
        ContextUtil.setUserId(USER_ID);
    }

    @AfterEach
    void tearDown() {
        ContextUtil.remove();
    }

    private static DefLoginLogMcpResultVO record() {
        return DefLoginLogMcpResultVO.builder()
                .loginDate("2026-08-16")
                .createdTime(CREATED)
                .requestIp("203.0.113.7")
                .location("浙江省杭州市")
                .browser("Chrome")
                .browserVersion("120.0.0.0")
                .operatingSystem("Mac OS X")
                .status("SUCCESS")
                .description("登录成功")
                .build();
    }

    private static DefLoginLogHistoryMcpResultVO history(long total, boolean truncated) {
        return DefLoginLogHistoryMcpResultVO.builder()
                .since(SINCE)
                .total(total)
                .truncated(truncated)
                .records(List.of(record()))
                .build();
    }

    @Test
    void 记录字段原样透传不做加工() {
        when(facade.findSelfHistory(anyLong(), anyLong(), any(), any()))
                .thenReturn(R.success(history(1L, false)));

        MyLoginHistoryResultVO result = tool.currentLoginHistory(null, null);

        assertEquals(1, result.getRecords().size());
        MyLoginHistoryResultVO.Item item = result.getRecords().get(0);
        // 日期与时刻是两个来源不同的字段，不能合并也不能互相替代：
        // loginDate 只到天，createdTime 才是落库时刻
        assertEquals("2026-08-16", item.getLoginDate());
        assertEquals(CREATED, item.getCreatedTime());
        // 浏览器与版本各归各位，不拼成一列
        assertEquals("Chrome", item.getBrowser());
        assertEquals("120.0.0.0", item.getBrowserVersion());
        assertEquals("203.0.113.7", item.getRequestIp());
        assertEquals("浙江省杭州市", item.getLocation());
        assertEquals("Mac OS X", item.getOperatingSystem());
        assertEquals("SUCCESS", item.getStatus());
    }

    @Test
    void 窗口起点与真实总数原样带出() {
        when(facade.findSelfHistory(anyLong(), anyLong(), any(), any()))
                .thenReturn(R.success(history(137L, true)));

        MyLoginHistoryResultVO result = tool.currentLoginHistory(90, 20);

        assertEquals(SINCE, result.getSince());
        // total 是窗口内真实次数，records 只有 1 条：模型必须能看出两者不同
        assertEquals(137L, result.getTotal());
        assertTrue(result.getTruncated());
        assertEquals(1, result.getRecords().size());
    }

    @Test
    void 入参原样传给下游由服务端裁剪() {
        when(facade.findSelfHistory(anyLong(), anyLong(), any(), any()))
                .thenReturn(R.success(history(0L, false)));

        tool.currentLoginHistory(9999, 9999);

        // 上限在 system 侧的 Service 上收口，本层不夹带第二份边界值
        verify(facade).findSelfHistory(TENANT_ID, USER_ID, 9999, 9999);
    }

    @Test
    void 上游不可用时抛异常而不是返回空清单() {
        when(facade.findSelfHistory(anyLong(), anyLong(), any(), any()))
                .thenReturn(R.timeout());

        // 返回空清单会被当成「这段时间确实没登录过」说出去
        assertThrows(RuntimeException.class, () -> tool.currentLoginHistory(null, null));
    }

    @Test
    void 下游返回空数据时抛异常() {
        when(facade.findSelfHistory(anyLong(), anyLong(), any(), any()))
                .thenReturn(R.success(null));

        assertThrows(RuntimeException.class, () -> tool.currentLoginHistory(null, null));
    }

    @Test
    void 记录清单为空时正常返回零条() {
        when(facade.findSelfHistory(anyLong(), anyLong(), any(), any()))
                .thenReturn(R.success(DefLoginLogHistoryMcpResultVO.builder()
                        .since(SINCE).total(0L).truncated(false).records(null).build()));

        MyLoginHistoryResultVO result = tool.currentLoginHistory(null, null);

        assertTrue(result.getRecords().isEmpty());
        assertEquals(0L, result.getTotal());
    }

    @Test
    void 缺少身份上下文时拒绝执行() {
        ContextUtil.remove();

        assertThrows(RuntimeException.class, () -> tool.currentLoginHistory(null, null));
        assertNull(ContextUtil.getTenantId());
    }
}
