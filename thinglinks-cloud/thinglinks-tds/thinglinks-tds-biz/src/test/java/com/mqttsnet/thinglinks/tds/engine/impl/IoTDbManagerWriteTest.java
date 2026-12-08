package com.mqttsnet.thinglinks.tds.engine.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.util.List;

import com.mqttsnet.basic.tds.constant.TdsConstants;
import com.mqttsnet.basic.tds.enumeration.TdDataTypeEnum;
import com.mqttsnet.basic.tds.model.Fields;
import com.mqttsnet.basic.tds.model.TableDTO;
import com.mqttsnet.thinglinks.tds.mapper.IoTDbMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

@DisplayName("IoTDB 写入取值绑定")
class IoTDbManagerWriteTest {

    /**
     * 平台共享的 ObjectMapper 给 {@code Long/Double/Float} 挂了 {@code ToStringSerializer}
     * （防前端精度丢失），所以 MQS 里本是 {@code long} 的 19 位纳秒时间戳，跨服务 RPC 到 TDS
     * 就是个 String。IoTDB 的 TIME 列在 INSERT 里按时间字面量解析，收到数字字符串会报
     * {@code 701 Input time format ... error} —— 整批设备上报静默写不进去，
     * 表建得好好的、接口也在调，就是一行数据都没有。
     */
    @Test
    @DisplayName("TIME 列收到数字字符串时按整数时间戳绑定")
    void bindsNumericStringTimestampAsLong() {
        IoTDbMapper mapper = mock(IoTDbMapper.class);
        IoTDbManager manager = new IoTDbManager(mapper);

        manager.insertOne("tenant_db", row("1787413120277288534"));

        assertThat(capturedValue(mapper, TdsConstants.TS))
            .as("字符串时间戳必须转成 long，否则 IoTDB 按时间字面量解析直接报 701")
            .isEqualTo(1787413120277288534L);
    }

    @Test
    @DisplayName("TIME 列本来就是数字时原样绑定")
    void keepsNumericTimestampUnchanged() {
        IoTDbMapper mapper = mock(IoTDbMapper.class);
        IoTDbManager manager = new IoTDbManager(mapper);

        manager.insertOne("tenant_db", row(1787413120277288534L));

        assertThat(capturedValue(mapper, TdsConstants.TS)).isEqualTo(1787413120277288534L);
    }

    /** 非数字字符串原样透传，{@code yyyy-MM-dd HH:mm:ss} 这类时间字面量仍然可用。 */
    @Test
    @DisplayName("TIME 列收到时间字面量时原样透传")
    void keepsDateTimeLiteralUnchanged() {
        IoTDbMapper mapper = mock(IoTDbMapper.class);
        IoTDbManager manager = new IoTDbManager(mapper);

        manager.insertOne("tenant_db", row("2026-08-22 23:39:56"));

        assertThat(capturedValue(mapper, TdsConstants.TS)).isEqualTo("2026-08-22 23:39:56");
    }

    /**
     * {@code event_time} 同为 TIMESTAMP 类型，但它是 FIELD 列、不走时间字面量解析，
     * 数字字符串能正常写入（IoTDB 2.0.8）。这里钉住「只动 TIME 列」这个边界。
     */
    @Test
    @DisplayName("event_time 是 FIELD 列，取值不做转换")
    void doesNotTouchEventTimeValue() {
        IoTDbMapper mapper = mock(IoTDbMapper.class);
        IoTDbManager manager = new IoTDbManager(mapper);

        manager.insertOne("tenant_db", row("1787413120277288534"));

        assertThat(capturedValue(mapper, TdsConstants.EVENT_TIME)).isEqualTo("1787413120277288000");
    }

    /** 取回 mapper 实际收到的某一列取值；TIME 列在绑定时列名已由 ts 改成 time。 */
    private static Object capturedValue(IoTDbMapper mapper, String fieldName) {
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<String>> columns = ArgumentCaptor.forClass(List.class);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<List<Object>>> rows = ArgumentCaptor.forClass(List.class);
        verify(mapper).insertRows(anyString(), eq("stable"), columns.capture(), rows.capture());
        String column = TdsConstants.TS.equalsIgnoreCase(fieldName) ? "time" : fieldName;
        int index = columns.getValue().indexOf(column);
        assertThat(index).as("列 %s 必须出现在 INSERT 列清单里", column).isNotNegative();
        return rows.getValue().get(0).get(index);
    }

