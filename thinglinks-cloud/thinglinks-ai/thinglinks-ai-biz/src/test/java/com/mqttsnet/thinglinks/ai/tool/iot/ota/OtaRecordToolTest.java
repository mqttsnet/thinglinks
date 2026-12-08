package com.mqttsnet.thinglinks.ai.tool.iot.ota;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.ai.vo.result.OtaRecordsResultVO;
import com.mqttsnet.thinglinks.link.facade.OtaOpenInnerFacade;
import com.mqttsnet.thinglinks.ota.vo.result.OtaUpgradeRecordMcpResultVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 两条硬约束：<b>任务ID与设备标识至少给一个</b>（都不给会退化成把全租户记录捞一遍），
 * 以及「指令没送到」与「设备升级失败」这两个字段必须都带出来——只有状态一个字段答不了
 * 「为什么没升上去」。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
class OtaRecordToolTest {

    private OtaOpenInnerFacade facade;
    private OtaRecordTool tool;

    @BeforeEach
    void setUp() {
        facade = mock(OtaOpenInnerFacade.class);
        tool = new OtaRecordTool(facade);
        ContextUtil.setTenantId(1L);
    }

    @AfterEach
    void tearDown() {
        ContextUtil.remove();
    }

    private static OtaUpgradeRecordMcpResultVO record(String deviceId) {
        return OtaUpgradeRecordMcpResultVO.builder()
                .taskId(1001L)
                .deviceIdentification(deviceId)
                .upgradeStatus(3).upgradeStatusDesc("升级失败")
                .sourceVersion("1.0").targetVersion("1.2.0")
                .progress(40)
                .errorCode("DOWNLOAD_TIMEOUT")
                .errorMessage("固件下载超时")
                .commandSendStatus(1).commandSendStatusDesc("已下发")
                .appConfirmationStatus(1).appConfirmationStatusDesc("已确认")
                .build();
    }

    private void recordsReturned(OtaUpgradeRecordMcpResultVO... records) {
        when(facade.listUpgradeRecordsByNorthbound(any(), any(), any(), any()))
                .thenReturn(R.success(List.of(records)));
    }

    @Test
    void 正常返回记录与状态名称() {
        recordsReturned(record("D1"));

        OtaRecordsResultVO result = tool.listUpgradeRecords(1001L, null, null, null);

        assertEquals(1, result.getTotal());
        OtaRecordsResultVO.Record first = result.getRecords().get(0);
        assertEquals("D1", first.getDeviceIdentification());
        assertEquals("升级失败", first.getUpgradeStatusDesc(), "状态要给名称，模型读不懂裸编码");
        assertEquals(1001L, first.getTaskId());
    }

    /**
     * 诊断「为什么没升上去」靠三个字段的组合，缺一个就只能给出「失败了」这种没法行动的结论。
     */
    @Test
    void 诊断三要素都要带出来() {
        recordsReturned(record("D1"));

        OtaRecordsResultVO.Record first = tool.listUpgradeRecords(1001L, null, null, null)
                .getRecords().get(0);

        assertEquals("已下发", first.getCommandSendStatusDesc(), "指令有没有送到，决定是查设备离线还是查设备自身");
        assertEquals(40, first.getProgress(), "进度停在哪，决定是卡下载还是卡刷写");
        assertEquals("DOWNLOAD_TIMEOUT", first.getErrorCode());
        assertEquals("固件下载超时", first.getErrorMessage());
    }

    /**
     * APP 未确认是「一直没动静」的常见原因，和升级失败完全不是一回事。
     */
    @Test
    void APP确认状态要带出来() {
        recordsReturned(record("D1"));

        OtaRecordsResultVO.Record first = tool.listUpgradeRecords(1001L, null, null, null)
                .getRecords().get(0);

        assertEquals("已确认", first.getAppConfirmationStatusDesc());
    }

    /**
     * 两个都不给就是「把这个租户所有升级记录捞一遍」，既读不完也没有诊断意义。
     * 校验要在打到下游之前拦住。
     */
    @Test
    void 任务ID与设备标识都不给时拒绝() {
        assertThrows(Exception.class, () -> tool.listUpgradeRecords(null, null, null, null));
        verify(facade, never()).listUpgradeRecordsByNorthbound(any(), any(), any(), any());
    }

    @Test
    void 只给设备标识也可以查() {
        recordsReturned(record("D1"));

        OtaRecordsResultVO result = tool.listUpgradeRecords(null, "D1", null, null);

        assertEquals(1, result.getTotal());
        assertEquals("D1", result.getDeviceIdentification());
    }

    @Test
    void 只看失败状态时把条件透给下游() {
        recordsReturned(record("D1"));

        tool.listUpgradeRecords(1001L, null, 3, null);

        verify(facade).listUpgradeRecordsByNorthbound(eq(1001L), any(), eq(3), any());
    }

    @Test
    void 超出上限时截断并置标记() {
        recordsReturned(record("D1"), record("D2"), record("D3"));

        OtaRecordsResultVO result = tool.listUpgradeRecords(1001L, null, null, 2);

        assertEquals(2, result.getTotal());
        assertTrue(result.getTruncated(), "截断了必须让模型知道，否则会把这一页当成失败台数");
    }

    @Test
    void 上限被收敛到硬上限() {
        recordsReturned(record("D1"));

        tool.listUpgradeRecords(1001L, null, null, 9999);

        ArgumentCaptor<Integer> limit = ArgumentCaptor.forClass(Integer.class);
        verify(facade).listUpgradeRecordsByNorthbound(any(), any(), any(), limit.capture());
        assertEquals(200, limit.getValue(), "超过硬上限要收敛，不能把请求原样透给下游");
    }

    @Test
    void 下游超时转成可读提示() {
        when(facade.listUpgradeRecordsByNorthbound(any(), any(), any(), any())).thenReturn(R.timeout());

        assertThrows(BizException.class, () -> tool.listUpgradeRecords(1001L, null, null, null));
    }

    @Test
    void 下游失败时透出原因() {
        when(facade.listUpgradeRecordsByNorthbound(any(), any(), any(), any()))
                .thenReturn(R.fail("查询OTA升级记录失败: 库连不上"));

        BizException error = assertThrows(BizException.class,
                () -> tool.listUpgradeRecords(1001L, null, null, null));
        assertTrue(error.getMessage().contains("库连不上"));
    }

    @Test
    void 空清单不报错() {
        when(facade.listUpgradeRecordsByNorthbound(any(), any(), any(), any())).thenReturn(R.success(null));

        OtaRecordsResultVO result = tool.listUpgradeRecords(1001L, null, null, null);

        assertEquals(0, result.getTotal());
        assertFalse(result.getTruncated());
        assertTrue(result.getRecords().isEmpty());
    }

    @Test
    void 缺少租户身份直接拒绝() {
        ContextUtil.remove();

        assertThrows(Exception.class, () -> tool.listUpgradeRecords(1001L, null, null, null));
    }
}
