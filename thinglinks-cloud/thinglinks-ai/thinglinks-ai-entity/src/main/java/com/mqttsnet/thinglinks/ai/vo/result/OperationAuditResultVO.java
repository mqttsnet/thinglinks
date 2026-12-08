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
 * 操作审计
 * </p>
 * 企业范围内谁在什么时候动过什么，回答「这个配置是谁改的」。
 *
 * <p>与 {@code get_my_recent_operations} 的区别只在范围：那条是「我改过什么」，
 * 这条是「谁改过什么」，所以每条记录上的操作人才是答案本身。
 *
 * <p><b>只有操作元信息，没有请求参数与返回值。</b>能回答「谁在什么时候调了哪个接口」，
 * <b>答不了「他把值改成了多少」</b>——完整报文可能带口令、令牌与他人数据，整条链路都不取。
 * 用户追问改成什么值时要说明这一点，不要从描述文字里猜。
 *
 * <p><b>范围是整个企业，不是调用者所在的部门</b>：平台按组织的数据权限靠
 * {@code DataScopeInnerInterceptor} 按前端页面路径查配置，而 MCP 请求的 path 是
 * {@code /ai/mcp}、applicationId 为空，查不到配置就不拼 where 条件。
 * 租户隔离仍然成立（由数据源切换保证），组织级过滤则没有发生。
 *
 * @author mqttsnet
 * @date 2026-08-18
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Accessors(chain = true)
@Schema(title = "OperationAuditResultVO", description = "操作审计")
public class OperationAuditResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "统计起点；早于这个时间的记录不在本次结果内")
    private LocalDateTime since;

    @Schema(description = "本次筛选的操作人关键字，未按人筛时为空")
    private String operator;

    /**
     * 关键字匹配到的人名。<b>{@code operatorMatched} 为 false 时这里是空的，
     * 说明「没有人叫这个名字」</b>，而不是「这个人没做过任何操作」——两者都是 0 条记录，
     * 但一个该反问名字是不是记错了，另一个该直接回答「他没动过」
     */
    @Schema(description = "本次结果涉及的操作人姓名；按人筛时即关键字匹配到的那几个人")
    private List<String> matchedOperators;

    @Schema(description = "按人筛时是否匹配到人；为 false 表示查无此人，而不是这个人没动过")
    private Boolean operatorMatched;

    @Schema(description = "本次筛选的操作描述关键字，未按描述筛时为空")
    private String description;

    @Schema(description = "本次筛选的日志类型，未按类型筛时为空")
    private String type;

    @Schema(description = "符合条件的记录总数")
    private Long total;

    @Schema(description = "是否被条数上限截断；为 true 时统计次数要用 total 而不是数 records")
    private Boolean truncated;

    @Schema(description = "操作记录，按时间倒序")
    private List<Record> records;

    /**
     * 一条操作记录
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @Accessors(chain = true)
    @Schema(title = "OperationAuditResultVO.Record", description = "操作记录")
    public static class Record implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        /**
         * 由日志上的 createdBy 翻译而来。员工主数据里查不到这个人时为空，
         * 此时说明操作人已经不在员工表里了，<b>不要当成「没人操作」</b>
         */
        @Schema(description = "操作人姓名。这是「谁改的」的答案；员工主数据里查不到时为空")
        private String userName;

        @Schema(description = "操作描述")
        private String description;

        @Schema(description = "日志类型：OPT 正常 / EX 异常。EX 表示这次操作抛了异常")
        private String type;

        @Schema(description = "请求地址")
        private String requestUri;

        @Schema(description = "请求方法")
        private String httpMethod;

        @Schema(description = "操作时间")
        private LocalDateTime startTime;

        @Schema(description = "耗时(毫秒)")
        private Long consumingTime;

        @Schema(description = "操作来源IP")
        private String requestIp;
    }
}
