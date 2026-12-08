package com.mqttsnet.thinglinks.mcp.vo.result;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * 一个可勾选的作用域。
 *
 * @author mqttsnet
 * @date 2026-08-22
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(title = "McpScopeOptionResultVO", description = "MCP凭证可选作用域")
public class McpScopeOptionResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "作用域码")
    private String code;

    @Schema(description = "展示名")
    private String label;
}
