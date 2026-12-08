package com.mqttsnet.thinglinks.iot.executor.service.jobhandler;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import cn.hutool.core.util.IdUtil;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.iot.executor.service.AbstractTenantJob;
import com.mqttsnet.thinglinks.video.facade.VideoJobHandlerFacade;
import com.xxl.job.core.context.XxlJobHelper;
import com.xxl.job.core.handler.annotation.XxlJob;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

/**
 * Video 模块调度任务处理器
 * <p>
 * 通过 XXL-Job 调度并调用 VideoJobHandlerFacade。常规视频任务由 boot-impl 本地执行，
 * 设备订阅续订由计划器优先通过 cloud-impl HTTP Interface 调用 video-server。
 * 涵盖流媒体心跳检测、录像计划调度、过期录像清理、缓存刷新等。
 * </p>
 *
 * @author mqttsnet
 * @date 2026-04-05
 */
@Component
@Slf4j
public class VideoJob extends AbstractTenantJob {

    @Autowired
    @Lazy
    private VideoJobHandlerFacade videoJobHandlerApi;

    // ==================== ZLM 心跳检测 ====================

    /**
     * ZLM 流媒体服务器心跳检测 & 指标采集
     * <p>建议调度频率：60s</p>
     */
    @XxlJob("zlmMediaServerHeartbeatJobHandler")
    public void zlmMediaServerHeartbeatJobHandler() {
        executeForAllTenants("ZLM心跳检测", videoJobHandlerApi::zlmMediaServerHeartbeat);
    }

    // ==================== ABL 心跳检测 ====================

    /**
     * ABL 流媒体服务器心跳检测 & 指标采集
     * <p>建议调度频率：60s</p>
     */
    @XxlJob("ablMediaServerHeartbeatJobHandler")
    public void ablMediaServerHeartbeatJobHandler() {
        executeForAllTenants("ABL心跳检测", videoJobHandlerApi::ablMediaServerHeartbeat);
    }

    // ==================== 录像计划调度 ====================

    /**
     * 执行录像计划调度
     * <p>扫描启用的计划，按 scheduleRule 触发录像开始/停止。建议调度频率：30s</p>
     */
    @XxlJob("executeRecordPlanScheduleJobHandler")
    public void executeRecordPlanScheduleJobHandler() {
        executeForAllTenants("录像计划调度", videoJobHandlerApi::executeRecordPlanSchedule);
    }

    // ==================== 过期录像清理 ====================

    /**
     * 清理过期录像文件
     * <p>根据录像计划的 retentionDays 删除超期文件。建议调度频率：每天凌晨 02:00</p>
     */
    @XxlJob("cleanExpiredRecordFilesJobHandler")
    public void cleanExpiredRecordFilesJobHandler() {
        executeForAllTenants("过期录像清理", videoJobHandlerApi::cleanExpiredRecordFiles);
    }

    // ==================== 录像补传 ====================

    /**
     * 补传上传失败的录像文件
     * <p>fileId 为空的录像只存在于流媒体节点本地，换台机器就取不到；重新下载上传后
     * 顺带删掉节点上的本地副本。建议调度频率：5min</p>
     */
    @XxlJob("retryRecordFileUploadJobHandler")
    public void retryRecordFileUploadJobHandler() {
        executeForAllTenants("录像补传", videoJobHandlerApi::retryRecordFileUpload);
    }

    // ==================== 流媒体缓存刷新 ====================

    /**
     * 刷新流媒体服务器缓存
     * <p>建议调度频率：5min</p>
     */
    @XxlJob("refreshMediaServerCacheJobHandler")
    public void refreshMediaServerCacheJobHandler() {
        executeForAllTenants("流媒体缓存刷新", videoJobHandlerApi::refreshMediaServerCache);
    }

    // ==================== SIP 配置缓存刷新 ====================

    /**
     * 刷新租户 SIP 配置缓存到 Redis
     * <p>遍历所有租户，将 video_sip_config 表数据同步到全局 Redis Hash。建议调度频率：5min</p>
     */
    @XxlJob("refreshSipTenantConfigCacheJobHandler")
    public void refreshSipTenantConfigCacheJobHandler() {
        executeForAllTenants("SIP配置缓存刷新", videoJobHandlerApi::refreshSipTenantConfigCache);
    }


    // ==================== 设备心跳超时检测 ====================

    /**
     * 设备心跳超时检测
     * <p>从 Redis 缓存扫描在线设备，检测心跳超时并标记离线。建议调度频率：30s</p>
     */
    @XxlJob("deviceKeepaliveTimeoutCheckJobHandler")
    public void deviceKeepaliveTimeoutCheckJobHandler() {
        executeForAllTenants("设备心跳超时检测", videoJobHandlerApi::deviceKeepaliveTimeoutCheck);
    }

