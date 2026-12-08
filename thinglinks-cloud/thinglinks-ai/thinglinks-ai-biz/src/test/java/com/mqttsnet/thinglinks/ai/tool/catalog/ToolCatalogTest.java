package com.mqttsnet.thinglinks.ai.tool.catalog;

import com.mqttsnet.thinglinks.common.constant.McpScope;
import com.mqttsnet.thinglinks.ai.tool.iot.device.CommandDefinitionTool;
import com.mqttsnet.thinglinks.ai.tool.iot.device.DeviceCommandHistoryTool;
import com.mqttsnet.thinglinks.ai.tool.iot.device.DeviceGroupTool;
import com.mqttsnet.thinglinks.ai.tool.iot.device.DeviceListTool;
import com.mqttsnet.thinglinks.ai.tool.iot.device.DeviceLocationTool;
import com.mqttsnet.thinglinks.ai.tool.iot.device.DeviceShadowTool;
import com.mqttsnet.thinglinks.ai.tool.iot.device.DeviceTool;
import com.mqttsnet.thinglinks.ai.tool.iot.device.ProductVersionDistributionTool;
import com.mqttsnet.thinglinks.ai.tool.iot.device.ThingModelTool;
import com.mqttsnet.thinglinks.ai.tool.iot.metric.DeviceComparisonTool;
import com.mqttsnet.thinglinks.ai.tool.iot.metric.MetricStatsTool;
import com.mqttsnet.thinglinks.ai.tool.iot.metric.TimeseriesTool;
import com.mqttsnet.thinglinks.ai.tool.iot.ota.OtaPackageTool;
import com.mqttsnet.thinglinks.ai.tool.iot.ota.OtaRecordTool;
import com.mqttsnet.thinglinks.ai.tool.iot.ota.OtaTaskTool;
import com.mqttsnet.thinglinks.ai.tool.iot.rule.AlarmRecordTool;
import com.mqttsnet.thinglinks.ai.tool.iot.rule.BridgeTraceTool;
import com.mqttsnet.thinglinks.ai.tool.iot.rule.RuleConditionTool;
import com.mqttsnet.thinglinks.ai.tool.iot.rule.RuleListTool;
import com.mqttsnet.thinglinks.ai.tool.iot.rule.RuleTriggerStatsTool;
import com.mqttsnet.thinglinks.ai.tool.iot.view.ViewProjectTool;
import com.mqttsnet.thinglinks.ai.tool.platform.identity.AccessAuditTool;
import com.mqttsnet.thinglinks.ai.tool.platform.identity.AccountTool;
import com.mqttsnet.thinglinks.ai.tool.platform.identity.IdentityTool;
import com.mqttsnet.thinglinks.ai.tool.platform.identity.PermissionHolderTool;
import com.mqttsnet.thinglinks.ai.tool.platform.identity.PermissionTool;
import com.mqttsnet.thinglinks.ai.tool.platform.log.LoginHistoryTool;
import com.mqttsnet.thinglinks.ai.tool.platform.log.OperationAuditTool;
import com.mqttsnet.thinglinks.ai.tool.platform.log.OperationLogTool;
import com.mqttsnet.thinglinks.ai.tool.platform.msg.NoticeTool;
import com.mqttsnet.thinglinks.ai.tool.platform.org.EmployeeListTool;
import com.mqttsnet.thinglinks.ai.tool.platform.org.OrgTreeTool;
import com.mqttsnet.thinglinks.ai.tool.platform.org.ProfileTool;
import com.mqttsnet.thinglinks.ai.tool.platform.tenant.ApplicationTool;
import com.mqttsnet.thinglinks.ai.tool.platform.tenant.TenantTool;
import com.mqttsnet.thinglinks.base.facade.BaseEmployeeFacade;
import com.mqttsnet.thinglinks.base.facade.BaseOperationLogFacade;
import com.mqttsnet.thinglinks.link.facade.DeviceMcpFacade;
import com.mqttsnet.thinglinks.link.facade.DeviceOpenInnerFacade;
import com.mqttsnet.thinglinks.link.facade.OtaOpenInnerFacade;
import com.mqttsnet.thinglinks.link.facade.ProductMcpFacade;
import com.mqttsnet.thinglinks.link.facade.ProductOpenInnerFacade;
import com.mqttsnet.thinglinks.msg.facade.MsgFacade;
import com.mqttsnet.thinglinks.oauth.facade.StpPermissionFacade;
import com.mqttsnet.thinglinks.rule.facade.RuleMcpFacade;
import com.mqttsnet.thinglinks.rule.facade.RuleOpenInnerFacade;
import com.mqttsnet.thinglinks.system.facade.DefApplicationFacade;
import com.mqttsnet.thinglinks.system.facade.DefLoginLogFacade;
import com.mqttsnet.thinglinks.system.facade.DefTenantFacade;
import com.mqttsnet.thinglinks.system.facade.DefUserFacade;
import com.mqttsnet.thinglinks.view.facade.ViewProjectMcpFacade;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

