package com.mqttsnet.thinglinks.bridge.scheduler;

import com.mqttsnet.basic.databridge.registry.ConnectorRegistry;
import com.mqttsnet.thinglinks.service.bridge.BridgeExecutionTraceService;
import com.mqttsnet.thinglinks.service.bridge.DataSourceService;
import com.mqttsnet.thinglinks.vo.result.bridge.BridgeExecutionTraceCleanupResultVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("北向桥接执行日志清理调度")
class BridgeMaintenanceSchedulerCleanupTest {

    @Mock
    private DataSourceService dataSourceService;
    @Mock
    private ConnectorRegistry connectorRegistry;
    @Mock
    private BridgeExecutionTraceService traceService;

    private BridgeMaintenanceScheduler scheduler;

    @BeforeEach
    void setUp() {
        scheduler = new BridgeMaintenanceScheduler(dataSourceService, traceService, connectorRegistry);
    }

    @Test
    @DisplayName("当前租户只根据保留天数计算一次截止时间并返回清理结果")
    void cleanupOldTracesForCurrentTenantShouldUseOneCutoff() {
        BridgeExecutionTraceCleanupResultVO cleanupResult = BridgeExecutionTraceCleanupResultVO.builder()
                .traceDeleted(140L)
                .stepDeleted(320L)
                .build();
        when(traceService.cleanupExpiredLogs(any(LocalDateTime.class))).thenReturn(cleanupResult);
        LocalDateTime earliestCutoff = LocalDateTime.now().minusDays(90).minusSeconds(1);

        BridgeExecutionTraceCleanupResultVO result = scheduler.cleanupOldTracesForCurrentTenant(90);

        assertEquals(140L, result.getTraceDeleted());
        assertEquals(320L, result.getStepDeleted());
        ArgumentCaptor<LocalDateTime> cutoffCaptor = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(traceService).cleanupExpiredLogs(cutoffCaptor.capture());
        LocalDateTime latestCutoff = LocalDateTime.now().minusDays(90).plusSeconds(1);
        assertFalse(cutoffCaptor.getValue().isBefore(earliestCutoff));
        assertFalse(cutoffCaptor.getValue().isAfter(latestCutoff));
    }

    @Test
    @DisplayName("拒绝过短保留期，避免配置错误误删近期日志")
    void cleanupOldTracesForCurrentTenantShouldRejectUnsafeRetentionDays() {
        assertThrows(IllegalArgumentException.class,
                () -> scheduler.cleanupOldTracesForCurrentTenant(0));

        verify(traceService, never()).cleanupExpiredLogs(any());
    }
}