    private static TableDTO row(Object timestamp) {
        TableDTO dto = new TableDTO();
        dto.setDataBaseName("tenant_db");
        dto.setSuperTableName("stable");
        dto.setTableName("stable_device1");
        dto.setSchemaFieldValues(List.of(
            new Fields(TdsConstants.TS, timestamp, TdDataTypeEnum.TIMESTAMP, null),
            new Fields(TdsConstants.EVENT_TIME, "1787413120277288000", TdDataTypeEnum.TIMESTAMP, null),
            new Fields("temperature", 21.5, TdDataTypeEnum.DOUBLE, null)));
        dto.setTagsFieldValues(List.of(
            new Fields(TdsConstants.DEVICE_IDENTIFICATION, "device1", TdDataTypeEnum.BINARY, 64)));
        return dto;
    }

    /**
     * 时间列在 SQL 里是 {@code CAST(... AS INT64)}，取回来是纳秒整数。IoTDB 的 JDBC 按毫秒构造
     * {@code java.sql.Timestamp}，纳秒精度下 {@code 1787414038830773163} 会被读成公元 56642866 年
     * —— 库里的数据其实是对的，只有读出来是错的，所以这一层还原不能少。
     */
    @Test
    @DisplayName("查询出参把纳秒整数还原成 Timestamp")
    void restoresNanosecondTimestampOnRead() {
        IoTDbMapper mapper = mock(IoTDbMapper.class);
        IoTDbManager manager = new IoTDbManager(mapper);
        java.util.Map<String, Object> row = new java.util.HashMap<>();
        row.put(TdsConstants.TS, 1787414038830773163L);
        row.put("uptime", 430083);
        org.mockito.Mockito.when(mapper.queryLatestPerColumn(
                anyString(), anyString(), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.anyList()))
            .thenReturn(new java.util.ArrayList<>(List.of(row)));
        org.mockito.Mockito.when(mapper.describeTable(anyString(), anyString()))
            .thenReturn(new java.util.ArrayList<>(List.of(
                java.util.Map.of("ColumnName", "uptime", "DataType", "INT32", "Category", "FIELD"))));

        Object ts = manager.queryLatestPerColumn("tenant_db",
                com.mqttsnet.thinglinks.tds.engine.TableRef.ofLogical("stable_device1", "stable", "device1"))
            .get(0).get(TdsConstants.TS);

        assertThat(ts).isInstanceOf(java.sql.Timestamp.class);
        java.sql.Timestamp timestamp = (java.sql.Timestamp) ts;
        assertThat(timestamp.getTime())
            .as("毫秒部分必须落在 2026 年而不是 5664 万年")
            .isEqualTo(1787414038830L);
        assertThat(timestamp.getNanos())
            .as("秒以下要完整保留，降采样与影子都靠它排序")
            .isEqualTo(830773163);
    }

    /**
     * 不裁列的区间查询是设备影子历史表的取数路径。{@code event_time} 在 {@code businessColumns} 里
     * 被当内部列滤掉，不额外投影就永远选不出来——前端那一列一直是空的，而 TDengine 的
     * {@code select *} 天然带着它，同一个接口在两种引擎下出参不一样。
     */
    @Test
    @DisplayName("不裁列的区间查询带上 event_time")
    void projectsEventTimeWhenColumnsNotGiven() {
        IoTDbMapper mapper = mock(IoTDbMapper.class);
        IoTDbManager manager = new IoTDbManager(mapper);
        org.mockito.Mockito.when(mapper.describeTable(anyString(), anyString()))
            .thenReturn(new java.util.ArrayList<>(List.of(
                java.util.Map.of("ColumnName", "uptime", "DataType", "INT32", "Category", "FIELD"))));

        manager.queryRange("tenant_db", subTable(),
            com.mqttsnet.thinglinks.tds.engine.TimeWindow.of(1L, 2L), null, null, true);

        assertThat(capturedEventTimeFlag(mapper))
            .as("不裁列时必须投影 event_time，否则设备自报时间整列为空")
            .isTrue();
        assertThat(capturedColumns(mapper))
            .as("event_time 不能混进普通列，它要走 CAST 投影")
            .containsExactly("uptime");
    }

    /**
     * 调用方显式点名 {@code event_time} 时也要走 CAST 投影：裸选出来是 JDBC 按毫秒读的纳秒值，
     * 那不是「查不到」而是「查出一个错的年份」，更难发现。
     */
    @Test
    @DisplayName("显式点名 event_time 时改走 CAST 投影")
    void movesExplicitEventTimeColumnToCastProjection() {
        IoTDbMapper mapper = mock(IoTDbMapper.class);
        IoTDbManager manager = new IoTDbManager(mapper);

        manager.queryRange("tenant_db", subTable(),
            com.mqttsnet.thinglinks.tds.engine.TimeWindow.of(1L, 2L),
            List.of("uptime", TdsConstants.EVENT_TIME), 100, true);

        assertThat(capturedEventTimeFlag(mapper)).isTrue();
        assertThat(capturedColumns(mapper)).containsExactly("uptime");
    }

