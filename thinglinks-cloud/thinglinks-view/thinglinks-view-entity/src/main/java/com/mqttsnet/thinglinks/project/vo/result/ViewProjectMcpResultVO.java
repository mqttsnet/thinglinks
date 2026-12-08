package com.mqttsnet.thinglinks.project.vo.result;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.experimental.Accessors;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * <p>
 * 可视化大屏项目（清单项）
 * </p>
 * 白名单裁剪：<b>不含 {@code content}</b>。那是组态画布的 JSON，单个项目通常有 5 万~10 万字符，
 * 一个项目就能顶爆调用方的上下文，且清单场景下没有任何用处。
 * 需要画布信息时走详情接口，那里给的是解析后的结构摘要而不是原文。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Accessors(chain = true)
@Schema(title = "ViewProjectMcpResultVO", description = "可视化大屏项目")
public class ViewProjectMcpResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "项目标识，查详情用这个")
    private String projectIdentification;

    @Schema(description = "项目名称")
    private String projectName;

    @Schema(description = "状态编码：1-已发布，-1-未发布")
    private Integer status;

    @Schema(description = "状态中文，未发布的大屏对外不可访问")
    private String statusDesc;

    @Schema(description = "备注")
    private String remark;

    @Schema(description = "创建时间")
    private LocalDateTime createdTime;

    @Schema(description = "最后修改时间")
    private LocalDateTime updatedTime;

    /**
     * 符合筛选条件的<b>总数</b>，与分页 count 同源，每一行都带同一个值。
     *
     * <p>放在行上是为了不改动 {@code R<List<...>>} 的返回形状。调用方读第一行即可，
     * 有了它就能回答「一共多少个」，而不是只能说「返回了 20 个，也许还有更多」。
     */
    @Schema(description = "符合条件的总数（每行相同）；用于回答「一共多少个」")
    private Long total;
}
