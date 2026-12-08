package com.mqttsnet.thinglinks.tds.mapper;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.InputStream;
import java.util.List;
import java.util.Map;

import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.io.Resources;
import org.apache.ibatis.mapping.BoundSql;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 多引擎 SQL 契约基类 —— <b>新引擎接入的准入门槛</b>。
 *
 * <p>分层之后守卫与出参归一都只有一份实现，剩下最容易出静默错值的地方就是各引擎自己写的 SQL。
 * 这个基类把「不管哪个引擎都必须成立」的几条钉死，新引擎只要继承它、填三个钩子，
 * 跑绿了才算接进来。
 *
 * <h3>为什么这几条要用测试守而不是靠抽象</h3>
 * 时序库方言差异太大，抽一层统一 SQL 构建器会在第四个引擎上崩掉；而这些约束又都是语义级的
 * （影子必须逐列取最新非空值、跨设备分组必须回子表名原文），只能在生成的 SQL 上验。
 *
 * @author mqttsnet
 */
abstract class AbstractEngineSqlContractTest {

    /**
     * @return 该引擎的 mapper XML 资源路径
     */
    protected abstract String mapperResource();

    /**
     * @return 该引擎 Mapper 接口的全限定名，用于拼 statement id
     */
    protected abstract String mapperNamespace();

    /**
     * @return 影子查询（{@code queryLatestPerColumn}）的入参
     */
    protected abstract Map<String, Object> latestPerColumnParams();

    /**
     * @return 降采样查询（{@code queryDownsampled}）的入参
     */
    protected abstract Map<String, Object> downsampledParams();

    /**
     * @return 跨子表统计（{@code queryStatsGroupedBySubTable}）的入参
     */
    protected abstract Map<String, Object> groupedStatsParams();

    /**
     * 设备影子<b>不能</b>退化成「取最后一整行」。
     *
     * <p>mqs 每次上报只写本次上报到的列（{@code PropertyMapping.add} 跳过空值），
     * 用 {@code ORDER BY ts DESC LIMIT 1} 的话，没出现在最后一次上报里的属性会全部变空，
     * 控制台表现为「影子属性时有时无」——这是最难查的一类错，因为它不报错。
     */
    @Test
    @DisplayName("影子查询逐列取最新非空值，而不是取最后一整行")
    void shadowQueryAggregatesPerColumn() throws Exception {
        String sql = renderSql("queryLatestPerColumn", latestPerColumnParams());

        assertThat(sql)
            .as("影子必须逐列聚合；出现 LIMIT 1 说明退化成了取整行")
            .doesNotContain("LIMIT 1");
        assertThat(sql)
            .as("每个业务列都要有自己的聚合表达式")
            .contains("AS temperature")
            .contains("AS humidity");
        assertThat(sql)
            .as("时间列必须以 ts 对外，上游只认这个名字")
            .contains("AS ts");
    }

    /**
     * 降采样的窗口起点列必须叫 {@code ts}：上游按这个名字取窗口时间。
     */
    @Test
    @DisplayName("降采样窗口起点以 ts 对外，且不补空窗口")
    void downsampledQueryAliasesWindowStartAsTs() throws Exception {
        String sql = renderSql("queryDownsampled", downsampledParams());

        assertThat(sql).contains("AS ts");
        assertThat(sql).contains("AS sample_count");
        assertThat(sql)
            .as("每个数值列都要给出 avg/min/max/last 四个聚合——只留 avg 会把窗口内的尖峰抹平")
            .contains("AS temperature_avg")
            .contains("AS temperature_min")
            .contains("AS temperature_max")
            .contains("AS temperature_last");
        assertThat(sql)
            .as("不写 FILL：补出来的点会被上层当成设备真实读数")
            .doesNotContainIgnoringCase("fill(");
    }

    /**
     * 跨设备对比的分组列必须叫 {@code tbname} 且取值是子表名原文 ——
     * link 拿它 {@code subTableToDevice.get(tbname)} 反查设备，对不上就整台设备被丢掉。
     */
    @Test
    @DisplayName("跨子表统计以 tbname 对外，取值是子表名原文")
    void groupedStatsExposesTbname() throws Exception {
        String sql = renderSql("queryStatsGroupedBySubTable", groupedStatsParams());

        assertThat(sql).contains("tbname");
        assertThat(sql)
            .as("统计列命名要与 TDengine 对齐，调用方按 {列名}_count / _avg 取值")
            .contains("AS temperature_count")
            .contains("AS temperature_avg");
    }

    /**
     * 标识符只能拼接、值只能绑定。反过来任意一处都是问题：标识符绑成 {@code ?} 会语法错，
     * 值拼进 SQL 就是注入口子。
     */
    @Test
    @DisplayName("时间窗等值类走占位符绑定，不拼进 SQL")
    void bindsValuesAsPlaceholders() throws Exception {
        Configuration configuration = mapperConfiguration();
        BoundSql boundSql = configuration
            .getMappedStatement(mapperNamespace() + ".queryDownsampled")
            .getBoundSql(downsampledParams());

        assertThat(boundSql.getParameterMappings())
            .as("起止时间与条数上限必须是绑定参数")
            .extracting(mapping -> mapping.getProperty())
            .contains("start", "end", "limit");
    }

    /**
     * 渲染某条语句的 SQL 并压平空白，便于断言。
     *
     * @param statementId 语句 id（不含命名空间）
     * @param params      入参
     * @return 压平后的 SQL
     */
    protected String renderSql(String statementId, Object params) throws Exception {
        Configuration configuration = mapperConfiguration();
        BoundSql boundSql = configuration
            .getMappedStatement(mapperNamespace() + "." + statementId)
            .getBoundSql(params);
        return boundSql.getSql().replaceAll("\\s+", " ").trim();
    }

    private Configuration mapperConfiguration() throws Exception {
        Configuration configuration = new Configuration();
        String resource = mapperResource();
        try (InputStream input = Resources.getResourceAsStream(resource)) {
            new XMLMapperBuilder(input, configuration, resource, configuration.getSqlFragments()).parse();
        }
        return configuration;
    }

    /**
     * 各引擎共用的业务列清单，让断言里的列名保持一致。
     *
     * @return 数值列
     */
    protected static List<String> numericColumns() {
        return List.of("temperature", "humidity");
    }
}
