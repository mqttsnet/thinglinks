package com.mqttsnet.thinglinks.rule.linkage.execution.log;

import com.mqttsnet.thinglinks.dto.alarm.RuleAlarmActionConfigDTO;
import com.mqttsnet.basic.cache.utils.CachePlusUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.thinglinks.entity.linkage.RuleExecutionLog;
import com.mqttsnet.thinglinks.enumeration.linkage.ConditionTypeEnum;
import com.mqttsnet.thinglinks.enumeration.linkage.RuleActionTypeEnum;
import com.mqttsnet.thinglinks.enumeration.linkage.RuleExecutionStatusEnum;
import com.mqttsnet.thinglinks.manager.linkage.RuleExecutionLogManager;
import com.mqttsnet.thinglinks.service.alarm.RuleNotificationTemplateService;
import com.mqttsnet.thinglinks.service.linkage.RuleActionExecutionLogService;
import com.mqttsnet.thinglinks.service.linkage.RuleConditionExecutionLogService;
import com.mqttsnet.thinglinks.service.linkage.impl.RuleExecutionLogServiceImpl;
import com.mqttsnet.thinglinks.vo.query.linkage.RuleExecutionLogPageQuery;
import com.mqttsnet.thinglinks.vo.result.linkage.RuleActionExecutionLogResultVO;
import com.mqttsnet.thinglinks.vo.result.linkage.RuleConditionExecutionLogResultVO;
import com.mqttsnet.thinglinks.vo.result.linkage.RuleExecutionLogCleanupResultVO;
import com.mqttsnet.thinglinks.vo.result.linkage.RuleExecutionLogDetailsResultVO;
import com.mqttsnet.thinglinks.vo.result.linkage.RuleExecutionLogStatsResultVO;
import com.mqttsnet.thinglinks.vo.result.linkage.RuleExecutionLogStepResultVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("场景联动执行日志服务")
class RuleExecutionLogServiceImplTest {

    @Mock
    private RuleExecutionLogManager ruleExecutionLogManager;
    @Mock
    private RuleConditionExecutionLogService ruleConditionExecutionLogService;
    @Mock
    private RuleActionExecutionLogService ruleActionExecutionLogService;
    @Mock
    private RuleNotificationTemplateService ruleNotificationTemplateService;
    @Mock
    private CachePlusUtil cachePlusUtil;

