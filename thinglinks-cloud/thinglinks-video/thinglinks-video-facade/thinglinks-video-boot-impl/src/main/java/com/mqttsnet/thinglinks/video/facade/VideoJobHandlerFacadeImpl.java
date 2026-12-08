package com.mqttsnet.thinglinks.video.facade;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.utils.ArgumentAssert;
import com.mqttsnet.thinglinks.video.service.device.DeviceKeepaliveTimeoutService;
import com.mqttsnet.thinglinks.video.device.common.DeviceKeepaliveResult;
import com.mqttsnet.thinglinks.video.service.device.VideoSipConfigService;
import com.mqttsnet.thinglinks.video.media.common.MediaHeartbeatResult;
import com.mqttsnet.thinglinks.video.record.common.RecordCleanupResult;
import com.mqttsnet.thinglinks.video.record.common.RecordUploadRetryResult;
import com.mqttsnet.thinglinks.video.record.common.RecordScheduleResult;
import com.mqttsnet.thinglinks.video.service.media.VideoMediaHeartbeatService;
import com.mqttsnet.thinglinks.video.service.record.VideoRecordFileService;
import com.mqttsnet.thinglinks.video.service.record.VideoRecordPlanScheduleService;
import com.mqttsnet.thinglinks.video.service.ssrc.SsrcPoolReconcileService;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.Map;

/**
 * Video 调度任务 Facade 实现（boot-impl 本地调用版本）
 * <p>
 * 由 iot-executor 进程加载本类。常规任务直接调用本地 video-biz Service；
 * 设备订阅续订由计划器按部署装配选择远程 HTTP Interface 或本地门面。
 * </p>
 *
 * @author mqttsnet
 * @date 2026-04-05
 */
@Service
@Slf4j
public class VideoJobHandlerFacadeImpl implements VideoJobHandlerFacade {

    static final String OUTBOUND_RECOVERY_REMOTE_BEAN = "videoOutboundRtpRecoveryOpenInnerRemoteFacade";

    private final VideoMediaHeartbeatService videoMediaHeartbeatService;
    private final VideoRecordPlanScheduleService videoRecordPlanScheduleService;
    private final VideoRecordFileService videoRecordFileService;
    private final VideoSipConfigService videoSipConfigService;
    private final DeviceKeepaliveTimeoutService deviceKeepaliveTimeoutService;
    private final SsrcPoolReconcileService ssrcPoolReconcileService;
    private final DeviceSubscriptionRefreshPlanner deviceSubscriptionRefreshPlanner;
    private final ObjectProvider<VideoOutboundRtpRecoveryOpenInnerFacade>
            outboundRecoveryFacadeProvider;

    @Autowired
    public VideoJobHandlerFacadeImpl(
            VideoMediaHeartbeatService videoMediaHeartbeatService,
            VideoRecordPlanScheduleService videoRecordPlanScheduleService,
            VideoRecordFileService videoRecordFileService,
            VideoSipConfigService videoSipConfigService,
            DeviceKeepaliveTimeoutService deviceKeepaliveTimeoutService,
            SsrcPoolReconcileService ssrcPoolReconcileService,
            DeviceSubscriptionRefreshPlanner deviceSubscriptionRefreshPlanner,
            @Qualifier(OUTBOUND_RECOVERY_REMOTE_BEAN)
            ObjectProvider<VideoOutboundRtpRecoveryOpenInnerFacade>
                    outboundRecoveryFacadeProvider) {
        this.videoMediaHeartbeatService = videoMediaHeartbeatService;
        this.videoRecordPlanScheduleService = videoRecordPlanScheduleService;
        this.videoRecordFileService = videoRecordFileService;
        this.videoSipConfigService = videoSipConfigService;
        this.deviceKeepaliveTimeoutService = deviceKeepaliveTimeoutService;
        this.ssrcPoolReconcileService = ssrcPoolReconcileService;
        this.deviceSubscriptionRefreshPlanner = deviceSubscriptionRefreshPlanner;
        this.outboundRecoveryFacadeProvider = outboundRecoveryFacadeProvider;
    }

