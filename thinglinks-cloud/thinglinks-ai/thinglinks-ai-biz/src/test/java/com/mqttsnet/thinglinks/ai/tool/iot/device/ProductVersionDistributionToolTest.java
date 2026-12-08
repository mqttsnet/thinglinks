package com.mqttsnet.thinglinks.ai.tool.iot.device;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.ai.vo.result.ProductVersionDistributionResultVO;
import com.mqttsnet.thinglinks.link.facade.ProductOpenInnerFacade;
import com.mqttsnet.thinglinks.productversion.vo.result.ProductVersionDistributionMcpResultVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 这个工具的价值全在三个容易被混掉的口径上：<b>未绑定版本</b>不等于绑在旧版本、
 * <b>版本已被清理</b>要单独指出、以及各版本设备数<b>不能悄悄丢掉</b>某一类导致加不回总数。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
class ProductVersionDistributionToolTest {

    private ProductOpenInnerFacade facade;
    private ProductVersionDistributionTool tool;

    @BeforeEach
    void setUp() {
        facade = mock(ProductOpenInnerFacade.class);
        tool = new ProductVersionDistributionTool(facade);
        ContextUtil.setTenantId(1L);
    }

    @AfterEach
    void tearDown() {
        ContextUtil.remove();
    }

    private static ProductVersionDistributionMcpResultVO.VersionBucket bucket(String versionNo, long count,
                                                                             String statusDesc, boolean exists) {
        return ProductVersionDistributionMcpResultVO.VersionBucket.builder()
                .versionNo(versionNo)
                .deviceCount(count)
                .versionStatus(1).versionStatusDesc(statusDesc)
                .publishStrategy(0).publishStrategyDesc("全量")
                .versionExists(exists)
                .build();
    }

    private void distributionReturned(long total, long unbound,
                                      ProductVersionDistributionMcpResultVO.VersionBucket... buckets) {
        when(facade.getProductVersionDistributionByNorthbound(any()))
                .thenReturn(R.success(ProductVersionDistributionMcpResultVO.builder()
                        .productIdentification("P1").productName("测试产品")
                        .totalDevices(total).unboundDeviceCount(unbound)
                        .versions(List.of(buckets))
                        .build()));
    }

    @Test
    void 正常返回各版本设备数与状态名称() {
        distributionReturned(30L, 0L, bucket("V2", 20L, "已发布", true), bucket("V1", 10L, "已归档", true));

        ProductVersionDistributionResultVO result = tool.getVersionDistribution("P1");

        assertEquals("测试产品", result.getProductName());
        assertEquals(30L, result.getTotalDevices());
        assertEquals(2, result.getVersions().size());
        assertEquals("V2", result.getVersions().get(0).getVersionNo());
        assertEquals("已发布", result.getVersions().get(0).getVersionStatusDesc(), "状态要给名称，模型读不懂裸编码");
        assertEquals("全量", result.getVersions().get(0).getPublishStrategyDesc());
    }

    /**
     * 「没绑版本」与「绑在旧版本上」要处理的事情不同，不能混成一个数。
     */
    @Test
    void 未绑定版本的设备单独计数() {
        distributionReturned(15L, 5L, bucket("V1", 10L, "已发布", true));

        ProductVersionDistributionResultVO result = tool.getVersionDistribution("P1");

        assertEquals(5L, result.getUnboundDeviceCount());
        assertFalse(result.getVersions().stream().anyMatch(v -> v.getVersionNo() == null || v.getVersionNo().isEmpty()),
                "未绑定的设备不能混成一个版本号为空的条目");
    }

    /**
     * 设备绑在已被清理的版本上是异常，标记必须透出来——静默过滤会让各版本设备数加不回总数。
     */
    @Test
    void 已清理的版本要标记而不是丢掉() {
        distributionReturned(12L, 0L, bucket("V2", 10L, "已发布", true), bucket("GONE", 2L, null, false));

        ProductVersionDistributionResultVO result = tool.getVersionDistribution("P1");

        assertEquals(2, result.getVersions().size(), "已清理的版本要保留在清单里，否则设备数对不上");
        ProductVersionDistributionResultVO.VersionBucket orphan = result.getVersions().stream()
                .filter(v -> "GONE".equals(v.getVersionNo()))
                .findFirst().orElseThrow();
        assertEquals(Boolean.FALSE, orphan.getVersionExists());
        assertEquals(2L, orphan.getDeviceCount());
    }

    @Test
    void 产品标识为空时拒绝且不打下游() {
        assertThrows(Exception.class, () -> tool.getVersionDistribution("  "));
        verify(facade, never()).getProductVersionDistributionByNorthbound(any());
    }

    @Test
    void 产品不存在时给出可行动的提示() {
        when(facade.getProductVersionDistributionByNorthbound(any())).thenReturn(R.success(null));

        BizException error = assertThrows(BizException.class, () -> tool.getVersionDistribution("NOPE"));
        assertTrue(error.getMessage().contains("NOPE"));
    }

    /**
     * 下游总会构造出 VO，于是「产品标识打错了」与「产品存在但没有设备」
     * 在出参上完全一样（都是 totalDevices=0），模型会把打错的标识当成
     * 「这个产品没有设备」如实汇报。下游现在对不存在的产品返回失败，这里钉住工具会透出原因。
     */
    @Test
    void 产品不存在时不能伪装成零设备() {
        when(facade.getProductVersionDistributionByNorthbound(any()))
                .thenReturn(R.fail("查询产品版本分布失败: 未找到产品 NOPE，请确认产品标识是否正确"));

        BizException error = assertThrows(BizException.class, () -> tool.getVersionDistribution("NOPE"));
        assertTrue(error.getMessage().contains("未找到产品"),
                () -> "必须透出「产品不存在」，不能回一份 0 设备的空结果：实际 " + error.getMessage());
    }

    @Test
    void 下游超时转成可读提示() {
        when(facade.getProductVersionDistributionByNorthbound(any())).thenReturn(R.timeout());

        assertThrows(BizException.class, () -> tool.getVersionDistribution("P1"));
    }

    @Test
    void 下游失败时透出原因() {
        when(facade.getProductVersionDistributionByNorthbound(any()))
                .thenReturn(R.fail("查询产品版本分布失败: 库连不上"));

        BizException error = assertThrows(BizException.class, () -> tool.getVersionDistribution("P1"));
        assertTrue(error.getMessage().contains("库连不上"));
    }

    @Test
    void 没有任何版本时不报错() {
        distributionReturned(0L, 0L);

        ProductVersionDistributionResultVO result = tool.getVersionDistribution("P1");

        assertEquals(0L, result.getTotalDevices());
        assertTrue(result.getVersions().isEmpty());
    }

    @Test
    void 缺少租户身份直接拒绝() {
        ContextUtil.remove();

        assertThrows(Exception.class, () -> tool.getVersionDistribution("P1"));
    }
}
