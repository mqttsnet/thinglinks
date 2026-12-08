package com.mqttsnet.thinglinks.mcp.vo.update;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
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

/**
 * <p>
 * 表单修改方法VO
 * MCP接入凭证
 * </p>
 * 只允许改名称。有效期与凭证本身在签发时确定，改动等同于重新签发；
 * 启停用走单独的接口，避免与改名混在一个入口里。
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
@Schema(title = "DefMcpCredentialUpdateVO", description = "MCP接入凭证")
public class DefMcpCredentialUpdateVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 主键
     */
    @Schema(description = "主键")
    @NotNull(message = "请填写主键")
    private Long id;
    /**
     * 凭证名称
     */
    @Schema(description = "凭证名称")
    @NotEmpty(message = "请填写凭证名称")
    @Size(max = 64, message = "凭证名称长度不能超过{max}")
    private String name;
    @Schema(description = "作用域码，逗号分隔；* 或留空表示全部（含将来新增的能力域）")
    private String scope;

}
