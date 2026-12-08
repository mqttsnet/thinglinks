package com.mqttsnet.thinglinks.service.bridge.impl;

import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.bridge.dispatcher.SinkDispatcher;
import com.mqttsnet.thinglinks.manager.bridge.BridgeExecutionTraceManager;
import com.mqttsnet.thinglinks.service.bridge.BridgeExecutionStepService;
import com.mqttsnet.thinglinks.vo.result.bridge.BridgeExecutionTraceCleanupResultVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("北向桥接执行日志清理服务")
class BridgeExecutionTraceServiceImplCleanupTest {

    @Mock
    private BridgeExecutionTraceManager traceManager;
    @Mock
    private BridgeExecutionStepService stepService;
    @Mock
    private SinkDispatcher sinkDispatcher;

    private BridgeExecutionTraceServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new BridgeExecutionTraceServiceImpl(sinkDispatcher);
        ReflectionTestUtils.setField(service, "superManager", traceManager);
        ReflectionTestUtils.setField(service, "stepService", stepService);
    }

    @Test
    @DisplayName("使用同一截止时间先删除过期 trace 的 step 再删除 trace")
    void cleanupExpiredLogsShouldDeleteStepsBeforeTracesUsingOneCutoff() {
        LocalDateTime cutoff = LocalDateTime.of(2026, 4, 30, 0, 0);
        when(stepService.deleteExpiredByTraceStartTime(cutoff)).thenReturn(5L);
        when(traceManager.deleteExpiredBefore(cutoff)).thenReturn(2L);

        BridgeExecutionTraceCleanupResultVO result = service.cleanupExpiredLogs(cutoff);

        assertEquals(5L, result.getStepDeleted());
        assertEquals(2L, result.getTraceDeleted());
        InOrder deletionOrder = inOrder(stepService, traceManager);
        deletionOrder.verify(stepService).deleteExpiredByTraceStartTime(cutoff);
        deletionOrder.verify(traceManager).deleteExpiredBefore(cutoff);
    }

    @Test
    @DisplayName("拒绝空截止时间，避免无条件删除")
    void cleanupExpiredLogsShouldRejectNullCutoff() {
        assertThrows(BizException.class, () -> service.cleanupExpiredLogs(null));

        verify(stepService, never()).deleteExpiredByTraceStartTime(any());
        verify(traceManager, never()).deleteExpiredBefore(any());
    }

    @Test
    @DisplayName("高频物理删除不声明跨表事务")
    void cleanupExpiredLogsShouldNotDeclareTransaction() throws NoSuchMethodException {
        assertFalse(AnnotatedElementUtils.hasAnnotation(
                BridgeExecutionTraceServiceImpl.class
                        .getDeclaredMethod("cleanupExpiredLogs", LocalDateTime.class),
                Transactional.class));
    }
}
