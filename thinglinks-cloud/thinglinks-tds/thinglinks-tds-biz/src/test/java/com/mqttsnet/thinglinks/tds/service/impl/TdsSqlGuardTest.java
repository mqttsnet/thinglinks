package com.mqttsnet.thinglinks.tds.service.impl;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.tds.vo.param.TimeseriesQueryParamVO;
import com.mqttsnet.thinglinks.tds.vo.param.TimeseriesStatsParamVO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 区间统计的入参守卫。
 *
 * <p>列名与子表名都要拼进 SQL（标识符位置没法用占位符绑定），所以每一处都得过白名单；
 * 跨设备那条还带 limit，缺了会绑成 null，报出来的是一句与 limit 毫无关系的驱动异常。
 */
@DisplayName("TDS 区间统计入参守卫")
class TdsSqlGuardTest {

    @Test
    @DisplayName("合法的单表统计入参放行")
    void acceptsValidRangeStats() {
        assertThatCode(() -> TdsSqlGuard.checkTimeseriesStats(stats().build()))
            .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("跨设备统计缺 limit 时当场拒绝，而不是让 TDengine 报语法错")
    void rejectsCrossDeviceStatsWithoutLimit() {
        assertThatThrownBy(() -> TdsSqlGuard.checkTimeseriesStats(
            stats().compareTableNames(List.of("stable_d1")).limit(null).build()))
            .isInstanceOf(BizException.class)
            .hasMessageContaining("limit");
    }

    @Test
    @DisplayName("子表名同样过标识符白名单")
    void rejectsInjectedSubTableName() {
        assertThatThrownBy(() -> TdsSqlGuard.checkTimeseriesStats(
            stats().compareTableNames(List.of("stable_d1' or '1'='1")).limit(20).build()))
            .isInstanceOf(BizException.class);
    }

    @Test
    @DisplayName("列名同样过标识符白名单")
    void rejectsInjectedColumnName() {
        assertThatThrownBy(() -> TdsSqlGuard.checkTimeseriesStats(
            stats().numericColumns(List.of("temperature) , (select 1")).build()))
            .isInstanceOf(BizException.class);
    }

    @Test
    @DisplayName("列为空时拒绝：没有列的统计 SQL 拼出来是残的")
    void rejectsEmptyColumns() {
        assertThatThrownBy(() -> TdsSqlGuard.checkTimeseriesStats(
            stats().numericColumns(List.of()).build()))
            .isInstanceOf(BizException.class)
            .hasMessageContaining("numericColumns");
    }

    @Test
    @DisplayName("时间窗颠倒时拒绝")
    void rejectsInvertedWindow() {
        assertThatThrownBy(() -> TdsSqlGuard.checkTimeseriesStats(
            stats().startTime(1755334800000000000L).endTime(1755331200000000000L).build()))
            .isInstanceOf(BizException.class);
    }

    private TimeseriesStatsParamVO.TimeseriesStatsParamVOBuilder stats() {
        return TimeseriesStatsParamVO.builder()
            .dataBaseName("tenant_db")
            .tableName("temperature_device_1")
            .startTime(1755331200000000000L)
            .endTime(1755334800000000000L)
            .numericColumns(List.of("temperature"));
    }

    /**
     * 原始行模式不传 interval。复用降采样那个 guard 的话会报「非法的降采样窗口: null」——
     * 一句与实际问题毫无关系的错误，排查时会往完全错误的方向找。
     */
    @Test
    @DisplayName("原始行校验不要求 interval")
    void rawCheckDoesNotRequireInterval() {
        assertThatCode(() -> TdsSqlGuard.checkTimeseriesRaw(
            TimeseriesQueryParamVO.builder()
                .dataBaseName("tenant_db").tableName("temperature_device_1")
                .startTime(1755331200000000000L).endTime(1755334800000000000L)
                .numericColumns(List.of("temperature")).limit(100).build()))
            .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("原始行校验仍然拦注入的列名与缺失的 limit")
    void rawCheckStillGuardsColumnsAndLimit() {
        assertThatThrownBy(() -> TdsSqlGuard.checkTimeseriesRaw(
            TimeseriesQueryParamVO.builder()
                .dataBaseName("tenant_db").tableName("temperature_device_1")
                .startTime(1755331200000000000L).endTime(1755334800000000000L)
                .numericColumns(List.of("temperature) , (select 1")).limit(100).build()))
            .isInstanceOf(BizException.class);

        assertThatThrownBy(() -> TdsSqlGuard.checkTimeseriesRaw(
            TimeseriesQueryParamVO.builder()
                .dataBaseName("tenant_db").tableName("temperature_device_1")
                .startTime(1755331200000000000L).endTime(1755334800000000000L)
                .numericColumns(List.of("temperature")).build()))
            .isInstanceOf(BizException.class)
            .hasMessageContaining("limit");
    }
}