/**
 * 守住工具「能被模型选对」的几条约定。
 *
 * <p>这些都是静默失效型问题：漏掉只读声明或漏更新编排说明，编译通过、调用也正常，
 * 只是模型不知道该在什么时候用这个工具，或者客户端每次调用都弹确认框。
 *
 * <p><b>断言的对象是工具目录而不是某一个出口。</b>拆出
 * {@code thinglinks-ai-biz-mcp} 之前，这些用例挂在 MCP 装配类上，
 * 换个出口就照不到；现在它们守的是 {@link ToolCatalog}，
 * MCP 面与将来的控制台聊天台同时受益。
 *
 * @author mqttsnet
 * @date 2026-08-16
 */
class ToolCatalogTest {

    /**
     * 按能力域装出全部 {@link ToolGroup}。
     *
     * <p>拆分前这里是一次 37 个实参的调用，加一个工具就要在这里补一行 mock；
     * 现在只有加了新的一组时才动这个方法。
     */
    static List<ToolGroup> toolGroups() {
        return List.of(
                new PlatformIdentityToolGroup(
                        new IdentityTool(),
                        new PermissionTool(mock(StpPermissionFacade.class)),
                        new ProfileTool(mock(DefUserFacade.class), mock(BaseEmployeeFacade.class),
                                mock(DefTenantFacade.class)),
                        new AccountTool(mock(DefUserFacade.class)),
                        new TenantTool(mock(DefTenantFacade.class)),
                        new ApplicationTool(mock(DefApplicationFacade.class)),
                        new AccessAuditTool(mock(PermissionTool.class), mock(ProfileTool.class)),
                        new PermissionHolderTool(mock(StpPermissionFacade.class))),
                new PlatformOrgToolGroup(
                        new OrgTreeTool(mock(BaseEmployeeFacade.class)),
                        new EmployeeListTool(mock(BaseEmployeeFacade.class)),
                        new NoticeTool(mock(MsgFacade.class))),
                new PlatformAuditToolGroup(
                        new LoginHistoryTool(mock(DefLoginLogFacade.class)),
                        new OperationLogTool(mock(BaseOperationLogFacade.class)),
                        new OperationAuditTool(mock(BaseOperationLogFacade.class))),
                new IotDeviceToolGroup(
                        new ThingModelTool(mock(ProductMcpFacade.class)),
                        new CommandDefinitionTool(mock(ProductMcpFacade.class)),
                        new DeviceTool(mock(DeviceMcpFacade.class)),
                        new DeviceShadowTool(mock(DeviceMcpFacade.class)),
                        new DeviceListTool(mock(DeviceMcpFacade.class)),
                        new DeviceLocationTool(mock(DeviceMcpFacade.class)),
                        new DeviceGroupTool(mock(DeviceOpenInnerFacade.class)),
                        new ProductVersionDistributionTool(mock(ProductOpenInnerFacade.class)),
                        new DeviceCommandHistoryTool(mock(DeviceMcpFacade.class))),
                new IotMetricToolGroup(
                        new TimeseriesTool(mock(DeviceMcpFacade.class)),
                        new MetricStatsTool(mock(DeviceMcpFacade.class)),
                        new DeviceComparisonTool(mock(DeviceMcpFacade.class))),
                new IotRuleToolGroup(
                        new RuleListTool(mock(RuleMcpFacade.class)),
                        new RuleConditionTool(mock(RuleMcpFacade.class), mock(ProductMcpFacade.class)),
                        new AlarmRecordTool(mock(RuleMcpFacade.class)),
                        new RuleTriggerStatsTool(mock(RuleMcpFacade.class)),
                        new BridgeTraceTool(mock(RuleOpenInnerFacade.class))),
                new IotOtaToolGroup(
                        new OtaTaskTool(mock(OtaOpenInnerFacade.class)),
                        new OtaRecordTool(mock(OtaOpenInnerFacade.class)),
                        new OtaPackageTool(mock(OtaOpenInnerFacade.class))),
                new IotViewToolGroup(
                        new ViewProjectTool(mock(ViewProjectMcpFacade.class))));
    }

    private static ToolCatalog catalog() {
        return new ToolCatalog(toolGroups());
    }

    private static List<ToolDefinition> registeredTools() {
        return catalog().definitions();
    }

