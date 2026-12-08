package com.mqttsnet.thinglinks.device.vo.result.group;

import com.mqttsnet.basic.annotation.echo.Echo;
import com.mqttsnet.thinglinks.model.constant.EchoApi;
import com.mqttsnet.thinglinks.model.constant.EchoDictType;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.experimental.Accessors;

import java.io.Serial;
import java.io.Serializable;

/**
 * <p>
 * 设备分组 MCP 出参
 * </p>
 * 一个分组一行，扁平返回并带 {@code parentId}，由调用方按需还原层级。
 *
 * <p>不返回嵌套的 children：分组树套进 JSON 后模型很难稳定读取，而 parentId 足够它自己拼。
 *
 * <p><b>没有按分组名筛选的能力</b>：{@code group_name} 与 {@code device_name} 一样是加密列，
 * 库里存密文，传明文匹配不到任何行。分组名只在返回值里读，不能当查询条件。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Accessors(chain = true)
@Schema(title = "DeviceGroupMcpResultVO", description = "设备分组 MCP 出参")
public class DeviceGroupMcpResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "分组ID，可作为 list_devices 的 groupId 入参筛这组设备")
    private Long groupId;

    @Schema(description = "分组名称")
    private String groupName;

    @Schema(description = "父分组ID；为空或 0 表示顶层分组")
    private Long parentId;

    @Schema(description = "分组类型编码")
    private Integer type;

    @Echo(api = EchoApi.DICTIONARY_ITEM_FEIGN_CLASS, dictType = EchoDictType.Link.LINK_DEVICE_GROUP_TYPE)
    @Schema(description = "分组类型，已回显为中文名称")
    private String typeDesc;

    @Schema(description = "是否启用")
    private Boolean state;

    /**
     * 组内设备数。由调用方一次性批量统计后回填，没有成员的分组给 0 而不是 null——
     * 「空分组」是有意义的结论（比如升级范围选了它却一台都升不到）
     */
    @Schema(description = "组内设备数；0 表示空分组")
    private Long deviceCount;

    @Schema(description = "分组描述")
    private String description;
}
