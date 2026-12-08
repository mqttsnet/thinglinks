package com.mqttsnet.thinglinks.video.listener;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.concurrent.TimeUnit;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.io.FileUtil;
import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.cache.lock.DistributedLock;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.thinglinks.common.lock.video.VideoLockKeyBuilder;
import com.mqttsnet.thinglinks.context.ContextAwareExecutor;
import com.mqttsnet.thinglinks.video.dto.media.VideoMediaServerResultDTO;
import com.mqttsnet.thinglinks.video.dto.media.zlm.RecordInfo;
import com.mqttsnet.thinglinks.video.dto.record.VideoRecordFileExtendParams;
import com.mqttsnet.thinglinks.video.entity.record.VideoRecordFile;
import com.mqttsnet.thinglinks.video.media.server.event.media.MediaRecordMp4Event;
import com.mqttsnet.thinglinks.video.entity.record.VideoRecordPlan;
import com.mqttsnet.thinglinks.video.enumeration.stream.InviteSessionTypeEnum;
import com.mqttsnet.thinglinks.video.manager.ssrc.SsrcPoolManager;
import com.mqttsnet.thinglinks.video.manager.stream.StreamInfoManager;
import com.mqttsnet.thinglinks.video.service.record.VideoRecordFileService;
import com.mqttsnet.thinglinks.video.service.record.VideoRecordPlanService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.concurrent.ThreadPoolExecutor;

/**
 * 录像文件生成事件监听器。
 * <p>
 * 监听 ZLMediaKit {@code on_record_mp4} Hook 触发的 {@link MediaRecordMp4Event}，
 * 完成以下流程：
 * <ol>
 *   <li>从 ZLM 服务器下载录像文件（通过 ZLM 返回的 URL）</li>
 *   <li>通过 base 的文件服务上传到通用对象存储</li>
 *   <li>获取返回的 fileId</li>
 *   <li>创建 {@link VideoRecordFile} 记录并持久化到数据库</li>
 * </ol>
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-04-05
 */
@Slf4j
@RequiredArgsConstructor
@Component
public class MediaRecordMp4EventListener {

    private final VideoRecordFileService videoRecordFileService;

    private final VideoRecordPlanService videoRecordPlanService;

    private final StreamInfoManager streamInfoManager;
    private final SsrcPoolManager ssrcPoolManager;
    private final DistributedLock distributedLock;
    private final ContextAwareExecutor contextAwareExecutor;
    @Qualifier("videoDefaultExecutor") private final ThreadPoolExecutor videoDefaultExecutor;

    /**
     * 处理录像文件生成事件。
     * <p>
     * 异步执行，避免阻塞 ZLM Hook 回调线程。
     */
    @EventListener
    public void onRecordMp4(MediaRecordMp4Event event) {
        contextAwareExecutor.executeWithContext(() -> {
            doProcessRecord(event);
            return null;
        }, videoDefaultExecutor);
    }

    private void doProcessRecord(MediaRecordMp4Event event) {
        RecordInfo recordInfo = event.getRecordInfo();
        VideoMediaServerResultDTO mediaServer = event.getMediaServer();
        String app = event.getApp();
        String stream = event.getStream();
        String fileName = recordInfo.getFileName();

        log.info("录像文件事件: app={}, stream={}, fileName={}, fileSize={}, timeLenSec={}",
            app, stream, fileName, recordInfo.getFileSize(), recordInfo.getTimeLen());

        // 分布式锁去重，防止集群环境下同一文件被重复处理
        CacheKey lockKey = VideoLockKeyBuilder.forRecordFileSave(requireTenantId(), fileName);
        var lockResult = distributedLock.tryLockAndRun(
                lockKey.getKey(), lockKey.getExpire().getSeconds(), TimeUnit.SECONDS,
                () -> {
                    Long fileId = null;
                    try {
                        fileId = videoRecordFileService.uploadRecordToStorage(
                                mediaServer.getMediaIdentification(), recordInfo.getUrl(), fileName,
                                recordInfo.getFileSize());
                    } catch (Exception e) {
                        log.error("录像文件上传 OSS 失败: fileName={}, errorType={}",
                                fileName, e.getClass().getSimpleName(), e);
                    }
                    // 无论上传是否成功，都保存录像文件元数据记录。上传失败的行 fileId 为空、
                    // 状态停在 0，由补传任务按 extend_params 里的相对路径重来。
                    VideoRecordFile saved = saveRecordFileMetadata(event, recordInfo, mediaServer, fileId);
                    // 本地副本只在对象存储那份确认落库之后才删：反过来就是在没有备份的情况下删原件。
                    if (fileId != null && saved != null && saved.getId() != null) {
                        videoRecordFileService.deleteLocalRecordAndMark(saved.getId(),
                                mediaServer.getMediaIdentification(), event.getApp(),
                                event.getStream(), recordInfo.getUrl());
                    }
                    return null;
                });
        if (!lockResult.isLocked()) {
            log.debug("录像文件正在被其他实例处理: fileName={}", fileName);
        }
    }

