package com.mqttsnet.thinglinks.mcp.vo.query;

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
 * 表单查询条件VO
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
@Schema(title = "DefMcpCredentialPageQuery", description = "MCP接入凭证")
public class DefMcpCredentialPageQuery implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "主键")
    private Long id;
    @Schema(description = "凭证名称")
    private String name;
    @Schema(description = "状态")
    private Boolean status;

}
