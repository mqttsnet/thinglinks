package com.mqttsnet.thinglinks.converter;

import com.mqttsnet.thinglinks.project.entity.Project;
import com.mqttsnet.thinglinks.project.vo.result.ViewProjectDetailMcpResultVO;
import com.mqttsnet.thinglinks.project.vo.result.ViewProjectMcpResultVO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 画布 JSON 的裁剪与解析。
 *
 * <p>这里每一条失败都不会抛异常：content 漏出去只是回答变慢变差、解析失败被读成「大屏是空的」、
 * 占位 SQL 被当成真配置。都得靠用例钉住。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
@DisplayName("大屏项目 MCP 出参")
class ViewProjectMcpConverterTest {

    private static final String CANVAS = """
            {"editCanvasConfig":{"width":2560,"height":1440,"chartThemeColor":"essos"},
             "componentList":[
               {"chartConfig":{"title":"边框-07","categoryName":"边框"},
                "request":{"requestDataType":0,"requestUrl":"","requestSQLContent":{"sql":"select * from  where"}}},
               {"chartConfig":{"title":"设备在线率","categoryName":"折线图"},
                "request":{"requestDataType":1,"requestUrl":"/api/device/online","requestHttpType":"get",
                           "requestInterval":30,"requestIntervalUnit":"second"}},
               {"chartConfig":{"title":"告警统计","categoryName":"柱状图"},
                "request":{"requestDataType":1,"requestUrl":"","requestSQLContent":{"sql":"select count(*) from alarm"}}}
             ],
             "requestGlobalConfig":{"requestOriginUrl":"https://pro-test-gateway.thinglinks.mqttsnet.com/api",
                                    "requestInterval":30,"requestIntervalUnit":"second"}}""";

    private static Project project(String content) {
        Project project = new Project();
        project.setProjectIdentification("7151412907503616");
        project.setProjectName("物联网信息综合平台一览图");
        project.setStatus(1);
        project.setRemark("测试");
        project.setContent(content);
        return project;
    }

    /**
     * 清单出参绝不能带 content。它通常有 5 万~10 万字符，一条就能顶爆调用方的上下文，
     * 而清单场景下没有任何用处。
     */
    @Test
    @DisplayName("清单出参不含画布内容")
    void listResultDropsCanvasContent() {
        ViewProjectMcpResultVO result = ViewProjectMcpConverter.toMcp(project(CANVAS));

        assertEquals("物联网信息综合平台一览图", result.getProjectName());
        assertEquals("已发布", result.getStatusDesc());
        // VO 里压根没有 content 字段，这条断言守的是「将来别有人加回去」
        assertFalse(java.util.Arrays.stream(ViewProjectMcpResultVO.class.getDeclaredFields())
                        .anyMatch(f -> f.getName().toLowerCase().contains("content")),
                "清单 VO 里出现了 content 字段");
    }

    @Test
    @DisplayName("详情解析出画布尺寸、组件分布与数据源")
    void detailParsesCanvasStructure() {
        ViewProjectDetailMcpResultVO result = ViewProjectMcpConverter.toDetailMcp(project(CANVAS));

        assertEquals(Boolean.TRUE, result.getCanvasParsed());
        assertEquals(2560, result.getCanvasWidth());
        assertEquals(1440, result.getCanvasHeight());
        assertEquals("essos", result.getCanvasTheme());
        assertEquals(3, result.getComponentCount());
        assertEquals(3, result.getComponentGroups().size());
        assertEquals("边框", result.getComponentGroups().get(0).getCategoryName());
    }

