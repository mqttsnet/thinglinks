package com.mqttsnet.thinglinks.bridge.scheduler;

import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.databridge.model.ConnectorConfig;
import com.mqttsnet.basic.databridge.model.ConnectorType;
import com.mqttsnet.basic.databridge.registry.ConnectorRegistry;
import com.mqttsnet.basic.databridge.spi.Sink;
import com.mqttsnet.basic.databridge.spi.Source;
import com.mqttsnet.thinglinks.entity.bridge.DataSource;
import com.mqttsnet.thinglinks.service.bridge.BridgeExecutionTraceService;
import com.mqttsnet.thinglinks.service.bridge.DataSourceService;
import com.mqttsnet.thinglinks.vo.result.bridge.BridgeExecutionTraceCleanupResultVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/**
 * 桥接运维任务集合(健康检查 + trace 历史清理)。
 * xxl-job 调度线程无 LocalMap,需 set tenantId 后再切库。
 *
 * @author mqttsnet
 * @since 2026-04-28
 */
@Component
@Slf4j
@RequiredArgsConstructor
public class BridgeMaintenanceScheduler {

    private static final int DEFAULT_TRACE_RETENTION_DAYS = 90;
    private static final int MIN_TRACE_RETENTION_DAYS = 7;
    private static final int MAX_TRACE_RETENTION_DAYS = 3650;
    private static final String STATUS_HEALTHY = "HEALTHY";
    private static final String STATUS_DOWN = "DOWN";
    private static final String STATUS_UNKNOWN = "UNKNOWN";

    private final DataSourceService dataSourceService;
    private final BridgeExecutionTraceService traceService;
    private final ConnectorRegistry connectorRegistry;

    /**
     * 启动扫描的租户 ID 列表(逗号分隔)。
     * <pre>thinglinks.bridge.bootstrap.tenant-ids: 1,2,3</pre>
     */
    @Value("${thinglinks.bridge.bootstrap.tenant-ids:1}")
    private String bootstrapTenantIdsRaw;

    /**
     * 健康检查 ── 按租户扫描启用数据源,testConnection 更新 health_status。
     */
    public void runHealthCheck(boolean force) {
        parseTenantIds().forEach(this::runHealthCheckForTenant);
    }

    private void runHealthCheckForTenant(Long tenantId) {
        long start = System.currentTimeMillis();
        try {
            ContextUtil.setTenantId(tenantId);
            List<DataSource> all = dataSourceService.list(
                    Wrappers.<DataSource>lambdaQuery().eq(DataSource::getEnable, Boolean.TRUE));
            if (all.isEmpty()) {
                return;
            }
            int healthy = 0, down = 0, unknown = 0;
            LocalDateTime now = LocalDateTime.now();
            for (DataSource ds : all) {
                String status = probeOne(ds);
                switch (status) {
                    case STATUS_HEALTHY -> healthy++;
                    case STATUS_DOWN -> down++;
                    default -> unknown++;
                }
                ds.setHealthStatus(status);
                ds.setLastHealthCheckTime(now);
                try {
                    dataSourceService.updateById(ds);
                } catch (Exception e) {
                    log.warn("[HealthCheck] update failed tenant={} dsId={} status={}",
                            tenantId, ds.getId(), status, e);
                }
            }
            log.info("[HealthCheck] tenant={} scanned={} healthy={} down={} unknown={} latencyMs={}",
                    tenantId, all.size(), healthy, down, unknown, System.currentTimeMillis() - start);
        } finally {
            ContextUtil.remove();
        }
    }

