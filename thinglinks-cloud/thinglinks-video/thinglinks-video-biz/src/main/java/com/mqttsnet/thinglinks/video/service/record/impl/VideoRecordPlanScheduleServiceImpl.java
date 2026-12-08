package com.mqttsnet.thinglinks.video.service.record.impl;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.StrUtil;
import com.baomidou.dynamic.datasource.annotation.DS;
import com.mqttsnet.basic.cache.lock.DistributedLock;
import com.mqttsnet.basic.context.ContextConstants;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.thinglinks.common.constant.DsConstant;
import com.mqttsnet.thinglinks.common.lock.video.VideoLockKeyBuilder;
import com.mqttsnet.thinglinks.video.dto.media.stream.StreamInfo;
import com.mqttsnet.thinglinks.video.dto.media.VideoMediaServerResultDTO;
import com.mqttsnet.thinglinks.video.enumeration.stream.InviteSessionTypeEnum;
import com.mqttsnet.thinglinks.video.manager.record.DeviceRecordStateManager;
import com.mqttsnet.thinglinks.video.manager.stream.StreamInfoManager;
import com.mqttsnet.thinglinks.video.entity.record.VideoRecordPlan;
import com.mqttsnet.thinglinks.video.record.common.RecordScheduleResult;
import com.mqttsnet.thinglinks.video.record.common.RecordScheduleRule;
import com.mqttsnet.thinglinks.video.service.media.VideoMediaServerService;
import com.mqttsnet.thinglinks.video.service.anytenant.ZlmMediaServerOpenAnyTenantService;
import com.mqttsnet.thinglinks.video.service.record.ChannelRecordControlService;
import com.mqttsnet.thinglinks.video.service.record.VideoRecordPlanScheduleService;
import com.mqttsnet.thinglinks.video.service.record.VideoRecordPlanService;
import com.mqttsnet.thinglinks.video.service.stream.ChannelStreamLifecycleService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

/**
 * 录像计划调度服务实现。
 * <p>
 * 核心逻辑：
 * <ol>
 *   <li>查询 planStatus=1 的活跃计划</li>
 *   <li>解析 scheduleRule JSON 判断当前时间是否在录制窗口</li>
 *   <li>对每个计划加分布式锁，防止集群重复触发</li>
 *   <li>云端录像(planType=1)：调用 ZLM startRecord/stopRecord</li>
 *   <li>设备端录像(其余取值)：向设备下发 RecordCmd，由设备用自己的存储录像</li>
 * </ol>
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-04-06
 */
@Slf4j
@RequiredArgsConstructor
@Service
@DS(DsConstant.BASE_TENANT)
public class VideoRecordPlanScheduleServiceImpl implements VideoRecordPlanScheduleService {

    /**
     * 计划类型：云端录像。
     * <p>其余取值（含缺省）都按设备端录像处理，与 {@code video_record_plan.plan_type} 字典一致。
     */
    private static final int PLAN_TYPE_CLOUD = 1;

    private final VideoRecordPlanService videoRecordPlanService;
    private final VideoMediaServerService videoMediaServerService;
    private final ZlmMediaServerOpenAnyTenantService zlmMediaServerOpenAnyTenantService;
    private final DistributedLock distributedLock;

    private final StreamInfoManager streamInfoManager;

    private final DeviceRecordStateManager deviceRecordStateManager;

    /** 协议层实现只在 video-server 里存在，执行方拿到的是走内网调用的适配器 */
    private final ObjectProvider<ChannelStreamLifecycleService> streamLifecycleProvider;

    /** 同上：设备控制命令的构造与发送在协议层，执行方走内网调用 */
    private final ObjectProvider<ChannelRecordControlService> recordControlProvider;

