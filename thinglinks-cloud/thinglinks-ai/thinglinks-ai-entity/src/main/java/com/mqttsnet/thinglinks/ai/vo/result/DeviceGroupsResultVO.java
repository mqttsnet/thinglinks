package com.mqttsnet.thinglinks.ai.vo.result;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.experimental.Accessors;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;

/**
 * <p>
 * 设备分组清单
 * </p>
 * 扁平返回并带 {@code parentId}，需要层级时由使用方自己拼。
 *
 * <p>这个工具的实际作用是<b>选中一批设备</b>：设备名是加密列不可搜，产品和连接状态又太粗，
 * 分组是把「xx 车间那批设备」变成可查询条件的唯一途径。拿到 groupId 后接
 * {@code list_devices} 的 groupId 入参。
 *
 * <p>分组名同样是加密列，<b>只能读不能筛</b>。要找某个名字的分组，把清单拉回来自己认。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Accessors(chain = true)
@Schema(title = "DeviceGroupsResultVO", description = "设备分组清单")
public class DeviceGroupsResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "本次筛选的分组类型，未按类型筛时为空")
    private Integer type;

    @Schema(description = "本次筛选的启用状态，未按状态筛时为空")
    private Boolean state;

    @Schema(description = "返回的分组数")
    private Integer total;

    @Schema(description = "是否还有更多分组未返回；为 true 时不能据此回答分组总数")
    private Boolean truncated;

    @Schema(description = "分组清单")
    private List<Group> groups;

    /**
     * 一个分组
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @Accessors(chain = true)
    @Schema(title = "DeviceGroupsResultVO.Group", description = "设备分组")
    public static class Group implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        @Schema(description = "分组ID，作为 list_devices 的 groupId 入参可筛出这组设备")
        private Long groupId;

        @Schema(description = "分组名称")
        private String groupName;

        @Schema(description = "父分组ID；为空或 0 表示顶层分组")
        private Long parentId;

        @Schema(description = "分组类型名称")
        private String typeDesc;

        @Schema(description = "是否启用")
        private Boolean state;

        @Schema(description = "组内设备数；0 表示空分组，此时按这个分组筛设备会得到空结果")
        private Long deviceCount;

        @Schema(description = "分组描述")
        private String description;
    }
}
