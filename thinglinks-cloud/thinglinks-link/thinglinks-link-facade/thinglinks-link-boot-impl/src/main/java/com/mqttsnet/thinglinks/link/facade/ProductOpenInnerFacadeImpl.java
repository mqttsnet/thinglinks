package com.mqttsnet.thinglinks.link.facade;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.product.service.ProductService;
import com.mqttsnet.thinglinks.product.vo.param.ProductParamVO;
import com.mqttsnet.thinglinks.product.vo.result.ProductResultVO;
import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.interfaces.echo.EchoService;
import com.mqttsnet.basic.utils.ArgumentAssert;
import com.mqttsnet.thinglinks.converter.ProductVersionDistributionMcpConverter;
import com.mqttsnet.thinglinks.device.service.DeviceService;
import com.mqttsnet.thinglinks.device.vo.result.DeviceVersionDistributionVO;
import com.mqttsnet.thinglinks.productversion.entity.ProductVersion;
import com.mqttsnet.thinglinks.productversion.service.ProductVersionService;
import com.mqttsnet.thinglinks.productversion.vo.result.ProductVersionDistributionMcpResultVO;

import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * Description:
 *
 * @author Sun ShiHuan
 * @version 1.0.0
 * @since 2026/1/29
 */
@Slf4j
@Service
public class ProductOpenInnerFacadeImpl implements ProductOpenInnerFacade {

    @Autowired
    private ProductService productService;

    @Autowired
    private ProductVersionService productVersionService;

    @Autowired
    private DeviceService deviceService;

    @Autowired
    private EchoService echoService;


    @Override
    public R<ProductResultVO> getProductDetailByNorthbound(String productIdentification) {
        try {
            return R.success(productService.findOneByProductIdentification(productIdentification));
        } catch (Exception e) {
            return R.fail("Error processing get product detail by northbound event: " + e.getMessage());
        }
    }

    @Override
    public R<ProductParamVO> getProductThingModelByNorthbound(String productIdentification) {
        try {
            return R.success(productService.selectFullProductByProductIdentification(productIdentification));
        } catch (Exception e) {
            return R.fail("Error processing get product thing model by northbound event: " + e.getMessage());
        }
    }

    @Override
    public R<ProductVersionDistributionMcpResultVO> getProductVersionDistributionByNorthbound(String productIdentification) {
        try {
            ArgumentAssert.notBlank(productIdentification, "产品标识不能为空");
            return R.success(buildVersionDistribution(productIdentification));
        } catch (Exception e) {
            log.error("查询产品版本分布失败", e);
            return R.fail("查询产品版本分布失败: " + e.getMessage());
        }
    }

    /**
     * 设备数与版本元信息各查一次，然后在内存里对齐。
     *
     * <p>版本元信息一次性把该产品所有版本查回来，不要按版本号逐个查——
     * 一个产品的版本数不封顶，逐个查就是几十次往返。
     */
    private ProductVersionDistributionMcpResultVO buildVersionDistribution(String productIdentification) {
        // 产品不存在必须报错，不能回一份 totalDevices=0 的空结果:
        // 那样「产品标识打错了」与「产品存在但一台设备都没有」在出参上完全一样,
        // 模型会把打错的标识当成「这个产品没有设备」如实汇报出去
        ProductResultVO product = productService.findOneByProductIdentification(productIdentification);
        ArgumentAssert.notNull(product, "未找到产品 " + productIdentification
                + "，请确认产品标识是否正确，或该产品不在你的数据范围内");
        String productName = product.getProductName();

        DeviceVersionDistributionVO distribution = deviceService.countDeviceVersionDistribution(productIdentification);
        Map<String, ProductVersionDistributionMcpConverter.VersionMeta> metas =
                productVersionService.listByProductIdentification(productIdentification).stream()
                        .filter(version -> StrUtil.isNotBlank(version.getVersionNo()))
                        .collect(Collectors.toMap(ProductVersion::getVersionNo,
                                version -> new ProductVersionDistributionMcpConverter.VersionMeta(
                                        version.getVersionStatus(), version.getPublishStrategy(),
                                        version.getPublishTime()),
                                (existing, replacement) -> existing));

        ProductVersionDistributionMcpResultVO result = ProductVersionDistributionMcpConverter.toMcp(
                productIdentification, productName, distribution.getVersionCounts(), metas);
        // 版本状态与发布方式是字典编码，不回显模型只能看到 0/1/2
        echoService.action(result.getVersions());
        return result;
    }
}
