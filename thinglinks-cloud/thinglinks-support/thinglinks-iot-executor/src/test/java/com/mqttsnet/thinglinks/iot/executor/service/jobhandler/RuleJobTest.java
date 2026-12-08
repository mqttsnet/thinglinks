package com.mqttsnet.thinglinks.iot.executor.service.jobhandler;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.rule.facade.RuleJobHandlerFacade;
import com.mqttsnet.thinglinks.system.entity.tenant.DefTenant;
import com.mqttsnet.thinglinks.system.service.tenant.DefTenantService;
import com.xxl.job.core.context.XxlJobContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.MDC;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("Rule XXL-Job")
class RuleJobTest {

    @Mock
    private RuleJobHandlerFacade ruleJobHandlerFacade;
    @Mock
    private DefTenantService defTenantService;

    private RuleJob job;

    @BeforeEach
    void setUp() {
        job = new RuleJob(ruleJobHandlerFacade);
        ReflectionTestUtils.setField(job, "defTenantService", defTenantService);
    }

    @AfterEach
    void tearDown() {
        XxlJobContext.setXxlJobContext(null);
        ContextUtil.remove();
        MDC.clear();
    }

    @Test
    @DisplayName("场景联动清理按任务参数逐租户执行并在结束后清理租户上下文")
    void sceneCleanupShouldRunForEveryTenantAndClearContext() {
        XxlJobContext context = jobContext("{\"retentionDays\":60}");
        Set<Long> invokedTenantIds = ConcurrentHashMap.newKeySet();
        mockTenants();
        when(ruleJobHandlerFacade.runSceneExecutionLogCleanup(60))
                .thenAnswer(invocation -> {
                    invokedTenantIds.add(ContextUtil.getTenantId());
                    return R.success(null);
                });

        job.sceneExecutionLogCleanupJobHandler();

        assertEquals(Set.of(11L, 22L), invokedTenantIds);
        assertEquals(XxlJobContext.HANDLE_CODE_SUCCESS, context.getHandleCode());
        assertNull(ContextUtil.getTenantId());
        verify(ruleJobHandlerFacade, times(2)).runSceneExecutionLogCleanup(60);
    }

    @Test
    @DisplayName("北向桥接单租户失败不阻断后续租户但最终任务标记失败")
    void bridgeCleanupShouldContinueOtherTenantsAndMarkJobFailed() {
        XxlJobContext context = jobContext("");
        mockTenants();
        when(ruleJobHandlerFacade.runTenantBridgeTraceCleanup(null))
                .thenReturn(R.fail("tenant cleanup failed"))
                .thenReturn(R.success(null));

        job.bridgeTraceCleanupJobHandler();

        verify(ruleJobHandlerFacade, times(2)).runTenantBridgeTraceCleanup(null);
        assertEquals(XxlJobContext.HANDLE_CODE_FAIL, context.getHandleCode());
        assertNull(ContextUtil.getTenantId());
    }

    @Test
    @DisplayName("分片广播时每个执行器只处理分配给自己的租户")
    void cleanupShouldOnlyRunTenantsAssignedToCurrentShard() {
        XxlJobContext context = jobContext("", 1, 2);
        Set<Long> invokedTenantIds = ConcurrentHashMap.newKeySet();
        mockTenants();
        when(ruleJobHandlerFacade.runSceneExecutionLogCleanup(null))
                .thenAnswer(invocation -> {
                    invokedTenantIds.add(ContextUtil.getTenantId());
                    return R.success(null);
                });

        job.sceneExecutionLogCleanupJobHandler();

        assertEquals(Set.of(11L), invokedTenantIds);
        assertEquals(XxlJobContext.HANDLE_CODE_SUCCESS, context.getHandleCode());
        verify(ruleJobHandlerFacade).runSceneExecutionLogCleanup(null);
    }

    @Test
    @DisplayName("非法任务参数直接标记失败且不触发任何租户清理")
    void malformedJobParamShouldFailBeforeTenantCleanup() {
        XxlJobContext context = jobContext("{broken-json");

        job.sceneExecutionLogCleanupJobHandler();

        assertEquals(XxlJobContext.HANDLE_CODE_FAIL, context.getHandleCode());
        verify(ruleJobHandlerFacade, never()).runSceneExecutionLogCleanup(any());
    }

    private void mockTenants() {
        when(defTenantService.findNormalTenant())
                .thenReturn(List.of(tenant(11L, "tenant-11"), tenant(22L, "tenant-22")));
    }

    private XxlJobContext jobContext(String param) {
        return jobContext(param, 0, 1);
    }

    private XxlJobContext jobContext(String param, int shardIndex, int shardTotal) {
        // xxl-job 3.x 的构造器新增 logId / logDateTime，且 jobLogFileName 改名为 logFileName
        XxlJobContext context = new XxlJobContext(1L, param, 0L, 0L, null, shardIndex, shardTotal);
        XxlJobContext.setXxlJobContext(context);
        return context;
    }

    private DefTenant tenant(Long id, String code) {
        DefTenant tenant = new DefTenant();
        tenant.setId(id);
        tenant.setCode(code);
        return tenant;
    }
}
