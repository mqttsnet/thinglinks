package com.mqttsnet.thinglinks.tds.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.util.List;

import com.mqttsnet.basic.tds.enumeration.TdDataTypeEnum;
import com.mqttsnet.basic.tds.model.Fields;
import com.mqttsnet.basic.tds.model.TableDTO;
import com.mqttsnet.thinglinks.tds.engine.impl.TDengineManager;
import com.mqttsnet.thinglinks.tds.mapper.TDengineMapper;
import com.mqttsnet.thinglinks.tds.support.SubTableResolver;
import com.mqttsnet.thinglinks.tds.service.TdsService;
import com.mqttsnet.thinglinks.tds.vo.param.TimeseriesStatsParamVO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("时序服务（分层后引擎无关实现）")
class TdsServiceImplTest {

    @Test
    @DisplayName("TDS 单条和批量写契约必须由存储实现提供")
    void requiresNativeWriteImplementations() throws NoSuchMethodException {
        assertThat(TdsService.class
            .getMethod("insertTableData", TableDTO.class)
            .isDefault())
            .isFalse();
        assertThat(TdsService.class
            .getMethod("batchInsertTableData", List.class)
            .isDefault())
            .isFalse();
    }

    @Test
    @DisplayName("校验全部表后只调用一次 Mapper 批量写")
    void validatesAllTablesAndInvokesMapperOnce() {
        TDengineMapper mapper = mock(TDengineMapper.class);
        TdsServiceImpl service = newService(mapper);
        List<TableDTO> batch = List.of(
            table("tenant_db", "temperature_device_1", "temperature"),
            table("tenant_db", "humidity_device_1", "humidity"));

        service.batchInsertTableData(batch);

        verify(mapper).batchInsertTableData(batch);
        verify(mapper, never()).insertTableData(org.mockito.ArgumentMatchers.any());
    }

    @Test
    @DisplayName("任一表标识非法时整批拒绝")
    void rejectsBatchWhenAnyIdentifierIsInvalid() {
        TDengineMapper mapper = mock(TDengineMapper.class);
        TdsServiceImpl service = newService(mapper);
        List<TableDTO> batch = List.of(
            table("tenant_db", "temperature_device_1", "temperature"),
            table("tenant_db", "bad-table;drop", "humidity"));

        assertThatThrownBy(() -> service.batchInsertTableData(batch))
            .hasMessageContaining("非法的 TDengine 标识符");

        verify(mapper, never()).batchInsertTableData(org.mockito.ArgumentMatchers.anyList());
    }

    @Test
    @DisplayName("拒绝没有写入字段的空行")
    void rejectsRowsWithoutSchemaFields() {
        TDengineMapper mapper = mock(TDengineMapper.class);
        TdsServiceImpl service = newService(mapper);
        TableDTO emptyRow = table("tenant_db", "temperature_device_1", "temperature");
        emptyRow.setSchemaFieldValues(List.of());

        assertThatThrownBy(() -> service.batchInsertTableData(List.of(emptyRow)))
            .hasMessageContaining("schemaFieldValues 不能为空");

        verify(mapper, never()).batchInsertTableData(org.mockito.ArgumentMatchers.anyList());
    }

    @Test
    @DisplayName("拒绝无法解析租户数据库的写入")
    void rejectsRowsWithoutTenantDatabase() {
        TDengineMapper mapper = mock(TDengineMapper.class);
        TdsServiceImpl service = newService(mapper);
        TableDTO row = table(null, "temperature_device_1", "temperature");

        assertThatThrownBy(() -> service.batchInsertTableData(List.of(row)))
            .hasMessageContaining("dataBaseName");

        verify(mapper, never()).batchInsertTableData(org.mockito.ArgumentMatchers.anyList());
    }

