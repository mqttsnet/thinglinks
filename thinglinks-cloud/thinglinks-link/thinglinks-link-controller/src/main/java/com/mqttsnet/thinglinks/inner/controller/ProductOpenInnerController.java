package com.mqttsnet.thinglinks.inner.controller;

import com.mqttsnet.basic.annotation.log.WebLog;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.datascope.DataScopeHelper;
import com.mqttsnet.basic.interfaces.echo.EchoService;
import com.mqttsnet.thinglinks.product.service.ProductService;
import com.mqttsnet.thinglinks.product.vo.param.ProductParamVO;
import com.mqttsnet.thinglinks.product.vo.result.ProductResultVO;
import cn.hutool.core.util.StrUtil;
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
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 产品相关内部接口（inner）
 * HTTP Interface 服务间 RPC(Nacos 直连、不过网关)：透传 TenantId、无需 Token；网关拒绝外部访问。
 *
 * @author mqttsnet
 * @date 2025-06-22
 */
@Slf4j
@Validated
@RestController
@RequestMapping("/inner/productOpen")
@Tag(name = "inner-产品相关API")
public class ProductOpenInnerController {

    @Resource
    private ProductService productService;

    @Resource
    private ProductVersionService productVersionService;

    @Resource
    private DeviceService deviceService;

    @Resource
    private EchoService echoService;

    /**
     * 北向API-根据产品标识查询产品详情
     *
     * @param productIdentification 产品标识
     * @return 产品详情信息
     */
    @Operation(summary = "北向API查询产品详情", description = "北向API-根据产品标识查询产品详情")
    @GetMapping("/getProductDetailByNorthbound/{productIdentification}")
    @WebLog("北向API查询产品详情")
    public R<ProductResultVO> getProductDetailByNorthbound(@Parameter(description = "产品标识", required = true) @PathVariable("productIdentification") String productIdentification) {
        try {
            log.info("getProductDetailByNorthbound productIdentification:{}", productIdentification);
            ProductResultVO result = productService.findOneByProductIdentification(productIdentification);
            echoService.action(result);
            return R.success(result);
        } catch (Exception e) {
            log.error("查询产品详情失败,productIdentification:{}", productIdentification, e);
            return R.fail("查询产品详情失败: " + e.getMessage());
        }
    }

    /**
     * 北向API-根据产品标识查询产品物模型（包含已启用的服务、属性、命令）
     *
     * @param productIdentification 产品标识
     * @return 产品物模型完整信息
     */
    @Operation(summary = "北向API查询产品物模型", description = "北向API-根据产品标识查询产品物模型（包含已启用的服务、属性、命令）")
    @GetMapping("/getProductThingModelByNorthbound/{productIdentification}")
    @WebLog("北向API查询产品物模型")
    public R<ProductParamVO> getProductThingModelByNorthbound(@Parameter(description = "产品标识", required = true) @PathVariable("productIdentification") String productIdentification) {
        try {
            log.info("getProductThingModelByNorthbound productIdentification:{}", productIdentification);
            // 开启数据权限：MCP 请求的 path 恒为 /ai/mcp，拦截器按页面路径查不到配置，
            // 必须显式声明表名才会拼上 where 条件。北向 API 那条路径没有员工上下文，
            // 数据范围解析为空清单，行为与开启前一致
            DataScopeHelper.startDataScope("product");
            ProductParamVO result = productService.selectFullProductByProductIdentification(productIdentification);
            return R.success(result);
        } catch (Exception e) {
            log.error("查询产品物模型失败,productIdentification:{}", productIdentification, e);
            return R.fail("查询产品物模型失败: " + e.getMessage());
        }
    }

    /**
     * 北向API-产品版本分布
     *
     * <p>回答「这个产品的设备都在什么版本」「发布之后还有多少台没切过来」。
     *
     * <p>两件事刻意做成显式的：未绑定版本的设备<b>单独计数</b>（底层统计把它们归到空字符串键上，
     * 混进版本清单会变成一个「版本号为空」的诡异条目）；版本表里已经查不到的版本
     * <b>标 versionExists=false 而不是丢掉</b>，否则各版本设备数加起来会对不上总数。
     *
     * @param productIdentification 产品标识
     * @return 版本分布
     */
    @Operation(summary = "北向API产品版本分布", description = "北向API-各产品版本上的设备数与该版本的发布状态")
    @GetMapping("/getProductVersionDistributionByNorthbound/{productIdentification}")
    public R<ProductVersionDistributionMcpResultVO> getProductVersionDistributionByNorthbound(
            @Parameter(description = "产品标识", required = true) @PathVariable("productIdentification") String productIdentification) {
        try {
            log.info("getProductVersionDistributionByNorthbound productIdentification:{}", productIdentification);
            ArgumentAssert.notBlank(productIdentification, "产品标识不能为空");

            // 产品不存在必须报错，不能回一份 totalDevices=0 的空结果:
            // 那样「产品标识打错了」与「产品存在但一台设备都没有」在出参上完全一样,
            // 模型会把打错的标识当成「这个产品没有设备」如实汇报出去
            DataScopeHelper.startDataScope("product");
            ProductResultVO product = productService.findOneByProductIdentification(productIdentification);
            ArgumentAssert.notNull(product, "未找到产品 " + productIdentification
                    + "，请确认产品标识是否正确，或该产品不在你的数据范围内");
            String productName = product.getProductName();

            // startDataScope 是一次性的：拦截器取走后立刻清掉，所以每条查询前都要重新开
            DataScopeHelper.startDataScope("device");
            DeviceVersionDistributionVO distribution =
                    deviceService.countDeviceVersionDistribution(productIdentification);

            DataScopeHelper.startDataScope("product_version");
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
            return R.success(result);
        } catch (Exception e) {
            log.error("查询产品版本分布失败", e);
            return R.fail("查询产品版本分布失败: " + e.getMessage());
        }
    }
}
