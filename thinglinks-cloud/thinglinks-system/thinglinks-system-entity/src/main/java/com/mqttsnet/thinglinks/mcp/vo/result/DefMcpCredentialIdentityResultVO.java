package com.mqttsnet.thinglinks.mcp.vo.result;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;
import lombok.ToString;
import lombok.experimental.Accessors;

import java.io.Serial;
import java.io.Serializable;

/**
 * <p>
 * 凭证校验通过后返回的身份快照
 * MCP接入凭证
 * </p>
 * 对应 TokenContextFilter 从 Sa-Token 会话中取出并写入下游的那组身份值。
 * MCP 请求没有会话，网关据此还原上下文。
 *
 * @author mqttsnet
 * @date 2026-08-15
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@ToString(callSuper = true)
@Accessors(chain = true)
@EqualsAndHashCode
@Builder
@Schema(title = "DefMcpCredentialIdentityResultVO", description = "MCP接入凭证身份快照")
public class DefMcpCredentialIdentityResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "凭证ID")
    private Long credentialId;
    @Schema(description = "用户ID")
    private Long userId;
    @Schema(description = "签发身份快照时的账号会话版本")
    private String accountVersion;
    @Schema(description = "租户ID")
    private Long tenantId;
    @Schema(description = "员工ID")
    private Long employeeId;
    @Schema(description = "员工关系的会话版本")
    private String employeeVersion;
    @Schema(description = "组织ID")
    private Long companyId;
    @Schema(description = "顶级组织ID")
    private Long topCompanyId;
    @Schema(description = "部门ID")
    private Long deptId;
    @Schema(description = "作用域码，逗号分隔；* 表示全部")
    private String scope;

    // 员工、组织、部门不存在凭证里，由校验方按 userId + tenantId 现查后填充，
    // 与登录时 AbstractTokenGranter.findOrg 的取值口径保持一致

}
