
package com.mqttsnet.thinglinks.ai.tool.catalog;

import com.mqttsnet.thinglinks.common.constant.McpScope;
import com.mqttsnet.thinglinks.ai.tool.iot.view.ViewProjectTool;
import com.mqttsnet.thinglinks.ai.vo.result.ViewProjectDetailResultVO;
import com.mqttsnet.thinglinks.ai.vo.result.ViewProjectsResultVO;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import static com.mqttsnet.thinglinks.ai.tool.catalog.ToolArguments.intArgument;
import static com.mqttsnet.thinglinks.ai.tool.catalog.ToolArguments.stringArgument;

/**
 * 可视化大屏——这一组工具的注册。
 *
 * <p>组内包含:
 * <ul>
 *   <li>list_view_projects</li>
 *   <li>get_view_project</li>
 * </ul>
 *
 * <p>加同域的工具往这里写,不要回到 {@link McpServerConfiguration}——
 * 它已经不认识具体工具了,只把各组拼起来。
 *
 * @author mqttsnet
 * @date 2026-08-22
 */
@Component
@RequiredArgsConstructor
public class IotViewToolGroup implements ToolGroup {

    private final ViewProjectTool viewProjectTool;

    @Override
    public List<ToolDefinition> definitions() {
        return List.of(viewProjectListTool(),
                viewProjectDetailTool());
    }

    /**
     * 拿大屏标识的入口。描述里要把「未发布」的含义说清——那不是草稿，是对外访问不到，
     * 用户问「为什么打不开」时这往往就是答案。
     */
    private ToolDefinition viewProjectListTool() {
        return ToolDefinition.builder()
                .name("list_view_projects")
                .title("大屏项目清单")
                .description("""
                        列出可视化大屏（组态）项目：名称、发布状态、备注、最后修改时间。
                        「有哪些大屏」「叫 xx 的那个大屏还在不在」「哪些大屏还没发布」走这个，
                        也是拿到 projectIdentification 的入口——要看某个大屏的内容得先有这个标识。

                        statusDesc 为「未发布」表示该大屏<b>对外访问不到</b>，不是草稿的意思；
                        用户问「大屏为什么打不开」时，先看这个状态。
                        truncated 为 true 时清单被条数上限截断，<b>不能回答「一共有多少个大屏」</b>，
                        也不能断定某个大屏不存在。
                        本工具只给元信息，不含画布内容；要看大屏上放了什么用 get_view_project。""")
                .inputSchema("""
                        {"type":"object","properties":{
                          "projectName":{"type":"string","description":"项目名称关键字，模糊匹配（选填）"},
                          "status":{"type":"integer","enum":[1,-1],"description":"状态（选填）：1 已发布，-1 未发布"},
                          "limit":{"type":"integer","minimum":1,"maximum":100,"description":"返回条数上限，缺省 20，最大 100"}
                        },"required":[]}""")
                .outputSchema(ToolOutputSchema.of(ViewProjectsResultVO.class))
                .readOnly(true)
                .scope(McpScope.IOT_VIEW)
                .invoke(arguments -> viewProjectTool.listProjects(
                                stringArgument(arguments, "projectName"),
                                intArgument(arguments, "status"),
                                intArgument(arguments, "limit")))
                .build();
    }

    /**
     * 描述里必须挡住两个误读：一是把 canvasParsed=false 当成「这个大屏是空的」，
     * 二是从组件标题里认设备——画布里根本没有设备绑定字段，认出来的都是编的。
     */
    private ToolDefinition viewProjectDetailTool() {
        return ToolDefinition.builder()
                .name("get_view_project")
                .title("大屏项目详情")
                .description("""
                        看一个可视化大屏上放了什么：画布尺寸、组件按类别的构成、以及各组件配的数据源。
                        「这个大屏都展示了些什么」「它的数据从哪来」「刷新频率是多少」走这个。
                        入参是 projectIdentification，可从 list_view_projects 拿到。

                        返回的是画布的<b>结构摘要</b>，不是画布 JSON 原文——原文是几万字符的坐标与配色，
                        对回答问题没有帮助。componentGroups 给出各类组件的数量（已递归展开组件分组），
                        dataSources 给出配了数据源的组件（边框、装饰这类纯静态的不列）。

                        <b>「这个图为什么没数据」先看 requestUrlMissing</b>：为 true 表示该组件选了接口数据源
                        却没填地址，图表拉不到数据——这是最常见的原因，而且在页面上看不出来。
                        dataSourceType 区分 静态数据 / 接口 / 数据池。
                        requestUrl 多为<b>相对路径</b>，真实地址要拼上顶层的 requestOriginUrl；
                        前缀指向外部域名就说明这个大屏在拉第三方系统的数据，回答时要点出来，
                        不要看到 /api/xxx 就当成本平台的接口。
                        requestInterval 是<b>生效的</b>轮询间隔（组件没配就已经继承了画布全局配置），
                        为空才表示真的不轮询；intervalFromGlobal 说明这个值是不是继承来的。

                        <b>画布里不存设备绑定</b>：数据一律通过组件上配的接口地址或 SQL 拉取。
                        所以「哪个大屏在看某台设备」这个问题本工具答不了，只能给到接口地址；
                        不要从组件标题里认设备标识——那是人写的展示文案。

                        canvasParsed 为 false 表示画布 JSON 解析不了（历史数据结构不符或被截断），
                        此时画布相关字段全部无意义，<b>但这不代表这个大屏是空的</b>，
                        要如实说明是解析不了而不是没有内容。""")
                .inputSchema("""
                        {"type":"object","properties":{
                          "projectIdentification":{"type":"string","description":"项目标识，从 list_view_projects 获取"}
                        },"required":["projectIdentification"]}""")
                .outputSchema(ToolOutputSchema.of(ViewProjectDetailResultVO.class))
                .readOnly(true)
                .scope(McpScope.IOT_VIEW)
                .invoke(arguments -> viewProjectTool.getProject(stringArgument(arguments, "projectIdentification")))
                .build();
    }
}