    private VideoRecordFile saveRecordFileMetadata(MediaRecordMp4Event event, RecordInfo recordInfo,
                                                  VideoMediaServerResultDTO mediaServer, Long fileId) {
        try {
            LocalDateTime startTime = Instant.ofEpochSecond(recordInfo.getStartTime())
                .atZone(ZoneId.systemDefault())
                .toLocalDateTime();

            int durationSec = (int) Math.ceil(recordInfo.getTimeLen());
            LocalDateTime endTime = startTime.plusSeconds(durationSec);

            String fileName = recordInfo.getFileName();
            String fileFormat = StrUtil.blankToDefault(FileUtil.extName(fileName), "");

            // 反查这段录像归谁：ZLM 只回传 app/stream，设备与通道得自己找回来。
            RecordOwner owner = resolveOwner(event.getApp(), event.getStream(),
                    mediaServer.getMediaIdentification());

            VideoRecordFile recordFile = VideoRecordFile.builder()
                .planId(owner.planId() == null ? event.getPlanId() : owner.planId())
                .deviceIdentification(owner.deviceIdentification())
                .channelIdentification(owner.channelIdentification())
                .streamIdentification(event.getStream())
                .app(event.getApp())
                .mediaIdentification(mediaServer.getMediaIdentification())
                .fileName(fileName)
                .fileId(fileId)
                .fileSize(recordInfo.getFileSize())
                .fileFormat(fileFormat)
                .duration(durationSec)
                .startTime(startTime)
                .endTime(endTime)
                .fileStatus(fileId != null ? 1 : 0)
                // 相对路径必须落库：Hook 报文过后再也拿不到它，补传任务没有它就无从下手。
                .extendParams(VideoRecordFileExtendParams.builder()
                        .zlmRecordUrl(recordInfo.getUrl())
                        .build()
                        .toJsonString())
                .build();

            videoRecordFileService.saveRecordFile(recordFile);
            log.info("录像文件元数据保存成功: fileName={}, fileId={}, stream={}", fileName, fileId, event.getStream());
            return recordFile;
        } catch (Exception e) {
            log.error("保存录像文件元数据失败: fileName={}", recordInfo.getFileName(), e);
            return null;
        }
    }

    /**
     * 取当前租户，缺上下文时直接失败。
     * <p>录像去重锁必须带租户维度：文件名由设备编号与时间拼出，两个租户可能产生同名文件，
     * 共享 key 会让其中一条被当成重复处理直接跳过。上下文由
     * {@link ContextAwareExecutor#executeWithContext} 从 Hook 线程传播过来，
     * 缺失说明传播链断了，此时报错比静默少存一条录像更容易发现。
     */
    /**
     * 按 app/stream 反查所属录像计划。
     * <p>
     * ZLM 的 on_record_mp4 只带 app/stream，流名由 SSRC 生成、反推不出设备与通道；
     * 这里遍历启用中的计划（数量很少），用计划绑定的通道去 StreamInfo 缓存里比对 app/stream。
     * <p>
     * 已知边界：流已经停掉、缓存条目被清理后到达的最后一段录像匹配不上，此时三个字段留空。
     */
    /** 一段录像的归属：计划可以没有，设备通道不能没有——没有就再也找不回来了。 */
    record RecordOwner(Long planId, String deviceIdentification, String channelIdentification) {
    }

