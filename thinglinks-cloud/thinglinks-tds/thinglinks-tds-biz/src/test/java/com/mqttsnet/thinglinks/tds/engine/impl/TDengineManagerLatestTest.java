package com.mqttsnet.thinglinks.tds.engine.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.sql.Timestamp;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.mqttsnet.thinglinks.tds.engine.TableRef;
import com.mqttsnet.thinglinks.tds.engine.TimeWindow;
import com.mqttsnet.thinglinks.tds.mapper.TDengineMapper;
import com.mqttsnet.thinglinks.tds.service.impl.TdsServiceImpl;
import com.mqttsnet.thinglinks.tds.support.SubTableResolver;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("TDengine 最新非空值列名")
class TDengineManagerLatestTest {

    private final TDengineMapper mapper = mock(TDengineMapper.class);
    private final TDengineManager manager = new TDengineManager(mapper);
    private final TableRef table = TableRef.ofPhysical("readings");

    @Test
    @DisplayName("真实 JDBC last(*) 列标签恢复为影子属性名，跨行最新值不变")
    void normalizesJdbcLatestLabelsWithoutChangingValues() {
        Timestamp timestamp = new Timestamp(1_720_000_002_000L);
        Timestamp eventTime = new Timestamp(1_720_000_001_900L);
        // TDengine 3.3.6.13 + TAOS JDBC 3.8.3 返回的列标签；两属性来自不同上报行。
        Map<String, Object> jdbcRow = Map.of(
                "last(ts)", timestamp,
                "last(event_time)", eventTime,
                "last(temperature)", 54.0,
                "last(humidity)", 63.0);
        when(mapper.getDataInRangeOrLastRecord("tenant_db", "readings", null, null))
                .thenReturn(List.of(jdbcRow));

        List<Map<String, Object>> rows = manager.queryLatestPerColumn("tenant_db", table);

        assertThat(rows).containsExactly(Map.of(
                "ts", timestamp, "event_time", eventTime, "temperature", 54.0, "humidity", 63.0));
        assertThat(jdbcRow).containsKey("last(temperature)").doesNotContainKey("temperature");
    }

    @Test
    @DisplayName("保留列名大小写、普通别名、null 与原始值类型")
    void preservesColumnCaseOrdinaryNamesAndNulls() {
        byte[] status = {65};
        Map<String, Object> jdbcRow = new LinkedHashMap<>();
        jdbcRow.put("LAST(Temperature)", 54.0);
        jdbcRow.put("last(status)", status);
        jdbcRow.put("last(optional_value)", null);
        jdbcRow.put("temperature_last", 21.5);
        jdbcRow.put("last_seen", "unchanged");
        when(mapper.getDataInRangeOrLastRecord("tenant_db", "readings", null, null))
                .thenReturn(List.of(jdbcRow));

        Map<String, Object> row = manager.queryLatestPerColumn("tenant_db", table).getFirst();

        assertThat(row).containsEntry("Temperature", 54.0)
                .containsEntry("optional_value", null)
                .containsEntry("temperature_last", 21.5)
                .containsEntry("last_seen", "unchanged");
        assertThat(row.get("status")).isSameAs(status);
    }

    @Test
    @DisplayName("归一结果通过现有时序服务后仍可按原属性名取值")
    void exposesCanonicalKeysThroughTdsService() {
        Timestamp timestamp = new Timestamp(1_720_000_002_000L);
        when(mapper.getDataInRangeOrLastRecord("tenant_db", "readings", null, null))
                .thenReturn(List.of(new LinkedHashMap<>(Map.of("last(ts)", timestamp, "last(temperature)", 54.0))));

        List<Map<String, Object>> rows = new TdsServiceImpl(manager, new SubTableResolver())
                .getDataInRangeOrLastRecord("tenant_db", "readings", null, null).join();

        assertThat(rows).containsExactly(Map.of("ts", timestamp, "temperature", 54.0));
    }

    @Test
    @DisplayName("历史范围结果不走最新值标签归一")
    void leavesRangeResultsUntouched() {
        List<Map<String, Object>> rows = List.of(Map.of("last(temperature)", 21.5));
        when(mapper.getDataInRangeOrLastRecord("tenant_db", "readings", 1L, 2L))
                .thenReturn(rows);

        assertThat(manager.queryRange("tenant_db", table, TimeWindow.of(1L, 2L), null, null, true))
                .isSameAs(rows);
    }

    @Test
    @DisplayName("无数据保持空结果，不补造记录")
    void preservesEmptyAndNullResults() {
        when(mapper.getDataInRangeOrLastRecord("tenant_db", "readings", null, null))
                .thenReturn(List.of()).thenReturn(null);

        assertThat(manager.queryLatestPerColumn("tenant_db", table)).isEmpty();
        assertThat(manager.queryLatestPerColumn("tenant_db", table)).isNull();
    }
}
