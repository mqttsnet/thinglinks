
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
import com.mqttsnet.thinglinks.ai.vo.result.CommandDefinitionResultVO;
import com.mqttsnet.thinglinks.ai.vo.result.DeviceCommandHistoryResultVO;
import com.mqttsnet.thinglinks.ai.vo.result.DeviceDetailResultVO;
import com.mqttsnet.thinglinks.ai.vo.result.DeviceGroupsResultVO;
import com.mqttsnet.thinglinks.ai.vo.result.DeviceListResultVO;
import com.mqttsnet.thinglinks.ai.vo.result.DeviceLocationsResultVO;
import com.mqttsnet.thinglinks.ai.vo.result.DeviceShadowResultVO;
import com.mqttsnet.thinglinks.ai.vo.result.ProductVersionDistributionResultVO;
import com.mqttsnet.thinglinks.ai.vo.result.ThingModelResultVO;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import static com.mqttsnet.thinglinks.ai.tool.catalog.ToolArguments.booleanArgument;
import static com.mqttsnet.thinglinks.ai.tool.catalog.ToolArguments.intArgument;
import static com.mqttsnet.thinglinks.ai.tool.catalog.ToolArguments.longArgument;
import static com.mqttsnet.thinglinks.ai.tool.catalog.ToolArguments.stringArgument;