    @Test
    void 注册的工具不为空() {
        assertFalse(registeredTools().isEmpty(), "一个工具都没注册，出口连上来会看到空清单");
    }

    /**
     * 本服务是只读诊断入口，所有工具都该声明只读。
     * 漏标的后果是 MCP 客户端把它当有副作用的操作，每次调用都要人工确认。
     */
    @Test
    void 每个工具都声明只读() {
        for (ToolDefinition tool : registeredTools()) {
            assertTrue(tool.readOnly(),
                    () -> tool.name() + " 未声明只读，MCP 客户端会对它逐次要求人工确认");
        }
    }

    /**
     * 编排说明是模型的路由依据，新增工具时最容易忘记同步。
     */
    @Test
    void 每个工具都在编排说明里被提到() {
        for (ToolDefinition tool : registeredTools()) {
            assertTrue(ToolInstructions.INSTRUCTIONS.contains(tool.name()),
                    () -> tool.name() + " 没有出现在 ToolInstructions 中，模型多半想不到用它");
        }
    }

    /**
     * 反过来也要成立：说明里不能出现并不存在的工具，否则模型会去调一个不存在的名字。
     */
    @Test
    void 编排说明里不出现未注册的工具() {
        List<String> names = registeredTools().stream().map(ToolDefinition::name).toList();
        List<String> mentioned = ToolInstructions.INSTRUCTIONS.lines()
                .map(String::strip)
                .filter(line -> line.startsWith("- "))
                .map(line -> line.substring(2).split("\\s")[0])
                .toList();

        // 没解析出任何条目时下面的循环会空转，这条断言保证本用例不会无声地永远通过
        assertEquals(names.size(), mentioned.size(),
                () -> "从编排说明里解析出的工具条目与注册数量不符，解析结果=" + mentioned
                        + "；说明里的能力清单应逐行以「- 工具名 」开头");
        mentioned.forEach(name -> assertTrue(names.contains(name),
                () -> "编排说明提到了未注册的工具 " + name + "，模型会调用一个不存在的名字"));
    }

    /**
     * description 是写给模型的路由规则，不能只是把方法名翻译一遍。
     */
    @Test
    void 每个工具的描述都说明了使用时机() {
        for (ToolDefinition tool : registeredTools()) {
            String description = tool.description();
            assertNotNull(description, () -> tool.name() + " 没有 description");
            assertTrue(description.length() >= 30,
                    () -> tool.name() + " 的 description 过短，多半只复述了方法名：" + description);
        }
    }

    /**
     * 拆成多组之后新增的失败面：某一组没被注入进来，工具会静默少掉几个，
     * 而上面几条断言全都只看「已注册的那些」，一条都不会红。
     */
    @Test
    void 每个能力域都注册了工具() {
        for (ToolGroup group : toolGroups()) {
            assertFalse(group.definitions().isEmpty(),
                    () -> group.getClass().getSimpleName() + " 一个工具都没注册");
        }
    }

    /**
     * 工具名不能重复。分组之后同一个工具被两组各注册一次，编译与启动都不会报错，
     * 客户端只会看到一份，另一份静默失效——所以目录构造时就要炸。
     */
    @Test
    void 工具名重复时装配期就失败() {
        ToolDefinition duplicated = ToolDefinition.builder()
                .name("get_thing_model")
                .title("重名工具")
                .description("这是一个刻意与既有工具重名的定义，用于验证目录会在装配期发现它")
                .inputSchema(ToolDefinition.NO_ARGUMENTS_SCHEMA)
                .readOnly(true)
                .scope(McpScope.IOT_DEVICE)
                .invoke(arguments -> "x")
                .build();
        ToolGroup conflicting = () -> List.of(duplicated);

        List<ToolGroup> groups = new java.util.ArrayList<>(toolGroups());
        groups.add(conflicting);

        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> new ToolCatalog(groups),
                "重名没有在装配期炸掉，两组各注册一次时会有一份静默失效");
        assertTrue(error.getMessage().contains("get_thing_model"),
                () -> "报错里没有指出是哪个工具重名：" + error.getMessage());
    }

    /**
     * 模型有可能凭印象编一个工具名出来。那时该告诉它「没有这个工具」，
     * 而不是让整次对话以异常中断。
     */
    @Test
    void 调用不存在的工具返回错误结果而不是抛出() {
        ToolResult result = catalog().invoke("get_something_imaginary", Map.of());

        assertTrue(result.error(), "不存在的工具应判成错误结果");
        assertTrue(result.text().contains("get_something_imaginary"),
                () -> "没告诉模型是哪个名字不存在：" + result.text());
    }
}
