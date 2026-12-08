package com.mqttsnet.thinglinks.mcp.vo.save;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;
import lombok.ToString;
import lombok.experimental.Accessors;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * <p>
 * 表单保存方法VO
 * MCP接入凭证
 * </p>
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
@Schema(title = "DefMcpCredentialSaveVO", description = "MCP接入凭证")
public class DefMcpCredentialSaveVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 凭证名称
     */
    @Schema(description = "凭证名称")
    @Size(max = 64, message = "凭证名称长度不能超过{max}")
    private String name;
    /**
     * 过期时间，为空表示长期有效
     */
    @Schema(description = "过期时间")
    private LocalDateTime expireTime;
    /**
     * 备注
     */
    @Schema(description = "作用域码，逗号分隔；* 或留空表示全部（含将来新增的能力域）")
    private String scope;
    @Schema(description = "备注")
    @Size(max = 255, message = "备注长度不能超过{max}")
    private String remark;

}
