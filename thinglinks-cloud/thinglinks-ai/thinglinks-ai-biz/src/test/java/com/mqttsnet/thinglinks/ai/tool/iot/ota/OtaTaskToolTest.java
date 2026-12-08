package com.mqttsnet.thinglinks.ai.tool.iot.ota;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.ai.vo.result.OtaTasksResultVO;
import com.mqttsnet.thinglinks.link.facade.OtaOpenInnerFacade;
import com.mqttsnet.thinglinks.ota.vo.result.OtaUpgradeTaskMcpResultVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 这个工具最容易被误读的是计数：把 null 当 0 台、把截断后的条数当任务总数。
 * 用例主要钉这两件事，外加「不返回升级包下载地址」。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
class OtaTaskToolTest {

    private OtaOpenInnerFacade facade;
    private OtaTaskTool tool;

    @BeforeEach
    void setUp() {
        facade = mock(OtaOpenInnerFacade.class);
        tool = new OtaTaskTool(facade);
        ContextUtil.setTenantId(1L);
    }

    @AfterEach
    void tearDown() {
        ContextUtil.remove();
    }

    private static OtaUpgradeTaskMcpResultVO task(Long id) {
        return OtaUpgradeTaskMcpResultVO.builder()
                .taskId(id)
                .taskName("固件升级" + id)
                .taskStatus(1).taskStatusDesc("进行中")
                .upgradeMethodDesc("立即升级")
                .upgradeScopeDesc("全部设备")
                .productIdentification("2992007290322944")
                .packageName("水晶球固件包")
                .packageType(0).packageTypeDesc("固件包")
                .targetVersion("1.2.0")
                .sourceVersions("1.0,1.1")
                .deviceTotalCount(10L)
                .devicePendingCount(2L)
                .deviceUpgradingCount(3L)
                .deviceSuccessCount(4L)
                .deviceFailureCount(1L)
                .build();
    }

    private void tasksReturned(OtaUpgradeTaskMcpResultVO... tasks) {
        when(facade.listUpgradeTasksByNorthbound(any(), any(), any()))
                .thenReturn(R.success(List.of(tasks)));
    }

    @Test
    void 正常返回任务与状态名称及设备计数() {
        tasksReturned(task(1001L));

        OtaTasksResultVO result = tool.listUpgradeTasks(null, null, null);

        assertEquals(1, result.getTotal());
        assertFalse(result.getTruncated());
        OtaTasksResultVO.Task first = result.getTasks().get(0);
        assertEquals(1001L, first.getTaskId());
        assertEquals("进行中", first.getTaskStatusDesc(), "状态要给名称，模型读不懂裸编码");
        assertEquals("固件包", first.getPackageTypeDesc());
        assertEquals("1.2.0", first.getTargetVersion());
        assertEquals(10L, first.getDeviceTotalCount());
        assertEquals(1L, first.getDeviceFailureCount());
    }

    /**
     * 来源版本清单要原样带出：「这台为什么没被升级」常常是设备当前版本不在清单里，
     * 而不是升级失败。丢了这个字段就只能猜。
     */
    @Test
    void 来源版本清单原样带出() {
        tasksReturned(task(1001L));

        OtaTasksResultVO result = tool.listUpgradeTasks(null, null, null);

        assertEquals("1.0,1.1", result.getTasks().get(0).getSourceVersions());
    }

    /**
     * 计数查不到时必须留 null。填 0 会让模型说「这个任务一台设备都没有」，
     * 而真相是「计数没查到」——两个结论差得很远。
     */
    @Test
    void 计数缺失保持null不补零() {
        tasksReturned(OtaUpgradeTaskMcpResultVO.builder()
                .taskId(1001L).taskName("无计数任务")
                .taskStatus(2).taskStatusDesc("已完成")
                .build());

        OtaTasksResultVO result = tool.listUpgradeTasks(null, null, null);

        OtaTasksResultVO.Task first = result.getTasks().get(0);
        assertNull(first.getDeviceTotalCount(), "计数没查到要留 null，不能当成 0 台");
        assertNull(first.getDeviceSuccessCount());
        assertNull(first.getDeviceFailureCount());
    }

    @Test
    void 超出上限时截断并置标记() {
        tasksReturned(task(1L), task(2L), task(3L));

        OtaTasksResultVO result = tool.listUpgradeTasks(null, null, 2);

        assertEquals(2, result.getTotal());
        assertTrue(result.getTruncated(), "截断了必须让模型知道，否则会把这一页当成任务总数");
    }

    @Test
    void 未截断时标记为false() {
        tasksReturned(task(1L), task(2L));

        OtaTasksResultVO result = tool.listUpgradeTasks(null, null, 2);

        assertEquals(2, result.getTotal());
        assertFalse(result.getTruncated());
    }

    @Test
    void 上限被收敛到硬上限() {
        tasksReturned(task(1L));

        tool.listUpgradeTasks(null, null, 9999);

        ArgumentCaptor<Integer> limit = ArgumentCaptor.forClass(Integer.class);
        verify(facade).listUpgradeTasksByNorthbound(any(), any(), limit.capture());
        assertEquals(100, limit.getValue(), "超过硬上限要收敛，不能把请求原样透给下游");
    }

    @Test
    void 筛选条件原样回显便于模型确认范围() {
        tasksReturned(task(1L));

        OtaTasksResultVO result = tool.listUpgradeTasks("2992007290322944", 1, null);

        assertEquals("2992007290322944", result.getProductIdentification());
        assertEquals(1, result.getTaskStatus());
    }

    @Test
    void 下游超时转成可读提示() {
        when(facade.listUpgradeTasksByNorthbound(any(), any(), any())).thenReturn(R.timeout());

        assertThrows(BizException.class, () -> tool.listUpgradeTasks(null, null, null));
    }

    @Test
    void 下游失败时透出原因() {
        when(facade.listUpgradeTasksByNorthbound(any(), any(), any()))
                .thenReturn(R.fail("查询OTA升级任务清单失败: 库连不上"));

        BizException error = assertThrows(BizException.class,
                () -> tool.listUpgradeTasks(null, null, null));
        assertTrue(error.getMessage().contains("库连不上"));
    }

    @Test
    void 空清单不报错() {
        when(facade.listUpgradeTasksByNorthbound(any(), any(), any())).thenReturn(R.success(null));

        OtaTasksResultVO result = tool.listUpgradeTasks(null, null, null);

        assertEquals(0, result.getTotal());
        assertFalse(result.getTruncated());
        assertTrue(result.getTasks().isEmpty());
    }

    @Test
    void 缺少租户身份直接拒绝() {
        ContextUtil.remove();

        assertThrows(Exception.class, () -> tool.listUpgradeTasks(null, null, null));
    }
}