    /**
     * 探活单数据源,任何异常视为 DOWN,不让慢的拖垮整批扫描。
     */
    private String probeOne(DataSource ds) {
        ConnectorType type = parseType(ds.getSourceType());
        if (type == null) {
            return STATUS_UNKNOWN;
        }
        ConnectorConfig cfg = ConnectorConfig.builder()
                .type(type)
                .identifier("healthcheck-" + ds.getId())
                .connectionJson(ds.getConnectionJson())
                .credentialJson(ds.getCredentialJson())
                .extraConfigJson(ds.getExtendParams())
                .serialization(StrUtil.nullToDefault(ds.getSerialization(), "JSON"))
                .build();
        try {
            // 双向数据源优先 Sink 探活;入站源走 Source
            boolean ok = "20".equals(StrUtil.nullToDefault(ds.getDirection(), "10"))
                    ? Optional.ofNullable(connectorRegistry.getSource(type))
                            .map(s -> s.testConnection(cfg)).orElse(false)
                    : Optional.ofNullable(connectorRegistry.getSink(type))
                            .map(s -> s.testConnection(cfg)).orElse(false);
            return ok ? STATUS_HEALTHY : STATUS_DOWN;
        } catch (Exception e) {
            log.debug("[HealthCheck] probe failed dsId={} type={} err={}",
                    ds.getId(), type, e.getMessage());
            return STATUS_DOWN;
        }
    }

    private ConnectorType parseType(String sourceType) {
        if (StrUtil.isBlank(sourceType)) {
            return null;
        }
        try {
            return ConnectorType.valueOf(sourceType.trim());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /**
     * trace + step 历史清理。先 step 后 trace,避免孤儿状态。
     */
    public void cleanupOldTraces(Integer retentionDaysOverride) {
        int days = resolveRetentionDays(retentionDaysOverride);
        parseTenantIds().forEach(t -> cleanupOldTracesForTenant(t, days));
    }

    /**
     * 清理调用方已设置的当前租户桥接执行日志。
     *
     * <p>该入口不设置也不清除租户上下文，供 IoT Executor 遍历租户后调用。</p>
     *
     * @param retentionDaysOverride 保留天数，null 使用 90 天
     * @return 当前租户本次清理汇总
     */
    public BridgeExecutionTraceCleanupResultVO cleanupOldTracesForCurrentTenant(Integer retentionDaysOverride) {
        int days = resolveRetentionDays(retentionDaysOverride);
        LocalDateTime cutoff = LocalDateTime.now().minusDays(days);
        long start = System.currentTimeMillis();
        BridgeExecutionTraceCleanupResultVO result = traceService.cleanupExpiredLogs(cutoff);
        log.info("[TraceCleanup] tenant={} cutoff={} retentionDays={} stepDeleted={} traceDeleted={} latencyMs={}",
                ContextUtil.getTenantIdStr(), cutoff, days,
                result.getStepDeleted(), result.getTraceDeleted(), System.currentTimeMillis() - start);
        return result;
    }

    private void cleanupOldTracesForTenant(Long tenantId, int days) {
        long start = System.currentTimeMillis();
        try {
            ContextUtil.setTenantId(tenantId);
            cleanupOldTracesForCurrentTenant(days);
        } catch (Exception e) {
            log.error("[TraceCleanup] cleanup failed tenant={} latencyMs={}",
                    tenantId, System.currentTimeMillis() - start, e);
        } finally {
            ContextUtil.remove();
        }
    }

    private int resolveRetentionDays(Integer retentionDaysOverride) {
        int days = Optional.ofNullable(retentionDaysOverride).orElse(DEFAULT_TRACE_RETENTION_DAYS);
        if (days < MIN_TRACE_RETENTION_DAYS || days > MAX_TRACE_RETENTION_DAYS) {
            throw new IllegalArgumentException("retentionDays must be between "
                    + MIN_TRACE_RETENTION_DAYS + " and " + MAX_TRACE_RETENTION_DAYS);
        }
        return days;
    }

    /**
     * 逗号分隔 → Long 列表;空 / 全非法兜底 [1]。
     */
    private List<Long> parseTenantIds() {
        if (StrUtil.isBlank(bootstrapTenantIdsRaw)) {
            return List.of(1L);
        }
        List<Long> ids = Arrays.stream(bootstrapTenantIdsRaw.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .map(this::parseLongSafe)
                .filter(Optional::isPresent)
                .map(Optional::get)
                .distinct()
                .toList();
        return ids.isEmpty() ? List.of(1L) : ids;
    }

    private Optional<Long> parseLongSafe(String s) {
        try {
            return Optional.of(Long.valueOf(s));
        } catch (NumberFormatException e) {
            log.warn("[BridgeMaintenance] invalid tenantId in config: {}", s);
            return Optional.empty();
        }
    }
}
