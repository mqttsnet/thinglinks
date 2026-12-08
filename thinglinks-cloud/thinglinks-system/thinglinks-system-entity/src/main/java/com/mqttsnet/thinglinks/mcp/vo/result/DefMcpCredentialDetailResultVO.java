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
 * 详情返回值VO
 * MCP接入凭证
 * </p>
 * 明文凭证只在本接口下发，列表接口不返回。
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
@Schema(title = "DefMcpCredentialDetailResultVO", description = "MCP接入凭证详情")
public class DefMcpCredentialDetailResultVO extends AuditableResultVO {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "主键")
    private Long id;
    @Schema(description = "凭证名称")
    private String name;
    @Schema(description = "明文凭证")
    private String credential;
    /**
     * 配置文件形态，外层带 mcpServers 容器，可整段粘进 claude_desktop_config.json。
     * 由服务端拼好，前端不做拼装
     */
    @Schema(description = "客户端配置(配置文件形态)")
    private String clientConfig;

    /**
     * 单条目形态，只有服务器本身，供一次只接受一个服务器的接入工具使用
     */
    @Schema(description = "客户端配置(单条目形态)")
    private String serverEntryConfig;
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
