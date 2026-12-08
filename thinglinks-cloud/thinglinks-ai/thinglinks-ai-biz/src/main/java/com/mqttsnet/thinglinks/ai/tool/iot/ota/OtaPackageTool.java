package com.mqttsnet.thinglinks.ai.tool.iot.ota;

import com.mqttsnet.thinglinks.ai.tool.ToolErrors;
import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.basic.utils.ArgumentAssert;
import com.mqttsnet.thinglinks.ai.vo.result.OtaPackagesResultVO;
import com.mqttsnet.thinglinks.link.facade.OtaOpenInnerFacade;
import com.mqttsnet.thinglinks.ota.vo.result.OtaPackageMcpResultVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * OTA 升级包清单。取数走 {@link OtaOpenInnerFacade#listUpgradePackagesByNorthbound}，
 * 底层为 {@code /inner/otaOpen}。
 *
 * <p>下游走的是分页查询而不是 {@code getOtaUpgradesResultDTOList}：后者的 wrapper
 * 只认 id / ids / status，产品标识与包类型传了会被静默丢掉，筛不动。
 *
 * <p>升级包下载地址不在出参里：那是内部存储位置，对诊断没有帮助，
 * 拿出来只会被当成可访问链接复述给用户。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OtaPackageTool {

    private static final int DEFAULT_LIMIT = 20;
    private static final int MAX_LIMIT = 100;

    private final OtaOpenInnerFacade otaOpenInnerFacade;

    /**
     * @param productIdentification 产品标识，可空
     * @param packageType           升级包类型，可空
     * @param limit                 返回条数上限，可空
     */
    public OtaPackagesResultVO listUpgradePackages(String productIdentification, Integer packageType, Integer limit) {
        Long tenantId = ContextUtil.getTenantId();
        ArgumentAssert.notNull(tenantId, "无法获取当前租户");

        int normalizedLimit = limit == null || limit <= 0 ? DEFAULT_LIMIT : Math.min(limit, MAX_LIMIT);

        R<List<OtaPackageMcpResultVO>> result = otaOpenInnerFacade.listUpgradePackagesByNorthbound(
                productIdentification, packageType, normalizedLimit);
        if (result.getCode() == R.TIMEOUT_CODE) {
            throw ToolErrors.downstreamUnavailable("设备服务");
        }
        if (!result.getIsSuccess()) {
            throw BizException.wrap(StrUtil.blankToDefault(result.getMsg(), "查询OTA升级包清单失败，请稍后重试"));
        }
        List<OtaPackageMcpResultVO> source = Optional.ofNullable(result.getData())
                .orElseGet(Collections::emptyList);
        // 下游多取一条用于判断截断，这里据此设标记并裁回上限
        boolean truncated = source.size() > normalizedLimit;
        List<OtaPackageMcpResultVO> kept = truncated ? source.subList(0, normalizedLimit) : source;

        List<OtaPackagesResultVO.Package> packages = kept.stream()
                .filter(Objects::nonNull)
                .map(OtaPackageTool::toPackage)
                .toList();

        log.info("[ai-mcp] listUpgradePackages tenantId={} productIdentification={} packageType={} packages={} truncated={}",
                tenantId, productIdentification, packageType, packages.size(), truncated);

        return OtaPackagesResultVO.builder()
                .productIdentification(productIdentification)
                .packageType(packageType)
                .total(packages.size())
                .truncated(truncated)
                .packages(packages)
                .build();
    }

    private static OtaPackagesResultVO.Package toPackage(OtaPackageMcpResultVO pkg) {
        return OtaPackagesResultVO.Package.builder()
                .packageId(pkg.getPackageId())
                .packageName(pkg.getPackageName())
                .packageTypeDesc(pkg.getPackageTypeDesc())
                .productIdentification(pkg.getProductIdentification())
                .version(pkg.getVersion())
                .productVersionNo(pkg.getProductVersionNo())
                .status(pkg.getStatus())
                .statusDesc(pkg.getStatusDesc())
                .description(pkg.getDescription())
                .createdTime(pkg.getCreatedTime())
                .build();
    }
}
