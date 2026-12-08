package com.mqttsnet.thinglinks.base.vo.result.system;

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
 * 一段时间窗内的操作记录
 * </p>
 * {@code total} 是窗口内真实条数，{@code records} 是截断后的清单：只给清单会被当成全量。
 *
 * @author mqttsnet
 * @date 2026-08-16
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Accessors(chain = true)
@Schema(title = "BaseOperationLogHistoryMcpResultVO", description = "操作记录清单")
public class BaseOperationLogHistoryMcpResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "查询窗口起点，早于此时间的记录不在本次结果中")
    private LocalDateTime since;

    @Schema(description = "窗口内的真实总条数，不受返回条数上限影响")
    private Long total;

    @Schema(description = "是否因条数上限被截断")
    private Boolean truncated;

    @Schema(description = "操作记录，按时间倒序")
    private List<BaseOperationLogMcpResultVO> records;
}
