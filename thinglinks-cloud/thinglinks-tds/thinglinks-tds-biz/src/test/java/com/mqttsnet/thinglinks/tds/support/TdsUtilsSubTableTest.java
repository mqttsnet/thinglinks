package com.mqttsnet.thinglinks.tds.support;

import cn.hutool.json.JSONUtil;
import com.mqttsnet.basic.tds.constant.TdsConstants;
import com.mqttsnet.basic.tds.model.Fields;
import com.mqttsnet.basic.tds.model.TableDTO;
import com.mqttsnet.basic.tds.utils.TdsUtils;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("批量建子表的标签构造")
class TdsUtilsSubTableTest {

    private static final String SCHEMA = """
            {"productIdentification":"p9","productType":"t9",
             "devices":["dz1","dz2"],"serviceList":["svcx"]}
            """;

    /**
     * TDengine 的 {@code USING ... TAGS(...)} 按位置写，只给值不给名也能建表；
     * ClickHouse / IoTDB 的 INSERT 必须写列名，缺名会被守卫拦成「非法标识符: null」。
     */
    @Test
    @DisplayName("标签带上名称与类型，不能只给值")
    void tagCarriesNameAndType() {
        Map<String, TableDTO> tables = TdsUtils.handleSubTable(JSONUtil.parseObj(SCHEMA));

        assertThat(tables).containsOnlyKeys("t9_p9_svcx_dz1", "t9_p9_svcx_dz2");
        tables.forEach((subTableName, dto) -> {
            List<Fields> tags = dto.getTagsFieldValues();
            assertThat(tags).hasSize(1);
            Fields tag = tags.get(0);
            assertThat(tag.getFieldName()).isEqualTo(TdsConstants.DEVICE_IDENTIFICATION);
            assertThat(tag.getDataType()).isNotNull();
            assertThat(subTableName).endsWith("_" + tag.getFieldValue());
        });
    }
}
