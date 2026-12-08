package com.mqttsnet.thinglinks.tds.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.sql.SQLException;
import java.util.List;
import java.util.concurrent.ExecutionException;

import com.mqttsnet.thinglinks.tds.service.TdsService;
import com.mqttsnet.thinglinks.tds.vo.result.SuperTableDescribeVO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 失败原因的对外表述。
 *
 * <p>这些用例钉住的都是「回给调用方的那句话」——SQL 不能出去、错误码要留下、
 * 表不存在要说成表不存在。日志里的完整堆栈不在本类职责内。
 */
@DisplayName("TDS 失败原因表述")
class TdsErrorsTest {

    /** 线上真实遇到的那条：MyBatis 把整条 SQL 拼进了 message */
    private static final String REAL_WORLD = """
            ### Error querying database.  Cause: java.sql.SQLException: TDengine ERROR (0x2603): sql: \
            select _wstart as ts, count(*) as sample_count , avg(wendu) as wendu_avg from thinglinks.d_9403991460581376
            ### The error may exist in com/mqttsnet/thinglinks/tds/mapper/TDengineMapper.java""";

    @Test
    @DisplayName("不把 SQL 带出去，但保留 TDengine 错误码")
    void stripsSqlKeepsCode() {
        String described = TdsErrors.describe(new RuntimeException(REAL_WORLD));

        assertThat(described).contains("0x2603");
        assertThat(described).doesNotContain("select").doesNotContain("###").doesNotContain("wendu");
    }

    @Test
    @DisplayName("异步执行套的那层不算原因，要取最深一层")
    void unwrapsToRootCause() {
        Throwable wrapped = new ExecutionException(
                new IllegalStateException(new SQLException("TDengine ERROR (0x2603): sql: select 1")));

        assertThat(TdsErrors.describe(wrapped)).isEqualTo("TDengine ERROR (0x2603)");
    }

    @Test
    @DisplayName("原因为空时退回类名，不返回空串")
    void fallsBackToTypeName() {
        assertThat(TdsErrors.describe(new IllegalStateException())).isEqualTo("IllegalStateException");
        assertThat(TdsErrors.describe(null)).isNotBlank();
    }

    @Test
    @DisplayName("表不存在时说清楚是表不存在，而不是笼统的查询失败")
    void reportsMissingTable() {
        TdsService tdsService = mock(TdsService.class);
        when(tdsService.describeSuperOrSubTable(anyString(), anyString())).thenReturn(List.of());

        String described = TdsErrors.describe(new RuntimeException(REAL_WORLD), tdsService,
                "thinglinks_extend_1", "d_9403991460581376");

        assertThat(described).contains("d_9403991460581376").contains("不存在");
    }

    @Test
    @DisplayName("表存在则不改口，仍按原始失败原因回")
    void keepsOriginalReasonWhenTableExists() {
        TdsService tdsService = mock(TdsService.class);
        when(tdsService.describeSuperOrSubTable(anyString(), anyString()))
                .thenReturn(List.of(new SuperTableDescribeVO()));

        String described = TdsErrors.describe(new RuntimeException(REAL_WORLD), tdsService,
                "thinglinks_extend_1", "d_9403991460581376");

        assertThat(described).contains("0x2603").doesNotContain("不存在");
    }

    @Test
    @DisplayName("核实动作自己失败时不能把原始错误盖掉")
    void survivesVerificationFailure() {
        TdsService tdsService = mock(TdsService.class);
        when(tdsService.describeSuperOrSubTable(anyString(), anyString()))
                .thenThrow(new IllegalStateException("连不上"));

        assertThat(TdsErrors.describe(new RuntimeException(REAL_WORLD), tdsService, "db", "t"))
                .contains("0x2603");
    }
}
