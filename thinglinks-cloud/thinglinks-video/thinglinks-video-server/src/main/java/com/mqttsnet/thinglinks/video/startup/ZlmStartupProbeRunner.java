package com.mqttsnet.thinglinks.video.startup;

import cn.hutool.core.util.IdUtil;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.common.utils.SensitiveLogSanitizer;
import com.mqttsnet.thinglinks.system.entity.tenant.DefTenant;
import com.mqttsnet.thinglinks.video.media.common.MediaHeartbeatResult;
import com.mqttsnet.thinglinks.video.service.media.VideoMediaHeartbeatService;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Executor;

/**
 * Schedules a best-effort ZLMediaKit status refresh after video-server starts.
 * The runner itself never performs network I/O and therefore does not delay readiness.
 */
@Slf4j
@Component
public class ZlmStartupProbeRunner implements ApplicationRunner {

    private final TenantListLoader tenantListLoader;
    private final VideoMediaHeartbeatService videoMediaHeartbeatService;
    private final Executor startupProbeExecutor;

    public ZlmStartupProbeRunner(
            TenantListLoader tenantListLoader,
            VideoMediaHeartbeatService videoMediaHeartbeatService,
            @Qualifier(ZlmStartupProbeExecutorConfiguration.EXECUTOR_BEAN)
            Executor startupProbeExecutor) {
        this.tenantListLoader = Objects.requireNonNull(tenantListLoader, "tenantListLoader");
        this.videoMediaHeartbeatService = Objects.requireNonNull(
                videoMediaHeartbeatService, "videoMediaHeartbeatService");
        this.startupProbeExecutor = Objects.requireNonNull(
                startupProbeExecutor, "startupProbeExecutor");
    }

    @Override
    public void run(ApplicationArguments args) {
        try {
            startupProbeExecutor.execute(this::probeAllTenants);
        } catch (RuntimeException submissionFailure) {
            log.warn("ZLM启动探测任务提交失败，忽略: {}",
                    SensitiveLogSanitizer.sanitize(submissionFailure.getMessage()));
        }
    }

    private void probeAllTenants() {
        Map<String, String> originalContext = new HashMap<>(ContextUtil.getLocalMap());
        Map<String, String> originalMdc = MDC.getCopyOfContextMap();
        try {
            // 这个探测是一次性的，错过就再也不探（流媒体状态停留在重启前），
            // 所以取不到租户时由 loader 退避重试，而不是像定时任务那样等下一轮。
            List<DefTenant> tenants = tenantListLoader.loadAllTenants("ZLM启动探测");
            if (tenants == null) {
                return;
            }
            for (DefTenant tenant : tenants) {
                if (tenant == null || tenant.getId() == null || tenant.getId() <= 0L) {
                    log.warn("ZLM启动探测跳过无效租户");
                    continue;
                }
                probeTenant(tenant.getId());
            }
        } finally {
            ContextUtil.remove();
            if (!originalContext.isEmpty()) {
                ContextUtil.setLocalMap(new HashMap<>(originalContext));
            }
            if (originalMdc == null) {
                MDC.clear();
            } else {
                MDC.setContextMap(new HashMap<>(originalMdc));
            }
        }
    }

    private void probeTenant(Long tenantId) {
        Map<String, String> originalContext = new HashMap<>(ContextUtil.getLocalMap());
        Map<String, String> originalMdc = MDC.getCopyOfContextMap();
        try {
            ContextUtil.setTenantId(tenantId);
            ContextUtil.setLogTraceId(IdUtil.fastSimpleUUID());
            MediaHeartbeatResult result = videoMediaHeartbeatService.zlmHeartbeat(tenantId);
            if (result == null) {
                log.warn("ZLM启动探测未返回统计: tenantId={}", tenantId);
                return;
            }
            log.info("ZLM启动探测完成: tenantId={}, processed={}, succeeded={}, failed={}",
                    tenantId, result.processed(), result.succeeded(), result.failed());
        } catch (RuntimeException probeFailure) {
            log.warn("ZLM启动探测失败: tenantId={}, error={}", tenantId,
                    SensitiveLogSanitizer.sanitize(probeFailure.getMessage()));
        } finally {
            ContextUtil.remove();
            if (!originalContext.isEmpty()) {
                ContextUtil.setLocalMap(new HashMap<>(originalContext));
            }
            if (originalMdc == null) {
                MDC.clear();
            } else {
                MDC.setContextMap(new HashMap<>(originalMdc));
            }
        }
    }
}