    @Test
    @DisplayName("裁列且没点名 event_time 时不多选一列")
    void keepsProjectedColumnsUntouched() {
        IoTDbMapper mapper = mock(IoTDbMapper.class);
        IoTDbManager manager = new IoTDbManager(mapper);

        manager.queryRange("tenant_db", subTable(),
            com.mqttsnet.thinglinks.tds.engine.TimeWindow.of(1L, 2L), List.of("uptime"), 100, true);

        assertThat(capturedEventTimeFlag(mapper))
            .as("调用方裁了列就按它给的来，不擅自加列")
            .isFalse();
        assertThat(capturedColumns(mapper)).containsExactly("uptime");
    }

    /** event_time 与 ts 同为纳秒整数取回，还原必须一视同仁，否则前端拿到公元五千万年。 */
    @Test
    @DisplayName("event_time 同样从纳秒整数还原成 Timestamp")
    void restoresEventTimeOnRead() {
        IoTDbMapper mapper = mock(IoTDbMapper.class);
        IoTDbManager manager = new IoTDbManager(mapper);
        java.util.Map<String, Object> row = new java.util.HashMap<>();
        row.put(TdsConstants.TS, 1787740550897541254L);
        row.put(TdsConstants.EVENT_TIME, 1787740550589345427L);
        org.mockito.Mockito.when(mapper.queryRange(anyString(), anyString(),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyList(),
                org.mockito.ArgumentMatchers.anyBoolean(), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.anyBoolean()))
            .thenReturn(new java.util.ArrayList<>(List.of(row)));

        Object eventTime = manager.queryRange("tenant_db", subTable(),
                com.mqttsnet.thinglinks.tds.engine.TimeWindow.of(1L, 2L), List.of("uptime"), 100, true)
            .get(0).get(TdsConstants.EVENT_TIME);

        assertThat(eventTime).isInstanceOf(java.sql.Timestamp.class);
        assertThat(((java.sql.Timestamp) eventTime).getTime()).isEqualTo(1787740550589L);
    }

    private static com.mqttsnet.thinglinks.tds.engine.TableRef subTable() {
        return com.mqttsnet.thinglinks.tds.engine.TableRef.ofLogical("stable_device1", "stable", "device1");
    }

    private static boolean capturedEventTimeFlag(IoTDbMapper mapper) {
        ArgumentCaptor<Boolean> eventTime = ArgumentCaptor.forClass(Boolean.class);
        verify(mapper).queryRange(anyString(), anyString(), org.mockito.ArgumentMatchers.any(),
            org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
            org.mockito.ArgumentMatchers.anyList(), eventTime.capture(),
            org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyBoolean());
        return eventTime.getValue();
    }

    private static List<String> capturedColumns(IoTDbMapper mapper) {
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<String>> columns = ArgumentCaptor.forClass(List.class);
        verify(mapper).queryRange(anyString(), anyString(), org.mockito.ArgumentMatchers.any(),
            org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
            columns.capture(), org.mockito.ArgumentMatchers.anyBoolean(),
            org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyBoolean());
        return columns.getValue();
    }

    /**
     * {@code describe} 对任何异常都回空列表——超表还没建好、连接抖一下都算。把这个空清单缓存住，
     * 等于把「查不到表结构」固化成「这张表没有业务列」：之后每次查询都直接回空且不报错，
     * 要等本进程再发生一次 DDL 或重启才恢复。所以空清单不能进缓存。
     */
    @Test
    @DisplayName("describe 失败时不缓存空列清单，恢复后立刻自愈")
    void doesNotCacheEmptyColumnList() {
        IoTDbMapper mapper = mock(IoTDbMapper.class);
        IoTDbManager manager = new IoTDbManager(mapper);
        com.mqttsnet.thinglinks.tds.engine.TableRef ref =
            com.mqttsnet.thinglinks.tds.engine.TableRef.ofLogical("stable_device1", "stable", "device1");
        org.mockito.Mockito.when(mapper.describeTable(anyString(), anyString()))
            .thenThrow(new IllegalStateException("550: Table 'tenant_db.stable' does not exist."))
            .thenReturn(new java.util.ArrayList<>(List.of(
                java.util.Map.of("ColumnName", "uptime", "DataType", "INT32", "Category", "FIELD"))));
        org.mockito.Mockito.when(mapper.queryLatestPerColumn(
                anyString(), anyString(), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.anyList()))
            .thenReturn(new java.util.ArrayList<>(List.of(
                new java.util.HashMap<String, Object>(java.util.Map.of("uptime", 430083)))));

        assertThat(manager.queryLatestPerColumn("tenant_db", ref))
            .as("表结构查不到时回空，而不是发一条没有聚合列的 SQL")
            .isEmpty();
        assertThat(manager.queryLatestPerColumn("tenant_db", ref))
            .as("describe 恢复后必须立刻拿到真实列清单，空清单不能被缓存住")
            .isNotEmpty();
    }
}