    @Override
    public R<?> zlmMediaServerHeartbeat(Long tenantId) {
        ArgumentAssert.notNull(tenantId, "tenantId cannot be null");
        log.info("ZLM 心跳检测开始 tenantId={}", tenantId);
        MediaHeartbeatResult result = videoMediaHeartbeatService.zlmHeartbeat(tenantId);
        if (result == null) {
            return R.fail("ZLM 心跳检测未返回结果");
        }
        log.info("ZLM 心跳检测完成 tenantId={}, processed={}, succeeded={}, failed={}",
                tenantId, result.processed(), result.succeeded(), result.failed());
        if (result.failed() > 0) {
            return R.fail("ZLM 心跳检测部分失败: failed=" + result.failed());
        }
        return R.success(result);
    }

    @Override
    public R<?> ablMediaServerHeartbeat(Long tenantId) {
        ArgumentAssert.notNull(tenantId, "tenantId cannot be null");
        log.info("ABL 心跳检测开始 tenantId={}", tenantId);
        MediaHeartbeatResult result = videoMediaHeartbeatService.ablHeartbeat(tenantId);
        if (result == null) {
            return R.fail("ABL 心跳检测未返回结果");
        }
        log.info("ABL 心跳检测完成 tenantId={}, processed={}, succeeded={}, failed={}",
                tenantId, result.processed(), result.succeeded(), result.failed());
        if (result.failed() > 0) {
            return R.fail("ABL 心跳检测部分失败: failed=" + result.failed());
        }
        return R.success(result);
    }

