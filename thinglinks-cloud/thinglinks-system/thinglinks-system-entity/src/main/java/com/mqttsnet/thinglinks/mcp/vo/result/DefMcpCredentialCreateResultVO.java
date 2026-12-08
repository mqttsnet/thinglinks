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
import java.time.LocalDateTime;

/**
 * <p>
 * 新建凭证返回值VO
 * MCP接入凭证
 * </p>
 * 明文凭证仅在本次返回中出现，服务端只保存哈希，之后无法再次获取。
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
@Schema(title = "DefMcpCredentialCreateResultVO", description = "MCP接入凭证新建结果")
public class DefMcpCredentialCreateResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "主键")
    private Long id;
    @Schema(description = "凭证名称")
    private String name;
    /**
     * 明文凭证，仅本次返回
     */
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
    @Schema(description = "过期时间")
    private LocalDateTime expireTime;

}
