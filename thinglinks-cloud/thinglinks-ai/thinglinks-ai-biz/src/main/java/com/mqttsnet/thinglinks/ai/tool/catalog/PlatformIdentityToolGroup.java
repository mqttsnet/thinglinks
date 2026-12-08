
package com.mqttsnet.thinglinks.ai.tool.catalog;

import com.mqttsnet.thinglinks.common.constant.McpScope;
import com.mqttsnet.thinglinks.ai.tool.platform.identity.AccessAuditTool;
import com.mqttsnet.thinglinks.ai.tool.platform.identity.AccountTool;
import com.mqttsnet.thinglinks.ai.tool.platform.identity.IdentityTool;
import com.mqttsnet.thinglinks.ai.tool.platform.identity.PermissionHolderTool;
import com.mqttsnet.thinglinks.ai.tool.platform.identity.PermissionTool;
import com.mqttsnet.thinglinks.ai.tool.platform.org.ProfileTool;
import com.mqttsnet.thinglinks.ai.tool.platform.tenant.ApplicationTool;
import com.mqttsnet.thinglinks.ai.tool.platform.tenant.TenantTool;
import com.mqttsnet.thinglinks.ai.vo.result.MyAccessAuditResultVO;
import com.mqttsnet.thinglinks.ai.vo.result.MyAccountResultVO;
import com.mqttsnet.thinglinks.ai.vo.result.MyApplicationsResultVO;
import com.mqttsnet.thinglinks.ai.vo.result.MyPermissionsResultVO;
import com.mqttsnet.thinglinks.ai.vo.result.MyProfileResultVO;
import com.mqttsnet.thinglinks.ai.vo.result.MyTenantResultVO;
import com.mqttsnet.thinglinks.ai.vo.result.PermissionHoldersResultVO;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import static com.mqttsnet.thinglinks.ai.tool.catalog.ToolArguments.stringArgument;
import static com.mqttsnet.thinglinks.ai.tool.catalog.ToolDefinition.NO_ARGUMENTS_SCHEMA;

