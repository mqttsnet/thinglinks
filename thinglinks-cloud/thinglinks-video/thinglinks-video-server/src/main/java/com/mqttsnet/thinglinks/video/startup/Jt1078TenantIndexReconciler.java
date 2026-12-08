package com.mqttsnet.thinglinks.video.startup;

import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.system.entity.tenant.DefTenant;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceService;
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
 * JT/T 1078「终端手机号 → 租户」索引重建。
 *
 * <p>索引平时由建档与删除维护，这个任务只负责补缺口：早于索引机制建档的存量终端没有索引，
 * 直接改库或批量导入的设备也没有。缺了索引的终端一连上来就被判成「平台无此终端」，
 * 而设备档案明明在库里——症状像协议解析问题，实际是路由表缺这一行。
 *
 * <p>放在 video-server 而不是 XXL-Job 里，是因为 1078 信令服务本来就跑在这个进程，
 * 索引在这里重建，重建完立刻对本进程的入站连接生效，不依赖调度中心是否配了任务。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-09
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class Jt1078TenantIndexReconciler {

    private final TenantListLoader tenantListLoader;

    private final VideoDeviceService videoDeviceService;

    /**
     * 逐租户重建。首次延迟给数据源初始化留出时间。
     */
    @Scheduled(fixedDelayString = "${video.jt1078.tenant-index-reconcile-interval-ms:600000}",
            initialDelayString = "${video.jt1078.tenant-index-reconcile-initial-delay-ms:30000}")
    public void reconcileAllTenants() {
        List<DefTenant> tenants = tenantListLoader.loadAllTenants("JT1078 租户索引重建");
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
     * 重建单个租户，失败只记日志——一个租户的数据问题不能影响其余租户。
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
            videoDeviceService.refreshJt1078TenantIndex();
        } catch (RuntimeException failure) {
            log.warn("JT1078 租户索引重建失败: tenantId={}, errorType={}",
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