/**
 * 设备、物模型与影子——这一组工具的注册。
 *
 * <p>组内包含:
 * <ul>
 *   <li>get_thing_model</li>
 *   <li>get_command_definition</li>
 *   <li>get_device</li>
 *   <li>get_device_shadow</li>
 *   <li>list_devices</li>
 *   <li>list_device_locations</li>
 *   <li>list_device_groups</li>
 *   <li>get_product_version_distribution</li>
 *   <li>get_device_command_history</li>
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
public class IotDeviceToolGroup implements ToolGroup {

    private final ThingModelTool thingModelTool;
    private final CommandDefinitionTool commandDefinitionTool;
    private final DeviceTool deviceTool;
    private final DeviceShadowTool deviceShadowTool;
    private final DeviceListTool deviceListTool;
    private final DeviceLocationTool deviceLocationTool;
    private final DeviceGroupTool deviceGroupTool;
    private final ProductVersionDistributionTool productVersionDistributionTool;
    private final DeviceCommandHistoryTool deviceCommandHistoryTool;

    @Override
    public List<ToolDefinition> definitions() {
        return List.of(thingModelTool(),
                commandDefinitionTool(),
                deviceTool(),
                deviceShadowTool(),
                deviceListTool(),
                deviceLocationTool(),
                deviceGroupTool(),
                productVersionDistributionTool(),
                deviceCommandHistoryTool());
    }

    private ToolDefinition thingModelTool() {
        return ToolDefinition.builder()
                .name("get_thing_model")
                .title("产品物模型")
                .description("""
                        查询产品的物模型：服务、属性与命令。属性带 datatype / unit / min / max / step /
                        enumlist / method，是判断「某个取值是否荒谬」「阈值量纲是否匹配」的唯一依据。
                        分析任何设备数值之前都应先取物模型，否则只能靠猜。
                        入参 productIdentification 可从 get_device 的返回里拿到。
                        truncated 为 true 时服务清单被截断，此时不能断定某个属性不存在。""")
                .inputSchema("""
                        {"type":"object","properties":{
                          "productIdentification":{"type":"string","description":"产品标识"}
                        },"required":["productIdentification"]}""")
                .outputSchema(ToolOutputSchema.of(ThingModelResultVO.class))
                .readOnly(true)
                .scope(McpScope.IOT_DEVICE)
                .invoke(arguments -> thingModelTool.getThingModel(stringArgument(arguments, "productIdentification")))
                .build();
    }

    /**
     * 描述里必须写明「本工具不下发命令」。拿到参数规格之后，模型很自然的下一步就是
     * "那我帮你下发"——而 MCP 面全部只读，没有下发能力。不点破的话，
     * 它会去找一个不存在的工具，或者更糟：向用户承诺已经下发了。
     */
    private ToolDefinition commandDefinitionTool() {
        return ToolDefinition.builder()
                .name("get_command_definition")
                .title("命令参数定义")
                .description("""
                        展开一条下发命令的完整参数规格：每个参数的编码、类型、取值范围、是否必填、单位。

                        <b>与其它两个命令类工具的分工</b>：
                        - get_thing_model —— 这个产品<b>有哪些</b>命令（只到命令名与说明）
                        - get_device_command_history —— <b>下发过</b>哪些命令、成功没有
                        - 本工具 —— 某一条命令<b>怎么填</b>

                        看到一条命令下发失败、要判断是不是参数填错时用这个。
                        单位（unit）尤其要看——量纲对不上是下发被拒或设备行为异常的常见原因。

                        <b>本工具不下发命令。</b>平台的 MCP 面全部只读，
                        拿到参数规格后请把下发动作交给用户在控制台执行，不要声称已经下发。

                        commandCode 从 get_thing_model 拿。命令编码在产品内通常唯一，
                        跨服务重名时会报错并列出候选服务，届时补上 serviceCode。

                        responses 为空<b>不代表设备不回复</b>，只是平台没在物模型里声明回复结构。""")
                .inputSchema("""
                        {"type":"object","properties":{
                          "productIdentification":{"type":"string","description":"产品标识"},
                          "commandCode":{"type":"string","description":"命令编码，从 get_thing_model 的 services[].commands[] 里拿"},
                          "serviceCode":{"type":"string","description":"服务编码。命令编码在产品内唯一时可省略；跨服务重名时必须给"}
                        },"required":["productIdentification","commandCode"]}""")
                .outputSchema(ToolOutputSchema.of(CommandDefinitionResultVO.class))
                .readOnly(true)
                .scope(McpScope.IOT_DEVICE)
                .invoke(arguments -> commandDefinitionTool.getCommandDefinition(
                                stringArgument(arguments, "productIdentification"),
                                stringArgument(arguments, "commandCode"),
                                stringArgument(arguments, "serviceCode")))
                .build();
    }

    private ToolDefinition deviceTool() {
        return ToolDefinition.builder()
                .name("get_device")
                .title("设备详情")
                .description("""
                        查询设备详情：所属产品与绑定版本、设备状态、连接状态、最后心跳时间、
                        软硬件与 SDK 版本、节点类型、所属网关与子设备标识。
                        诊断任何设备问题的第一步都是这个，也是把模糊指代收敛到确定设备的锚点。
                        拿到 productIdentification 后可继续调 get_thing_model 看属性定义。
                        不返回设备接入凭据（密码、密钥、证书），被问到时直接说明本工具不提供。""")
                .inputSchema("""
                        {"type":"object","properties":{
                          "deviceIdentification":{"type":"string","description":"设备标识"}
                        },"required":["deviceIdentification"]}""")
                .outputSchema(ToolOutputSchema.of(DeviceDetailResultVO.class))
                .readOnly(true)
                .scope(McpScope.IOT_DEVICE)
                .invoke(arguments -> deviceTool.getDevice(stringArgument(arguments, "deviceIdentification")))
                .build();
    }

    private ToolDefinition deviceShadowTool() {
        return ToolDefinition.builder()
                .name("get_device_shadow")
                .title("设备影子")
                .description("""
                        查询设备各属性的取值。每个属性同时带出 datatype / unit / min / max / enumlist，
                        因此判断「这个值是否合理」不必再调 get_thing_model。
                        不传时间就是最新值，「这台设备现在什么状态」用这个，比拉时序数据便宜得多。

                        传了 startTime / endTime 时会多返回 records：<b>该区间内的全部原始上报行</b>，
                        按时间升序，每行是一次完整上报（该服务所有属性 + ts + event_time）。
                        这是原始点不是聚合值，配合 properties 里的 unit / min / max，
                        足够你自己算统计、自己判越限、自己画图，不必再调别的工具。
                        画图和按时间对齐一律用行里的 ts（平台落库时间）；event_time 是设备自报的，
                        设备时钟不准或补传时会和 ts 差很远，别拿它当时间轴。
                        此时 propertyValue 仍是<b>区间内最后一次上报</b>的值，是快照不是过程——
                        要讲「怎么变的」请读 records，不要拿 propertyValue 去描述整段区间。

                        格式 yyyy-MM-dd HH:mm:ss，两者必须成对出现，且跨度不能超过 60 分钟。
                        用户要看更长的时间跨度时，自己按 60 分钟切成多段、逐段调用本工具再汇总，
                        不要放宽区间，也不要因为跨度超限就放弃回答。
                        recordsTruncated 为 true 表示原始行被条数上限截断，<b>截掉的是区间前段</b>
                        （留下的是最新的若干行），此时不能说区间开头没有数据；缩小时间窗或指定 serviceCode 可拿全。
                        propertyValue 为空表示该属性在这个时间点/区间没有值，不代表设备离线；
                        判断在线与否要看 get_device 返回的 connectStatus。
                        只想看某个服务时可传 serviceCode——带时间窗时尤其建议传，能把原始行预算留给你真正要看的服务。""")
                .inputSchema("""
                        {"type":"object","properties":{
                          "deviceIdentification":{"type":"string","description":"设备标识"},
                          "serviceCode":{"type":"string","description":"服务编码，只看某个服务时传，可省略"},
                          "startTime":{"type":"string","description":"起始时间，格式 yyyy-MM-dd HH:mm:ss。查当前值时省略；与 endTime 必须同时出现"},
                          "endTime":{"type":"string","description":"结束时间，格式 yyyy-MM-dd HH:mm:ss。与 startTime 间隔不得超过 60 分钟"}
                        },"required":["deviceIdentification"]}""")
                .outputSchema(ToolOutputSchema.of(DeviceShadowResultVO.class))
                .readOnly(true)
                .scope(McpScope.IOT_DEVICE)
                .invoke(arguments -> deviceShadowTool.getDeviceShadow(
                                stringArgument(arguments, "deviceIdentification"),
                                stringArgument(arguments, "serviceCode"),
                                stringArgument(arguments, "startTime"),
                                stringArgument(arguments, "endTime")))
                .build();
    }

    /**
     * 唯一一个不给设备标识就能拉数据的工具。描述里必须挡住两个误读：
     * 拿截断后的条数当设备总数、拿「没查到」当「设备不存在」。
     */
    private ToolDefinition deviceListTool() {
        return ToolDefinition.builder()
                .name("list_devices")
                .title("设备清单")
                .description("""
                        列出当前企业的设备，可按产品标识与连接状态筛选。
                        「我们有哪些设备」「哪些设备离线了」用这个。
                        它也是<b>从零开始找设备</b>的入口——其余设备类工具都需要 deviceIdentification，
                        这个工具负责把它找出来。

                        <b>不支持按设备名称筛选</b>，平台里设备名是加密存储的，没法作为查询条件。
                        用户说「xx 车间那批设备」这类范围时，先用 list_device_groups 找到分组，
                        再把 groupId 传进来——这是把「一批设备」变成可查询条件的正规途径。
                        只是想找某台设备时用 productIdentification 缩小范围后在返回的 deviceName 里自己认，
                        不要试图把名字当筛选条件传进来。

                        有条数上限。truncated 为 true 表示还有更多设备没返回，此时：
                        <b>不能回答「一共有多少台设备」</b>（返回的是一页不是总数），
                        也<b>不能断定某台设备不存在</b>（它可能只是没落在这一页）。
                        要缩小范围请用 productIdentification 或 groupId，而不是加大 limit 去翻。
                        分组成员过多时会直接报错并提示同时指定产品，那是为了避免悄悄只筛了一部分成员。

                        不返回任何设备接入凭据（密码、密钥、加密向量、签名密钥、证书序列号），
                        被问到时直接说明本工具不提供。
                        拿到 deviceIdentification 后可接 get_device 看详情、get_device_shadow 看当前值。""")
                .inputSchema("""
                        {"type":"object","properties":{
                          "productIdentification":{"type":"string","description":"产品标识，只看某个产品下的设备时传"},
                          "groupId":{"type":"integer","description":"设备分组ID，只看某个分组内的设备时传，可从 list_device_groups 取"},
                          "connectStatus":{"type":"integer","description":"连接状态编码。取值随租户字典配置，不带该参数先查一次，从返回的 connectStatus 与 connectStatusDesc 配对里读出实际取值再筛"},
                          "limit":{"type":"integer","minimum":1,"maximum":200,
                                   "description":"返回条数上限，缺省 20，超过 200 按 200 处理"}
                        },"required":[]}""")
                .outputSchema(ToolOutputSchema.of(DeviceListResultVO.class))
                .readOnly(true)
                .scope(McpScope.IOT_DEVICE)
                .invoke(arguments -> deviceListTool.listDevices(
                                stringArgument(arguments, "productIdentification"),
                                longArgument(arguments, "groupId"),
                                intArgument(arguments, "connectStatus"),
                                intArgument(arguments, "limit")))
                .build();
    }

    /**
     * 描述里最要紧的一句是「查不到位置 ≠ 设备有问题」。位置靠人工录入，
     * 大量设备本来就没有位置记录；模型把空结果读成「设备不存在」会把排查带偏。
     * withoutLocation 就是为这句话准备的证据字段。
     */
    private ToolDefinition deviceLocationTool() {
        return ToolDefinition.builder()
                .name("list_device_locations")
                .title("设备位置")
                .description("""
                        查设备的地理位置：经纬度、详细地址与所属行政区划。
                        「这台设备在哪」「某个市有哪些设备」用这个。

                        <b>查不到位置不代表设备有问题。</b>位置存在独立的表里、靠人工或导入录入，
                        设备正常在线却没录位置是常态。请求里给了、却没有位置记录的设备会原样放进
                        withoutLocation——回答时要说「这几台没有录入位置」，
                        不能说成「查不到这几台设备」。

                        <b>本工具不做地理计算。</b>「离某点最近的设备」「两台相距多远」需要距离运算，
                        平台没有这个能力，不要拿经纬度自己估算——算出来的数看不出对错。
                        要判断远近请把坐标交给用户。

                        deviceIdentifications 与行政区划编码至少给一个，不能不带条件查。
                        设备标识从 list_devices 拿。行政区划编码是平台的区划码，
                        用户说的是地名时，先用 list_device_locations 按设备查、从返回里读出对应编码，
                        不要自己猜编码。""")
                .inputSchema("""
                        {"type":"object","properties":{
                          "deviceIdentifications":{"type":"string","description":"设备标识，逗号分隔。与行政区划编码至少给一个"},
                          "provinceCode":{"type":"string","description":"省级行政区编码"},
                          "cityCode":{"type":"string","description":"地市级行政区编码"},
                          "regionCode":{"type":"string","description":"区县级行政区编码"},
                          "limit":{"type":"integer","minimum":1,"maximum":200,
                                   "description":"返回条数上限，缺省 20，超过 200 按 200 处理"}
                        },"required":[]}""")
                .outputSchema(ToolOutputSchema.of(DeviceLocationsResultVO.class))
                .readOnly(true)
                .scope(McpScope.IOT_DEVICE)
                .invoke(arguments -> deviceLocationTool.listDeviceLocations(
                                stringArgument(arguments, "deviceIdentifications"),
                                stringArgument(arguments, "provinceCode"),
                                stringArgument(arguments, "cityCode"),
                                stringArgument(arguments, "regionCode"),
                                intArgument(arguments, "limit")))
                .build();
    }

    /**
     * 设备名不可搜之后，分组是选中一批设备的主要手段，所以描述里要把
     * 「先查分组拿 groupId、再传给 list_devices」这条路径说清楚，否则模型不会想到绕这一步。
     */
    private ToolDefinition deviceGroupTool() {
        return ToolDefinition.builder()
                .name("list_device_groups")
                .title("设备分组清单")
                .description("""
                        列出设备分组：名称、类型、启用状态、父分组与组内设备数。
                        「有哪些分组」「xx 车间那批设备」「这个分组里有多少台」用这个。

                        <b>它主要的用途是「选中一批设备」。</b>设备名是加密存储的没法搜，
                        list_devices 只剩产品与连接状态两个太粗的维度。用户提到某个范围
                        （车间、区域、一批、某类设备）时，先用这个工具找到分组，
                        再把 groupId 传给 list_devices，就能拿到这批设备的清单与在线状态。

                        分组是有层级的：parentId 为空或 0 是顶层，其余指向父分组。
                        返回是<b>扁平清单</b>不是嵌套树，需要层级自己按 parentId 拼。

                        <b>不支持按分组名称筛选</b>：分组名和设备名一样是加密列，没法作为查询条件。
                        要找某个名字的分组，把清单拉回来在 groupName 里自己认。

                        deviceCount 为 0 是空分组，此时拿它去筛设备会得到空结果——
                        「这个分组没有设备」本身就是答案（比如升级范围选了它却一台都升不到），
                        不要当成查询失败。""")
                .inputSchema("""
                        {"type":"object","properties":{
                          "type":{"type":"integer","description":"分组类型编码，只看某类分组时传"},
                          "state":{"type":"boolean","description":"是否启用，只看启用或停用的分组时传"},
                          "limit":{"type":"integer","minimum":1,"maximum":200,
                                   "description":"返回条数上限，缺省 50，超过 200 按 200 处理"}
                        },"required":[]}""")
                .outputSchema(ToolOutputSchema.of(DeviceGroupsResultVO.class))
                .readOnly(true)
                .scope(McpScope.IOT_DEVICE)
                .invoke(arguments -> deviceGroupTool.listDeviceGroups(
                                intArgument(arguments, "type"),
                                booleanArgument(arguments, "state"),
                                intArgument(arguments, "limit")))
                .build();
    }

    /**
     * 描述里要把它和 OTA 的分工说清楚：OTA 报的是任务成功多少台，这里报的是设备实际停在哪个版本。
     * 两者不一致是常态（升级成功但版本没切、任务完成但设备没进范围），模型容易把它们当同一个数。
     */
    private ToolDefinition productVersionDistributionTool() {
        return ToolDefinition.builder()
                .name("get_product_version_distribution")
                .title("产品版本分布")
                .description("""
                        统计一个产品下的设备分别绑在哪些产品版本上，每个版本带设备数与发布状态。
                        「设备都在什么版本」「发布之后还有多少台没切过来」「有多少台还在旧版本」用这个。

                        与 OTA 工具的分工：<b>list_ota_upgrade_tasks 报的是升级任务里成功多少台，
                        这里报的是设备实际停在哪个版本</b>。两者不一致是常态——升级成功但版本没切、
                        或任务已完成但部分设备根本没进升级范围。回答「升级到位了吗」要看这里。

                        两个数不要混：
                        unboundDeviceCount 是<b>没绑任何版本</b>的设备，不是「绑在旧版本上」，
                        这类设备不受物模型版本约束，要处理的事情不同。
                        versionExists 为 false 表示设备绑在一个<b>已被清理掉的版本</b>上，
                        物模型来源已不存在，属于要单独指出的异常，不能当普通版本汇报。

                        versionNo 就是设备详情里的 boundProductVersionNo，平台里没有更短的别名。
                        <b>它和 OTA 升级包那种 1.0.0 形式的版本号不是一回事</b>：
                        后者是软固件版本，在 list_ota_packages 里。""")
                .inputSchema("""
                        {"type":"object","properties":{
                          "productIdentification":{"type":"string","description":"产品标识，可从 get_device 或 list_devices 的返回里取"}
                        },"required":["productIdentification"]}""")
                .outputSchema(ToolOutputSchema.of(ProductVersionDistributionResultVO.class))
                .readOnly(true)
                .scope(McpScope.IOT_DEVICE)
                .invoke(arguments -> productVersionDistributionTool.getVersionDistribution(
                                stringArgument(arguments, "productIdentification")))
                .build();
    }

    /**
     * 只读历史。描述里要写死「不能下发」——同一个 inner controller 里就有下发方法，
     * 模型看到「命令」两个字很容易顺势要求执行。
     */
    private ToolDefinition deviceCommandHistoryTool() {
        return ToolDefinition.builder()
                .name("get_device_command_history")
                .title("设备命令历史")
                .description("""
                        查询一台设备被下发过哪些命令：下发时间、命令类型、状态、报文与设备响应时刻。
                        「上次给它发的命令成功了吗」「这个配置是什么时候下下去的」「命令是不是没到设备」用这个。

                        诊断重点在两个时间的差：issuedTime 是平台发出的时刻，
                        respondedTime 是状态最后更新的时刻。<b>respondedTime 为空说明设备一直没回应</b>，
                        这比命令状态本身更能说明「设备到底收没收到」。
                        contentTruncated 为 true 时报文被截断，看到的不是全部。

                        <b>这是只读工具，本服务不能下发命令。</b>用户要求「重发一次」「帮我下发」时，
                        直接说明做不到，不要试图用别的工具绕过去。""")
                .inputSchema("""
                        {"type":"object","properties":{
                          "deviceIdentification":{"type":"string","description":"设备标识"},
                          "status":{"type":"integer","description":"命令状态编码，只看某种状态时传"},
                          "limit":{"type":"integer","minimum":1,"maximum":100,
                                   "description":"返回条数上限，缺省 20，超过 100 按 100 处理"}
                        },"required":["deviceIdentification"]}""")
                .outputSchema(ToolOutputSchema.of(DeviceCommandHistoryResultVO.class))
                .readOnly(true)
                .scope(McpScope.IOT_DEVICE)
                .invoke(arguments -> deviceCommandHistoryTool.getCommandHistory(
                                stringArgument(arguments, "deviceIdentification"),
                                intArgument(arguments, "status"),
                                intArgument(arguments, "limit")))
                .build();
    }
}