    @Override
    public RecordScheduleResult executeSchedule(Long tenantId) {
        requirePositive(tenantId, "tenantId");
        Map<String, String> originalContext = new HashMap<>(ContextUtil.getLocalMap());
        Map<String, String> originalMdc = MDC.getCopyOfContextMap();
        try {
            ContextUtil.remove();
            MDC.clear();
            ContextUtil.setTenantId(tenantId);
            MDC.put(ContextConstants.TENANT_ID_HEADER, String.valueOf(tenantId));
            List<VideoRecordPlan> activePlans = videoRecordPlanService.listActivePlans();
            int processed = 0;
            int succeeded = 0;
            int skipped = 0;
            int failed = 0;
            LocalDateTime now = LocalDateTime.now();
            if (CollUtil.isEmpty(activePlans)) {
                log.debug("租户 {} 无启用的录像计划", tenantId);
            } else {
                log.info("录像计划调度开始: tenantId={}, activePlans={}", tenantId, activePlans.size());
                for (VideoRecordPlan plan : activePlans) {
                    processed++;
                    try {
                        switch (executePlanWithLock(plan, now)) {
                            case SUCCEEDED -> succeeded++;
                            case SKIPPED -> skipped++;
                            case FAILED -> failed++;
                        }
                    } catch (RuntimeException planFailure) {
                        failed++;
                        log.warn("录像计划执行异常: tenantId={}, planId={}, errorType={}",
                                tenantId, plan == null ? null : plan.getId(),
                                planFailure.getClass().getSimpleName());
                    }
                }
            }
            return new RecordScheduleResult(processed, succeeded, skipped, failed);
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

    /**
     * 窗口内没有现成的流时主动拉一路。
     * <p>
     * 窗口结束<b>不</b>主动停流：这一路可能同时有人在实时观看，停掉就把画面掐了；
     * 真正没人看的流由 ZLM 的 {@code on_stream_none_reader} 回调按既有逻辑回收。
     */
    private Optional<StreamInfo> ensureLiveStream(VideoRecordPlan plan) {
        ChannelStreamLifecycleService lifecycle = streamLifecycleProvider.orderedStream()
                .findFirst().orElse(null);
        if (lifecycle == null) {
            log.warn("本进程没有可用的拉流通道，无法为录像拉起实时流: planId={}", plan.getId());
            return Optional.empty();
        }
        return lifecycle.ensureLiveStream(
                plan.getDeviceIdentification(), plan.getChannelIdentification());
    }

    private static void requirePositive(Long value, String name) {
        if (value == null || value <= 0L) {
            throw new IllegalArgumentException(name + " must be positive");
        }
    }

    /**
     * 在锁内保留业务执行结果，避免锁实现将回调异常转成“未获得锁”，从而误计为跳过。
     */
    private PlanExecutionResult executePlanWithLock(VideoRecordPlan plan, LocalDateTime now) {
        CacheKey lockKey = VideoLockKeyBuilder.forRecordPlanExecute(plan.getId());
        var lockResult = distributedLock.tryLockAndRun(
                lockKey.getKey(), lockKey.getExpire().getSeconds(), TimeUnit.SECONDS,
                () -> {
                    try {
                        return doExecutePlan(plan, now);
                    } catch (RuntimeException planFailure) {
                        log.warn("录像计划执行异常: tenantId={}, planId={}, errorType={}",
                                ContextUtil.getTenantId(), plan.getId(),
                                planFailure.getClass().getSimpleName());
                        return PlanExecutionResult.FAILED;
                    }
                });
        if (!lockResult.isLocked()) {
            // 锁被别的实例占着：本实例这一轮没执行，算跳过而不是成功
            log.debug("录像计划正在被其他实例执行: planId={}", plan.getId());
            return PlanExecutionResult.SKIPPED;
        }
        return lockResult.getResult();
    }

    /**
     * 区分状态变更成功、没有执行操作与操作失败；缺少执行条件时保留既有跳过策略。
     */
    private PlanExecutionResult doExecutePlan(VideoRecordPlan plan, LocalDateTime now) {
        boolean inWindow = isInRecordWindow(plan, now);

        if (plan.getPlanType() != null && plan.getPlanType() == PLAN_TYPE_CLOUD) {
            // 云端录像要落在某个流媒体节点上，节点缺失时这条计划什么也做不了
            if (StrUtil.isBlank(plan.getMediaIdentification())) {
                log.warn("云端录像计划缺少流媒体标识: planId={}", plan.getId());
                return PlanExecutionResult.SKIPPED;
            }
            VideoMediaServerResultDTO mediaServer =
                    videoMediaServerService.getVideoMediaServerResultDTO(plan.getMediaIdentification());
            if (mediaServer == null) {
                log.warn("未找到流媒体服务器: planId={}, mediaIdentification={}",
                        plan.getId(), plan.getMediaIdentification());
                return PlanExecutionResult.SKIPPED;
            }
            return handleCloudRecord(plan, mediaServer, inWindow);
        }
        // 设备端录像由设备自己存盘，不经过流媒体节点，所以这条路径不校验 mediaIdentification
        return handleDeviceRecord(plan, inWindow);
    }

    /**
     * 设备端录像：只在窗口边界各下发一次命令。
     * <p>
     * 与云端录像的关键差别是"录没录"查不到——国标只有 RecordCmd 这一个开关，没有对应的查询命令。
     * 状态因此由平台自己记在 {@link DeviceRecordStateManager}，否则调度每轮都要重发一次命令，
     * 每次还要等一轮 SIP 应答。
     * <p>
     * 状态只在设备确认收到命令之后才翻转：下发失败时保持原状，下一轮自然重试，
     * 不会出现"平台以为已经开录、其实一条命令都没到设备"。
     */
    private PlanExecutionResult handleDeviceRecord(VideoRecordPlan plan, boolean inWindow) {
        if (StrUtil.isBlank(plan.getDeviceIdentification())
                || StrUtil.isBlank(plan.getChannelIdentification())) {
            log.warn("设备端录像计划未绑定通道，无法确定录哪一路: planId={}", plan.getId());
            return PlanExecutionResult.SKIPPED;
        }

        ChannelRecordControlService recordControl = recordControlProvider.orderedStream()
                .findFirst().orElse(null);
        if (recordControl == null) {
            log.warn("本进程没有可用的设备控制通道，无法下发设备端录像: planId={}", plan.getId());
            return PlanExecutionResult.SKIPPED;
        }

        boolean recording = deviceRecordStateManager.isRecording(plan.getId());
        if (inWindow == recording) {
            if (inWindow) {
                // 长窗口里续期，避免 TTL 先到期、状态丢了又重发一次开始命令
                deviceRecordStateManager.markRecording(plan.getId());
            }
            // 状态已经是目标态，本轮没有改动
            return PlanExecutionResult.SKIPPED;
        }

        boolean issued = recordControl.setDeviceRecording(
                plan.getDeviceIdentification(), plan.getChannelIdentification(), inWindow);
        if (!issued) {
            // 说明白：本轮设备侧状态没被改动，而不是悄悄跳过让用户以为在录
            log.warn("设备端录像{}下发失败，下一轮重试: planId={}, device={}, channel={}",
                    inWindow ? "开始" : "停止", plan.getId(),
                    plan.getDeviceIdentification(), plan.getChannelIdentification());
            return PlanExecutionResult.FAILED;
        }

        if (inWindow) {
            deviceRecordStateManager.markRecording(plan.getId());
        } else {
            deviceRecordStateManager.clearRecording(plan.getId());
        }
        log.info("设备端录像{}成功: planId={}, device={}, channel={}",
                inWindow ? "开始" : "停止", plan.getId(),
                plan.getDeviceIdentification(), plan.getChannelIdentification());
        return PlanExecutionResult.SUCCEEDED;
    }

    /**
     * ZLM 明确拒绝开始或停止时计为失败，已经处于目标状态时正常跳过。
     */
    private PlanExecutionResult handleCloudRecord(VideoRecordPlan plan, VideoMediaServerResultDTO mediaServer,
                                                  boolean inWindow) {
        if (StrUtil.isBlank(plan.getDeviceIdentification())
                || StrUtil.isBlank(plan.getChannelIdentification())) {
            log.warn("云端录像计划未绑定通道，无法确定录哪一路: planId={}", plan.getId());
            return PlanExecutionResult.SKIPPED;
        }

        // ZLM 的 startRecord 是按 app/stream 作用在"某一路正在推的流"上的。
        // 流名由 SSRC 生成、不能从设备+通道推导，只能取实时点播建立会话时缓存下来的那一份。
        Optional<StreamInfo> liveStream = streamInfoManager.get(
                plan.getDeviceIdentification(), plan.getChannelIdentification(),
                InviteSessionTypeEnum.PLAY.getValue());
        if (liveStream.isEmpty() && inWindow) {
            // 录像计划的语义是"窗口内即使没人看也要录"，所以这里主动把流拉起来。
            // 拉流是幂等的：已有会话会被复用，不会每 30 秒重发一次 INVITE。
            liveStream = ensureLiveStream(plan);
        }
        if (liveStream.isEmpty()) {
            if (inWindow) {
                // 说明白：本轮什么也没录，而不是悄悄跳过让用户以为在录
                log.warn("录像窗口内且拉流未成功，本轮跳过: planId={}, device={}, channel={}",
                        plan.getId(), plan.getDeviceIdentification(), plan.getChannelIdentification());
            }
            return PlanExecutionResult.SKIPPED;
        }

        String app = liveStream.get().getApp();
        String stream = liveStream.get().getStream();
        if (StrUtil.isBlank(app) || StrUtil.isBlank(stream)) {
            log.warn("流信息缺少 app/stream，无法录像: planId={}, app={}, stream={}",
                    plan.getId(), app, stream);
            return PlanExecutionResult.SKIPPED;
        }

        boolean recording = Boolean.TRUE.equals(
                zlmMediaServerOpenAnyTenantService.isRecording(mediaServer, app, stream));
        if (inWindow) {
            if (recording) {
                // 已经在录，本轮不需要改动
                return PlanExecutionResult.SKIPPED;
            }
            String recordFormat = StrUtil.blankToDefault(plan.getRecordFormat(), "mp4");
            int segmentDuration = plan.getSegmentDuration() != null ? plan.getSegmentDuration() : 3600;
            boolean started = Boolean.TRUE.equals(zlmMediaServerOpenAnyTenantService.startRecord(
                    mediaServer, app, stream, recordFormat, segmentDuration));
            log.info("云端录像启动{}: planId={}, app={}, stream={}, format={}, segment={}s",
                    started ? "成功" : "失败", plan.getId(), app, stream, recordFormat, segmentDuration);
            return started ? PlanExecutionResult.SUCCEEDED : PlanExecutionResult.FAILED;
        } else if (recording) {
            boolean stopped = Boolean.TRUE.equals(
                    zlmMediaServerOpenAnyTenantService.stopRecord(mediaServer, app, stream));
            log.info("云端录像停止{}: planId={}, app={}, stream={}",
                    stopped ? "成功" : "失败", plan.getId(), app, stream);
            return stopped ? PlanExecutionResult.SUCCEEDED : PlanExecutionResult.FAILED;
        }
        // 不在窗口内且本来就没在录：这条计划这一轮没有该做的事
        return PlanExecutionResult.SKIPPED;
    }

    private enum PlanExecutionResult {
        SUCCEEDED, SKIPPED, FAILED
    }

    /**
     * 当前时刻是否落在计划的录制窗口内，规则格式见 {@link RecordScheduleRule}。
     * <p>规则无效时按不在窗口处理：录像要占存储和带宽，看不懂规则时兜底必须是不录，而不是全天录。
     */
    private boolean isInRecordWindow(VideoRecordPlan plan, LocalDateTime now) {
        try {
            return RecordScheduleRule.isInWindow(plan.getScheduleRule(), now);
        } catch (IllegalArgumentException invalidRule) {
            log.warn("调度规则无效，本计划不录制: planId={}, reason={}", plan.getId(), invalidRule.getMessage());
            return false;
        }
    }
}
