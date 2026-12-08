package com.mqttsnet.thinglinks.common.constant;

/**
 * <p>
 * MCP 接入常量
 * </p>
 * 凭证前缀同时被凭证生成侧和网关识别侧使用：网关按该前缀把
 * Authorization 头分流到 MCP 凭证校验，与前端使用的 Base64(clientId:clientSecret) 区分。
 * 前缀带 mcp 而非仅产品缩写，是为了让网关只受理 MCP 凭证，
 * 后续若出现其它类型的凭证，不会被这条链路误当成 MCP 凭证处理。
 *
 * @author mqttsnet
 * @date 2026-08-15
 */
public interface McpConstant {

    /**
     * 凭证前缀
     */
    String CREDENTIAL_PREFIX = "tl_mcp_";

    /**
     * 凭证随机部分长度
     */
    int CREDENTIAL_RANDOM_LENGTH = 32;

    /**
     * 脱敏串保留的尾部位数。
     * 保留尾部而非头部，是为了让用户能把客户端里配置的凭证与平台记录对上——
     * 所有凭证的头部都相同，对不出来。
     */
    int CREDENTIAL_TAIL_LENGTH = 4;

    /**
     * 脱敏串的省略占位
     */
    String CREDENTIAL_MASK = "...";

    /**
     * MCP 端点路径
     */
    String MCP_PATH = "/ai/mcp";

    /**
     * MCP 请求的 ClientId，用于在操作日志中标明来源
     */
    String CLIENT_ID = "mcp";
    /**
     * 网关把凭证的作用域写进这个头，ai 服务据此判定工具可不可调。
     *
     * <p><b>它必须和身份头一样在转发前先清空</b>：不清的话客户端自己塞一个全域的值就绕过了，
     * 而且不会有任何报错——作用域会退化成一个建议。
     */
    String SCOPE_HEADER = "McpScope";

    /**
     * 客户端配置中本服务器的键名，用户在客户端里看到的就是这个名字
     */
    String SERVER_NAME = "thinglinks";

    /**
     * 配置文件形态的外层容器键，见 claude_desktop_config.json
     */
    String CLIENT_CONFIG_ROOT = "mcpServers";

}
