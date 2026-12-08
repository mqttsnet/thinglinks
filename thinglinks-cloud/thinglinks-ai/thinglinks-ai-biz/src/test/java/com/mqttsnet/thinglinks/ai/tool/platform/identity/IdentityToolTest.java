package com.mqttsnet.thinglinks.ai.tool.platform.identity;

import com.mqttsnet.basic.context.ContextUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 这是排查接入问题的第一跳（{@code check_mcp_connection}），它自己不能有条件分支——
 * 一旦为了「好看」把空值填成默认值，就会把「身份没注入」伪装成「身份正常」，
 * 而那正是这个工具唯一要回答的问题。
 *
 * @author mqttsnet
 * @date 2026-08-19
 */
class IdentityToolTest {

    private final IdentityTool tool = new IdentityTool();

    @AfterEach
    void tearDown() {
        ContextUtil.remove();
    }

    @Test
    void 身份字段原样取自上下文() {
        ContextUtil.setUserId(1452186486253289472L);
        ContextUtil.setTenantId(1L);

        Map<String, Object> identity = tool.currentIdentity();

        assertEquals(1452186486253289472L, identity.get("userId"));
        assertEquals(1L, identity.get("tenantId"));
    }

    /**
     * 上下文为空时必须如实回 null。这个工具存在的意义就是让人看出「身份没注入」，
     * 填默认值等于把故障藏起来。
     */
    @Test
    void 上下文为空时如实返回null不填默认值() {
        ContextUtil.remove();

        Map<String, Object> identity = tool.currentIdentity();

        assertNull(identity.get("userId"), "空身份被填成了默认值，接入故障就看不出来了");
        assertNull(identity.get("tenantId"));
        assertNull(identity.get("employeeId"));
    }

    /** 线程名是排障判据：身份为空且线程不是 http-nio-* 说明 immediateExecution 被关了 */
    @Test
    void 始终带上线程名用于判断执行模型() {
        Map<String, Object> identity = tool.currentIdentity();

        assertEquals(Thread.currentThread().getName(), identity.get("thread"));
    }

    /** 键的集合是对外契约，少一个就有排查维度看不到 */
    @Test
    void 契约字段一个都不能少() {
        Map<String, Object> identity = tool.currentIdentity();

        for (String key : new String[]{"userId", "employeeId", "tenantId", "currentCompanyId",
                "currentTopCompanyId", "currentDeptId", "clientId", "dataBase", "logTraceId", "thread"}) {
            assertTrue(identity.containsKey(key), () -> "契约字段缺失：" + key);
        }
    }
}