/**
 * 身份、权限与企业——这一组工具的注册。
 *
 * <p>组内包含:
 * <ul>
 *   <li>check_mcp_connection</li>
 *   <li>get_my_permissions</li>
 *   <li>get_my_profile</li>
 *   <li>get_my_account</li>
 *   <li>get_my_tenant</li>
 *   <li>list_my_applications</li>
 *   <li>audit_my_access</li>
 *   <li>who_has_permission</li>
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
public class PlatformIdentityToolGroup implements ToolGroup {

    private final IdentityTool identityTool;
    private final PermissionTool permissionTool;
    private final ProfileTool profileTool;
    private final AccountTool accountTool;
    private final TenantTool tenantTool;
    private final ApplicationTool applicationTool;
    private final AccessAuditTool accessAuditTool;
    private final PermissionHolderTool permissionHolderTool;

    @Override
    public List<ToolDefinition> definitions() {
        return List.of(checkConnectionTool(),
                myPermissionsTool(),
                myProfileTool(),
                myAccountTool(),
                myTenantTool(),
                myApplicationsTool(),
                auditMyAccessTool(),
                permissionHolderTool());
    }

    private ToolDefinition checkConnectionTool() {
        return ToolDefinition.builder()
                .name("check_mcp_connection")
                .title("接入链路自检")
                .description("""
                        返回当前 MCP 凭证还原出的用户、企业与数据源，用于确认接入链路是否正常。
                        只在排查连接与身份问题时使用——例如怀疑连错了企业、或工具全部报无权限。
                        它不返回角色与权限，回答「我能不能做某件事」要用 get_my_permissions。""")
                .inputSchema(NO_ARGUMENTS_SCHEMA)
                .readOnly(true)
                .scope(McpScope.UNRESTRICTED)
                .invoke(arguments -> identityTool.currentIdentity())
                .build();
    }

    /**
     * 工具描述是写给模型看的：要说清「什么时候该用它」，而不是复述方法名。
     * 描述写不好的后果是模型永远不调用，或者在不该用的场合硬用。
     */
    private ToolDefinition myPermissionsTool() {
        return ToolDefinition.builder()
                .name("get_my_permissions")
                .title("我的角色与权限")
                .description("""
                        查询当前用户在本企业拥有的角色编码与权限编码。
                        当用户问「我能不能做某件事」「为什么我看不到某个菜单」「我是什么角色」时使用。
                        回答一切与「权限够不够」有关的问题都应先调用它，不要凭经验推测。
                        无需任何参数，身份由平台根据接入凭证确定。
                        只想确认接入链路是否正常时用 check_mcp_connection，不要用本工具。""")
                .inputSchema(NO_ARGUMENTS_SCHEMA)
                .outputSchema(ToolOutputSchema.of(MyPermissionsResultVO.class))
                .readOnly(true)
                .scope(McpScope.PLATFORM_SELF)
                .invoke(arguments -> permissionTool.currentPermissions())
                .build();
    }

    private ToolDefinition myProfileTool() {
        return ToolDefinition.builder()
                .name("get_my_profile")
                .title("我的身份画像")
                .description("""
                        查询当前用户的完整身份：账号、在本企业的实名与岗位、所属单位与部门、组织归属。
                        当用户问「我是谁」「我在这个企业是什么身份」「我是什么岗位」「我属于哪个部门」时使用。
                        withoutOrg 为 true 表示该用户未归属任何组织，这是常态（企业管理员通常如此），
                        但依赖组织隔离的数据权限对其会失效——回答权限相关问题时值得一并说明。
                        只需要账号本身信息用 get_my_account，只需要角色权限用 get_my_permissions。
                        无需任何参数，身份由平台根据接入凭证确定。""")
                .inputSchema(NO_ARGUMENTS_SCHEMA)
                .outputSchema(ToolOutputSchema.of(MyProfileResultVO.class))
                .readOnly(true)
                .scope(McpScope.PLATFORM_SELF)
                .invoke(arguments -> profileTool.currentProfile())
                .build();
    }

    private ToolDefinition myAccountTool() {
        return ToolDefinition.builder()
                .name("get_my_account")
                .title("我的账号")
                .description("""
                        查询当前用户的登录名、昵称、联系方式、上次登录时间与密码状态。
                        当用户问「我是谁」「我上次什么时候登录」「我为什么登不上/被锁了」时使用。
                        账号信息跨企业唯一，与当前企业无关；想了解企业用 get_my_tenant，
                        想了解能做什么用 get_my_permissions。
                        联系方式已脱敏。无需任何参数，账号由平台根据接入凭证确定。""")
                .inputSchema(NO_ARGUMENTS_SCHEMA)
                .outputSchema(ToolOutputSchema.of(MyAccountResultVO.class))
                .readOnly(true)
                .scope(McpScope.PLATFORM_SELF)
                .invoke(arguments -> accountTool.currentAccount())
                .build();
    }

    private ToolDefinition myTenantTool() {
        return ToolDefinition.builder()
                .name("get_my_tenant")
                .title("我的企业")
                .description("""
                        查询当前用户所属企业的名称、联系方式、所在地、状态与到期时间。
                        当用户问「我在哪个企业」「企业什么时候到期」「企业信息是什么」时使用。
                        返回值中的 expired 与 daysUntilExpiration 已由平台算好，直接引用，不要自行比较日期。
                        联系电话与邮箱已脱敏。无需任何参数，企业由平台根据接入凭证确定。""")
                .inputSchema(NO_ARGUMENTS_SCHEMA)
                .outputSchema(ToolOutputSchema.of(MyTenantResultVO.class))
                .readOnly(true)
                .scope(McpScope.PLATFORM_SELF)
                .invoke(arguments -> tenantTool.currentTenant())
                .build();
    }

    private ToolDefinition myApplicationsTool() {
        return ToolDefinition.builder()
                .name("list_my_applications")
                .title("已开通的应用")
                .description("""
                        查询当前企业已开通的应用清单，含每个应用自己的版本、类型与到期时间。
                        当用户问「我们开通了哪些应用」「有哪些功能模块」「某个应用什么时候到期」时使用。
                        应用到期时间独立于企业到期时间，可能先于企业失效；每项的 expired 已由平台算好。
                        无需任何参数，企业由平台根据接入凭证确定。""")
                .inputSchema(NO_ARGUMENTS_SCHEMA)
                .outputSchema(ToolOutputSchema.of(MyApplicationsResultVO.class))
                .readOnly(true)
                .scope(McpScope.PLATFORM_SELF)
                .invoke(arguments -> applicationTool.currentApplications())
                .build();
    }

    private ToolDefinition auditMyAccessTool() {
        return ToolDefinition.builder()
                .name("audit_my_access")
                .title("我的权限自检")
                .description("""
                        对当前身份的权限配置做自检，返回会导致权限静默失效或功能不可用的配置组合。
                        当用户问「我的权限配置有没有问题」「为什么我能看到不该看的数据」
                        「为什么我菜单是空的」时使用。
                        每条 finding 都带 evidence / impact / suggestion，复述时要说清后果，
                        不要只报「有问题」——命中的多半是常规配置而非错误配置。
                        auditComplete 为 false 表示权限码被截断、本次结论不完整。
                        只想拿到角色与权限码清单用 get_my_permissions。
                        无需任何参数，身份由平台根据接入凭证确定。""")
                .inputSchema(NO_ARGUMENTS_SCHEMA)
                .outputSchema(ToolOutputSchema.of(MyAccessAuditResultVO.class))
                .readOnly(true)
                .scope(McpScope.PLATFORM_SELF)
                .invoke(arguments -> accessAuditTool.auditCurrentAccess())
                .build();
    }

    private ToolDefinition permissionHolderTool() {
        return ToolDefinition.builder()
                .name("who_has_permission")
                .title("谁拥有某个权限")
                .description("""
                        反查企业里谁拥有某个权限码。
                        「谁能删除产品」「谁能改配置」「谁是管理员」「这个权限都给了哪些人」用这个。
                        与 get_my_permissions 是一对：那个答「我能做什么」，这个答「谁能做这件事」。

                        grantedEmployees 包含通过个人或组织角色取得该权限的员工。
                        adminEmployees 包含在本企业有效授权下拥有该权限的管理员。回答时同时列出两组。
                        两组人数只统计查询返回的员工。管理员为 MCP 页面配置数据范围后，结果按该范围过滤；
                        未配置时沿用企业内查询范围。

                        permissionExists 为 false 表示该权限码未命中本企业当前有效的资源授权。
                        可核对权限码、资源启用状态及企业应用授权期限。
                        持有者的 positionStatus 显示在职状态，发现离职员工仍有角色授权时应提示核查。""")
                .inputSchema("""
                        {"type":"object","properties":{
                          "permissionCode":{"type":"string","description":"权限码，精确匹配。可先用 get_my_permissions 看有哪些权限码"}
                        },"required":["permissionCode"]}""")
                .outputSchema(ToolOutputSchema.of(PermissionHoldersResultVO.class))
                .readOnly(true)
                .scope(McpScope.PLATFORM_PERMISSION)
                .invoke(arguments -> permissionHolderTool.findHolders(stringArgument(arguments, "permissionCode")))
                .build();
    }
}