    /**
     * TDengine 的字符串列是 BINARY，JDBC 把 {@code tbname} 伪列给成 {@code byte[]}。
     * 不在取数出口解码，跨设备对比会一台数据都拿不到，而且两条部署路径症状还不一样：
     * 同进程下消费方 {@code String.valueOf(byte[])} 得到 {@code [B@1a2b3c}，
     * 跨 HTTP 时 Jackson 把它变成 Base64 字符串——两种都对不上子表名，
     * 行被静默丢掉后统计值全 null，读起来像「这台设备没有数据」。
     */
    @Test
    @DisplayName("跨子表统计把 byte[] 取值按 UTF-8 解码后再返回")
    void decodesBinaryColumnValuesFromGroupedStats() {
        TDengineMapper mapper = mock(TDengineMapper.class);
        TdsServiceImpl service = newService(mapper);

        String subTable = "common_p1_v1_svc_device1";
        java.util.Map<String, Object> row = new java.util.HashMap<>();
        row.put("tbname", subTable.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        row.put("battery_count", 181L);
        row.put("battery_avg", 47.5);
        org.mockito.Mockito.when(mapper.queryStatsGroupedByTable(org.mockito.ArgumentMatchers.any()))
            .thenReturn(new java.util.ArrayList<>(List.of(row)));

        TimeseriesStatsParamVO query = TimeseriesStatsParamVO.builder()
            .dataBaseName("tenant_db")
            .tableName("common_p1_v1_svc")
            .startTime(1L)
            .endTime(2L)
            .numericColumns(List.of("battery"))
            .compareTableNames(List.of(subTable))
            .limit(20)
            .build();

        List<java.util.Map<String, Object>> rows = service.queryStatsGroupedByTable(query).join();

        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).get("tbname"))
            .as("消费方要按子表名回查设备，拿到 byte[] 或 Base64 都匹配不上")
            .isEqualTo(subTable);
        // 数值列不受影响，不能被这层解码碰坏
        assertThat(rows.get(0).get("battery_count")).isEqualTo(181L);
        assertThat(rows.get(0).get("battery_avg")).isEqualTo(47.5);
    }

    /**
     * 取最新记录走的是无 GROUP BY 的裸聚合，空集合在 SQL 语义上也要回一行：ClickHouse 与 IoTDB
     * 都回一行全 NULL、时间列补成 epoch 0，只有 TDengine 的 {@code last(*)} 回 0 行。
     * 不抹平的话，一台从没上报过的设备在前端显示成一条 1970 的记录——
     * 「从没上报过」与「上报过但值为空」的下一步完全不同。
     */
    @Test
    @DisplayName("无数据时不把 epoch 0 的空聚合行当成一条记录")
    void dropsEmptyAggregateRowFromLatestRecord() {
        com.mqttsnet.thinglinks.tds.engine.TdsEngineManager engine =
            mock(com.mqttsnet.thinglinks.tds.engine.TdsEngineManager.class);
        java.util.Map<String, Object> phantom = new java.util.HashMap<>();
        phantom.put("ts", new java.sql.Timestamp(0L));
        org.mockito.Mockito.when(engine.queryLatestPerColumn(
                org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.any()))
            .thenReturn(new java.util.ArrayList<>(List.of(phantom)));

        List<java.util.Map<String, Object>> rows =
            new TdsServiceImpl(engine, new SubTableResolver())
                .getDataInRangeOrLastRecord("tenant_db", "stable_device1", null, null)
                .join();

        assertThat(rows)
            .as("空集合聚合出来的那一行不是数据")
            .isEmpty();
    }

    @Test
    @DisplayName("时间列是真实取值时整行保留")
    void keepsLatestRecordWithRealTimestamp() {
        com.mqttsnet.thinglinks.tds.engine.TdsEngineManager engine =
            mock(com.mqttsnet.thinglinks.tds.engine.TdsEngineManager.class);
        java.util.Map<String, Object> row = new java.util.HashMap<>();
        row.put("ts", new java.sql.Timestamp(1_755_000_000_000L));
        row.put("temperature", 21.5);
        org.mockito.Mockito.when(engine.queryLatestPerColumn(
                org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.any()))
            .thenReturn(new java.util.ArrayList<>(List.of(row)));

        List<java.util.Map<String, Object>> rows =
            new TdsServiceImpl(engine, new SubTableResolver())
                .getDataInRangeOrLastRecord("tenant_db", "stable_device1", null, null)
                .join();

        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).get("temperature")).isEqualTo(21.5);
    }

    /**
     * 判据必须是「时间列没有真实取值」而不是「业务列全空」：设备确实上报过、
     * 但这一批列恰好全为 NULL 时（MyBatis 的 Map 结果不放 NULL 列，于是只剩时间列），
     * 那行是真实数据，丢掉就等于谎报「这台设备从没上报过」。
     */
    @Test
    @DisplayName("业务列全空但时间真实的行不能丢")
    void keepsRowWhoseOnlyValueIsARealTimestamp() {
        com.mqttsnet.thinglinks.tds.engine.TdsEngineManager engine =
            mock(com.mqttsnet.thinglinks.tds.engine.TdsEngineManager.class);
        java.util.Map<String, Object> row = new java.util.HashMap<>();
        row.put("ts", new java.sql.Timestamp(1_755_000_000_000L));
        org.mockito.Mockito.when(engine.queryLatestPerColumn(
                org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.any()))
            .thenReturn(new java.util.ArrayList<>(List.of(row)));

        List<java.util.Map<String, Object>> rows =
            new TdsServiceImpl(engine, new SubTableResolver())
                .getDataInRangeOrLastRecord("tenant_db", "stable_device1", null, null)
                .join();

        assertThat(rows).hasSize(1);
    }

    /**
     * 分层后 service 只依赖引擎 SPI：这里装的是 TDengine 引擎，断言的是「service 校验 + 引擎转发」这条链路。
     * 换成别的引擎实现即可复用同一批用例，这正是把守卫与归一收敛到 service 层的目的。
     */
    private TdsServiceImpl newService(TDengineMapper mapper) {
        return new TdsServiceImpl(new TDengineManager(mapper), new SubTableResolver());
    }

    private TableDTO table(String database, String tableName, String superTableName) {
        TableDTO table = new TableDTO();
        table.setDataBaseName(database);
        table.setTableName(tableName);
        table.setSuperTableName(superTableName);
        table.setSchemaFieldValues(List.of(
            new Fields("ts", 1L, TdDataTypeEnum.TIMESTAMP, null),
            new Fields("value", 10, TdDataTypeEnum.INT, null)));
        return table;
    }
}
