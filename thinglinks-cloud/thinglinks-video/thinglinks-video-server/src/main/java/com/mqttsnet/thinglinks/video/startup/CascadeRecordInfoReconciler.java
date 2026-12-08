package com.mqttsnet.thinglinks.video.startup;

import cn.hutool.core.util.IdUtil;
import com.mqttsnet.basic.cache.lock.DistributedLock;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.thinglinks.common.lock.video.VideoLockKeyBuilder;
import com.mqttsnet.thinglinks.common.utils.SensitiveLogSanitizer;
import com.mqttsnet.thinglinks.video.cache.TenantSipConfig;
import com.mqttsnet.thinglinks.video.cache.TenantSipConfigHolder;
import com.mqttsnet.thinglinks.video.gb28181.service.cascade.CascadeRecordInfoDispatchService;
import com.mqttsnet.thinglinks.video.gb28181.service.cascade.CascadeRecordInfoExecutorConfiguration;
import com.mqttsnet.thinglinks.video.manager.record.CascadeRecordQueryManager;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;

/** Startup/periodic recovery for durable RecordInfo READY and expired-SENDING deliveries. */
@Slf4j
@Component
public class CascadeRecordInfoReconciler implements ApplicationRunner {

    static final int MAX_TENANTS_PER_ROUND = 16;
    private static final int MAX_DELIVERIES_PER_TENANT = 256;
    // Default support envelope: 16 tenants / 5s across the 5-minute query lifetime.
    static final long DEFAULT_SUPPORTED_ACTIVE_TENANTS = 16L * 300_000L / 5_000L;

    private final CascadeRecordQueryManager queries;
    private final CascadeRecordInfoDispatchService dispatch;
    private final Executor executor;
    /** 跨副本互斥。{@link #running} 只防同 JVM 重入，多副本要靠这把锁。 */
    private final DistributedLock distributedLock;
    private final AtomicBoolean running = new AtomicBoolean();
    private final AtomicBoolean capacityWarningLogged = new AtomicBoolean();

    public CascadeRecordInfoReconciler(CascadeRecordQueryManager queries,
                                       CascadeRecordInfoDispatchService dispatch,
                                       @Qualifier(CascadeRecordInfoExecutorConfiguration.EXECUTOR_BEAN)
                                       Executor executor,
                                       DistributedLock distributedLock) {
        this.queries = Objects.requireNonNull(queries, "queries");
        this.dispatch = Objects.requireNonNull(dispatch, "dispatch");
        this.executor = Objects.requireNonNull(executor, "executor");
        this.distributedLock = Objects.requireNonNull(distributedLock, "distributedLock");
    }

    @Override
    public void run(ApplicationArguments args) {
        trigger();
    }

    @Scheduled(fixedDelayString = "${video.gb28181.record-info-reconcile-interval-ms:5000}")
    public void scheduledReconcile() {
        trigger();
    }

    void trigger() {
        if (!running.compareAndSet(false, true)) return;
        try {
            executor.execute(() -> {
                try {
                    reconcileRound();
                } finally {
                    running.set(false);
                }
            });
        } catch (RuntimeException rejected) {
            running.set(false);
            log.warn("RecordInfo持久恢复任务提交失败，等待下轮: errorType={}",
                    rejected.getClass().getName());
        }
    }

    /** Synchronous test/worker entry; application startup and scheduler call {@link #trigger()}. */
    void reconcile() {
        reconcileRound();
    }

    void reconcileRound() {
        // 对账必须单点执行：多个副本同时扫同一份租户注册表会对同一批 delivery 重复 dispatch。
        // 拿不到锁说明别的副本正在跑，直接跳过本轮——5 秒后调度会再来，不重试也不阻塞。
        CacheKey lockKey = VideoLockKeyBuilder.forCascadeRecordReconcile();
        if (!distributedLock.lock(lockKey.getKey(), lockKey.getExpire().toMillis(), 0, 0L)) {
            log.debug("RecordInfo持久恢复本轮由其他节点执行，跳过");
            return;
        }
        try {
            reconcileRoundLocked();
        } finally {
            distributedLock.releaseLock(lockKey.getKey());
        }
    }

    private void reconcileRoundLocked() {
        try {
            CascadeRecordQueryManager.TenantPage page =
                    queries.listTenantRegistrations(MAX_TENANTS_PER_ROUND);
            warnOnUnsupportedBacklog(page.registrySize());
            for (CascadeRecordQueryManager.TenantRegistration tenant : page.tenants()) {
                reconcileTenant(tenant);
            }
        } catch (RuntimeException registryFailure) {
            log.warn("RecordInfo持久恢复扫描失败: error={}",
                    SensitiveLogSanitizer.sanitize(registryFailure.getMessage()));
        }
    }

    private void reconcileTenant(CascadeRecordQueryManager.TenantRegistration registration) {
        long tenantId = registration.tenantId();
        try {
            List<CascadeRecordQueryManager.DueDelivery> due =
                    queries.listDueForTenant(tenantId, MAX_DELIVERIES_PER_TENANT);
            for (CascadeRecordQueryManager.DueDelivery delivery : due) {
                dispatch.submit(delivery.query(), delivery.deliveryId());
            }
        } catch (RuntimeException tenantFailure) {
            log.warn("RecordInfo租户恢复扫描失败: tenantId={}, error={}", tenantId,
                    SensitiveLogSanitizer.sanitize(tenantFailure.getMessage()));
        }
        withTenantOnly(tenantId, () -> {
            try {
                queries.pruneExpiredActiveQueries(MAX_DELIVERIES_PER_TENANT);
            } catch (RuntimeException pruneFailure) {
                log.warn("RecordInfo active registry修复失败: tenantId={}, error={}", tenantId,
                        SensitiveLogSanitizer.sanitize(pruneFailure.getMessage()));
            }
        });
        try {
            queries.retireTenantIfInactive(registration);
        } catch (RuntimeException cleanupFailure) {
            log.warn("RecordInfo空租户注册清理失败: tenantId={}, error={}", tenantId,
                    SensitiveLogSanitizer.sanitize(cleanupFailure.getMessage()));
        }
    }

    private void warnOnUnsupportedBacklog(long registrySize) {
        if (registrySize > DEFAULT_SUPPORTED_ACTIVE_TENANTS) {
            if (capacityWarningLogged.compareAndSet(false, true)) {
                log.warn("RecordInfo活跃租户超过默认恢复窗口容量: activeTenants={}, supported={}",
                        registrySize, DEFAULT_SUPPORTED_ACTIVE_TENANTS);
            }
        } else {
            capacityWarningLogged.set(false);
        }
    }

    private void withTenantOnly(long tenantId, Runnable action) {
        Map<String, String> previousContext = new HashMap<>(ContextUtil.getLocalMap());
        Map<String, String> previousMdc = MDC.getCopyOfContextMap();
        TenantSipConfig previousSip = TenantSipConfigHolder.get();
        try {
            ContextUtil.remove();
            MDC.clear();
            TenantSipConfigHolder.remove();
            ContextUtil.setTenantId(tenantId);
            ContextUtil.setLogTraceId(IdUtil.fastSimpleUUID());
            action.run();
        } finally {
            ContextUtil.remove();
            MDC.clear();
            TenantSipConfigHolder.remove();
            if (!previousContext.isEmpty()) {
                ContextUtil.setLocalMap(new HashMap<>(previousContext));
            }
            if (previousMdc != null) MDC.setContextMap(new HashMap<>(previousMdc));
            if (previousSip != null) TenantSipConfigHolder.set(previousSip);
        }
    }
}
