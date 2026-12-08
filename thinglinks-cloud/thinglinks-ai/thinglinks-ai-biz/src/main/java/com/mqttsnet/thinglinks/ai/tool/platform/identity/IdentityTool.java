package com.mqttsnet.thinglinks.ai.tool.platform.identity;

import com.mqttsnet.basic.context.ContextUtil;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * MCP 接入链路自检：回显凭证还原出的身份、租户与数据源。
 *
 * @author mqttsnet
 * @date 2026-08-15
 */
@Slf4j
@Service
public class IdentityTool {

    /**
     * {@link ContextUtil} 取的是 ThreadLocal，回调不在 servlet 线程上执行时全为 null 且不报错。
     */
    public Map<String, Object> currentIdentity() {
        Map<String, Object> identity = new LinkedHashMap<>();
        identity.put("userId", ContextUtil.getUserId());
        identity.put("employeeId", ContextUtil.getEmployeeId());
        identity.put("tenantId", ContextUtil.getTenantId());
        identity.put("currentCompanyId", ContextUtil.getCurrentCompanyId());
        identity.put("currentTopCompanyId", ContextUtil.getCurrentTopCompanyId());
        identity.put("currentDeptId", ContextUtil.getCurrentDeptId());
        identity.put("clientId", ContextUtil.getClientId());
        identity.put("dataBase", ContextUtil.getDataBase());
        identity.put("logTraceId", ContextUtil.getLogTraceId());
        // 排障用：身份为空且线程不是 http-nio-* 时，说明 immediateExecution 被关掉了
        identity.put("thread", Thread.currentThread().getName());
        return identity;
    }
}
