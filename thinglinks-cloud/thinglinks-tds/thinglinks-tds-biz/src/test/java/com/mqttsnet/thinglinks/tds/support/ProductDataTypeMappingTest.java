package com.mqttsnet.thinglinks.tds.support;

import com.mqttsnet.basic.tds.enumeration.TdDataTypeEnum;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 钉住数据字典 {@code LINK_PRODUCT_SERVICE_PROPERTY_DATA_TYPE} 的六个取值落到哪个时序类型。
 * 改这里的期望值就意味着存量超表的列类型对不上，必须同时给出迁移方案。
 */
@DisplayName("物模型属性类型映射")
class ProductDataTypeMappingTest {

    @ParameterizedTest(name = "{0} -> {1}")
    @CsvSource({
            "string,     nchar",
            "int,        int",
            "decimal,    double",
            "DateTime,   nchar",
            "jsonObject, nchar",
            "bool,       bool"
    })
    @DisplayName("字典取值映射到时序类型")
    void dictValueMapsToTdType(String dictValue, String expected) {
        assertThat(TdDataTypeEnum.valueOfByDataType(dictValue).getDataType())
                .isEqualToIgnoringCase(expected);
    }

    /** 查表前会 toLowerCase，所以字典值大小写怎么写都得落到同一个类型。 */
    @ParameterizedTest(name = "{0}")
    @CsvSource({"DateTime", "dateTime", "datetime", "DATETIME"})
    @DisplayName("大小写不影响结果")
    void lookupIsCaseInsensitive(String variant) {
        assertThat(TdDataTypeEnum.valueOfByDataType(variant))
                .isEqualTo(TdDataTypeEnum.NCHAR);
    }
}
