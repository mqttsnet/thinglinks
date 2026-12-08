package com.mqttsnet.thinglinks.converter;

import cn.hutool.core.util.StrUtil;
import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import com.mqttsnet.thinglinks.project.entity.Project;
import com.mqttsnet.thinglinks.project.enumeration.ProjectStatusEnum;
import com.mqttsnet.thinglinks.project.vo.result.ViewProjectDetailMcpResultVO;
import com.mqttsnet.thinglinks.project.vo.result.ViewProjectMcpResultVO;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 大屏项目 → MCP 出参。
 *
 * <p><b>整个类存在的理由是那个 content 字段。</b>它是组态画布的 JSON，通常有 5 万~10 万字符，
 * 里面绝大部分是坐标、配色、动画参数这类样式数据。原样交出去有两个后果：
 * 一个项目就顶爆调用方的上下文；而真正能回答「这个大屏在展示什么」的信息
 * （组件构成、数据源）反而被埋在里面读不出来。所以这里把它解析成结构摘要。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
@Slf4j
public final class ViewProjectMcpConverter {

    /** 数据源清单的条数上限。一个大屏几十个组件，全列出来读不动 */
    private static final int MAX_DATA_SOURCES = 30;

    /** SQL 语句的截断长度，够看出查的是什么，又不至于把长 SQL 整段搬进上下文 */
    private static final int MAX_SQL_LENGTH = 200;

    /**
     * 数据源类型，对应前端 {@code RequestDataTypeEnum}：0 静态 / 1 接口 / 2 数据池。
     *
     * <p>判别一个组件有没有配数据源<b>必须看这个字段</b>。按 requestUrl 是否为空判会漏掉
     * 「选了接口类型但地址还没填」的组件——这种组件很常见，
     * 而那恰恰是「这个图为什么没数据」的答案。
     */
    private static final int DATA_TYPE_STATIC = 0;
    private static final int DATA_TYPE_AJAX = 1;
    private static final int DATA_TYPE_POND = 2;

    /** 分组递归的深度上限，防御画布里出现自引用导致的死循环 */
    private static final int MAX_GROUP_DEPTH = 8;

    private ViewProjectMcpConverter() {
    }

    public static ViewProjectMcpResultVO toMcp(Project project) {
        return toMcp(project, null);
    }

    public static ViewProjectMcpResultVO toMcp(Project project, Long total) {
        if (project == null) {
            return null;
        }
        return ViewProjectMcpResultVO.builder()
                .total(total)
                .projectIdentification(project.getProjectIdentification())
                .projectName(project.getProjectName())
                .status(project.getStatus())
                .statusDesc(statusDesc(project.getStatus()))
                .remark(project.getRemark())
                .createdTime(project.getCreatedTime())
                .updatedTime(project.getUpdatedTime())
                .build();
    }

    public static ViewProjectDetailMcpResultVO toDetailMcp(Project project) {
        if (project == null) {
            return null;
        }
        ViewProjectDetailMcpResultVO.ViewProjectDetailMcpResultVOBuilder builder =
                ViewProjectDetailMcpResultVO.builder()
                        .projectIdentification(project.getProjectIdentification())
                        .projectName(project.getProjectName())
                        .status(project.getStatus())
                        .statusDesc(statusDesc(project.getStatus()))
                        .remark(project.getRemark())
                        .createdTime(project.getCreatedTime())
                        .updatedTime(project.getUpdatedTime());
        fillCanvas(builder, project.getContent());
        return builder.build();
    }

