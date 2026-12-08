package com.mqttsnet.thinglinks.rule.linkage.condition;

import com.alibaba.fastjson2.JSON;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.dto.linkage.condition.group.DevicePropertiesConditionGroupDTO;
import com.mqttsnet.thinglinks.link.facade.ProductOpenInnerFacade;
import com.mqttsnet.thinglinks.product.vo.param.ProductParamVO;
import com.mqttsnet.thinglinks.productproperty.vo.param.ProductPropertyParamVO;
import com.mqttsnet.thinglinks.productservice.vo.param.ProductServiceParamVO;
import com.mqttsnet.thinglinks.service.linkage.support.RuleConditionThingModelValidator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/**
 * 保存条件时按物模型校验阈值。
 *
 * <p>这三类配错在运行期都不报错：属性不存在就判 false，阈值量纲错了就是永不触发或永远触发。
 * 只能在保存入口拦。
 *
 * @author mqttsnet
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("规则条件物模型校验")
class RuleConditionThingModelValidatorTest {

    private static final String PRODUCT = "product-1";

    @Mock
    private ProductOpenInnerFacade productOpenInnerFacade;

    private RuleConditionThingModelValidator validator;

    @BeforeEach
    void setUp() {
        validator = new RuleConditionThingModelValidator(productOpenInnerFacade);
        // 温度：int，量程 -20 ~ 80，单位 ℃
        ProductPropertyParamVO temperature = new ProductPropertyParamVO();
        temperature.setPropertyCode("temperature");
        temperature.setDatatype("int");
        temperature.setMin("-20");
        temperature.setMax("80");
        temperature.setUnit("℃");
        // 名称：string，不该被量程校验碰
        ProductPropertyParamVO name = new ProductPropertyParamVO();
        name.setPropertyCode("name");
        name.setDatatype("string");

        ProductServiceParamVO service = new ProductServiceParamVO();
        service.setServiceCode("env");
        service.setProperties(List.of(temperature, name));
        ProductParamVO model = new ProductParamVO();
        model.setServices(List.of(service));
        when(productOpenInnerFacade.getProductThingModelByNorthbound(anyString())).thenReturn(R.success(model));
    }

    @Test
    @DisplayName("阈值在量程内正常放行")
    void shouldPassWhenThresholdInRange() {
        assertDoesNotThrow(() -> validator.validate(groups("env", "temperature", "55")));
    }

    @Test
    @DisplayName("阈值超出量程被拦下，报错点名量程与单位")
    void shouldRejectThresholdOutOfRange() {
        // 物模型是 ℃ 而阈值按 K 填 —— 配错量纲最典型的表现
        BizException e = assertThrows(BizException.class,
                () -> validator.validate(groups("env", "temperature", "315")));
        assertTrue(e.getMessage().contains("超出量程"), e.getMessage());
        assertTrue(e.getMessage().contains("℃"), e.getMessage());
    }

    @Test
    @DisplayName("属性在物模型里不存在时被拦下")
    void shouldRejectUnknownProperty() {
        BizException e = assertThrows(BizException.class,
                () -> validator.validate(groups("env", "humidity", "80")));
        assertTrue(e.getMessage().contains("不存在"), e.getMessage());
    }

    @Test
    @DisplayName("数值属性配了非数字阈值被拦下")
    void shouldRejectNonNumericThreshold() {
        BizException e = assertThrows(BizException.class,
                () -> validator.validate(groups("env", "temperature", "很热")));
        assertTrue(e.getMessage().contains("不是合法数字"), e.getMessage());
    }

    @Test
    @DisplayName("非数值属性不做量程校验")
    void shouldSkipRangeCheckForNonNumeric() {
        assertDoesNotThrow(() -> validator.validate(groups("env", "name", "任意字符串")));
    }

    @Test
    @DisplayName("物模型取不到时放行——link 不可用不该连累规则保存")
    void shouldPassWhenThingModelUnavailable() {
        when(productOpenInnerFacade.getProductThingModelByNorthbound(anyString())).thenReturn(R.fail("link down"));

        assertDoesNotThrow(() -> validator.validate(groups("env", "temperature", "99999")));
    }

    private List<DevicePropertiesConditionGroupDTO> groups(String serviceCode, String field, String threshold) {
        String json = "[{\"uuid\":\"g1\",\"logicalOperator\":\"AND\",\"conditions\":[{"
                + "\"uuid\":\"c1\",\"type\":\"CONDITION\","
                + "\"leftParam\":{\"productIdentification\":\"" + PRODUCT + "\",\"deviceIdentification\":\"all\","
                + "\"serviceCode\":\"" + serviceCode + "\",\"field\":\"" + field + "\"},"
                + "\"operator\":{\"value\":\"GT\"},"
                + "\"rightParams\":[{\"value\":\"" + threshold + "\"}]}]}]";
        return JSON.parseArray(json, DevicePropertiesConditionGroupDTO.class);
    }
}
