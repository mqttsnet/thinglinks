package com.mqttsnet.thinglinks.video.startup;

import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.system.entity.tenant.DefTenant;
import com.mqttsnet.thinglinks.video.service.onvif.OnvifAlarmSubscriptionService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Description:
 * ONVIF 告警订阅重建。
 *
 * <p>必须跑在 video-server 进程里：订阅端点由设备临时分配，只存在于本进程内存，
 * 别的进程即使能读到同一个库，也填不了这份内存状态。
 * <p>不能挂到 XXL-Job 执行器上：执行器进程拿不到这份实现，任务会显示在运行，实际每轮都空跳。
 *
 * <p>与媒体节点心跳那类任务的区别就在这里：那些只读写数据库，放哪个进程都行。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-07
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OnvifAlarmSubscriptionReconciler {

    private final TenantListLoader tenantListLoader;

    private final OnvifAlarmSubscriptionService onvifAlarmSubscriptionService;

    /**
     * 逐租户重建订阅。首次延迟给设备与流媒体留出就绪时间。
     */
    @Scheduled(fixedDelayString = "${video.onvif.alarm-reconcile-interval-ms:300000}",
            initialDelayString = "${video.onvif.alarm-reconcile-initial-delay-ms:60000}")
    public void reconcileAllTenants() {
        List<DefTenant> tenants = tenantListLoader.loadAllTenants("ONVIF 告警订阅重建");
        if (tenants == null) {
            return;
        }
        for (DefTenant tenant : tenants) {
            if (tenant == null || tenant.getId() == null) {
                continue;
            }
            reconcileTenant(tenant.getId());
        }
    }

    /**
     * 重建单个租户，失败只记日志——一个租户的设备问题不能影响其余租户。
     *
     * @param tenantId 租户ID
     */
    private void reconcileTenant(Long tenantId) {
        Map<String, String> originalContext = new HashMap<>(ContextUtil.getLocalMap());
        Map<String, String> originalMdc = MDC.getCopyOfContextMap();
        try {
            ContextUtil.remove();
            MDC.clear();
            ContextUtil.setTenantId(tenantId);
            int created = onvifAlarmSubscriptionService.reconcileSubscriptions();
            if (created > 0) {
                log.info("ONVIF 告警订阅重建: tenantId={}, 新建订阅={}", tenantId, created);
            }
        } catch (RuntimeException failure) {
            log.warn("ONVIF 告警订阅重建失败: tenantId={}, errorType={}",
                    tenantId, failure.getClass().getSimpleName());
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