    // ==================== 出站会话恢复与 RTP 资源对账 ====================

    /**
     * 出站 RTP durable 会话恢复与资源池孤儿对账
     * <p>
     * 每租户先远程调用 video-server 恢复 durable 会话，再在 executor 本地对账入站 SSRC、
     * 出站 SSRC 与发送端口；两步独立执行并聚合失败。建议实际调度周期为 60s。
     * </p>
     * <p>出站租约保护窗为 165s；周期为 60s、该租户本轮成功且无排队时，回收名义约 225s，
     * 连续失败、远程超时或排队时不存在有限硬上界。</p>
     */
    @XxlJob("ssrcPoolReconcileJobHandler")
    public void ssrcPoolReconcileJobHandler() {
        executeForAllTenants("出站RTP恢复与资源池对账", videoJobHandlerApi::ssrcPoolReconcile);
    }

    // ==================== GB28181 设备订阅续订 ====================

    /**
     * 刷新在线 GB28181 设备的 Catalog/Alarm/MobilePosition 订阅。
     * <p>建议调度频率：300s</p>
     */
    @XxlJob("refreshDeviceSubscriptionJobHandler")
    public void refreshDeviceSubscriptionJobHandler() {
        executeForAllTenants("设备订阅续订", videoJobHandlerApi::refreshDeviceSubscription);
    }

    // ==================== 通用执行方法 ====================

    /**
     * 带计时的执行方法
     *
     * @param tenantId 租户ID
     * @param taskName 任务名称
     * @param action   执行动作
     */
    private boolean executeWithTiming(Long tenantId, String taskName,
                                      Function<Long, R<?>> action) {
        long start = System.currentTimeMillis();
        try {
            log.info("[{}]租户任务开始 tenantId={}", taskName, tenantId);
            XxlJobHelper.log("[{}]租户任务开始 tenantId={}", taskName, tenantId);

            R<?> result = action.apply(tenantId);
            if (result == null || !Boolean.TRUE.equals(result.getIsSuccess())) {
                long cost = System.currentTimeMillis() - start;
                String resultCode = result == null ? "NULL_RESULT" : String.valueOf(result.getCode());
                log.warn("[{}]租户任务失败 tenantId={} | 耗时={}ms | resultCode={}",
                        taskName, tenantId, cost, resultCode);
                XxlJobHelper.log("[{}]租户任务失败 tenantId={} | resultCode={}",
                        taskName, tenantId, resultCode);
                return false;
            }

            long cost = System.currentTimeMillis() - start;
            log.info("[{}]租户任务完成 tenantId={} | 耗时={}ms", taskName, tenantId, cost);
            XxlJobHelper.log("[{}]租户任务完成 tenantId={} | 耗时={}ms", taskName, tenantId, cost);
            return true;
        } catch (Exception e) {
            long cost = System.currentTimeMillis() - start;
            log.error("[{}]租户任务异常 tenantId={} | 耗时={}ms | type={}",
                    taskName, tenantId, cost, e.getClass().getSimpleName());
            XxlJobHelper.log("[{}]租户任务异常 tenantId={} | type={}",
                    taskName, tenantId, e.getClass().getSimpleName());
            return false;
        }
    }

    private void executeForAllTenants(String taskName, Function<Long, R<?>> action) {
        AtomicInteger processed = new AtomicInteger();
        AtomicInteger failed = new AtomicInteger();
        try {
            XxlJobHelper.log("[{}]开始全租户任务", taskName);
            loadTenant((tenant, ignored) -> {
                Long tenantId = tenant.getId();
                processed.incrementAndGet();
                try {
                    ContextUtil.remove();
                    MDC.clear();
                    ContextUtil.setTenantId(tenantId);
                    ContextUtil.setLogTraceId(IdUtil.fastSimpleUUID());
                    if (!executeWithTiming(tenantId, taskName, action)) {
                        failed.incrementAndGet();
                    }
                } finally {
                    ContextUtil.remove();
                    MDC.clear();
                }
            });
            String summary = String.format("%s完成，processed=%d failed=%d",
                    taskName, processed.get(), failed.get());
            if (failed.get() > 0) {
                XxlJobHelper.handleFail(summary);
            } else {
                XxlJobHelper.handleSuccess(summary);
            }
        } catch (Exception e) {
            String type = e.getClass().getSimpleName();
            log.error("[{}]任务启动失败: type={}", taskName, type);
            XxlJobHelper.log("[{}]任务启动失败: type={}", taskName, type);
            XxlJobHelper.handleFail(taskName + "任务启动失败: " + type);
        } finally {
            ContextUtil.remove();
            MDC.clear();
        }
    }
}
