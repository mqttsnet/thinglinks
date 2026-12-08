package com.mqttsnet.thinglinks.rule.mapper;

import com.mqttsnet.thinglinks.mapper.linkage.RuleExecutionLogMapper;
import com.mqttsnet.thinglinks.vo.query.linkage.RuleExecutionLogPageQuery;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.io.Resources;
import org.apache.ibatis.mapping.BoundSql;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 规则执行日志的统计 SQL。
 *
 * <p>钉住的是<b>按规则标识筛用等值还是 LIKE</b>：
 * 规则标识是雪花号这类不透明 ID，{@code LIKE '%x%'} 一是用不上
 * {@code idx_rule_identification}（EXPLAIN 会从 ref 退化成 ALL），
 * 二是查 {@code 123} 会把 {@code 1234} 的执行记录一并算进统计，
 * 而且算错了从结果上完全看不出来。
 *
 * <p>Mock 掉 Mapper 的单测照不到这一层，只能按渲染出的 SQL 文本断言。
 *
 * @author mqttsnet
 * @date 2026-08-18
 */
@DisplayName("规则执行日志统计 SQL")
class RuleExecutionLogMapperSqlTest {

    private static final String STATS = RuleExecutionLogMapper.class.getName() + ".selectStats";
    private static final String TIMELINE = RuleExecutionLogMapper.class.getName() + ".selectTimelineStats";

    @Test
    @DisplayName("给精确标识时用等值匹配，不退化成前置通配的 LIKE")
    void exactRuleIdentificationRendersEquality() throws Exception {
        RuleExecutionLogPageQuery query = new RuleExecutionLogPageQuery();
        query.setRuleIdentificationEq("2371499327537152");

        assertThat(statsSql(query))
                .contains("rule_identification = ?")
                .doesNotContain("rule_identification LIKE");
        assertThat(timelineSql(query))
                .contains("rule_identification = ?")
                .doesNotContain("rule_identification LIKE");
    }

    @Test
    @DisplayName("控制台按流水号片段搜时仍是模糊匹配")
    void fuzzyRuleIdentificationStillRendersLike() throws Exception {
        RuleExecutionLogPageQuery query = new RuleExecutionLogPageQuery();
        query.setRuleIdentification("2371");

        assertThat(statsSql(query)).contains("rule_identification LIKE CONCAT('%', ?, '%')");
    }

    /**
     * 两个字段同时给会拼成 {@code = AND LIKE}，结果由更严的那个决定，不会互相放宽。
     */
    @Test
    void 两个字段同时给时等值条件仍在() throws Exception {
        RuleExecutionLogPageQuery query = new RuleExecutionLogPageQuery();
        query.setRuleIdentificationEq("2371499327537152");
        query.setRuleIdentification("2371");

        assertThat(statsSql(query)).contains("rule_identification = ?");
    }

    @Test
    void 不给规则标识时不拼任何规则条件() throws Exception {
        assertThat(statsSql(new RuleExecutionLogPageQuery())).doesNotContain("rule_identification");
    }

    private String statsSql(RuleExecutionLogPageQuery query) throws Exception {
        return renderedSql(STATS, Map.of("query", query));
    }

    private String timelineSql(RuleExecutionLogPageQuery query) throws Exception {
        Map<String, Object> parameter = new HashMap<>();
        parameter.put("query", query);
        parameter.put("granularity", "DAY");
        return renderedSql(TIMELINE, parameter);
    }

    private String renderedSql(String statement, Map<String, Object> parameter) throws Exception {
        BoundSql boundSql = mapperConfiguration().getMappedStatement(statement).getBoundSql(parameter);
        return boundSql.getSql().replaceAll("\\s+", " ").trim();
    }

    private Configuration mapperConfiguration() throws Exception {
        Configuration configuration = new Configuration();
        String resource = "mapper_rule/ext/RuleExecutionLogMapper.xml";
        try (InputStream input = Resources.getResourceAsStream(resource)) {
            new XMLMapperBuilder(input, configuration, resource, configuration.getSqlFragments()).parse();
        }
        return configuration;
    }
}
