package com.mqttsnet.thinglinks.ai.vo.result;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.experimental.Accessors;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.List;

/**
 * <p>
 * 可视化大屏项目清单
 * </p>
 * 只给元信息，不含画布内容。画布 JSON 通常有 5 万~10 万字符，清单场景下毫无用处。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Accessors(chain = true)
@Schema(title = "ViewProjectsResultVO", description = "可视化大屏项目清单")
public class ViewProjectsResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "本次筛选的项目名称关键字")
    private String projectName;

    @Schema(description = "本次筛选的状态")
    private Integer status;

    @Schema(description = "本次返回的条数")
    private Integer total;

    @Schema(description = "符合筛选条件的总数。truncated 为 true 时，这个数才是「一共多少个」的答案")
    private Long matched;

    @Schema(description = "是否被条数上限截断；为 true 时不能回答「一共有多少个大屏」")
    private Boolean truncated;

    @Schema(description = "项目清单")
    private List<Project> projects;

    /**
     * 一个大屏项目
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @Accessors(chain = true)
    @Schema(title = "ViewProjectsResultVO.Project", description = "大屏项目")
    public static class Project implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        @Schema(description = "项目标识，查详情用这个")
        private String projectIdentification;

        @Schema(description = "项目名称")
        private String projectName;

        @Schema(description = "状态中文：已发布 / 未发布。未发布的大屏对外不可访问")
        private String statusDesc;

        @Schema(description = "备注")
        private String remark;

        @Schema(description = "创建时间")
        private LocalDateTime createdTime;

        @Schema(description = "最后修改时间")
        private LocalDateTime updatedTime;
    }
}
