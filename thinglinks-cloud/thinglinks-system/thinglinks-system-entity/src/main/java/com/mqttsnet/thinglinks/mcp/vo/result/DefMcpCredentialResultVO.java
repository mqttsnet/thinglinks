package com.mqttsnet.thinglinks.mcp.vo.result;

import com.mqttsnet.thinglinks.model.vo.AuditableResultVO;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;
import lombok.ToString;
import lombok.experimental.Accessors;

import java.io.Serial;
import java.time.LocalDateTime;

/**
 * <p>
 * 表单查询方法返回值VO
 * MCP接入凭证
 * </p>
 * 列表只给脱敏串；明文要单独调详情接口，避免一次列表就把所有凭证拉走。
 *
 * @author mqttsnet
 * @date 2026-08-15
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@ToString(callSuper = true)
@Accessors(chain = true)
@EqualsAndHashCode(callSuper = true)
@Builder
@Schema(title = "DefMcpCredentialResultVO", description = "MCP接入凭证")
public class DefMcpCredentialResultVO extends AuditableResultVO {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "主键")
    private Long id;
    @Schema(description = "凭证名称")
    private String name;
    /**
     * 脱敏凭证，由服务端算好下发，前端直接展示
     */
    @Schema(description = "脱敏凭证")
    private String keyMask;
    @Schema(description = "状态")
    private Boolean status;
    @Schema(description = "过期时间")
    private LocalDateTime expireTime;
    @Schema(description = "最后使用时间")
    private LocalDateTime lastUsedTime;
    @Schema(description = "最后使用IP")
    private String lastUsedIp;
    @Schema(description = "备注")
    private String remark;
    @Schema(description = "作用域码，逗号分隔；* 表示全部")
    private String scope;

}