    /**
     * 没配数据源的组件（边框、装饰）不进清单。一个大屏里这类往往占一多半，
     * 全列出来会把真正拉数据的那几个淹掉。
     */
    @Test
    @DisplayName("只列出真正配了数据源的组件")
    void dataSourcesSkipDecorations() {
        ViewProjectDetailMcpResultVO result = ViewProjectMcpConverter.toDetailMcp(project(CANVAS));

        assertEquals(2, result.getDataSources().size(), "装饰类组件不该进数据源清单");
        assertEquals("设备在线率", result.getDataSources().get(0).getComponentTitle());
        assertEquals("/api/device/online", result.getDataSources().get(0).getRequestUrl());
        assertEquals(30, result.getDataSources().get(0).getRequestInterval());
        assertEquals("告警统计", result.getDataSources().get(1).getComponentTitle());
        assertEquals("select count(*) from alarm", result.getDataSources().get(1).getSql());
    }

    /**
     * 组态默认会塞一条 {@code select * from  where} 占位 SQL。把它当成真配置的话，
     * 每个装饰组件都会变成一个「配了 SQL 数据源」的组件，数据源清单就全是噪音。
     */
    @Test
    @DisplayName("占位 SQL 不算数据源")
    void placeholderSqlIsNotADataSource() {
        ViewProjectDetailMcpResultVO result = ViewProjectMcpConverter.toDetailMcp(project(CANVAS));

        assertTrue(result.getDataSources().stream()
                        .noneMatch(ds -> "边框-07".equals(ds.getComponentTitle())),
                "占位 SQL 被当成了真数据源");
    }

    /**
     * 画布是用户在前端画出来的，历史数据里出现结构不符甚至截断的 JSON 完全可能。
     * 为此挂掉整个查询，会让「有一个大屏存坏了」变成「大屏功能全坏了」；
     * 但失败必须显式标记——canvasParsed=false 与「这个大屏是空的」是两件事。
     */
    @Test
    @DisplayName("画布解析失败时标记而不是抛异常")
    void brokenCanvasIsFlaggedNotThrown() {
        ViewProjectDetailMcpResultVO result = ViewProjectMcpConverter.toDetailMcp(project("{不是合法 JSON"));

        assertEquals(Boolean.FALSE, result.getCanvasParsed());
        assertEquals(0, result.getComponentCount());
        assertTrue(result.getDataSources().isEmpty());
        // 项目元信息照常给出：画布坏了不影响回答「这个大屏叫什么、发布没有」
        assertEquals("物联网信息综合平台一览图", result.getProjectName());
    }

    @Test
    @DisplayName("画布为空时同样标记为未解析")
    void blankCanvasIsFlagged() {
        ViewProjectDetailMcpResultVO result = ViewProjectMcpConverter.toDetailMcp(project(null));

        assertEquals(Boolean.FALSE, result.getCanvasParsed());
        assertNull(result.getCanvasWidth());
    }

    @Test
    @DisplayName("状态编码转中文")
    void statusIsHumanReadable() {
        assertEquals("已发布", ViewProjectMcpConverter.toMcp(project(CANVAS)).getStatusDesc());
        Project unpublished = project(CANVAS);
        unpublished.setStatus(-1);
        assertEquals("未发布", ViewProjectMcpConverter.toMcp(unpublished).getStatusDesc());
    }

    /**
     * {@code Project.content} 必须保持 {@code select = false}。
     *
     * <p>这个注解是<b>承重的</b>：清单查询走通用 wrapper，一旦去掉，每一行都会把整个画布 JSON
     * 带回来——单条可达十万字符级，大的可达数 MB，一页二十条就是几十 MB。
     * 而且不会报错，只是接口变慢、响应变大，很难归因到这里。
     *
     * <p>它最可能被误删的场景是有人排查「content 怎么查出来是 null」。正确做法是走
     * {@code getByProjectIdentification}（mapper 里有显式列清单），而不是放开这个注解。
     */
    @Test
    @DisplayName("content 必须保持 select=false，清单查询不能带出大字段")
    void contentMustStayExcludedFromDefaultSelect() throws Exception {
        java.lang.reflect.Field field = Project.class.getDeclaredField("content");
        com.baomidou.mybatisplus.annotation.TableField annotation =
                field.getAnnotation(com.baomidou.mybatisplus.annotation.TableField.class);

        assertTrue(annotation != null && !annotation.select(),
                "Project.content 的 select=false 被去掉了：清单查询会把整个画布 JSON 逐行带回来。"
                        + "要取 content 请走 ProjectService.getByProjectIdentification");
    }

