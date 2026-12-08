
package com.mqttsnet.thinglinks.ai.tool.catalog;

import com.mqttsnet.thinglinks.common.constant.McpScope;
import com.mqttsnet.thinglinks.ai.tool.platform.msg.NoticeTool;
import com.mqttsnet.thinglinks.ai.tool.platform.org.EmployeeListTool;
import com.mqttsnet.thinglinks.ai.tool.platform.org.OrgTreeTool;
import com.mqttsnet.thinglinks.ai.vo.result.EmployeesResultVO;
import com.mqttsnet.thinglinks.ai.vo.result.MyNoticesResultVO;
import com.mqttsnet.thinglinks.ai.vo.result.OrgTreeResultVO;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import static com.mqttsnet.thinglinks.ai.tool.catalog.ToolArguments.booleanArgument;
import static com.mqttsnet.thinglinks.ai.tool.catalog.ToolArguments.intArgument;
import static com.mqttsnet.thinglinks.ai.tool.catalog.ToolArguments.longArgument;
import static com.mqttsnet.thinglinks.ai.tool.catalog.ToolArguments.stringArgument;

/**
 * 组织架构、成员与站内信——这一组工具的注册。
 *
 * <p>组内包含:
 * <ul>
 *   <li>list_org_tree</li>
 *   <li>list_employees</li>
 *   <li>get_my_notifications</li>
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
public class PlatformOrgToolGroup implements ToolGroup {

    private final OrgTreeTool orgTreeTool;
    private final EmployeeListTool employeeListTool;
    private final NoticeTool noticeTool;

    @Override
    public List<ToolDefinition> definitions() {
        return List.of(orgTreeTool(),
                employeeListTool(),
                myNoticesTool());
    }

    /**
     * 平台侧原本只有 my_* 一族，答不了任何关于组织与别人的问题。这两个工具是那条断点的入口，
     * 描述里要把「组织 → 人」这条路径说清楚，否则模型不会想到先查组织再查人。
     */
    private ToolDefinition orgTreeTool() {
        return ToolDefinition.builder()
                .name("list_org_tree")
                .title("组织架构")
                .description("""
                        列出企业的组织架构：单位与部门、层级关系、每个组织下的员工数。
                        「公司组织架构什么样」「有哪些部门」「xx 部门有多少人」用这个。

                        <b>它也是「按组织找人」的入口</b>：拿到 orgId 后传给 list_employees，
                        就能列出这个组织下的人。用户提到某个部门或单位时走这条路径。

                        组织是有层级的：parentId 为空或 0 是顶层，treeGrade 从 1 开始。
                        返回是<b>扁平清单</b>不是嵌套树，需要层级自己按 parentId 拼。
                        type 区分单位（10）与部门（20），typeDesc 是它的中文名。

                        <b>组织名可以按关键字搜</b>（name 入参），这一点和设备名、设备分组名不同——
                        那些是加密存储的搜不了，组织名不是。
                        employeeCount 为 0 表示这个组织没有人，按它筛人会得到空结果。""")
                .inputSchema("""
                        {"type":"object","properties":{
                          "type":{"type":"string","description":"组织类型编码。取值随租户字典配置，这里不列举——不带该参数先查一次，从返回的 type 与 typeDesc 配对里读出当前租户的实际取值再筛"},
                          "name":{"type":"string","description":"组织名称关键字，模糊匹配"},
                          "state":{"type":"boolean","description":"是否启用，只看启用或停用的组织时传"},
                          "limit":{"type":"integer","minimum":1,"maximum":200,
                                   "description":"返回条数上限，缺省 50，超过 200 按 200 处理"}
                        },"required":[]}""")
                .outputSchema(ToolOutputSchema.of(OrgTreeResultVO.class))
                .readOnly(true)
                .scope(McpScope.ORG_DIRECTORY)
                .invoke(arguments -> orgTreeTool.listOrgs(
                                stringArgument(arguments, "type"),
                                stringArgument(arguments, "name"),
                                booleanArgument(arguments, "state"),
                                intArgument(arguments, "limit")))
                .build();
    }

    /**
     * 平台侧的 list_devices：拿 employeeId 的入口。描述里必须挡住
     * 「查不到某人就说公司里没这个人」——查不到多半是名字对不上，而不是范围问题：
     * 平台按组织的数据权限在 MCP 链路上不生效，这里看到的就是本企业全部成员。
     */
    private ToolDefinition employeeListTool() {
        return ToolDefinition.builder()
                .name("list_employees")
                .title("员工清单")
                .description("""
                        列出企业成员：实名、在职状态、所属单位与部门。可按姓名关键字、组织、在职状态筛。
                        「公司有哪些人」「xx 部门有谁」「张三还在职吗」用这个。
                        它也是<b>拿到 employeeId</b> 的入口——其余按人查的工具都需要它。

                        <b>按姓名搜是真的能用的</b>（realName 模糊匹配）。这一点与设备名、分组名相反：
                        用户表里的用户名和昵称是加密存储的搜不了，员工实名不是，所以这里按实名搜。
                        要列某个部门的人，先用 list_org_tree 拿 orgId 再传进来。

                        <b>不返回任何联系方式</b>——手机、邮箱、身份证一律不提供，
                        被问到时说明本工具不提供、请到控制台查看，不要试图从别处凑。

                        <b>范围是整个企业。</b>平台的按组织数据权限在这条链路上不生效
                        （它按前端页面路径查配置，而这里没有页面路径），所以没查到某个人，
                        而不是公司里没有这个人——回答时要留出这个余地，别把「我看不到」说成「不存在」。
                        truncated 为 true 时同样不能回答「一共多少人」。""")
                .inputSchema("""
                        {"type":"object","properties":{
                          "realName":{"type":"string","description":"实名关键字，模糊匹配"},
                          "orgId":{"type":"integer","description":"组织ID，只看某个单位或部门的人时传，可从 list_org_tree 取"},
                          "positionStatus":{"type":"string","description":"职位状态编码。取值随租户字典配置，这里不列举——不带该参数先查一次，从返回的 positionStatus 与 positionStatusDesc 配对里读出当前租户的实际取值再筛"},
                          "limit":{"type":"integer","minimum":1,"maximum":200,
                                   "description":"返回条数上限，缺省 20，超过 200 按 200 处理"}
                        },"required":[]}""")
                .outputSchema(ToolOutputSchema.of(EmployeesResultVO.class))
                .readOnly(true)
                .scope(McpScope.ORG_DIRECTORY)
                .invoke(arguments -> employeeListTool.listEmployees(
                                stringArgument(arguments, "realName"),
                                longArgument(arguments, "orgId"),
                                stringArgument(arguments, "positionStatus"),
                                intArgument(arguments, "limit")))
                .build();
    }

    /**
     * 描述里必须挡住「拿站内信当告警送达凭证」：平台发告警通知时没有回填 bizId/bizType，
     * 时间接近的通知看起来很像那条告警的，模型会顺手把它当成证据。
     */
    private ToolDefinition myNoticesTool() {
        return ToolDefinition.builder()
                .name("get_my_notifications")
                .title("我的站内信与公告")
                .description("""
                        查询发给我的站内信与公告：标题、正文、发送方、是否已读、是否已处理。
                        「我有什么未读消息」「最近有哪些公告」「有没有待我处理的通知」用这个。
                        只传 isRead=false 就是未读清单。

                        收件人恒为你本人，不能查别人的站内信。

                        author 可以区分来源：规则引擎发出的告警通知作者是<b>「规则引擎」</b>，
                        其余多为人工发布的公告。

                        <b>这个工具答不了「某条告警的通知发出去了没有」。</b>
                        平台在发送告警通知时没有回填关联业务字段，所以站内信与告警记录之间
                        <b>没有可靠关联</b>。看到一条时间相近的「规则引擎」通知，
                        也不能断定它就是某条具体告警的通知——那是猜测不是事实。
                        用户这样问时，说明平台目前不记录这个关联，不要用时间接近去推断。

                        contentTruncated 为 true 时正文被截断，看到的不是全部。
                        truncated 为 true 时<b>不能回答「一共几条未读」</b>，那只是一页。""")
                .inputSchema("""
                        {"type":"object","properties":{
                          "isRead":{"type":"boolean","description":"是否已读。只看未读传 false"},
                          "isHandle":{"type":"boolean","description":"是否已处理。只看待处理传 false"},
                          "limit":{"type":"integer","minimum":1,"maximum":100,
                                   "description":"返回条数上限，缺省 20，超过 100 按 100 处理"}
                        },"required":[]}""")
                .outputSchema(ToolOutputSchema.of(MyNoticesResultVO.class))
                .readOnly(true)
                .scope(McpScope.PLATFORM_SELF)
                .invoke(arguments -> noticeTool.listMyNotices(
                                booleanArgument(arguments, "isRead"),
                                booleanArgument(arguments, "isHandle"),
                                intArgument(arguments, "limit")))
                .build();
    }
}