    @Override
    public R<?> executeRecordPlanSchedule(Long tenantId) {
        ArgumentAssert.notNull(tenantId, "tenantId cannot be null");
        Map<String, String> originalContext = new HashMap<>(ContextUtil.getLocalMap());
        Map<String, String> originalMdc = MDC.getCopyOfContextMap();
        try {
            log.info("录像计划调度执行 tenantId={}", tenantId);
            final RecordScheduleResult result;
            try {
                result = videoRecordPlanScheduleService.executeSchedule(tenantId);
            } catch (RuntimeException unexpectedFailure) {
                log.warn("录像计划调度异常 tenantId={}, errorType={}",
                        tenantId, unexpectedFailure.getClass().getSimpleName());
                return R.fail("录像计划调度失败");
            }
            if (result == null) {
                return R.fail("录像计划调度未返回结果");
            }
            log.info("录像计划调度完成 tenantId={}, processed={}, succeeded={}, skipped={}, failed={}",
                    tenantId, result.processed(), result.succeeded(), result.skipped(), result.failed());
            if (result.failed() > 0) {
                return R.fail("录像计划调度部分失败: failed=" + result.failed());
            }
            return R.success(result);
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

    @Override
    public R<?> cleanExpiredRecordFiles(Long tenantId) {
        ArgumentAssert.notNull(tenantId, "tenantId cannot be null");
        Map<String, String> originalContext = new HashMap<>(ContextUtil.getLocalMap());
        Map<String, String> originalMdc = MDC.getCopyOfContextMap();
        try {
            log.info("过期录像文件清理 tenantId={}", tenantId);
            final RecordCleanupResult result;
            try {
                result = videoRecordFileService.cleanExpiredFiles(tenantId);
            } catch (RuntimeException unexpectedFailure) {
                log.warn("过期录像文件清理异常 tenantId={}, errorType={}",
                        tenantId, unexpectedFailure.getClass().getSimpleName());
                return R.fail("过期录像文件清理失败");
            }
            if (result == null) {
                return R.fail("过期录像文件清理未返回结果");
            }
            log.info("过期录像文件清理完成 tenantId={}, processed={}, succeeded={}, failed={}, deletedCount={}",
                    tenantId, result.processed(), result.succeeded(), result.failed(), result.cleaned());

            // 孤儿录像（plan_id 为空）按计划遍历永远选不中，挂在同一个任务里单独收一次。
            // 结果分开统计：上面那个 processed 是计划条数，混在一起会让两件事都读不明白。
            final RecordCleanupResult orphan;
            try {
                orphan = videoRecordFileService.cleanExpiredOrphanFiles(tenantId);
            } catch (RuntimeException unexpectedFailure) {
                log.warn("孤儿录像清理异常 tenantId={}, errorType={}",
                        tenantId, unexpectedFailure.getClass().getSimpleName());
                return R.fail("孤儿录像清理失败");
            }
            log.info("孤儿录像清理完成 tenantId={}, deletedCount={}, failed={}",
                    tenantId, orphan == null ? 0 : orphan.cleaned(),
                    orphan == null ? 1 : orphan.failed());

            int totalFailed = result.failed() + (orphan == null ? 1 : orphan.failed());
            if (totalFailed > 0) {
                return R.fail("过期录像文件清理部分失败: failed=" + totalFailed);
            }
            return R.success(result);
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

    @Override
    public R<?> retryRecordFileUpload(Long tenantId) {
        ArgumentAssert.notNull(tenantId, "tenantId cannot be null");
        Map<String, String> originalContext = new HashMap<>(ContextUtil.getLocalMap());
        Map<String, String> originalMdc = MDC.getCopyOfContextMap();
        try {
            log.info("录像补传 tenantId={}", tenantId);
            final RecordUploadRetryResult result;
            try {
                result = videoRecordFileService.retryPendingUploads(tenantId);
            } catch (RuntimeException unexpectedFailure) {
                log.warn("录像补传异常 tenantId={}, errorType={}",
                        tenantId, unexpectedFailure.getClass().getSimpleName());
                return R.fail("录像补传失败");
            }
            if (result == null) {
                return R.fail("录像补传未返回结果");
            }
            log.info("录像补传完成 tenantId={}, processed={}, succeeded={}, failed={}, localDeleted={}",
                    tenantId, result.processed(), result.succeeded(), result.failed(), result.localDeleted());
            if (result.failed() > 0) {
                return R.fail("录像补传部分失败: failed=" + result.failed());
            }
            return R.success(result);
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

    @Override
    public R<?> refreshMediaServerCache(Long tenantId) {
        ArgumentAssert.notNull(tenantId, "tenantId cannot be null");
        log.info("流媒体服务器缓存刷新 tenantId={}", tenantId);
        MediaHeartbeatResult result = videoMediaHeartbeatService.refreshAll(tenantId);
        if (result == null) {
            return R.fail("流媒体服务器缓存刷新未返回结果");
        }
        log.info("流媒体服务器缓存刷新完成 tenantId={}, processed={}, succeeded={}, failed={}",
                tenantId, result.processed(), result.succeeded(), result.failed());
        if (result.failed() > 0) {
            return R.fail("流媒体服务器缓存刷新部分失败: failed=" + result.failed());
        }
        return R.success(result);
    }

    @Override
    public R<?> refreshSipTenantConfigCache(Long tenantId) {
        ArgumentAssert.notNull(tenantId, "tenantId cannot be null");
        log.info("租户 SIP 配置缓存刷新 tenantId={}", tenantId);
        videoSipConfigService.refreshTenantCache(tenantId);
        return R.success();
    }

    @Override
    public R<?> deviceKeepaliveTimeoutCheck(Long tenantId) {
        ArgumentAssert.notNull(tenantId, "tenantId cannot be null");
        Map<String, String> originalContext = new HashMap<>(ContextUtil.getLocalMap());
        Map<String, String> originalMdc = MDC.getCopyOfContextMap();
        try {
            log.info("设备心跳超时检测 tenantId={}", tenantId);
            final DeviceKeepaliveResult result;
            try {
                result = deviceKeepaliveTimeoutService.checkTimeoutForTenant(tenantId);
            } catch (RuntimeException unexpectedFailure) {
                log.warn("设备心跳超时检测异常 tenantId={}, errorType={}",
                        tenantId, unexpectedFailure.getClass().getSimpleName());
                return R.fail("设备心跳超时检测失败");
            }
            if (result == null) {
                return R.fail("设备心跳超时检测未返回结果");
            }
            log.info("设备心跳超时检测完成 tenantId={}, processed={}, timedOut={}, succeeded={}, failed={}",
                    tenantId, result.processed(), result.timedOut(), result.succeeded(), result.failed());
            if (result.failed() > 0) {
                return R.fail("设备心跳超时检测部分失败: failed=" + result.failed());
            }
            return R.success(result);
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

    @Override
    public R<?> ssrcPoolReconcile(Long tenantId) {
        ArgumentAssert.notNull(tenantId, "tenantId cannot be null");
        Map<String, String> originalContext = new HashMap<>(ContextUtil.getLocalMap());
        Map<String, String> originalMdc = MDC.getCopyOfContextMap();
        try {
            ContextUtil.setTenantId(tenantId);
            log.info("出站RTP会话恢复与SSRC池孤儿对账 tenantId={}", tenantId);
            boolean remoteFailed = false;
            Integer remoteAccepted = null;
            try {
                VideoOutboundRtpRecoveryOpenInnerFacade remote =
                        outboundRecoveryFacadeProvider.getIfAvailable();
                if (remote == null) {
                    remoteFailed = true;
                } else {
                    R<Integer> response = remote.recoverCurrentTenantSessions();
                    if (response == null || !response.getIsSuccess() || response.getData() == null) {
                        remoteFailed = true;
                    } else {
                        remoteAccepted = response.getData();
                    }
                }
            } catch (RuntimeException remoteFailure) {
                remoteFailed = true;
                log.warn("出站RTP远程会话恢复失败: tenantId={}, error={}", tenantId,
                        com.mqttsnet.thinglinks.common.utils.SensitiveLogSanitizer.sanitize(
                                remoteFailure.getMessage()));
            }

            SsrcPoolReconcileService.TenantReconcileResult localResult = null;
            boolean localFailed = false;
            try {
                localResult = ssrcPoolReconcileService.reconcileForTenant(tenantId);
                localFailed = localResult == null || localResult.failed() > 0;
            } catch (RuntimeException localFailure) {
                localFailed = true;
                log.warn("SSRC池本地对账失败: tenantId={}, error={}", tenantId,
                        com.mqttsnet.thinglinks.common.utils.SensitiveLogSanitizer.sanitize(
                                localFailure.getMessage()));
            }
            if (remoteFailed || localFailed) {
                return R.fail("出站RTP恢复或资源对账失败");
            }
            Map<String, Object> result = new HashMap<>();
            result.put("remoteAccepted", remoteAccepted);
            result.put("pool", localResult);
            return R.success(result);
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

    @Override
    public R<?> refreshDeviceSubscription(Long tenantId) {
        ArgumentAssert.notNull(tenantId, "tenantId cannot be null");
        Map<String, String> originalMdc = MDC.getCopyOfContextMap();
        Map<String, String> originalContext = new HashMap<>(ContextUtil.getLocalMap());
        try {
            ContextUtil.setTenantId(tenantId);
            if (!tenantId.equals(ContextUtil.getTenantId())) {
                throw new IllegalStateException("failed to bind tenant context: " + tenantId);
            }
            log.info("GB28181 设备订阅续订扫描 tenantId={}", tenantId);
            final DeviceSubscriptionRefreshPlanner.RefreshResult result;
            try {
                result = deviceSubscriptionRefreshPlanner.refresh(tenantId);
            } catch (RuntimeException unexpectedFailure) {
                log.warn("GB28181 设备订阅续订扫描异常 tenantId={}, errorType={}",
                        tenantId, unexpectedFailure.getClass().getSimpleName());
                return R.fail("设备订阅续订扫描失败");
            }
            if (result == null) {
                return R.fail("设备订阅续订扫描未返回结果");
            }
            log.info("GB28181 设备订阅续订扫描完成 tenantId={}, processed={}, succeeded={}, skipped={}, failed={}",
                    tenantId, result.processed(), result.succeeded(), result.skipped(), result.failed());
            if (result.failed() > 0) {
                return R.fail("设备订阅续订部分失败: failed=" + result.failed());
            }
            return R.success();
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
