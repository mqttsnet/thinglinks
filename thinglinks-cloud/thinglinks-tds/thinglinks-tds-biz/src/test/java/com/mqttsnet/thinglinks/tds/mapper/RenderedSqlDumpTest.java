package com.mqttsnet.thinglinks.tds.mapper;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.io.Resources;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

/**
 * 把 MyBatis 真正渲染出的 SQL 落盘，供对着真实实例执行核对。
 * 平时不跑，只在 -Dtds.dumpSql=true 时启用。
 */
@EnabledIfSystemProperty(named = "tds.dumpSql", matches = "true")
class RenderedSqlDumpTest {

    @Test
    void dump() throws Exception {
        List<String> out = new ArrayList<>();
        dumpEngine(out, "CH", "mapper_tds/ClickHouseMapper.xml", ClickHouseMapper.class.getName(), chParams());
        dumpEngine(out, "IOTDB", "mapper_tds/IoTDbMapper.xml", IoTDbMapper.class.getName(), iotParams());
        Files.write(Path.of("target/rendered-sql.txt"), out);
    }

    private void dumpEngine(List<String> out, String tag, String resource, String ns,
                            Map<String, Map<String, Object>> cases) throws Exception {
        Configuration cfg = new Configuration();
        try (InputStream in = Resources.getResourceAsStream(resource)) {
            new XMLMapperBuilder(in, cfg, resource, cfg.getSqlFragments()).parse();
        }
        for (Map.Entry<String, Map<String, Object>> e : cases.entrySet()) {
            String sql = cfg.getMappedStatement(ns + "." + e.getKey())
                .getBoundSql(e.getValue()).getSql().replaceAll("\\s+", " ").trim();
            out.add("### " + tag + " " + e.getKey());
            out.add(sql);
        }
    }

    private Map<String, Map<String, Object>> chParams() {
        Map<String, Map<String, Object>> cases = new java.util.LinkedHashMap<>();
        cases.put("queryLatestPerColumn", base(m -> {
            m.put("columns", List.of("temperature", "humidity"));
        }));
        cases.put("queryDownsampled", base(m -> {
            m.put("interval", "INTERVAL 1 MINUTE");
            m.put("numeric", List.of("temperature"));
            m.put("text", List.of());
            m.put("limit", 200);
            m.put("start", 1L);
            m.put("end", 2L);
        }));
        cases.put("queryStatsGroupedBySubTable", base(m -> {
            m.put("numeric", List.of("temperature"));
            m.put("subTables", List.of("svc_dev01"));
            m.put("limit", 20);
            m.put("start", 1L);
            m.put("end", 2L);
        }));
        cases.put("queryRange", base(m -> {
            m.put("columns", null);
            m.put("limit", null);
            m.put("desc", true);
            m.put("start", 1L);
            m.put("end", 2L);
        }));
        return cases;
    }

    private Map<String, Map<String, Object>> iotParams() {
        Map<String, Map<String, Object>> cases = new java.util.LinkedHashMap<>();
        cases.put("queryLatestPerColumn", base(m -> m.put("columns", List.of("temperature", "humidity"))));
        cases.put("queryDownsampled", base(m -> {
            m.put("interval", "1m");
            m.put("numeric", List.of("temperature"));
            m.put("text", List.of());
            m.put("limit", 200);
            m.put("start", 1L);
            m.put("end", 2L);
        }));
        cases.put("queryStatsGroupedBySubTable", base(m -> {
            m.put("numeric", List.of("temperature"));
            m.put("subTables", List.of("svc_dev01"));
            m.put("limit", 20);
            m.put("start", 1L);
            m.put("end", 2L);
        }));
        cases.put("queryRange", base(m -> {
            m.put("columns", List.of("temperature"));
            m.put("limit", 10);
            m.put("desc", true);
            m.put("start", 1L);
            m.put("end", 2L);
        }));
        return cases;
    }

    private Map<String, Object> base(java.util.function.Consumer<Map<String, Object>> tweak) {
        Map<String, Object> m = new HashMap<>();
        m.put("db", "tenant_db");
        m.put("table", "svc");
        m.put("device", "dev01");
        tweak.accept(m);
        return m;
    }
}
