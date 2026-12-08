package com.mqttsnet.thinglinks.ai.tool.iot.device;

import com.mqttsnet.thinglinks.ai.tool.ToolErrors;
import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.basic.utils.ArgumentAssert;
import com.mqttsnet.thinglinks.ai.vo.result.ProductVersionDistributionResultVO;
import com.mqttsnet.thinglinks.link.facade.ProductOpenInnerFacade;
import com.mqttsnet.thinglinks.productversion.vo.result.ProductVersionDistributionMcpResultVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * 产品版本分布。取数走 {@link ProductOpenInnerFacade#getProductVersionDistributionByNorthbound}，
 * 底层为 {@code /inner/productOpen}。
 *
 * <p>用途是发布或升级之后的收尾核对：<b>还有多少台没切过来</b>。
 * 与 OTA 三个工具互补——OTA 说的是任务里成功多少台，这里说的是设备实际停在哪个版本。
 * 两者可以不一致：升级成功但版本没切、或任务已完成但设备根本没进范围。
 *
 * <p>这里<b>没有条数上限也不需要</b>：返回的是按版本聚合后的桶，一个产品的版本数是有限的，
 * 不会像设备清单那样撑爆上下文。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ProductVersionDistributionTool {

    private final ProductOpenInnerFacade productOpenInnerFacade;

    /**
     * @param productIdentification 产品标识，必填
     */
    public ProductVersionDistributionResultVO getVersionDistribution(String productIdentification) {
        Long tenantId = ContextUtil.getTenantId();
        ArgumentAssert.notNull(tenantId, "无法获取当前租户");
        ArgumentAssert.notBlank(productIdentification, "产品标识不能为空");

        R<ProductVersionDistributionMcpResultVO> result =
                productOpenInnerFacade.getProductVersionDistributionByNorthbound(productIdentification);
        if (result.getCode() == R.TIMEOUT_CODE) {
            throw ToolErrors.downstreamUnavailable("产品服务");
        }
        if (!result.getIsSuccess()) {
            throw BizException.wrap(StrUtil.blankToDefault(result.getMsg(), "查询产品版本分布失败，请稍后重试"));
        }
        ProductVersionDistributionMcpResultVO source = result.getData();
        if (source == null) {
            throw BizException.wrap("未找到产品 " + productIdentification
                    + "，请确认产品标识是否正确，或该产品不在你的数据范围内");
        }

        List<ProductVersionDistributionResultVO.VersionBucket> versions =
                Optional.ofNullable(source.getVersions()).orElseGet(Collections::emptyList).stream()
                        .filter(Objects::nonNull)
                        .map(ProductVersionDistributionTool::toBucket)
                        .toList();

        log.info("[ai-mcp] getVersionDistribution tenantId={} productIdentification={} totalDevices={} versions={}",
                tenantId, productIdentification, source.getTotalDevices(), versions.size());

        return ProductVersionDistributionResultVO.builder()
                .productIdentification(source.getProductIdentification())
                .productName(source.getProductName())
                .totalDevices(source.getTotalDevices())
                .unboundDeviceCount(source.getUnboundDeviceCount())
                .versions(versions)
                .build();
    }

    private static ProductVersionDistributionResultVO.VersionBucket toBucket(
            ProductVersionDistributionMcpResultVO.VersionBucket bucket) {
        return ProductVersionDistributionResultVO.VersionBucket.builder()
                .versionNo(bucket.getVersionNo())
                .deviceCount(bucket.getDeviceCount())
                .versionStatusDesc(bucket.getVersionStatusDesc())
                .publishStrategyDesc(bucket.getPublishStrategyDesc())
                .publishTime(bucket.getPublishTime())
                .versionExists(bucket.getVersionExists())
                .build();
    }
}
