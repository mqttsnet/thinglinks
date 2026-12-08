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
 * 当前用户最近的登录记录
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
@Schema(title = "MyLoginHistoryResultVO", description = "我的登录记录")
public class MyLoginHistoryResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "查询窗口起点，早于此时间的记录不在结果中；实际生效的窗口可能小于请求值")
    private LocalDateTime since;

    @Schema(description = "窗口内的真实登录次数，不受返回条数上限影响")
    private Long total;

    @Schema(description = "records 是否因条数上限被截断；为 true 时不可把 records 当作全量")
    private Boolean truncated;

    @Schema(description = "登录记录，按时间倒序")
    private List<Item> records;

    /**
     * 单条登录记录
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @Accessors(chain = true)
    @Schema(title = "MyLoginHistoryResultVO.Item", description = "登录记录")
    public static class Item implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        /**
         * 下游原样带上来，格式 {@code yyyy-MM-dd}，只有日期没有时分秒
         */
        @Schema(description = "登录日期，格式 yyyy-MM-dd")
        private String loginDate;

        /**
         * 记录落库时刻，这张表上唯一带时分秒的时间，倒序也按它排
         */
        @Schema(description = "记录创建时间")
        private LocalDateTime createdTime;

        @Schema(description = "登录来源IP")
        private String requestIp;

        @Schema(description = "归属地")
        private String location;

        @Schema(description = "浏览器")
        private String browser;

        @Schema(description = "浏览器版本")
        private String browserVersion;

        @Schema(description = "操作系统")
        private String operatingSystem;

        @Schema(description = "登录状态，已回显为中文名称")
        private String status;

        @Schema(description = "状态说明，如「登录成功」「切换租户」；登录失败时是失败原因")
        private String description;
    }
}
