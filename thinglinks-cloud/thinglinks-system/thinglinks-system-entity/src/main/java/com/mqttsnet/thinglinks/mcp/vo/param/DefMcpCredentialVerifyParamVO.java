package com.mqttsnet.thinglinks.mcp.vo.param;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotEmpty;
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
 * 凭证校验入参VO
 * MCP接入凭证
 * </p>
 * 明文凭证走请求体传输，不放在查询参数中，避免进入访问日志。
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
@Schema(title = "DefMcpCredentialVerifyParamVO", description = "MCP接入凭证校验入参")
public class DefMcpCredentialVerifyParamVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 明文凭证
     */
    @Schema(description = "明文凭证")
    @NotEmpty(message = "请填写凭证")
    private String credential;
    /**
     * 调用方来源IP，用于记录使用痕迹
     */
    @Schema(description = "来源IP")
    private String ip;

}
