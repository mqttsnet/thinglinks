package com.mqttsnet.thinglinks.ai.controller;

import java.util.LinkedHashMap;
import java.util.Map;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * MCP 接入链路自检。
 *
 * <p>MCP 客户端不带 Sa-Token 会话，身份由网关的 {@code McpCredentialFilter} 凭 MCP 凭证还原后
 * 写进请求头，再经 TokenContextFilter → HeaderThreadLocalInterceptor 落到 {@link ContextUtil}。
 * 这条链路上任一环出问题的表现都是「查出来的数据不对」而不是报错，本接口把最终解析结果原样回显，
 * 用于在接入真实 MCP 客户端之前先确认身份、租户与数据源都对。
 *
 * <p>路径挂在 {@code /mcp} 下是必要的而非随意：网关过滤器只拦 {@code /ai/mcp} 前缀，
 * 放在别处既不会触发凭证校验，也不在 {@code common.yml} 的 anyUser 清单里。
 *
 * @author mqttsnet
 * @date 2026-08-15
 */
@Slf4j
@RestController
@RequestMapping("/mcp")
@Tag(name = "MCP接入自检")
public class McpDiagnosticController {

    @Operation(summary = "回显当前身份", description = "验证 MCP 凭证还原出的身份、租户与数据源")
    @GetMapping("/whoami")
    public R<Map<String, Object>> whoami() {
        Map<String, Object> identity = new LinkedHashMap<>();
        identity.put("userId", ContextUtil.getUserId());
        identity.put("employeeId", ContextUtil.getEmployeeId());
        identity.put("tenantId", ContextUtil.getTenantId());
        identity.put("currentCompanyId", ContextUtil.getCurrentCompanyId());
        identity.put("currentTopCompanyId", ContextUtil.getCurrentTopCompanyId());
        identity.put("currentDeptId", ContextUtil.getCurrentDeptId());
        // 由过滤器写死，用于确认请求确实走了 MCP 凭证这条路而不是普通登录态
        identity.put("clientId", ContextUtil.getClientId());
        identity.put("path", ContextUtil.getPath());
        // 切库结果：为空说明 DsThreadProcessor 没拿到租户，后续任何查询都会打到默认库
        identity.put("dataBase", ContextUtil.getDataBase());
        log.info("[ai-mcp] whoami tenantId={} userId={} dataBase={}", identity.get("tenantId"), identity.get("userId"), identity.get("dataBase"));
        return R.success(identity);
    }
}
