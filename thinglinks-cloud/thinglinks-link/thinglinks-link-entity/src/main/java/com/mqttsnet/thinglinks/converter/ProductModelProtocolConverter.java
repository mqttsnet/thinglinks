package com.mqttsnet.thinglinks.converter;

import java.util.Collections;
import java.util.List;
import java.util.Optional;

import com.mqttsnet.thinglinks.cache.vo.product.ProductModelCacheVO;
import com.mqttsnet.thinglinks.productcommand.vo.param.ProductCommandParamVO;
import com.mqttsnet.thinglinks.productcommandrequest.vo.param.ProductCommandRequestParamVO;
import com.mqttsnet.thinglinks.productcommandresponse.vo.param.ProductCommandResponseParamVO;
import com.mqttsnet.thinglinks.productproperty.vo.param.ProductPropertyParamVO;
import com.mqttsnet.thinglinks.productservice.vo.param.ProductServiceParamVO;
import com.mqttsnet.thinglinks.protocol.vo.result.ProductModelResultVO;

/**
 * 物模型出网投影转换器 ── 内部物模型({@link ProductModelCacheVO})→ 下发给设备的
 * {@link ProductModelResultVO}。
 *
 * <p>白名单裁剪集中在这里。<b>加字段前想清楚:这里的每个字段都会原样发到设备侧,
 * 出网之后就收不回来了。</b>
 *
 * <p>被刻意挡在外面的字段,分两类:
 * <ul>
 * <li><b>当前确实带值的</b>:{@code tenantId} ── 由
 * {@code ProductModelCacheService#loadProductModelFromDbByVersionNo} 显式写入,不挡就会随模型出网。</li>
 * <li><b>当前恒为 null、挡的是结构风险的</b>:各层 {@code createdOrgId}(DATASOURCE_COLUMN 的租户线列)
 * 与 {@code templateId} / {@code productId} / {@code serviceId} / {@code commandId} 等内部主键。
 * 版本快照树({@code ProductSnapshot*VO})本身不存这些字段,所以经
 * {@code toModelCacheVO} 转出来时它们是空的;但承载物模型的 {@code Product*ParamVO} 在写入路径上
 * 是带值的同一批类型,只要快照结构一变或有人从别的来源塞进同一组 VO,这些值就会顺着出网。
 * 挡在这里是让"出网字段"由投影类显式决定,而不是由上游恰好没填决定。</li>
 * </ul>
 *
 * <p>没有用 {@code BeanUtil} 之类的自动拷贝:自动拷贝在源类新增字段时会**默默**把新字段带出网,
 * 正好和上面的意图相反。手写映射 + 字段覆盖测试才能让"新增字段忘了决策"这件事当场暴露。
 *
 * @author mqttsnet
 */
public class ProductModelProtocolConverter {

    private ProductModelProtocolConverter() {
    }

    /**
     * 内部物模型投影为出网结构。
     *
     * @param source 内部物模型;为 null 返 null
     * @return 出网物模型
     */
    public static ProductModelResultVO toProtocolModel(ProductModelCacheVO source) {
        if (source == null) {
            return null;
        }
        return ProductModelResultVO.builder()
            .appId(source.getAppId())
            .productIdentification(source.getProductIdentification())
            .productName(source.getProductName())
            .productType(source.getProductType())
            .manufacturerId(source.getManufacturerId())
            .manufacturerName(source.getManufacturerName())
            .model(source.getModel())
            .dataFormat(source.getDataFormat())
            .deviceType(source.getDeviceType())
            .protocolType(source.getProtocolType())
            .activeVersionNo(source.getActiveVersionNo())
            .icon(source.getIcon())
            .remark(source.getRemark())
            .services(nullSafe(source.getServices()).stream()
                .map(ProductModelProtocolConverter::toService)
                .toList())
            .build();
    }

    private static ProductModelResultVO.ServiceItem toService(ProductServiceParamVO source) {
        return ProductModelResultVO.ServiceItem.builder()
            .serviceCode(source.getServiceCode())
            .serviceName(source.getServiceName())
            .serviceType(source.getServiceType())
            .serviceStatus(source.getServiceStatus())
            .description(source.getDescription())
            .remark(source.getRemark())
            .properties(nullSafe(source.getProperties()).stream()
                .map(ProductModelProtocolConverter::toProperty)
                .toList())
            .commands(nullSafe(source.getCommands()).stream()
                .map(ProductModelProtocolConverter::toCommand)
                .toList())
            .build();
    }

    private static ProductModelResultVO.ServiceItem.PropertyItem toProperty(ProductPropertyParamVO source) {
        return ProductModelResultVO.ServiceItem.PropertyItem.builder()
            .propertyCode(source.getPropertyCode())
            .propertyName(source.getPropertyName())
            .datatype(source.getDatatype())
            .description(source.getDescription())
            .enumlist(source.getEnumlist())
            .max(source.getMax())
            .maxlength(source.getMaxlength())
            .method(source.getMethod())
            .min(source.getMin())
            .required(source.getRequired())
            .step(source.getStep())
            .unit(source.getUnit())
            .icon(source.getIcon())
            .remark(source.getRemark())
            .build();
    }

    private static ProductModelResultVO.ServiceItem.CommandItem toCommand(ProductCommandParamVO source) {
        return ProductModelResultVO.ServiceItem.CommandItem.builder()
            .commandCode(source.getCommandCode())
            .commandName(source.getCommandName())
            .description(source.getDescription())
            .remark(source.getRemark())
            .requests(nullSafe(source.getRequests()).stream()
                .map(ProductModelProtocolConverter::toRequestParameter)
                .toList())
            .responses(nullSafe(source.getResponses()).stream()
                .map(ProductModelProtocolConverter::toResponseParameter)
                .toList())
            .build();
    }

    private static ProductModelResultVO.ServiceItem.CommandItem.ParameterItem toRequestParameter(
        ProductCommandRequestParamVO source) {
        return ProductModelResultVO.ServiceItem.CommandItem.ParameterItem.builder()
            .parameterCode(source.getParameterCode())
            .parameterName(source.getParameterName())
            .parameterDescription(source.getParameterDescription())
            .datatype(source.getDatatype())
            .enumlist(source.getEnumlist())
            .max(source.getMax())
            .maxlength(source.getMaxlength())
            .min(source.getMin())
            .required(source.getRequired())
            .step(source.getStep())
            .unit(source.getUnit())
            .remark(source.getRemark())
            .build();
    }

    private static ProductModelResultVO.ServiceItem.CommandItem.ParameterItem toResponseParameter(
        ProductCommandResponseParamVO source) {
        return ProductModelResultVO.ServiceItem.CommandItem.ParameterItem.builder()
            .parameterCode(source.getParameterCode())
            .parameterName(source.getParameterName())
            .parameterDescription(source.getParameterDescription())
            .datatype(source.getDatatype())
            .enumlist(source.getEnumlist())
            .max(source.getMax())
            .maxlength(source.getMaxlength())
            .min(source.getMin())
            .required(source.getRequired())
            .step(source.getStep())
            .unit(source.getUnit())
            .remark(source.getRemark())
            .build();
    }

    private static <T> List<T> nullSafe(List<T> source) {
        return Optional.ofNullable(source).orElseGet(Collections::emptyList);
    }
}