    /**
     * 全局请求前缀必须带出来。组件的 requestUrl 是相对路径，不给前缀的话
     * {@code /api/device/online} 看起来像本平台的接口——而前缀可能是第三方域名，
     * 那是「这个大屏在拉外部系统数据」，性质完全不同。
     */
    @Test
    @DisplayName("带出全局请求前缀")
    void exposesRequestOriginUrl() {
        ViewProjectDetailMcpResultVO result = ViewProjectMcpConverter.toDetailMcp(project(CANVAS));

        assertEquals("https://pro-test-gateway.thinglinks.mqttsnet.com/api", result.getRequestOriginUrl());
    }

    /**
     * <b>判别数据源要看 requestDataType，不能看 requestUrl 是否为空。</b>
     * 「选了接口类型但地址还没填」的组件很常见，按 URL 判会把它们
     * 和纯装饰一起漏掉——而那恰恰是「这个图为什么没数据」的答案。
     */
    @Test
    @DisplayName("选了接口却没填地址的组件必须报出来并标记")
    void ajaxWithoutUrlIsReportedAndFlagged() {
        String canvas = """
                {"componentList":[
                  {"chartConfig":{"title":"轮播列表","categoryName":"表格"},
                   "request":{"requestDataType":1,"requestUrl":"","requestHttpType":"get",
                              "requestSQLContent":{"sql":"select * from  where"}}}
                ]}""";

        ViewProjectDetailMcpResultVO result = ViewProjectMcpConverter.toDetailMcp(project(canvas));

        assertEquals(1, result.getDataSources().size(), "选了接口类型的组件被漏掉了");
        ViewProjectDetailMcpResultVO.DataSource ds = result.getDataSources().get(0);
        assertEquals("轮播列表", ds.getComponentTitle());
        assertEquals("接口", ds.getDataSourceType());
        assertEquals(Boolean.TRUE, ds.getRequestUrlMissing(), "地址没填这件事没标出来");
    }

    @Test
    @DisplayName("数据源类型按 requestDataType 分辨")
    void dataSourceTypeIsFromRequestDataType() {
        ViewProjectDetailMcpResultVO result = ViewProjectMcpConverter.toDetailMcp(project(CANVAS));

        assertEquals("接口", result.getDataSources().get(0).getDataSourceType());
        assertEquals(Boolean.FALSE, result.getDataSources().get(0).getRequestUrlMissing());
    }

    /**
     * 画布支持把若干组件打成一个 group。只数顶层的话，一个含 3 个子组件的分组会被算成 1 个组件，
     * 组内组件的数据源也会全部漏掉——而分组正是复杂大屏的常见用法。
     */
    @Test
    @DisplayName("组件分组要递归展开而不是算作一个组件")
    void groupComponentsAreExpanded() {
        String canvas = """
                {"componentList":[
                  {"chartConfig":{"title":"单个文本","categoryName":"文本"},"request":{"requestDataType":0}},
                  {"groupList":[
                    {"chartConfig":{"title":"组内折线","categoryName":"折线图"},
                     "request":{"requestDataType":1,"requestUrl":"/api/in-group"}},
                    {"chartConfig":{"title":"组内文本","categoryName":"文本"},"request":{"requestDataType":0}}
                  ]}
                ]}""";

        ViewProjectDetailMcpResultVO result = ViewProjectMcpConverter.toDetailMcp(project(canvas));

        assertEquals(3, result.getComponentCount(), "分组被算成了一个组件");
        assertEquals(2, result.getComponentGroups().stream()
                .filter(g -> "文本".equals(g.getCategoryName())).findFirst().orElseThrow().getCount());
        assertEquals(1, result.getDataSources().size(), "组内组件的数据源被漏掉了");
        assertEquals("/api/in-group", result.getDataSources().get(0).getRequestUrl());
    }