    /**
     * 解析画布 JSON。
     *
     * <p>解析失败不抛异常——大屏是用户在前端画出来的，历史数据里出现结构不符甚至截断的 JSON
     * 完全可能。为此挂掉整个查询，会让「有一个大屏存不下了」变成「大屏功能全坏了」。
     * 但失败必须<b>显式标记</b>：{@code canvasParsed=false} 与「这个大屏是空的」是两件事。
     */
    private static void fillCanvas(ViewProjectDetailMcpResultVO.ViewProjectDetailMcpResultVOBuilder builder,
                                   String content) {
        if (StrUtil.isBlank(content)) {
            builder.canvasParsed(false).componentCount(0)
                    .componentGroups(List.of()).dataSources(List.of()).dataSourcesTruncated(false);
            return;
        }
        JSONObject canvas;
        try {
            canvas = JSON.parseObject(content);
        } catch (Exception e) {
            log.warn("[view-mcp] 画布 JSON 解析失败，只返回项目元信息", e);
            canvas = null;
        }
        if (canvas == null) {
            builder.canvasParsed(false).componentCount(0)
                    .componentGroups(List.of()).dataSources(List.of()).dataSourcesTruncated(false);
            return;
        }

        JSONObject canvasConfig = canvas.getJSONObject("editCanvasConfig");
        if (canvasConfig != null) {
            builder.canvasWidth(canvasConfig.getInteger("width"))
                    .canvasHeight(canvasConfig.getInteger("height"))
                    .canvasTheme(canvasConfig.getString("chartThemeColor"));
        }

        // 全局请求前缀：组件的 requestUrl 多是相对路径，不给这个前缀的话，
        // 一个指向第三方系统的接口看起来会像本平台的接口
        JSONObject globalConfig = canvas.getJSONObject("requestGlobalConfig");
        if (globalConfig != null) {
            builder.requestOriginUrl(StrUtil.blankToDefault(globalConfig.getString("requestOriginUrl"), null));
        }

        JSONArray components = canvas.getJSONArray("componentList");
        if (components == null) {
            builder.canvasParsed(true).componentCount(0)
                    .componentGroups(List.of()).dataSources(List.of()).dataSourcesTruncated(false);
            return;
        }

        // 用 LinkedHashMap 保序：按画布里出现的先后列类别，比按字母序更贴近用户看到的样子
        Map<String, Integer> groups = new LinkedHashMap<>();
        List<ViewProjectDetailMcpResultVO.DataSource> dataSources = new ArrayList<>();
        Counter counter = new Counter();
        collect(components, groups, dataSources, counter, globalConfig, 0);

        builder.canvasParsed(true)
                .componentCount(counter.components)
                .componentGroups(groups.entrySet().stream()
                        .map(entry -> ViewProjectDetailMcpResultVO.ComponentGroup.builder()
                                .categoryName(entry.getKey()).count(entry.getValue()).build())
                        .toList())
                .dataSources(dataSources)
                .dataSourcesTruncated(counter.truncated);
    }

    /**
     * 递归收集组件。
     *
     * <p>画布支持把若干组件打成一个 group（{@code groupList}），只数顶层的话，
     * 一个含 10 个子组件的分组会被算成 1 个组件，组内组件的数据源也会全部漏掉。
     */
    private static void collect(JSONArray components, Map<String, Integer> groups,
                                List<ViewProjectDetailMcpResultVO.DataSource> dataSources,
                                Counter counter, JSONObject globalConfig, int depth) {
        if (components == null || depth > MAX_GROUP_DEPTH) {
            return;
        }
        for (int i = 0; i < components.size(); i++) {
            JSONObject component = components.getJSONObject(i);
            if (component == null) {
                continue;
            }
            JSONArray groupList = component.getJSONArray("groupList");
            if (groupList != null && !groupList.isEmpty()) {
                // 分组本身不算一个组件，也不会有自己的数据源，直接下钻
                collect(groupList, groups, dataSources, counter, globalConfig, depth + 1);
                continue;
            }

            counter.components++;
            JSONObject chartConfig = component.getJSONObject("chartConfig");
            String categoryName = chartConfig == null ? null : chartConfig.getString("categoryName");
            groups.merge(StrUtil.blankToDefault(categoryName, "未分类"), 1, Integer::sum);

            ViewProjectDetailMcpResultVO.DataSource dataSource = toDataSource(component, chartConfig, globalConfig);
            if (dataSource == null) {
                continue;
            }
            if (dataSources.size() >= MAX_DATA_SOURCES) {
                counter.truncated = true;
                continue;
            }
            dataSources.add(dataSource);
        }
    }

