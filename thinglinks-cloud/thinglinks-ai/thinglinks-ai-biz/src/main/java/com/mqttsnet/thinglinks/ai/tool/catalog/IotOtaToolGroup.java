
package com.mqttsnet.thinglinks.ai.tool.catalog;

import com.mqttsnet.thinglinks.common.constant.McpScope;
import com.mqttsnet.thinglinks.ai.tool.iot.ota.OtaPackageTool;
import com.mqttsnet.thinglinks.ai.tool.iot.ota.OtaRecordTool;
import com.mqttsnet.thinglinks.ai.tool.iot.ota.OtaTaskTool;
import com.mqttsnet.thinglinks.ai.vo.result.OtaPackagesResultVO;
import com.mqttsnet.thinglinks.ai.vo.result.OtaRecordsResultVO;
import com.mqttsnet.thinglinks.ai.vo.result.OtaTasksResultVO;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import static com.mqttsnet.thinglinks.ai.tool.catalog.ToolArguments.intArgument;
import static com.mqttsnet.thinglinks.ai.tool.catalog.ToolArguments.longArgument;
import static com.mqttsnet.thinglinks.ai.tool.catalog.ToolArguments.stringArgument;

/**
 * OTA 升级任务与升级包——这一组工具的注册。
 *
 * <p>组内包含:
 * <ul>
 *   <li>list_ota_upgrade_tasks</li>
 *   <li>get_ota_upgrade_records</li>
 *   <li>list_ota_packages</li>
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
public class IotOtaToolGroup implements ToolGroup {

    private final OtaTaskTool otaTaskTool;
    private final OtaRecordTool otaRecordTool;
    private final OtaPackageTool otaPackageTool;

    @Override
    public List<ToolDefinition> definitions() {
        return List.of(otaTaskTool(),
                otaRecordTool(),
                otaPackageTool());
    }

    /**
     * 描述里要挡住两个误读：把成功率算成 成功/(成功+失败)（漏掉还在升的），
     * 以及把上一条工具「平台没有失败态」的结论套到 OTA 上——OTA 是有失败态的。
     */
    private ToolDefinition otaTaskTool() {
        return ToolDefinition.builder()
                .name("list_ota_upgrade_tasks")
                .title("OTA升级任务清单")
                .description("""
                        列出 OTA 升级任务：任务名称、状态、目标版本，以及每个任务下设备的
                        待升级 / 升级中 / 升级成功 / 升级失败 台数。
                        「现在有几个升级任务」「那个升级任务成了吗」「多少台设备升级成功了」
                        「升级任务卡住了没有」用这个，一次就能答完。

                        <b>OTA 有真正的失败态</b>：任务状态里有「失败」，deviceFailureCount 就是
                        升级失败的台数。这一点与 get_rule_trigger_stats 相反（那边没有失败态），
                        不要把那边的结论套过来。

                        算成功率要用 deviceSuccessCount / deviceTotalCount。
                        <b>不要用 成功/(成功+失败)</b>——还在 待升级/升级中 的设备既没成功也没失败，
                        把它们排除掉会把成功率算高。
                        deviceTotalCount 为 null 表示计数没查到，不是 0 台，此时不要报计数。

                        sourceVersions 是允许升级的来源版本清单：设备当前版本不在里面就不会进入
                        升级范围。「为什么这台没被升级」经常就是这个原因，而不是升级失败。
                        拿到 taskId 后接 get_ota_upgrade_records 看是哪几台、为什么失败。""")
                .inputSchema("""
                        {"type":"object","properties":{
                          "productIdentification":{"type":"string","description":"产品标识，只看某个产品的升级任务时传"},
                          "taskStatus":{"type":"integer","description":"任务状态编码，只看某种状态时传"},
                          "limit":{"type":"integer","minimum":1,"maximum":100,
                                   "description":"返回条数上限，缺省 20，超过 100 按 100 处理"}
                        },"required":[]}""")
                .outputSchema(ToolOutputSchema.of(OtaTasksResultVO.class))
                .readOnly(true)
                .scope(McpScope.IOT_OTA)
                .invoke(arguments -> otaTaskTool.listUpgradeTasks(
                                stringArgument(arguments, "productIdentification"),
                                intArgument(arguments, "taskStatus"),
                                intArgument(arguments, "limit")))
                .build();
    }

    /**
     * 描述里要把「指令没送到」和「设备升级失败」分开——两者都表现为没升成功，
     * 但一个是设备离线该去查在线状态，一个是设备自己的问题该看错误码。
     */
    private ToolDefinition otaRecordTool() {
        return ToolDefinition.builder()
                .name("get_ota_upgrade_records")
                .title("OTA逐设备升级记录")
                .description("""
                        查一台台设备的升级结果：升级前后版本、进度、指令下发状态、设备回报的错误码与原因。
                        「哪几台升级失败了」「这台为什么没升上去」「这台设备升过几次」用这个。
                        taskId 与 deviceIdentification <b>至少要给一个</b>：
                        只给 taskId 是「这个任务里各设备升得怎么样」，
                        只给 deviceIdentification 是「这台设备被升过几次」，
                        两个都给是「这台设备在这个任务里的那一条」。
                        只想看失败的设备就传 upgradeStatus。

                        诊断「为什么没升上去」要看三个字段的组合，它们指向不同的处理方向：
                        commandSendStatusDesc——升级指令有没有送到设备。<b>没送到多半是设备离线</b>，
                        这是平台侧没送达，不是设备升级失败，接 get_device 看 connectStatus 确认。
                        progress——送到了，设备走到百分之几。长期停在同一个值是卡在下载或刷写。
                        errorCode / errorMessage——设备自己回报的失败原因，为空表示设备没回报过失败。
                        只说一句「失败了」是不够的，用户要的是下一步做什么。

                        appConfirmationStatusDesc 是 APP 确认状态：需要用户在 APP 上确认的任务，
                        没确认就不会开始升级，这也是「一直没动静」的常见原因。

                        truncated 为 true 时不能据此统计台数，要总数用 list_ota_upgrade_tasks 的设备计数。
                        <b>只读</b>：本服务不能发起升级、不能重试，用户要求时直接说明做不到。""")
                .inputSchema("""
                        {"type":"object","properties":{
                          "taskId":{"type":"integer","description":"升级任务ID，原样使用 list_ota_upgrade_tasks 返回的值，与 deviceIdentification 至少给一个"},
                          "deviceIdentification":{"type":"string","description":"设备标识，与 taskId 至少给一个"},
                          "upgradeStatus":{"type":"integer","description":"升级状态编码，只看某种状态（例如只看失败的）时传"},
                          "limit":{"type":"integer","minimum":1,"maximum":200,
                                   "description":"返回条数上限，缺省 20，超过 200 按 200 处理"}
                        },"required":[]}""")
                .outputSchema(ToolOutputSchema.of(OtaRecordsResultVO.class))
                .readOnly(true)
                .scope(McpScope.IOT_OTA)
                .invoke(arguments -> otaRecordTool.listUpgradeRecords(
                                longArgument(arguments, "taskId"),
                                stringArgument(arguments, "deviceIdentification"),
                                intArgument(arguments, "upgradeStatus"),
                                intArgument(arguments, "limit")))
                .build();
    }

    private ToolDefinition otaPackageTool() {
        return ToolDefinition.builder()
                .name("list_ota_packages")
                .title("OTA升级包清单")
                .description("""
                        列出已上传的 OTA 升级包：版本号、软件包还是固件包、所属产品、启用状态。
                        「这个产品能升到哪些版本」「有哪些固件包」「最新版本是多少」用这个。

                        回答「能升到哪个版本」<b>必须连 statusDesc 一起看</b>：
                        非启用状态的包即便版本号更高也升不上去，只报版本号会给出做不到的建议。
                        packageTypeDesc 区分软件包与固件包，两者是不同的升级通道，别混着报。

                        不返回升级包的下载地址——那是内部存储位置，本工具不提供。
                        <b>只读</b>：本服务不能上传升级包、不能创建升级任务。""")
                .inputSchema("""
                        {"type":"object","properties":{
                          "productIdentification":{"type":"string","description":"产品标识，只看某个产品的升级包时传"},
                          "packageType":{"type":"integer","description":"升级包类型编码，区分软件包与固件包"},
                          "limit":{"type":"integer","minimum":1,"maximum":100,
                                   "description":"返回条数上限，缺省 20，超过 100 按 100 处理"}
                        },"required":[]}""")
                .outputSchema(ToolOutputSchema.of(OtaPackagesResultVO.class))
                .readOnly(true)
                .scope(McpScope.IOT_OTA)
                .invoke(arguments -> otaPackageTool.listUpgradePackages(
                                stringArgument(arguments, "productIdentification"),
                                intArgument(arguments, "packageType"),
                                intArgument(arguments, "limit")))
                .build();
    }
}