    private RuleExecutionLogServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new RuleExecutionLogServiceImpl(ruleConditionExecutionLogService,
                ruleActionExecutionLogService, ruleNotificationTemplateService, cachePlusUtil);
        ReflectionTestUtils.setField(service, "superManager", ruleExecutionLogManager);
    }

    /**
     * 让缓存透明：直接执行回源函数并返回其结果，等价于「每次都 miss」。
     * 校验缓存本身行为的用例各自另行打桩。
     */
    @SuppressWarnings("unchecked")
    private void cacheAlwaysMiss() {
        when(cachePlusUtil.getOrLoad(any(CacheKey.class), any(Function.class),
                eq(RuleExecutionLogStatsResultVO.class), anyBoolean()))
                .thenAnswer(invocation -> {
                    Function<CacheKey, RuleExecutionLogStatsResultVO> loader = invocation.getArgument(1);
                    return Optional.ofNullable(loader.apply(invocation.getArgument(0)));
                });
    }

    @Test
    @DisplayName("执行路径按 seq 排，落库顺序乱掉也不影响展示")
    void buildStepsShouldOrderBySeqRegardlessOfPersistOrder() {
        // 复现线上那条：四条日志同秒落库，子表主键按异步写入完成顺序分配，
        // 动作的主键比条件小 —— 只按 (start_time, id) 排就会把动作排到条件前面
        LocalDateTime sameSecond = LocalDateTime.of(2026, 8, 25, 14, 6, 26);
        RuleExecutionLog ruleLog = new RuleExecutionLog();
        ruleLog.setId(3155239935119361L);
        ruleLog.setRuleIdentification("rule-1");
        ruleLog.setRuleName("测试属性触发");
        ruleLog.setStatus(RuleExecutionStatusEnum.COMPLETED.getValue());
        ruleLog.setStartTime(sameSecond);
        ruleLog.setEndTime(sameSecond.plusSeconds(1));
        ruleLog.setExtendParams("{\"seq\":0,\"latencyMs\":1037}");
        when(ruleExecutionLogManager.getById(3155239935119361L)).thenReturn(ruleLog);

        RuleConditionExecutionLogResultVO condition = new RuleConditionExecutionLogResultVO();
        condition.setId(805472669169891330L);
        condition.setConditionUuid("cond-1");
        condition.setConditionType(ConditionTypeEnum.DEVICE_PROPERTIES_TRIGGER.getValue());
        condition.setEvaluationResult(true);
        condition.setStartTime(sameSecond);
        condition.setEndTime(sameSecond);
        condition.setExtendParams("{\"seq\":1,\"latencyMs\":4}");
        when(ruleConditionExecutionLogService.getRuleConditionExecutionLogResultVOList(any()))
                .thenReturn(List.of(condition));

        RuleActionExecutionLogResultVO action = new RuleActionExecutionLogResultVO();
        // 动作主键比条件小，模拟异步落库先完成
        action.setId(805472669169891329L);
        action.setActionType(RuleActionTypeEnum.ALERT.getValue());
        action.setResult(true);
        action.setStartTime(sameSecond);
        action.setEndTime(sameSecond.plusSeconds(1));
        action.setExtendParams("{\"seq\":2,\"latencyMs\":925}");
        when(ruleActionExecutionLogService.getRuleActionExecutionLogResultVOList(any()))
                .thenReturn(List.of(action));

        List<RuleExecutionLogStepResultVO> steps =
                service.getRuleExecutionLogDetails(3155239935119361L).getSteps();

        assertEquals(3, steps.size());
        assertEquals("规则触发", steps.get(0).getStepName());
        assertEquals(805472669169891330L, steps.get(1).getId(), "条件必须排在动作前面");
        assertEquals(805472669169891329L, steps.get(2).getId());
    }

    @Test
    @DisplayName("详情按触发、条件匹配、动作执行生成新的步骤链路，并用步骤跨度修正规则主表耗时")
    void getRuleExecutionLogDetailsShouldBuildStepTimelineAndResolveReliableLatency() {
        LocalDateTime startTime = LocalDateTime.of(2026, 7, 5, 21, 0);
        RuleExecutionLog ruleLog = RuleExecutionLog.builder()
                .ruleIdentification("rule-1")
                .ruleName("测试属性触发")
                .status(RuleExecutionStatusEnum.COMPLETED.getValue())
                .startTime(startTime)
                .endTime(plusMillis(startTime, 100))
                .remark("Rule execution completed")
                .build();
        ruleLog.setId(1001L);
        when(ruleExecutionLogManager.getById(1001L)).thenReturn(ruleLog);
        when(ruleConditionExecutionLogService.getRuleConditionExecutionLogResultVOList(any()))
                .thenReturn(List.of(RuleConditionExecutionLogResultVO.builder()
                        .id(2001L)
                        .ruleExecutionId(1001L)
                        .conditionUuid("condition-a")
                        .conditionType(ConditionTypeEnum.DEVICE_PROPERTIES_TRIGGER.getValue())
                        .evaluationResult(true)
                        .startTime(plusMillis(startTime, 10))
                        .endTime(plusMillis(startTime, 60))
                        .extendParams("{\"property\":\"temperature\"}")
                        .remark("命中属性条件")
                        .build()));
        when(ruleActionExecutionLogService.getRuleActionExecutionLogResultVOList(any()))
                .thenReturn(List.of(RuleActionExecutionLogResultVO.builder()
                        .id(3001L)
                        .ruleExecutionId(1001L)
                        .actionType(RuleActionTypeEnum.ALERT.getValue())
                        .actionContent("{\"version\":2,\"alarmIdentification\":\"alarm-1\"}")
                        .result(true)
                        .startTime(plusMillis(startTime, 80))
                        .endTime(plusMillis(startTime, 380))
                        .extendParams("{\"channel\":\"dingTalk\"}")
                        .remark("通知已发送")
                        .build()));
        when(ruleNotificationTemplateService.parseActionConfig(any()))
                .thenReturn(RuleAlarmActionConfigDTO.builder()
                        .version(2)
                        .alarmIdentification("alarm-1")
                        .build());

        RuleExecutionLogDetailsResultVO details = service.getRuleExecutionLogDetails(1001L);

        assertEquals(3, details.getStepCount());
        assertEquals(380L, details.getTotalLatencyMs());
        assertEquals("设备属性触发", details.getTriggerSource());
        assertEquals("规则触发", details.getSteps().get(0).getStepName());
        assertEquals("设备属性触发", details.getSteps().get(1).getStepName());
        assertEquals("触发告警动作", details.getSteps().get(2).getStepName());
        assertTrue(details.getSteps().get(2).getOutputSummary().contains("alarm-1"));
    }

    @Test
    @DisplayName("详情遇到旧告警动作内容解析失败时保留原始内容摘要，不让详情接口报错")
    void getRuleExecutionLogDetailsShouldTolerateBrokenAlarmActionContent() {
        LocalDateTime startTime = LocalDateTime.of(2026, 7, 5, 21, 10);
        RuleExecutionLog ruleLog = RuleExecutionLog.builder()
                .ruleIdentification("rule-legacy")
                .ruleName("旧动作内容")
                .status(RuleExecutionStatusEnum.COMPLETED.getValue())
                .startTime(startTime)
                .endTime(plusMillis(startTime, 30))
                .build();
        ruleLog.setId(1002L);
        when(ruleExecutionLogManager.getById(1002L)).thenReturn(ruleLog);
        when(ruleConditionExecutionLogService.getRuleConditionExecutionLogResultVOList(any()))
                .thenReturn(List.of());
        when(ruleActionExecutionLogService.getRuleActionExecutionLogResultVOList(any()))
                .thenReturn(List.of(RuleActionExecutionLogResultVO.builder()
                        .id(3002L)
                        .ruleExecutionId(1002L)
                        .actionType(RuleActionTypeEnum.ALERT.getValue())
                        .actionContent("legacy-content")
                        .result(false)
                        .startTime(plusMillis(startTime, 10))
                        .endTime(plusMillis(startTime, 20))
                        .remark("发送失败")
                        .build()));
        when(ruleNotificationTemplateService.parseActionConfig(any()))
                .thenThrow(new IllegalArgumentException("broken"));

        RuleExecutionLogDetailsResultVO details = service.getRuleExecutionLogDetails(1002L);

        assertEquals(2, details.getStepCount());
        assertEquals("01", details.getSteps().get(1).getStatus());
        assertTrue(details.getSteps().get(1).getOutputSummary().contains("parseStatus"));
        assertTrue(details.getResultSummary().contains("失败步骤"));
    }

    @Test
    @DisplayName("统计按当前查询条件走数据库聚合，不拉取分页当前页或全量对象列表")
    void getRuleExecutionLogStatsShouldUseAggregateQuery() {
        LocalDateTime startTime = LocalDateTime.of(2026, 7, 5, 22, 0);
        cacheAlwaysMiss();
        when(ruleExecutionLogManager.getRuleExecutionLogStats(any(RuleExecutionLogPageQuery.class)))
                .thenReturn(RuleExecutionLogStatsResultVO.builder()
                        .total(3L)
                        .completed(1L)
                        .executing(1L)
                        .notExecuted(1L)
                        .avgLatencyMs(100L)
                        .build());
        when(ruleExecutionLogManager.getRuleExecutionLogTimeBounds(any(RuleExecutionLogPageQuery.class)))
                .thenReturn(Map.of("minTime", startTime, "maxTime", startTime.plusSeconds(2)));
        when(ruleExecutionLogManager.getRuleExecutionLogTimeline(any(RuleExecutionLogPageQuery.class), eq("HOUR")))
                .thenReturn(List.of(RuleExecutionLogStatsResultVO.TimelinePoint.builder()
                        .timeLabel("07-05 22:00")
                        .completed(1L)
                        .executing(1L)
                        .notExecuted(1L)
                        .avgLatencyMs(100L)
                        .build()));

        RuleExecutionLogStatsResultVO stats = service.getRuleExecutionLogStats(new RuleExecutionLogPageQuery());

        assertEquals(3L, stats.getTotal());
        assertEquals(1L, stats.getCompleted());
        assertEquals(1L, stats.getExecuting());
        assertEquals(1L, stats.getNotExecuted());
        assertEquals(100L, stats.getAvgLatencyMs());
        assertEquals(1, stats.getTimeline().size());
        assertEquals(1L, stats.getTimeline().get(0).getCompleted());
        assertEquals(1L, stats.getTimeline().get(0).getExecuting());
        assertEquals(1L, stats.getTimeline().get(0).getNotExecuted());
        verify(ruleExecutionLogManager, never()).getRuleExecutionLogList(any(RuleExecutionLogPageQuery.class));
    }

    @Test
    @DisplayName("起止时间都给了就不再查一次时间边界，那次 MIN/MAX 全量聚合的结果本来就会被丢掉")
    void getRuleExecutionLogStatsShouldSkipTimeBoundsWhenBothEndsGiven() {
        cacheAlwaysMiss();
        LocalDateTime since = LocalDateTime.of(2026, 8, 11, 0, 0);
        LocalDateTime until = since.plusDays(7);
        RuleExecutionLogPageQuery query = new RuleExecutionLogPageQuery();
        query.setStartTimeBegin(since);
        query.setStartTimeEnd(until);

        when(ruleExecutionLogManager.getRuleExecutionLogStats(any(RuleExecutionLogPageQuery.class)))
                .thenReturn(RuleExecutionLogStatsResultVO.builder().total(1L).build());
        // 跨度 7 天 > 48 小时，粒度落在 DAY；这也顺带钉住边界没被查时粒度仍按入参算
        when(ruleExecutionLogManager.getRuleExecutionLogTimeline(any(RuleExecutionLogPageQuery.class), eq("DAY")))
                .thenReturn(List.of());

        service.getRuleExecutionLogStats(query);

        // MCP 的 get_rule_trigger_stats 永远两端都传，所以这条链路上这次查询是纯浪费
        verify(ruleExecutionLogManager, never())
                .getRuleExecutionLogTimeBounds(any(RuleExecutionLogPageQuery.class));
    }

    @Test
    @DisplayName("只给一端时仍要查时间边界，否则控制台不填时间范围会拿不到时间轴")
    void getRuleExecutionLogStatsShouldStillQueryTimeBoundsWhenOneEndMissing() {
        cacheAlwaysMiss();
        LocalDateTime since = LocalDateTime.of(2026, 8, 11, 0, 0);
        RuleExecutionLogPageQuery query = new RuleExecutionLogPageQuery();
        query.setStartTimeBegin(since);

        when(ruleExecutionLogManager.getRuleExecutionLogStats(any(RuleExecutionLogPageQuery.class)))
                .thenReturn(RuleExecutionLogStatsResultVO.builder().total(1L).build());
        when(ruleExecutionLogManager.getRuleExecutionLogTimeBounds(any(RuleExecutionLogPageQuery.class)))
                .thenReturn(Map.of("maxTime", since.plusHours(3)));
        when(ruleExecutionLogManager.getRuleExecutionLogTimeline(any(RuleExecutionLogPageQuery.class), eq("HOUR")))
                .thenReturn(List.of());

        service.getRuleExecutionLogStats(query);

        verify(ruleExecutionLogManager).getRuleExecutionLogTimeBounds(any(RuleExecutionLogPageQuery.class));
    }

    @Test
    @DisplayName("缓存命中时一条聚合都不跑，这正是加缓存要省掉的两次全表扫")
    @SuppressWarnings("unchecked")
    void getRuleExecutionLogStatsShouldNotTouchDatabaseOnCacheHit() {
        RuleExecutionLogStatsResultVO cached = RuleExecutionLogStatsResultVO.builder().total(42L).build();
        when(cachePlusUtil.getOrLoad(any(CacheKey.class), any(Function.class),
                eq(RuleExecutionLogStatsResultVO.class), anyBoolean()))
                .thenReturn(Optional.of(cached));

        RuleExecutionLogStatsResultVO stats = service.getRuleExecutionLogStats(new RuleExecutionLogPageQuery());

        assertEquals(42L, stats.getTotal());
        verify(ruleExecutionLogManager, never()).getRuleExecutionLogStats(any(RuleExecutionLogPageQuery.class));
        verify(ruleExecutionLogManager, never())
                .getRuleExecutionLogTimeline(any(RuleExecutionLogPageQuery.class), any());
    }

    /**
     * 调用方普遍是 {@code until = now(); since = until.minusDays(n)}，
     * 两次调用只差几秒。缓存键不按分钟归一的话每次都是新 key，命中率恒为 0——
     * 这条用例就是钉住那次归一。
     */
    @Test
    @DisplayName("同一分钟内只差秒数的两次统计落在同一个缓存键上，否则缓存永远不命中")
    @SuppressWarnings("unchecked")
    void getRuleExecutionLogStatsShouldShareCacheKeyWithinSameMinute() {
        LocalDateTime until = LocalDateTime.of(2026, 8, 18, 15, 41, 3);
        ArgumentCaptor<CacheKey> keys = ArgumentCaptor.captor();
        when(cachePlusUtil.getOrLoad(keys.capture(), any(Function.class),
                eq(RuleExecutionLogStatsResultVO.class), anyBoolean()))
                .thenReturn(Optional.of(RuleExecutionLogStatsResultVO.builder().total(1L).build()));

        service.getRuleExecutionLogStats(statsQuery(until.minusDays(7), until));
        service.getRuleExecutionLogStats(statsQuery(until.minusDays(7).plusSeconds(56), until.plusSeconds(56)));
        service.getRuleExecutionLogStats(statsQuery(until.minusDays(7), until.plusMinutes(1)));

        List<CacheKey> captured = keys.getAllValues();
        assertEquals(captured.get(0).getKey(), captured.get(1).getKey(),
                "同一分钟内的两次查询必须共用缓存键");
        assertNotEquals(captured.get(0).getKey(), captured.get(2).getKey(),
                "跨到下一分钟必须换键，否则统计会一直停在上一分钟");
    }

    @Test
    @DisplayName("缓存读写出错时回源数据库，加缓存不能给这条查询多出一种挂法")
    @SuppressWarnings("unchecked")
    void getRuleExecutionLogStatsShouldFallBackToDatabaseWhenCacheFails() {
        when(cachePlusUtil.getOrLoad(any(CacheKey.class), any(Function.class),
                eq(RuleExecutionLogStatsResultVO.class), anyBoolean()))
                .thenThrow(new IllegalStateException("redis down"));
        when(ruleExecutionLogManager.getRuleExecutionLogStats(any(RuleExecutionLogPageQuery.class)))
                .thenReturn(RuleExecutionLogStatsResultVO.builder().total(7L).build());
        when(ruleExecutionLogManager.getRuleExecutionLogTimeline(any(RuleExecutionLogPageQuery.class), any()))
                .thenReturn(List.of());

        LocalDateTime until = LocalDateTime.of(2026, 8, 18, 15, 41);
        RuleExecutionLogStatsResultVO stats =
                service.getRuleExecutionLogStats(statsQuery(until.minusDays(7), until));

        assertEquals(7L, stats.getTotal());
        verify(ruleExecutionLogManager).getRuleExecutionLogStats(any(RuleExecutionLogPageQuery.class));
    }

    private static RuleExecutionLogPageQuery statsQuery(LocalDateTime since, LocalDateTime until) {
        RuleExecutionLogPageQuery query = new RuleExecutionLogPageQuery();
        query.setStartTimeBegin(since);
        query.setStartTimeEnd(until);
        return query;
    }

    @Test
    @DisplayName("详情和统计优先使用扩展参数中的毫秒耗时，避免数据库秒级时间精度导致显示 0ms")
    void getRuleExecutionLogDetailsShouldPreferLatencyFromExtendParams() {
        cacheAlwaysMiss();
        LocalDateTime sameSecond = LocalDateTime.of(2026, 7, 5, 22, 25, 37);
        RuleExecutionLog ruleLog = RuleExecutionLog.builder()
                .ruleIdentification("rule-latency")
                .ruleName("测试属性触发")
                .status(RuleExecutionStatusEnum.COMPLETED.getValue())
                .startTime(sameSecond)
                .endTime(sameSecond)
                .extendParams("{\"latencyMs\":32}")
                .build();
        ruleLog.setId(1003L);
        when(ruleExecutionLogManager.getById(1003L)).thenReturn(ruleLog);
        when(ruleConditionExecutionLogService.getRuleConditionExecutionLogResultVOList(any()))
                .thenReturn(List.of(RuleConditionExecutionLogResultVO.builder()
                        .id(2003L)
                        .ruleExecutionId(1003L)
                        .conditionUuid("condition-latency")
                        .conditionType(ConditionTypeEnum.DEVICE_PROPERTIES_TRIGGER.getValue())
                        .evaluationResult(true)
                        .startTime(sameSecond)
                        .endTime(sameSecond)
                        .extendParams("{\"latencyMs\":12,\"detail\":\"battery > 1\"}")
                        .remark("命中属性条件")
                        .build()));
        when(ruleActionExecutionLogService.getRuleActionExecutionLogResultVOList(any()))
                .thenReturn(List.of());
        when(ruleExecutionLogManager.getRuleExecutionLogStats(any(RuleExecutionLogPageQuery.class)))
                .thenReturn(RuleExecutionLogStatsResultVO.builder()
                        .total(1L)
                        .completed(1L)
                        .executing(0L)
                        .notExecuted(0L)
                        .avgLatencyMs(32L)
                        .build());
        when(ruleExecutionLogManager.getRuleExecutionLogTimeBounds(any(RuleExecutionLogPageQuery.class)))
                .thenReturn(Map.of("minTime", sameSecond, "maxTime", sameSecond));
        when(ruleExecutionLogManager.getRuleExecutionLogTimeline(any(RuleExecutionLogPageQuery.class), eq("HOUR")))
                .thenReturn(List.of(RuleExecutionLogStatsResultVO.TimelinePoint.builder()
                        .timeLabel("07-05 22:00")
                        .completed(1L)
                        .executing(0L)
                        .notExecuted(0L)
                        .avgLatencyMs(32L)
                        .build()));

        RuleExecutionLogDetailsResultVO details = service.getRuleExecutionLogDetails(1003L);
        RuleExecutionLogStatsResultVO stats = service.getRuleExecutionLogStats(new RuleExecutionLogPageQuery());

        assertEquals(32L, details.getTotalLatencyMs());
        assertEquals(32L, details.getSteps().get(0).getLatencyMs());
        assertEquals(12L, details.getSteps().get(1).getLatencyMs());
        assertEquals(32L, stats.getAvgLatencyMs());
    }

    @Test
    @DisplayName("清理执行日志必须带规则标识或规则流水号，避免误删全量日志")
    void clearRuleExecutionLogsShouldRequireScopedQuery() {
        assertThrows(BizException.class, () -> service.clearRuleExecutionLogs(new RuleExecutionLogPageQuery()));
    }

    @Test
    @DisplayName("清理执行日志按限定条件分批获取主日志流水号，再删除条件、动作和主日志")
    void clearRuleExecutionLogsShouldRemoveChildrenBeforeRuleLogs() {
        RuleExecutionLogPageQuery query = new RuleExecutionLogPageQuery();
        query.setRuleIdentification("rule-clear");
        when(ruleExecutionLogManager.getRuleExecutionLogIds(query, 500))
                .thenReturn(List.of(11L, 12L), List.of());
        when(ruleExecutionLogManager.remove(any())).thenReturn(true);

        Long cleared = service.clearRuleExecutionLogs(query);

        assertEquals(2L, cleared);
        verify(ruleConditionExecutionLogService).removeByRuleExecutionIds(List.of(11L, 12L));
        verify(ruleActionExecutionLogService).removeByRuleExecutionIds(List.of(11L, 12L));
        verify(ruleExecutionLogManager).remove(any());
        verify(ruleExecutionLogManager, never()).getRuleExecutionLogList(query);
    }

    @Test
    @DisplayName("过期日志使用同一截止时间先删除条件和动作日志再删除主日志")
    void cleanupExpiredLogsShouldDeleteChildrenBeforeParentsUsingOneCutoff() {
        LocalDateTime cutoff = LocalDateTime.of(2026, 4, 30, 0, 0);
        when(ruleConditionExecutionLogService.deleteExpiredByRuleExecutionStartTime(cutoff)).thenReturn(5L);
        when(ruleActionExecutionLogService.deleteExpiredByRuleExecutionStartTime(cutoff)).thenReturn(4L);
        when(ruleExecutionLogManager.deleteExpiredBefore(cutoff)).thenReturn(3L);

        RuleExecutionLogCleanupResultVO result = service.cleanupExpiredLogs(cutoff);

        assertEquals(3L, result.getExecutionLogDeleted());
        assertEquals(5L, result.getConditionLogDeleted());
        assertEquals(4L, result.getActionLogDeleted());
        var deletionOrder = inOrder(ruleConditionExecutionLogService,
                ruleActionExecutionLogService, ruleExecutionLogManager);
        deletionOrder.verify(ruleConditionExecutionLogService)
                .deleteExpiredByRuleExecutionStartTime(cutoff);
        deletionOrder.verify(ruleActionExecutionLogService)
                .deleteExpiredByRuleExecutionStartTime(cutoff);
        deletionOrder.verify(ruleExecutionLogManager).deleteExpiredBefore(cutoff);
    }

    @Test
    @DisplayName("过期日志清理拒绝空截止时间，避免无条件删除")
    void cleanupExpiredLogsShouldRejectNullCutoff() {
        assertThrows(BizException.class, () -> service.cleanupExpiredLogs(null));

        verify(ruleConditionExecutionLogService, never())
                .deleteExpiredByRuleExecutionStartTime(any());
        verify(ruleActionExecutionLogService, never())
                .deleteExpiredByRuleExecutionStartTime(any());
        verify(ruleExecutionLogManager, never()).deleteExpiredBefore(any());
    }

    @Test
    @DisplayName("高频物理删除不声明跨表事务")
    void cleanupExpiredLogsShouldNotDeclareTransaction() throws NoSuchMethodException {
        assertFalse(AnnotatedElementUtils.hasAnnotation(
                RuleExecutionLogServiceImpl.class
                        .getDeclaredMethod("cleanupExpiredLogs", LocalDateTime.class),
                Transactional.class));
    }

    private RuleExecutionLog log(Long id, Integer status, LocalDateTime startTime, LocalDateTime endTime) {
        RuleExecutionLog log = RuleExecutionLog.builder()
                .ruleIdentification("rule-" + id)
                .ruleName("规则-" + id)
                .status(status)
                .startTime(startTime)
                .endTime(endTime)
                .build();
        log.setId(id);
        return log;
    }

    private LocalDateTime plusMillis(LocalDateTime time, long millis) {
        return time.plusNanos(TimeUnit.MILLISECONDS.toNanos(millis));
    }
}
