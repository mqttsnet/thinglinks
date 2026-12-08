package com.mqttsnet.thinglinks.rule.facade.impl;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.basic.utils.ArgumentAssert;
import com.mqttsnet.thinglinks.bridge.scheduler.BridgeMaintenanceScheduler;
import com.mqttsnet.thinglinks.rule.facade.RuleJobHandlerFacade;
import com.mqttsnet.thinglinks.service.linkage.RuleExecutionLogService;
import com.mqttsnet.thinglinks.service.linkage.RuleService;
import com.mqttsnet.thinglinks.service.script.RuleGroovyScriptService;
import com.mqttsnet.thinglinks.vo.param.script.RuleGroovyScriptExecuteScriptParam;
import com.mqttsnet.thinglinks.vo.result.bridge.BridgeExecutionTraceCleanupResultVO;
import com.mqttsnet.thinglinks.vo.result.linkage.RuleDetailsResultVO;
import com.mqttsnet.thinglinks.vo.result.linkage.RuleExecutionLogCleanupResultVO;
import com.mqttsnet.thinglinks.vo.result.script.GroovyScriptEngineExecutorResultVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.Optional;

/**
 * @author tangyh
 * @since 2024/12/24 21:07
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RuleJobHandlerFacadeImpl implements RuleJobHandlerFacade {

    private static final int DEFAULT_LOG_RETENTION_DAYS = 90;
    private static final int MIN_LOG_RETENTION_DAYS = 7;
    private static final int MAX_LOG_RETENTION_DAYS = 3650;

    private final RuleService ruleService;

    private final RuleGroovyScriptService ruleGroovyScriptService;

    private final RuleExecutionLogService ruleExecutionLogService;

    private final BridgeMaintenanceScheduler bridgeMaintenanceScheduler;

    @Override
    public R<RuleDetailsResultVO> triggerRulePolicy(Long tenantId, String ruleIdentification) {

        ArgumentAssert.notNull(tenantId, "tenantId  Cannot be null");
        ArgumentAssert.notEmpty(ruleIdentification, "ruleIdentification Cannot be null");
        log.info("Trigger Rule Policy - Tenant ID: {}, Rule Identification: {}", tenantId, ruleIdentification);
        try {
            ContextUtil.setTenantId(tenantId);
            RuleDetailsResultVO ruleDetailsResultVO = ruleService.triggerRulePolicy(tenantId, ruleIdentification);
            log.info("Successfully triggered rule policy - Tenant ID: {}, Rule Identification: {}, Result: {}", tenantId, ruleIdentification, ruleDetailsResultVO);
            return R.success(ruleDetailsResultVO);
        } catch (BizException bizException) {
            log.warn("Business exception while triggering rule policy - Tenant ID: {}, Rule Identification: {}, Message: {}", tenantId, ruleIdentification, bizException.getMessage(), bizException);
            return R.fail("Business error triggering rule policy: " + bizException.getMessage());
        } catch (Exception e) {
            log.error("Unexpected error while triggering rule policy - Tenant ID: {}, Rule Identification: {}", tenantId, ruleIdentification, e);
            return R.fail("Unexpected error triggering rule policy: " + e.getMessage());
        }

    }

    @Override
    public R<Boolean> flushGroovyScriptCache() {
        try {
            return R.success(ruleGroovyScriptService.flushGroovyScriptCache());
        } catch (BizException bizException) {
            log.warn("Business exception while flushing groovy script cache: ", bizException);
            return R.fail(bizException);
        } catch (Exception e) {
            log.error("Unexpected error while flushing groovy script cache: ", e);
            return R.fail("Unexpected error flushing groovy script cache: " + e.getMessage());
        }
    }

    @Override
    public R<GroovyScriptEngineExecutorResultVO> executeScript(RuleGroovyScriptExecuteScriptParam param) {
        try {
            return R.success(ruleGroovyScriptService.executeScript(param));
        } catch (BizException bizException) {
            log.warn("Business exception while executing script: ", bizException);
            return R.fail(bizException);
        } catch (Exception e) {
            log.error("Unexpected error while executing script: ", e);
            return R.fail("Unexpected error executing script: " + e.getMessage());
        }
    }

    @Override
    public R<Boolean> runBridgeHealthCheck() {
        try {
            bridgeMaintenanceScheduler.runHealthCheck(true);
            return R.success(true);
        } catch (Exception e) {
            log.error("Bridge health check failed", e);
            return R.fail("Bridge health check failed: " + e.getMessage());
        }
    }

    @Override
    public R<Boolean> runBridgeTraceCleanup(Integer retentionDays) {
        try {
            bridgeMaintenanceScheduler.cleanupOldTraces(retentionDays);
            return R.success(true);
        } catch (Exception e) {
            log.error("Bridge trace cleanup failed", e);
            return R.fail("Bridge trace cleanup failed: " + e.getMessage());
        }
    }

    @Override
    public R<RuleExecutionLogCleanupResultVO> runSceneExecutionLogCleanup(Integer retentionDays) {
        try {
            int resolvedRetentionDays = resolveRetentionDays(retentionDays);
            return R.success(ruleExecutionLogService.cleanupExpiredLogs(
                    LocalDateTime.now().minusDays(resolvedRetentionDays)));
        } catch (Exception e) {
            log.error("Scene execution log cleanup failed", e);
            return R.fail("Scene execution log cleanup failed: " + e.getMessage());
        }
    }

    @Override
    public R<BridgeExecutionTraceCleanupResultVO> runTenantBridgeTraceCleanup(Integer retentionDays) {
        try {
            return R.success(bridgeMaintenanceScheduler.cleanupOldTracesForCurrentTenant(
                    retentionDays));
        } catch (Exception e) {
            log.error("Tenant bridge trace cleanup failed", e);
            return R.fail("Tenant bridge trace cleanup failed: " + e.getMessage());
        }
    }

    /**
     * 解析日志保留天数并限制安全范围，避免错误调度参数误删近期数据。
     */
    private int resolveRetentionDays(Integer override) {
        int retentionDays = Optional.ofNullable(override).orElse(DEFAULT_LOG_RETENTION_DAYS);
        if (retentionDays < MIN_LOG_RETENTION_DAYS || retentionDays > MAX_LOG_RETENTION_DAYS) {
            throw new IllegalArgumentException("retentionDays must be between "
                    + MIN_LOG_RETENTION_DAYS + " and " + MAX_LOG_RETENTION_DAYS);
        }
        return retentionDays;
    }
}