    /** 递归过程中的可变计数，避免为两个数各传一个数组 */
    private static final class Counter {
        private int components;
        private boolean truncated;
    }

    /**
     * 取组件的数据源。没配数据源的组件（边框、装饰、静态文本）返回 {@code null} 不进清单——
     * 一个大屏里这类组件往往占一多半，列出来只会把真正拉数据的那几个淹掉。
     */
    private static ViewProjectDetailMcpResultVO.DataSource toDataSource(JSONObject component,
                                                                        JSONObject chartConfig,
                                                                        JSONObject globalConfig) {
        JSONObject request = component.getJSONObject("request");
        if (request == null) {
            return null;
        }
        // 判别一律看 requestDataType，不看 requestUrl 是否为空：
        // 「选了接口类型但地址还没填」的组件按 URL 判会被当成纯装饰漏掉，
        // 而那正是「这个图为什么没数据」的答案
        Integer dataType = request.getInteger("requestDataType");
        if (dataType == null || dataType == DATA_TYPE_STATIC) {
            return null;
        }

        String requestUrl = StrUtil.blankToDefault(request.getString("requestUrl"), null);
        String sql = null;
        JSONObject sqlContent = request.getJSONObject("requestSQLContent");
        if (sqlContent != null) {
            sql = sqlContent.getString("sql");
        }
        // 组态默认会塞一条 "select * from  where" 占位 SQL，那不是配置，是没配
        if (StrUtil.isNotBlank(sql) && sql.replaceAll("\\s+", " ").trim().equals("select * from where")) {
            sql = null;
        }

        // 轮询间隔按前端 useChartDataFetch 的规则解析：
        //   time = 组件的 requestInterval || 全局的 requestInterval
        //   unit = 组件配了就用组件的，否则用全局的（单位跟着值一起继承，不能各取各的）
        // 直接给生效值，不让调用方自己做这个 || ——它照着字段名会把「组件为空」读成「不轮询」，
        // 而全局间隔通常配了值，那些组件其实一直在轮询
        Integer componentInterval = request.getInteger("requestInterval");
        Integer globalInterval = globalConfig == null ? null : globalConfig.getInteger("requestInterval");
        boolean inherited = componentInterval == null || componentInterval == 0;
        Integer effectiveInterval = inherited ? globalInterval : componentInterval;
        String effectiveUnit = inherited
                ? (globalConfig == null ? null : globalConfig.getString("requestIntervalUnit"))
                : request.getString("requestIntervalUnit");

        return ViewProjectDetailMcpResultVO.DataSource.builder()
                .componentTitle(chartConfig == null ? null : chartConfig.getString("title"))
                .categoryName(chartConfig == null ? null : chartConfig.getString("categoryName"))
                .dataSourceType(dataTypeDesc(dataType))
                .requestUrlMissing(dataType == DATA_TYPE_AJAX && requestUrl == null && sql == null)
                .requestUrl(requestUrl)
                .requestHttpType(request.getString("requestHttpType"))
                .requestInterval(effectiveInterval)
                .requestIntervalUnit(effectiveInterval == null ? null : effectiveUnit)
                .intervalFromGlobal(inherited && effectiveInterval != null)
                .sql(StrUtil.maxLength(sql, MAX_SQL_LENGTH))
                .build();
    }

    private static String dataTypeDesc(Integer dataType) {
        if (dataType == null) {
            return null;
        }
        return switch (dataType) {
            case DATA_TYPE_STATIC -> "静态数据";
            case DATA_TYPE_AJAX -> "接口";
            case DATA_TYPE_POND -> "数据池";
            default -> String.valueOf(dataType);
        };
    }

    /**
     * 状态编码转中文。不走 {@code @Echo} 字典：这个状态是代码里的枚举而不是字典表，
     * 回显机制在它身上取不到值，只会返回一个空的 echoMap。
     */
    private static String statusDesc(Integer status) {
        if (status == null) {
            return null;
        }
        for (ProjectStatusEnum item : ProjectStatusEnum.values()) {
            if (item.getValue().equals(status)) {
                return item.getDesc();
            }
        }
        return String.valueOf(status);
    }
}
