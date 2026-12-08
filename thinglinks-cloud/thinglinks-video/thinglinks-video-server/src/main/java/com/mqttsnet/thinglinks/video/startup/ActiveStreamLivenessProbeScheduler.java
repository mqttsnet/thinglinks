package com.mqttsnet.thinglinks.video.startup;

import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.system.entity.tenant.DefTenant;
import com.mqttsnet.thinglinks.video.manager.stream.LivenessProbeNodeIdentity;
import com.mqttsnet.thinglinks.video.manager.stream.LivenessProbeNodeManager;
import com.mqttsnet.thinglinks.video.service.device.ActiveStreamLivenessProbeService;
import com.mqttsnet.thinglinks.video.service.device.ActiveStreamLivenessProbeService.LivenessProbeSummary;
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
 * 主动拉流设备存活探测的定时入口（ONVIF / RTSP）。
 *
 * <p>这类协议需要独立的存活来源：它们不注册也不发心跳，
 * {@code DeviceKeepaliveTimeoutServiceImpl} 按协议整类跳过，而建档时被直接置为在线，
 * 没有本探测就没有任何一条路径能把它们改回离线。
 *
 * <p><b>为什么跑在 video-server 而不是 XXL-Job 执行器</b>：探测实现依赖
 * {@code OnvifSoapClient} / {@code RtspProbeClient}，它们在 video-biz-protocol，
 * 而 iot-executor 只引 video-boot-impl（boot-impl 又只依赖 video-biz）——
 * 执行器进程的 classpath 上根本没有探测实现，调度过去只会拿不到 bean。
 *
 * <p><b>每个副本各跑一份，靠分片避免重复</b>。本类每轮先把自己注册进节点表，
 * 再由 {@code ActiveStreamLivenessProbe} 按「节点排序后的下标」只探属于自己的设备。
 * 不能改成抢分布式锁只让一个副本干活：ONVIF 探测是 5 秒超时的网络 IO，
 * 设备一多单副本一轮跑不完，分片才能线性摊开。
 *
 * <p><b>拿到租户列表之后才注册自己</b>。注册等于认领一份设备，而一个查不到租户的副本
 * 一台也探不了——先注册的话它会占着分片位空转，它名下那份设备整轮无人探测，
 * 表面上集群更大、实际覆盖更少。
 * 瞬时失败不会把自己挤出分片（其它副本按 registerTime 容忍两轮），
 * 持续失败则自然老化，那份设备由还活着的副本接管。
 * 代价只是新副本晚一轮被看见，比静默漏探划算得多。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-12
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ActiveStreamLivenessProbeScheduler {

    private final TenantListLoader tenantListLoader;

    private final ActiveStreamLivenessProbeService activeStreamLivenessProbeService;

    private final LivenessProbeNodeManager livenessProbeNodeManager;

    private final LivenessProbeNodeIdentity livenessProbeNodeIdentity;

    /**
     * 逐租户探测。首次延迟给设备与流媒体留出就绪时间。
     */
    @Scheduled(fixedDelayString = "${video.liveness-probe.interval-ms:300000}",
            initialDelayString = "${video.liveness-probe.initial-delay-ms:90000}")
    public void probeAllTenants() {
        List<DefTenant> tenants = tenantListLoader.loadAllTenants("主动拉流设备存活探测");
        if (tenants == null) {
            log.warn("主动拉流设备存活探测本轮不注册分片");
            return;
        }

        // 确认自己这轮真能干活了再认领分片。注册失败也继续探：
        // 此时本副本退化成「以为自己是唯一节点」，探全量而不是不探——宁可重复，不可漏探。
        livenessProbeNodeManager.register(livenessProbeNodeIdentity.nodeId());

        for (DefTenant tenant : tenants) {
            if (tenant == null || tenant.getId() == null) {
                continue;
            }
            probeTenant(tenant.getId());
        }
    }

    /**
     * 探测单个租户，失败只记日志——一个租户的设备问题不能影响其余租户。
     *
     * @param tenantId 租户ID
     */
    private void probeTenant(Long tenantId) {
        Map<String, String> originalContext = new HashMap<>(ContextUtil.getLocalMap());
        Map<String, String> originalMdc = MDC.getCopyOfContextMap();
        try {
            ContextUtil.remove();
            MDC.clear();
            ContextUtil.setTenantId(tenantId);
            LivenessProbeSummary summary = activeStreamLivenessProbeService.probeCurrentTenant();
            if (summary != null && summary.hasTransition()) {
                log.info("主动拉流设备存活探测: tenantId={}, 探测={}, 置在线={}, 置离线={}",
                        tenantId, summary.probed(), summary.markedOnline(), summary.markedOffline());
            }
        } catch (RuntimeException failure) {
            log.warn("主动拉流设备存活探测失败: tenantId={}, errorType={}",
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
