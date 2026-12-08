package com.mqttsnet.thinglinks.common.properties;

import com.mqttsnet.basic.constant.Constants;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;

/**
 * <p>
 * MCP 接入配置
 * </p>
 * 客户端配置里的访问地址指向网关，不能由前端用当前页面域名推导——
 * 开发态前端与网关不同端口，生产态域名也可能变更，故统一由服务端按本配置下发。
 *
 * @author mqttsnet
 * @date 2026-08-15
 */
@Data
@ConfigurationProperties(prefix = McpProperties.PREFIX)
public class McpProperties {

    public static final String PREFIX = Constants.PROJECT_PREFIX + ".mcp";

    /**
     * 对外暴露的网关地址，客户端配置中的 MCP 端点以此为前缀
     */
    private String endpoint;

    /**
     * 允许携带 Origin 访问 MCP 端点的来源白名单。
     *
     * <p>协议规范要求服务端必须校验 Origin 以防 DNS 重绑定攻击：恶意网页可诱使浏览器
     * 向本机 MCP 端点发请求。命令行与桌面客户端不发 Origin 头，因此本清单只约束浏览器来源，
     * 留空即表示不接受任何浏览器直连。
     */
    private List<String> allowedOrigins = new ArrayList<>();

}
