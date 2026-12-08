package com.mqttsnet.thinglinks.ai.tool.iot.device;

import com.mqttsnet.thinglinks.ai.tool.ToolErrors;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.basic.utils.ArgumentAssert;
import com.mqttsnet.thinglinks.ai.vo.result.ThingModelResultVO;
import com.mqttsnet.thinglinks.link.facade.ProductMcpFacade;
import com.mqttsnet.thinglinks.product.vo.param.ProductParamVO;
import com.mqttsnet.thinglinks.productcommand.vo.param.ProductCommandParamVO;
import com.mqttsnet.thinglinks.productproperty.vo.param.ProductPropertyParamVO;
import com.mqttsnet.thinglinks.productservice.vo.param.ProductServiceParamVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Collections;
import java.util.List;
import java.util.Optional;

/**
 * 产品物模型查询。取数走 {@link ProductMcpFacade#getProductThingModelByNorthbound}，
 * 底层为 {@code /inner/mcp/product}。
 *
 * <p>可见范围与判权说明同 {@link DeviceTool}：租户级，由数据源切换保证。
 *
 * @author mqttsnet
 * @date 2026-08-16
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ThingModelTool {

    /**
     * 服务数量上限。物模型被截断比日志被截断危险——模型会据此断定「某属性不存在」，
     * 所以上限取得高，并且一旦命中必须显式标记
     */
    private static final int MAX_SERVICES = 50;

    private final ProductMcpFacade productMcpFacade;

    public ThingModelResultVO getThingModel(String productIdentification) {
        Long tenantId = ContextUtil.getTenantId();
        ArgumentAssert.notNull(tenantId, "无法获取当前租户");
        ArgumentAssert.notEmpty(productIdentification, "产品标识不能为空");

        R<ProductParamVO> result = productMcpFacade.getThingModel(productIdentification);
        if (result.getCode() == R.TIMEOUT_CODE) {
            throw ToolErrors.downstreamUnavailable("产品服务");
        }
        ProductParamVO product = result.getData();
        if (product == null) {
            throw BizException.wrap("未找到产品 " + productIdentification + "，请确认产品标识是否正确");
        }

        List<ProductServiceParamVO> source = Optional.ofNullable(product.getServices())
                .orElse(Collections.emptyList());
        int serviceCount = source.size();
        int propertyCount = source.stream()
                .mapToInt(s -> Optional.ofNullable(s.getProperties()).map(List::size).orElse(0))
                .sum();

        List<ThingModelResultVO.Service> services = source.stream()
                .limit(MAX_SERVICES)
                .map(ThingModelTool::toService)
                .toList();

        log.info("[ai-mcp] getThingModel tenantId={} productIdentification={} services={} properties={}",
                tenantId, productIdentification, serviceCount, propertyCount);

        return ThingModelResultVO.builder()
                .productIdentification(product.getProductIdentification())
                .productName(product.getProductName())
                .manufacturerName(product.getManufacturerName())
                .model(product.getModel())
                .deviceType(product.getDeviceType())
                .protocolType(product.getProtocolType())
                .dataFormat(product.getDataFormat())
                .activeVersionNo(product.getActiveVersionNo())
                .serviceCount(serviceCount)
                .propertyCount(propertyCount)
                .truncated(serviceCount > services.size())
                .services(services)
                .build();
    }

    private static ThingModelResultVO.Service toService(ProductServiceParamVO service) {
        return ThingModelResultVO.Service.builder()
                .serviceCode(service.getServiceCode())
                .serviceName(service.getServiceName())
                .serviceType(service.getServiceType())
                .serviceStatus(service.getServiceStatus())
                .description(service.getDescription())
                .properties(Optional.ofNullable(service.getProperties()).orElse(Collections.emptyList())
                        .stream().map(ThingModelTool::toProperty).toList())
                .commands(Optional.ofNullable(service.getCommands()).orElse(Collections.emptyList())
                        .stream().map(ThingModelTool::toCommand).toList())
                .build();
    }

    private static ThingModelResultVO.Property toProperty(ProductPropertyParamVO property) {
        return ThingModelResultVO.Property.builder()
                .propertyCode(property.getPropertyCode())
                .propertyName(property.getPropertyName())
                .datatype(property.getDatatype())
                .unit(property.getUnit())
                .min(property.getMin())
                .max(property.getMax())
                .step(property.getStep())
                .maxlength(property.getMaxlength())
                .enumlist(property.getEnumlist())
                .method(property.getMethod())
                .required(property.getRequired())
                .description(property.getDescription())
                .build();
    }

    private static ThingModelResultVO.Command toCommand(ProductCommandParamVO command) {
        return ThingModelResultVO.Command.builder()
                .commandCode(command.getCommandCode())
                .commandName(command.getCommandName())
                .description(command.getDescription())
                .build();
    }
}
