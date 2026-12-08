
package com.mqttsnet.thinglinks.ai.tool.catalog;

import com.mqttsnet.thinglinks.common.constant.McpScope;
import com.mqttsnet.thinglinks.ai.tool.platform.log.LoginHistoryTool;
import com.mqttsnet.thinglinks.ai.tool.platform.log.OperationAuditTool;
import com.mqttsnet.thinglinks.ai.tool.platform.log.OperationLogTool;
import com.mqttsnet.thinglinks.ai.vo.result.MyLoginHistoryResultVO;
import com.mqttsnet.thinglinks.ai.vo.result.MyOperationsResultVO;
import com.mqttsnet.thinglinks.ai.vo.result.OperationAuditResultVO;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import static com.mqttsnet.thinglinks.ai.tool.catalog.ToolArguments.intArgument;
import static com.mqttsnet.thinglinks.ai.tool.catalog.ToolArguments.stringArgument;

/**
 * 登录与操作审计——这一组工具的注册。
 *
 * <p>组内包含:
 * <ul>
 *   <li>get_my_login_history</li>
 *   <li>get_my_recent_operations</li>
 *   <li>get_operation_audit</li>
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
public class PlatformAuditToolGroup implements ToolGroup {

    private final LoginHistoryTool loginHistoryTool;
    private final OperationLogTool operationLogTool;
    private final OperationAuditTool operationAuditTool;

    @Override
    public List<ToolDefinition> definitions() {
        return List.of(myLoginHistoryTool(),
                myRecentOperationsTool(),
                operationAuditTool());
    }

    /**
     * 第一个带入参的工具。入参只开放「查多久、查多少条」两个量，
     * 不开放用户与租户——身份一律服务端注入，让模型指定查谁等于把越权查询的入口交出去。
     *
     * <p>schema 里写了缺省值与上限，但真正的边界在 system 侧的 Service 上：
     * 写在这里是给模型看的，不是用来防它的。
     */
    private ToolDefinition myLoginHistoryTool() {
        return ToolDefinition.builder()
                .name("get_my_login_history")
                .title("我的登录记录")
                .description("""
                        查询当前用户最近的登录记录：登录日期、记录时刻、来源IP、归属地、浏览器、操作系统与成败。
                        当用户问「最近谁登过我的账号」「我上周在哪里登录过」「有没有异常登录」「我上次登录是什么时候」时使用。
                        返回的 total 是时间窗内的真实次数；truncated 为 true 表示 records 被条数上限截断，
                        此时不能拿 records 的条数当登录次数。
                        loginDate 只精确到天，需要具体时刻要看 createdTime。
                        只想知道账号是否被锁、密码是否过期用 get_my_account。""")
                .inputSchema("""
                        {"type":"object","properties":{
                          "days":{"type":"integer","minimum":1,"maximum":180,
                                  "description":"回溯天数，缺省 30，超过 180 按 180 处理"},
                          "limit":{"type":"integer","minimum":1,"maximum":100,
                                   "description":"返回条数上限，缺省 20，超过 100 按 100 处理"}
                        },"required":[]}""")
                .outputSchema(ToolOutputSchema.of(MyLoginHistoryResultVO.class))
                .readOnly(true)
                .scope(McpScope.PLATFORM_SELF)
                .invoke(arguments -> loginHistoryTool.currentLoginHistory(
                                intArgument(arguments, "days"), intArgument(arguments, "limit")))
                .build();
    }

    private ToolDefinition myRecentOperationsTool() {
        return ToolDefinition.builder()
                .name("get_my_recent_operations")
                .title("我的操作记录")
                .description("""
                        查询当前用户最近在平台上做过的操作：时间、类型、描述、请求地址与耗时。
                        当用户问「我上周改了什么」「这个配置是不是我动的」「我最近做过哪些操作」时使用。
                        返回的 total 是时间窗内的真实操作次数；truncated 为 true 表示 records 被条数上限截断，
                        此时不能拿 records 的条数当操作次数。
                        只返回操作的元信息，不含请求参数与返回值。
                        问的是登录记录而不是操作记录时用 get_my_login_history。""")
                .inputSchema("""
                        {"type":"object","properties":{
                          "days":{"type":"integer","minimum":1,"maximum":180,
                                  "description":"回溯天数，缺省 30，超过 180 按 180 处理"},
                          "limit":{"type":"integer","minimum":1,"maximum":100,
                                   "description":"返回条数上限，缺省 20，超过 100 按 100 处理"}
                        },"required":[]}""")
                .outputSchema(ToolOutputSchema.of(MyOperationsResultVO.class))
                .readOnly(true)
                .scope(McpScope.PLATFORM_SELF)
                .invoke(arguments -> operationLogTool.currentOperations(
                                intArgument(arguments, "days"), intArgument(arguments, "limit")))
                .build();
    }

    /**
     * 描述里要挡住两个误读：把它当成能查「改成了什么值」（拿不到请求参数），
     * 以及 truncated 时拿 records 条数当「某人改了多少次」。
     */
    private ToolDefinition operationAuditTool() {
        return ToolDefinition.builder()
                .name("get_operation_audit")
                .title("操作审计")
                .description("""
                        查企业范围内谁在什么时候动过什么：操作人、操作描述、请求地址、时间、耗时、来源IP。
                        <b>「这个配置是谁改的」「昨天谁动了产品」「谁删掉了这条规则」用这个</b>——事故复盘的第一问。
                        与 get_my_recent_operations 是一对：那个答「我改过什么」，这个答「谁改过什么」。

                        按人查传 operator（**真实姓名**，模糊匹配），按动作查传 description，都<b>真的生效</b>。
                        「谁改了产品」这类问题用 description 关键字比用 requestUri 更容易命中，
                        因为描述是中文的操作名。

                        <b>operatorMatched 为 false 时是「查无此人」，不是「这个人没动过」。</b>
                        两者都是 0 条记录，但结论相反：前者该反问名字是不是记错了、
                        或者这个人不在员工表里（比如系统自动的操作就没有操作人），
                        后者才能回答「他没做过任何操作」。matchedOperators 列出关键字匹配到的人名，
                        匹配到多个人时结果是这几个人的合并，回答时要说清楚。

                        <b>只有操作元信息，答不了「他把值改成了多少」。</b>
                        完整的请求参数与返回值可能带口令、令牌与他人数据，整条链路都不提供。
                        用户追问改成什么值时说明这一点，<b>不要从操作描述的文字里猜</b>。

                        type 为 EX 表示这次操作抛了异常——「他改了但没生效」往往就是这些。

                        <b>平台把查询也记进操作日志</b>，所以不带条件问「最近谁动过什么」，
                        返回里多半是分页查询、详情、查我的消息这类读操作。
                        结果里全是查询，说明这段时间确实没人改过东西，不要当成工具没查到。

                        truncated 为 true 时 records 只是一页，
                        <b>统计「某人改了多少次」要用 total，不能数 records</b>。
                        <b>范围是整个企业，不是你所在的部门</b>：平台的按组织数据权限在这条链路上不生效
                        （它按前端页面路径查配置，而这里没有页面路径），所以你看到的是本企业全部人的操作。
                        回答时不要说「只能看到我可见范围内的」。""")
                .inputSchema("""
                        {"type":"object","properties":{
                          "operator":{"type":"string","description":"操作人真实姓名关键字，模糊匹配。查某个人做过什么时传"},
                          "description":{"type":"string","description":"操作描述关键字，模糊匹配。查某类动作（如「产品」「删除」）时传"},
                          "type":{"type":"string","description":"日志类型：OPT 正常 / EX 异常。只看出错的操作传 EX"},
                          "days":{"type":"integer","minimum":1,"maximum":180,
                                  "description":"回溯天数，缺省 30，超过 180 按 180 处理"},
                          "limit":{"type":"integer","minimum":1,"maximum":100,
                                   "description":"返回条数上限，缺省 20，超过 100 按 100 处理"}
                        },"required":[]}""")
                .outputSchema(ToolOutputSchema.of(OperationAuditResultVO.class))
                .readOnly(true)
                .scope(McpScope.PLATFORM_AUDIT)
                .invoke(arguments -> operationAuditTool.findAudit(
                                stringArgument(arguments, "operator"),
                                stringArgument(arguments, "description"),
                                stringArgument(arguments, "type"),
                                intArgument(arguments, "days"),
                                intArgument(arguments, "limit")))
                .build();
    }
}
