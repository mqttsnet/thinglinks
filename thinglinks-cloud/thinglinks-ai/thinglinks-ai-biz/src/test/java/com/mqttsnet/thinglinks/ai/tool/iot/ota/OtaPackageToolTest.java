package com.mqttsnet.thinglinks.ai.tool.iot.ota;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.ai.vo.result.OtaPackagesResultVO;
import com.mqttsnet.thinglinks.link.facade.OtaOpenInnerFacade;
import com.mqttsnet.thinglinks.ota.vo.result.OtaPackageMcpResultVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 两条要钉住：<b>不能带出升级包下载地址</b>（会被当成可访问链接复述给用户），
 * 以及状态必须带名称——非启用状态的包版本再高也升不上去，少了状态就会给出做不到的建议。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
class OtaPackageToolTest {

    private OtaOpenInnerFacade facade;
    private OtaPackageTool tool;

    @BeforeEach
    void setUp() {
        facade = mock(OtaOpenInnerFacade.class);
        tool = new OtaPackageTool(facade);
        ContextUtil.setTenantId(1L);
    }

    @AfterEach
    void tearDown() {
        ContextUtil.remove();
    }

    private static OtaPackageMcpResultVO pkg(String version) {
        return OtaPackageMcpResultVO.builder()
                .packageId(2001L)
                .packageName("水晶球固件包" + version)
                .packageType(0).packageTypeDesc("固件包")
                .productIdentification("2992007290322944")
                .version(version)
                .productVersionNo("7954468263403520")
                .status(1).statusDesc("已启用")
                .description("例行升级")
                .build();
    }

    private void packagesReturned(OtaPackageMcpResultVO... packages) {
        when(facade.listUpgradePackagesByNorthbound(any(), any(), any()))
                .thenReturn(R.success(List.of(packages)));
    }

    @Test
    void 正常返回版本与状态名称() {
        packagesReturned(pkg("1.2.0"));

        OtaPackagesResultVO result = tool.listUpgradePackages(null, null, null);

        assertEquals(1, result.getTotal());
        OtaPackagesResultVO.Package first = result.getPackages().get(0);
        assertEquals("1.2.0", first.getVersion());
        assertEquals("已启用", first.getStatusDesc(), "状态要给名称：非启用的包版本再高也升不上去");
        assertEquals("固件包", first.getPackageTypeDesc(), "软固件是两个通道，不能混着报");
    }

    /**
     * 下载地址是内部存储位置。出参结构里根本不该有这个字段——
     * 靠「转换器忘了填」来保证太脆，这里从字段名层面钉死。
     */
    @Test
    void 出参不含升级包下载地址() {
        Set<String> fields = java.util.Arrays.stream(OtaPackagesResultVO.Package.class.getDeclaredFields())
                .map(Field::getName)
                .collect(Collectors.toSet());

        assertFalse(fields.contains("fileLocation"), "升级包下载地址不能给模型");
        assertFalse(fields.contains("filePath"));
        assertFalse(fields.contains("url"));
        assertFalse(fields.contains("signMethod"), "签名方式属于分发实现细节，对诊断没有帮助");
    }

    @Test
    void 超出上限时截断并置标记() {
        packagesReturned(pkg("1.0"), pkg("1.1"), pkg("1.2"));

        OtaPackagesResultVO result = tool.listUpgradePackages(null, null, 2);

        assertEquals(2, result.getTotal());
        assertTrue(result.getTruncated(), "截断了必须让模型知道，否则会漏报可用版本");
    }

    @Test
    void 上限被收敛到硬上限() {
        packagesReturned(pkg("1.0"));

        tool.listUpgradePackages(null, null, 9999);

        ArgumentCaptor<Integer> limit = ArgumentCaptor.forClass(Integer.class);
        verify(facade).listUpgradePackagesByNorthbound(any(), any(), limit.capture());
        assertEquals(100, limit.getValue(), "超过硬上限要收敛，不能把请求原样透给下游");
    }

    @Test
    void 筛选条件透给下游并回显() {
        packagesReturned(pkg("1.0"));

        OtaPackagesResultVO result = tool.listUpgradePackages("2992007290322944", 0, null);

        verify(facade).listUpgradePackagesByNorthbound(eq("2992007290322944"), eq(0), any());
        assertEquals("2992007290322944", result.getProductIdentification());
        assertEquals(0, result.getPackageType());
    }

    @Test
    void 下游超时转成可读提示() {
        when(facade.listUpgradePackagesByNorthbound(any(), any(), any())).thenReturn(R.timeout());

        assertThrows(BizException.class, () -> tool.listUpgradePackages(null, null, null));
    }

    @Test
    void 下游失败时透出原因() {
        when(facade.listUpgradePackagesByNorthbound(any(), any(), any()))
                .thenReturn(R.fail("查询OTA升级包清单失败: 库连不上"));

        BizException error = assertThrows(BizException.class,
                () -> tool.listUpgradePackages(null, null, null));
        assertTrue(error.getMessage().contains("库连不上"));
    }

    @Test
    void 空清单不报错() {
        when(facade.listUpgradePackagesByNorthbound(any(), any(), any())).thenReturn(R.success(null));

        OtaPackagesResultVO result = tool.listUpgradePackages(null, null, null);

        assertEquals(0, result.getTotal());
        assertTrue(result.getPackages().isEmpty());
    }

    @Test
    void 缺少租户身份直接拒绝() {
        ContextUtil.remove();

        assertThrows(Exception.class, () -> tool.listUpgradePackages(null, null, null));
    }
}
