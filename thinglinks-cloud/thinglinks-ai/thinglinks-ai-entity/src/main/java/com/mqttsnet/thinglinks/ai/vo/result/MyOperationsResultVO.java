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
 * 当前用户最近的操作记录
 * </p>
 * {@code since} / {@code total} / {@code truncated} 缺一不可：
 * 模型只拿到 {@code records} 会当成全量。字段一律原样透传下游。
 *
 * @author mqttsnet
 * @date 2026-08-16
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Accessors(chain = true)
@Schema(title = "MyOperationsResultVO", description = "我的操作记录")
public class MyOperationsResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "查询窗口起点，早于此时间的记录不在结果中；实际生效的窗口可能小于请求值")
    private LocalDateTime since;

    @Schema(description = "窗口内的真实操作次数，不受返回条数上限影响")
    private Long total;

    @Schema(description = "records 是否因条数上限被截断；为 true 时不可把 records 当作全量")
    private Boolean truncated;

    @Schema(description = "操作记录，按时间倒序")
    private List<Item> records;

    /**
     * 单条操作记录
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @Accessors(chain = true)
    @Schema(title = "MyOperationsResultVO.Item", description = "操作记录")
    public static class Item implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        @Schema(description = "操作开始时间")
        private LocalDateTime startTime;

        @Schema(description = "日志类型，已回显为中文名称")
        private String type;

        @Schema(description = "操作描述")
        private String description;

        @Schema(description = "请求地址")
        private String requestUri;

        @Schema(description = "请求类型，已回显为中文名称")
        private String httpMethod;

        @Schema(description = "耗时(毫秒)")
        private Long consumingTime;

        @Schema(description = "操作IP")
        private String requestIp;
    }
}
