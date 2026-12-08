package com.mqttsnet.thinglinks.tds.engine.impl;

import com.mqttsnet.basic.tds.enumeration.TdDataTypeEnum;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("类型映射往返")
class TypeMapperRoundTripTest {

    @ParameterizedTest(name = "ClickHouse {0}")
    @CsvSource({"TINYINT", "SMALLINT", "INT", "BIGINT", "FLOAT", "DOUBLE", "BOOL", "TIMESTAMP"})
    @DisplayName("ClickHouse 建表类型能原样反查回 TD 类型名")
    void clickHouseRoundTrip(String tdType) {
        TdDataTypeEnum type = TdDataTypeEnum.valueOfByDataType(tdType);
        assertThat(ChTypeMapper.toTdTypeName(ChTypeMapper.rawType(type)))
                .isEqualToIgnoringCase(tdType);
    }

    @ParameterizedTest(name = "IoTDB {0}")
    @CsvSource({"INT", "BIGINT", "FLOAT", "DOUBLE", "BOOL", "TIMESTAMP"})
    @DisplayName("IoTDB 建表类型能原样反查回 TD 类型名")
    void ioTDbRoundTrip(String tdType) {
        TdDataTypeEnum type = TdDataTypeEnum.valueOfByDataType(tdType);
        assertThat(IoTDbTypeMapper.toTdTypeName(IoTDbTypeMapper.rawType(type)))
                .isEqualToIgnoringCase(tdType);
    }

    /** UInt8 列驱动只回数字 1/0，上游拿不到布尔；建表必须落 Bool。 */
    @Test
    @DisplayName("ClickHouse 的 BOOL 落 Bool 而不是 UInt8")
    void clickHouseBoolIsNativeBool() {
        assertThat(ChTypeMapper.rawType(TdDataTypeEnum.BOOL)).isEqualTo("Bool");
        assertThat(ChTypeMapper.toTdTypeName("UInt8")).isEqualTo("BOOL");
    }

    /** 两个引擎都没有独立的定长字节类型，BINARY 与 NCHAR 同落原生 String，反查统一回更宽的 NCHAR。 */
    @Test
    @DisplayName("BINARY 与 NCHAR 收敛到同一原生类型")
    void charTypesCollapse() {
        assertThat(ChTypeMapper.rawType(TdDataTypeEnum.BINARY))
                .isEqualTo(ChTypeMapper.rawType(TdDataTypeEnum.NCHAR));
        assertThat(ChTypeMapper.toTdTypeName(ChTypeMapper.rawType(TdDataTypeEnum.BINARY)))
                .isEqualTo("NCHAR");
        assertThat(IoTDbTypeMapper.rawType(TdDataTypeEnum.BINARY))
                .isEqualTo(IoTDbTypeMapper.rawType(TdDataTypeEnum.NCHAR));
        assertThat(IoTDbTypeMapper.toTdTypeName(IoTDbTypeMapper.rawType(TdDataTypeEnum.BINARY)))
                .isEqualTo("NCHAR");
    }
}
