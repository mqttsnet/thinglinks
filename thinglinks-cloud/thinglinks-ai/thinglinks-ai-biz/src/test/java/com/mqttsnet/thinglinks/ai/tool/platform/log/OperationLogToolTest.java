package com.mqttsnet.thinglinks.ai.tool.platform.log;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.ai.vo.result.MyOperationsResultVO;
import com.mqttsnet.thinglinks.base.facade.BaseOperationLogFacade;
import com.mqttsnet.thinglinks.base.vo.result.system.BaseOperationLogHistoryMcpResultVO;
import com.mqttsnet.thinglinks.base.vo.result.system.BaseOperationLogMcpResultVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
class OperationLogToolTest {

    private static final Long USER_ID = 2L;
    private static final LocalDateTime SINCE = LocalDateTime.of(2026, 7, 17, 0, 0);
    private static final LocalDateTime START = LocalDateTime.of(2026, 8, 16, 9, 30, 15);

    private BaseOperationLogFacade facade;
    private OperationLogTool tool;

    @BeforeEach
    void setUp() {
        facade = mock(BaseOperationLogFacade.class);
        tool = new OperationLogTool(facade);
        ContextUtil.setUserId(USER_ID);
    }

    @AfterEach
    void tearDown() {
        ContextUtil.remove();
    }

    private static BaseOperationLogMcpResultVO record() {
        return BaseOperationLogMcpResultVO.builder()
                .startTime(START)
                .type("操作")
                .description("修改产品")
                .requestUri("/link/product/update")
                .httpMethod("PUT")
                .consumingTime(128L)
                .requestIp("203.0.113.7")
                .build();
    }

    private static BaseOperationLogHistoryMcpResultVO history(long total, boolean truncated) {
        return BaseOperationLogHistoryMcpResultVO.builder()
                .since(SINCE)
                .total(total)
                .truncated(truncated)
                .records(List.of(record()))
                .build();
    }

    @Test
    void 记录字段原样透传() {
        when(facade.findSelfHistory(anyLong(), any(), any())).thenReturn(R.success(history(1L, false)));

        MyOperationsResultVO.Item item = tool.currentOperations(null, null).getRecords().get(0);

        assertEquals(START, item.getStartTime());
        assertEquals("操作", item.getType());
        assertEquals("修改产品", item.getDescription());
        assertEquals("/link/product/update", item.getRequestUri());
        assertEquals("PUT", item.getHttpMethod());
        assertEquals(128L, item.getConsumingTime());
        assertEquals("203.0.113.7", item.getRequestIp());
    }

    @Test
    void 真实总数与截断标记原样带出() {
        when(facade.findSelfHistory(anyLong(), any(), any())).thenReturn(R.success(history(864L, true)));

        MyOperationsResultVO result = tool.currentOperations(90, 20);

        assertEquals(SINCE, result.getSince());
        // total 是窗口内真实次数，records 只有 1 条
        assertEquals(864L, result.getTotal());
        assertTrue(result.getTruncated());
        assertEquals(1, result.getRecords().size());
    }

    @Test
    void 入参原样传给下游由服务端裁剪() {
        when(facade.findSelfHistory(anyLong(), any(), any())).thenReturn(R.success(history(0L, false)));

        tool.currentOperations(9999, 9999);

        verify(facade).findSelfHistory(USER_ID, 9999, 9999);
    }

    @Test
    void 上游不可用时抛异常而不是返回空清单() {
        when(facade.findSelfHistory(anyLong(), any(), any())).thenReturn(R.timeout());

        // 返回空清单会被当成「这段时间什么都没改过」说出去
        assertThrows(RuntimeException.class, () -> tool.currentOperations(null, null));
    }

    @Test
    void 下游返回空数据时抛异常() {
        when(facade.findSelfHistory(anyLong(), any(), any())).thenReturn(R.success(null));

        assertThrows(RuntimeException.class, () -> tool.currentOperations(null, null));
    }

    @Test
    void 记录清单为空时正常返回零条() {
        when(facade.findSelfHistory(anyLong(), any(), any()))
                .thenReturn(R.success(BaseOperationLogHistoryMcpResultVO.builder()
                        .since(SINCE).total(0L).truncated(false).records(null).build()));

        MyOperationsResultVO result = tool.currentOperations(null, null);

        assertTrue(result.getRecords().isEmpty());
        assertEquals(0L, result.getTotal());
    }

    @Test
    void 缺少身份上下文时拒绝执行() {
        ContextUtil.remove();

        assertThrows(RuntimeException.class, () -> tool.currentOperations(null, null));
    }
}