    /** 数据池型组件同样要报出来，它既没有 requestUrl 也没有 sql */
    @Test
    @DisplayName("数据池型组件不被漏掉")
    void pondDataSourceIsReported() {
        String canvas = """
                {"componentList":[
                  {"chartConfig":{"title":"共享数据图","categoryName":"折线图"},
                   "request":{"requestDataType":2,"requestDataPondId":"pond-1"}}
                ]}""";

        ViewProjectDetailMcpResultVO result = ViewProjectMcpConverter.toDetailMcp(project(canvas));

        assertEquals(1, result.getDataSources().size());
        assertEquals("数据池", result.getDataSources().get(0).getDataSourceType());
    }

    /**
     * 组件没配轮询间隔时<b>继承全局</b>（前端 useChartDataFetch：
     * {@code time = 组件的 || 全局的}，单位跟着值一起继承）。
     *
     * <p>按字段名直觉会把「组件为空」读成「不轮询」，而全局间隔通常配了值——
     * 那些组件其实一直在轮询。直接给生效值，不让调用方自己做这个 {@code ||}。
     */
    @Test
    @DisplayName("组件没配间隔时继承全局，并标明来源")
    void intervalFallsBackToGlobal() {
        String canvas = """
                {"componentList":[
                  {"chartConfig":{"title":"胶囊柱图","categoryName":"柱状图"},
                   "request":{"requestDataType":1,"requestUrl":"/link/device/deviceOverview",
                              "requestInterval":null,"requestIntervalUnit":"second"}}
                ],
                 "requestGlobalConfig":{"requestInterval":30,"requestIntervalUnit":"second"}}""";

        ViewProjectDetailMcpResultVO.DataSource ds =
                ViewProjectMcpConverter.toDetailMcp(project(canvas)).getDataSources().get(0);

        assertEquals(30, ds.getRequestInterval(), "组件为空时没有继承全局间隔，会被读成不轮询");
        assertEquals("second", ds.getRequestIntervalUnit());
        assertEquals(Boolean.TRUE, ds.getIntervalFromGlobal());
    }

    /** 组件自己配了就用自己的，单位也用自己的——不能值取组件的、单位取全局的 */
    @Test
    @DisplayName("组件配了间隔时用自己的值与自己的单位")
    void componentIntervalWinsWithItsOwnUnit() {
        String canvas = """
                {"componentList":[
                  {"chartConfig":{"title":"折线","categoryName":"折线图"},
                   "request":{"requestDataType":1,"requestUrl":"/api/x",
                              "requestInterval":5,"requestIntervalUnit":"minute"}}
                ],
                 "requestGlobalConfig":{"requestInterval":30,"requestIntervalUnit":"second"}}""";

        ViewProjectDetailMcpResultVO.DataSource ds =
                ViewProjectMcpConverter.toDetailMcp(project(canvas)).getDataSources().get(0);

        assertEquals(5, ds.getRequestInterval());
        assertEquals("minute", ds.getRequestIntervalUnit(), "单位没跟着组件走");
        assertEquals(Boolean.FALSE, ds.getIntervalFromGlobal());
    }

    /** 组件与全局都没配才是真的不轮询 */
    @Test
    @DisplayName("组件与全局都没配时才为空")
    void noIntervalAnywhereMeansNoPolling() {
        String canvas = """
                {"componentList":[
                  {"chartConfig":{"title":"折线","categoryName":"折线图"},
                   "request":{"requestDataType":1,"requestUrl":"/api/x"}}
                ],
                 "requestGlobalConfig":{"requestOriginUrl":""}}""";

        ViewProjectDetailMcpResultVO.DataSource ds =
                ViewProjectMcpConverter.toDetailMcp(project(canvas)).getDataSources().get(0);

        assertNull(ds.getRequestInterval());
        assertEquals(Boolean.FALSE, ds.getIntervalFromGlobal());
    }
}