    /**
     * 找出这段录像归哪个设备通道。
     * <p>
     * 先按录像计划匹配；匹配不上时用 SSRC 分配表反查——流 ID 就是 SSRC，
     * {@code SsrcPoolManager} 里存着 {@code ssrc → "设备编号:通道编号"}，
     * {@code on_stream_none_reader} 一直用的就是这张表。
     * <p>
     * <b>为什么必须兜这一层</b>：设备通道留空的录像是彻底的孤儿——回放页按设备+通道等值查，
     * 看不到；过期清理按 plan_id 遍历计划，也选不中。库里和对象存储上双泄漏，而且没有任何
     * 入口能把它删掉。计划匹配失败的情形并不罕见：计划刚停用、流是别的途径起的、
     * 平台重启后流缓存被清，都会走到这里。
     */
    private RecordOwner resolveOwner(String app, String stream, String mediaIdentification) {
        VideoRecordPlan plan = resolvePlan(app, stream);
        if (plan != null) {
            return new RecordOwner(plan.getId(), plan.getDeviceIdentification(),
                    plan.getChannelIdentification());
        }
        // 国标：SSRC 分配表；代理拉流（RTSP/ONVIF）：代理授权记录。两侧存的都是「设备编号:通道编号」。
        RecordOwner fromAllocation = resolveOwnerByAllocation(stream, mediaIdentification);
        if (fromAllocation != null) {
            log.info("录像文件未匹配到录像计划，按 SSRC 分配反查到归属: stream={}, device={}, channel={}",
                    stream, fromAllocation.deviceIdentification(), fromAllocation.channelIdentification());
            return fromAllocation;
        }
        RecordOwner fromProxy = parseOwner(
                streamInfoManager.resolveProxyStreamOwner(mediaIdentification, app, stream));
        if (fromProxy != null) {
            log.info("录像文件未匹配到录像计划，按代理授权反查到归属: app={}, stream={}, device={}, channel={}",
                    app, stream, fromProxy.deviceIdentification(), fromProxy.channelIdentification());
            return fromProxy;
        }
        // 走到这里才是真的没救：流已经停了、SSRC 也释放了。留空并记明，别假装有值。
        log.warn("录像文件既无匹配计划也无 SSRC 分配，设备/通道留空（该记录不会出现在回放页，"
                        + "也不会被按计划的过期清理选中，只能由孤儿清理兜底）: app={}, stream={}, media={}",
                app, stream, mediaIdentification);
        return new RecordOwner(null, null, null);
    }

    /** 从 SSRC 分配表反查 {@code "设备编号:通道编号"}；流 ID 即 SSRC。 */
    private RecordOwner resolveOwnerByAllocation(String stream, String mediaIdentification) {
        if (StrUtil.hasBlank(stream, mediaIdentification)) {
            return null;
        }
        try {
            return parseOwner(ssrcPoolManager.getAllAllocations(mediaIdentification).get(stream));
        } catch (Exception lookupFailure) {
            log.warn("SSRC 分配反查失败: stream={}, errorType={}", stream,
                    lookupFailure.getClass().getSimpleName());
            return null;
        }
    }

    /** 解析 {@code "设备编号:通道编号"}；格式不对返回 null，绝不把半截值当成设备编号用。 */
    static RecordOwner parseOwner(String usedBy) {
        if (StrUtil.isBlank(usedBy)) {
            return null;
        }
        int colonIdx = usedBy.indexOf(':');
        if (colonIdx <= 0 || colonIdx == usedBy.length() - 1) {
            return null;
        }
        return new RecordOwner(null, usedBy.substring(0, colonIdx), usedBy.substring(colonIdx + 1));
    }

    private VideoRecordPlan resolvePlan(String app, String stream) {
        if (StrUtil.isBlank(app) || StrUtil.isBlank(stream)) {
            return null;
        }
        List<VideoRecordPlan> plans = videoRecordPlanService.listActivePlans();
        if (CollUtil.isEmpty(plans)) {
            return null;
        }
        for (VideoRecordPlan plan : plans) {
            if (StrUtil.isBlank(plan.getDeviceIdentification())
                    || StrUtil.isBlank(plan.getChannelIdentification())) {
                continue;
            }
            boolean matched = streamInfoManager
                    .get(plan.getDeviceIdentification(), plan.getChannelIdentification(),
                            InviteSessionTypeEnum.PLAY.getValue())
                    .filter(info -> app.equals(info.getApp()) && stream.equals(info.getStream()))
                    .isPresent();
            if (matched) {
                return plan;
            }
        }
        return null;
    }

    private long requireTenantId() {
        Long tenantId = ContextUtil.getTenantId();
        if (tenantId == null) {
            throw BizException.wrap("录像文件保存缺少租户上下文");
        }
        return tenantId;
    }

}
