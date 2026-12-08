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
 * 操作审计 MCP 出参
 * </p>
 * 企业范围内的操作记录，回答「这个配置是谁改的」。
 *
 * <p>与 {@code get_my_recent_operations} 的区别只在范围：那条限定在本人名下，
 * 这条是<b>调用者数据范围内的全部人</b>，所以每条记录上的操作人才是答案本身。
 *
 * <p>操作人取自 {@code created_by} 而不是 {@code user_name}：后者建表时就有，
 * 但平台从来没往里写过值，直接透出来会是一片空白。
 *
 * <p><b>只有操作元信息，没有请求参数与返回值。</b>
 * {@code base_operation_log_ext} 里的 params / result / exDetail 装的是完整报文，
 * 可能带口令、令牌与他人数据，整条链路都不取。
 * 所以这个工具能回答「谁在什么时候动了什么接口」，答不了「他把值改成了多少」。
 *
 * @author mqttsnet
 * @date 2026-08-18
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Accessors(chain = true)
@Schema(title = "BaseOperationLogAuditMcpResultVO", description = "操作审计 MCP 出参")
public class BaseOperationLogAuditMcpResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "统计起点；早于这个时间的记录不在本次结果内")
    private LocalDateTime since;

    @Schema(description = "本次筛选的操作人关键字，未按人筛时为空")
    private String operator;

    /**
     * 关键字匹配到的人名。<b>空列表 + operatorMatched=false 表示「没有人叫这个名字」</b>，
     * 与「这个人没做过任何操作」是两回事——两者都是 0 条记录，结论却相反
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

    /**
     * 为 true 时 records 只是一页。<b>此时不能据此统计「某人改了多少次」</b>——
     * total 才是真实条数
     */
    @Schema(description = "是否被条数上限截断；为 true 时统计次数要用 total 而不是数 records")
    private Boolean truncated;

    @Schema(description = "操作记录，按时间倒序")
    private List<BaseOperationLogMcpResultVO> records;
}
