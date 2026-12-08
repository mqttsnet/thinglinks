package com.mqttsnet.thinglinks.service.linkage.support;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.dto.linkage.condition.group.DevicePropertiesConditionDTO;
import com.mqttsnet.thinglinks.dto.linkage.condition.group.DevicePropertiesConditionGroupDTO;
import com.mqttsnet.thinglinks.dto.linkage.condition.group.DevicePropertiesLeftParamDTO;
import com.mqttsnet.thinglinks.dto.linkage.condition.group.DevicePropertiesRightParamsDTO;
import com.mqttsnet.thinglinks.link.facade.ProductOpenInnerFacade;
import com.mqttsnet.thinglinks.product.vo.param.ProductParamVO;
import com.mqttsnet.thinglinks.productproperty.vo.param.ProductPropertyParamVO;
import com.mqttsnet.thinglinks.productservice.vo.param.ProductServiceParamVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 保存规则条件时，按物模型校验左值与阈值。
 *
 * <p>拦的是三类配错：属性在物模型里不存在、阈值不是该属性的数据类型、阈值落在量程外。
 * 这三类配错在运行期都<b>不会报错</b> —— 属性取不到值就判 false，阈值量纲错了就是永不触发或永远触发，
 * 只能等线上「这条规则怎么不响」才被发现。数值属性的量程已是必填（见 link 侧 checkedDimension），
 * 这里正好拿来当判据。
 *
 * <p>拿不到物模型时<b>放行</b>：link 服务不可用不该连累规则保存，校验是加固不是准入门槛。
 *
 * @author mqttsnet
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RuleConditionThingModelValidator {

    private final ProductOpenInnerFacade productOpenInnerFacade;

    /**
     * 校验设备属性触发条件。
     *
     * @param groups 条件组
     * @throws BizException 存在配错时抛出，消息里点名是哪个属性、哪个值
     */
    public void validate(List<DevicePropertiesConditionGroupDTO> groups) {
        if (CollUtil.isEmpty(groups)) {
            return;
        }
        List<String> problems = new ArrayList<>();
        // 同一条规则的条件常常指向同一个产品，物模型按产品取一次即可
        Map<String, Map<String, ProductPropertyParamVO>> modelCache = new LinkedHashMap<>();

        groups.stream()
                .filter(group -> group != null && CollUtil.isNotEmpty(group.getConditions()))
                .flatMap(group -> group.getConditions().stream())
                .filter(Objects::nonNull)
                .forEach(condition -> validateCondition(condition, modelCache, problems));

        if (!problems.isEmpty()) {
            throw BizException.wrap(String.join("；", problems));
        }
    }

    private void validateCondition(DevicePropertiesConditionDTO condition,
                                   Map<String, Map<String, ProductPropertyParamVO>> modelCache,
                                   List<String> problems) {
        DevicePropertiesLeftParamDTO leftParam = condition.getLeftParam();
        if (leftParam == null || StrUtil.hasBlank(leftParam.getProductIdentification(),
                leftParam.getServiceCode(), leftParam.getField())) {
            return;
        }
        Map<String, ProductPropertyParamVO> properties =
                modelCache.computeIfAbsent(leftParam.getProductIdentification(), this::loadProperties);
        if (properties == null) {
            // 物模型取不到:放行,不因为 link 不可用挡住规则保存
            return;
        }
        String propertyKey = leftParam.getServiceCode() + "." + leftParam.getField();
        ProductPropertyParamVO property = properties.get(propertyKey);
        if (property == null) {
            problems.add(String.format("属性【%s】在产品【%s】的物模型里不存在",
                    propertyKey, leftParam.getProductIdentification()));
            return;
        }
        if (!isNumeric(property.getDatatype())) {
            return;
        }
        BigDecimal min = toDecimal(property.getMin());
        BigDecimal max = toDecimal(property.getMax());
        String unit = StrUtil.blankToDefault(property.getUnit(), "");

        Optional.ofNullable(condition.getRightParams()).orElse(List.of()).stream()
                .filter(Objects::nonNull)
                .map(DevicePropertiesRightParamsDTO::getValue)
                .filter(StrUtil::isNotBlank)
                .forEach(raw -> {
                    BigDecimal value = toDecimal(raw);
                    if (value == null) {
                        problems.add(String.format("属性【%s】是数值类型，阈值【%s】不是合法数字", propertyKey, raw));
                        return;
                    }
                    if (min != null && value.compareTo(min) < 0 || max != null && value.compareTo(max) > 0) {
                        // 点名量程与单位:配错量纲(比如物模型是 ℃、阈值按 K 填)最典型的表现就是越界
                        problems.add(String.format("属性【%s】的阈值【%s】超出量程 [%s, %s]%s",
                                propertyKey, raw, property.getMin(), property.getMax(), unit));
                    }
                });
    }

    /**
     * 取产品物模型，拉平成 {@code serviceCode.propertyCode → 属性定义}。
     *
     * @return 取不到时返回 null，与「取到了但没有属性」区分开
     */
    private Map<String, ProductPropertyParamVO> loadProperties(String productIdentification) {
        try {
            R<ProductParamVO> result = productOpenInnerFacade.getProductThingModelByNorthbound(productIdentification);
            if (result == null || !Boolean.TRUE.equals(result.getIsSuccess()) || result.getData() == null) {
                log.warn("[RuleConditionValidate] thing model unavailable, skip validation. product={}",
                        productIdentification);
                return null;
            }
            Map<String, ProductPropertyParamVO> flattened = new LinkedHashMap<>();
            Optional.ofNullable(result.getData().getServices()).orElse(List.of()).stream()
                    .filter(service -> service != null && StrUtil.isNotBlank(service.getServiceCode()))
                    .forEach(service -> flattenService(service, flattened));
            return flattened;
        } catch (Exception e) {
            log.warn("[RuleConditionValidate] load thing model failed, skip validation. product={} err={}",
                    productIdentification, e.getMessage());
            return null;
        }
    }

    private void flattenService(ProductServiceParamVO service, Map<String, ProductPropertyParamVO> flattened) {
        Optional.ofNullable(service.getProperties()).orElse(List.of()).stream()
                .filter(property -> property != null && StrUtil.isNotBlank(property.getPropertyCode()))
                .forEach(property -> flattened.put(service.getServiceCode() + "." + property.getPropertyCode(), property));
    }

    /** 与 link 侧 {@code DataTypeEnum.isNumeric} 同口径 */
    private boolean isNumeric(String datatype) {
        if (StrUtil.isBlank(datatype)) {
            return false;
        }
        String normalized = datatype.trim().toLowerCase();
        return "int".equals(normalized) || "decimal".equals(normalized)
                || "long".equals(normalized) || "double".equals(normalized) || "float".equals(normalized);
    }

    private BigDecimal toDecimal(String value) {
        if (StrUtil.isBlank(value)) {
            return null;
        }
        try {
            return new BigDecimal(value.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
