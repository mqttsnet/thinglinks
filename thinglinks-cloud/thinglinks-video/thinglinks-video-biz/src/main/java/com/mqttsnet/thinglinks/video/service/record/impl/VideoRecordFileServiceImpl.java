package com.mqttsnet.thinglinks.video.service.record.impl;

import com.baomidou.dynamic.datasource.annotation.DS;
import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.base.service.impl.SuperServiceImpl;
import com.mqttsnet.basic.database.mybatis.conditions.Wraps;
import com.mqttsnet.basic.database.mybatis.conditions.query.LbQueryWrap;
import com.mqttsnet.basic.context.ContextConstants;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.cache.lock.DistributedLock;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.thinglinks.common.constant.DsConstant;
import com.mqttsnet.thinglinks.common.lock.video.VideoLockKeyBuilder;
import com.mqttsnet.thinglinks.common.utils.FileUploadUtils;
import com.mqttsnet.thinglinks.file.enumeration.FileBizType;
import com.mqttsnet.thinglinks.file.facade.FileFacade;
import com.mqttsnet.thinglinks.file.vo.result.FileResultVO;
import com.mqttsnet.thinglinks.video.dto.record.VideoRecordFileExtendParams;
import com.mqttsnet.thinglinks.video.entity.media.VideoMediaServer;
import com.mqttsnet.thinglinks.video.entity.record.VideoRecordFile;
import com.mqttsnet.thinglinks.video.entity.record.VideoRecordPlan;
import com.mqttsnet.thinglinks.video.manager.record.VideoRecordFileManager;
import com.mqttsnet.thinglinks.video.media.common.MediaNodeServiceFactory;
import com.mqttsnet.thinglinks.video.enumeration.media.MediaServerCapabilityEnum;
import com.mqttsnet.thinglinks.video.record.common.RecordCleanupResult;
import com.mqttsnet.thinglinks.video.record.common.RecordUploadRetryResult;
import com.mqttsnet.thinglinks.video.service.media.VideoMediaServerService;
import com.mqttsnet.thinglinks.video.utils.MediaUrlUtils;
import com.mqttsnet.thinglinks.video.vo.result.media.VideoMediaServerResultVO;
import com.mqttsnet.thinglinks.video.service.record.VideoRecordFileService;
import com.mqttsnet.thinglinks.video.service.record.VideoRecordPlanService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;

import cn.hutool.core.io.FileUtil;
import cn.hutool.core.util.IdUtil;
import cn.hutool.http.HttpUtil;
import org.springframework.web.multipart.MultipartFile;

import java.io.File;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * Description:
 * 录像文件业务实现。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-03-30
 */
@DS(DsConstant.BASE_TENANT)
@Slf4j
@RequiredArgsConstructor
@Service
public class VideoRecordFileServiceImpl extends SuperServiceImpl<VideoRecordFileManager, Long, VideoRecordFile> implements VideoRecordFileService {

    private final FileFacade fileFacade;
    private final VideoRecordPlanService videoRecordPlanService;
    private final VideoMediaServerService videoMediaServerService;
    private final MediaNodeServiceFactory mediaNodeServiceFactory;
    private final DistributedLock distributedLock;

    @Override
    public List<VideoRecordFile> listByDeviceAndChannel(String deviceIdentification, String channelIdentification) {
        return superManager.listByDeviceAndChannel(deviceIdentification, channelIdentification);
    }

    @Override
    public List<VideoRecordFile> listByPlanId(Long planId) {
        return superManager.listByPlanId(planId);
    }

    @Override
    public void saveRecordFile(VideoRecordFile recordFile) {
        superManager.save(recordFile);
        log.info("保存录像文件: fileName={}, device={}, channel={}",
                recordFile.getFileName(), recordFile.getDeviceIdentification(), recordFile.getChannelIdentification());
    }

    @Override
    public List<VideoRecordFile> listByDate(String deviceIdentification, String channelIdentification, LocalDate date) {
        return superManager.listByDate(deviceIdentification, channelIdentification, date);
    }

    @Override
    public List<LocalDate> getRecordDates(String deviceIdentification, String channelIdentification, YearMonth month) {
        return superManager.getRecordDates(deviceIdentification, channelIdentification, month);
    }

    @Override
    public String getFileUrl(Long recordFileId) {
        VideoRecordFile recordFile = superManager.getById(recordFileId);
        if (recordFile == null || recordFile.getFileId() == null) {
            log.warn("录像文件不存在或无关联文件: recordFileId={}", recordFileId);
            return null;
        }

        Long fileId = recordFile.getFileId();
        try {
            R<Map<Long, String>> result = fileFacade.findUrlFromDefById(Collections.singletonList(fileId));
            if (result != null && result.getIsSuccess() && result.getData() != null) {
                String url = result.getData().get(fileId);
                if (StrUtil.isNotEmpty(url)) {
                    log.debug("获取录像文件URL成功: recordFileId={}, fileId={}, url={}", recordFileId, fileId, url);
                    return url;
                }
            }
            log.warn("未获取到录像文件URL: recordFileId={}, fileId={}", recordFileId, fileId);
            return null;
        } catch (Exception e) {
            log.error("调用 FileFacade 获取录像文件URL异常: recordFileId={}, fileId={}", recordFileId, fileId, e);
            return null;
        }
    }

    @Override
    public RecordCleanupResult cleanExpiredFiles(Long tenantId) {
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
            int failed = 0;
            int totalCleaned = 0;
            if (activePlans == null) {
                throw new IllegalStateException("active plan query returned null");
            }
            for (VideoRecordPlan plan : activePlans) {
                processed++;
                try {
                    PlanCleanupOutcome outcome = cleanExpiredFilesForPlan(plan);
                    totalCleaned += outcome.cleaned();
                    if (outcome.failed()) {
                        failed++;
                    } else {
                        succeeded++;
                    }
                } catch (RuntimeException planFailure) {
                    failed++;
                    log.warn("过期录像文件计划清理异常: tenantId={}, planId={}, errorType={}",
                            tenantId, plan == null ? null : plan.getId(),
                            planFailure.getClass().getSimpleName());
                }
            }
            log.info("过期录像文件清理完成: tenantId={}, processed={}, succeeded={}, failed={}, cleanedCount={}",
                    tenantId, processed, succeeded, failed, totalCleaned);
            return new RecordCleanupResult(processed, succeeded, failed, totalCleaned);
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

    /** 录像文件状态：2 = 已过期 */
    private static final int FILE_STATUS_EXPIRED = 2;

    private PlanCleanupOutcome cleanExpiredFilesForPlan(VideoRecordPlan plan) {
        if (plan.getRetentionDays() == null || plan.getRetentionDays() <= 0) {
            return new PlanCleanupOutcome(0, false);
        }
        LocalDateTime expireTime = LocalDateTime.now().minusDays(plan.getRetentionDays());

        // 过期判定下推到 SQL：按小时分片、保留 30 天时单条计划就有上千行，
        // 全量捞回来再在内存里逐条比时间既慢又占堆，而且每轮任务都会重扫一遍。
        // file_status 允许为空，NULL != 2 在 SQL 里是 UNKNOWN，必须显式带上 IS NULL 分支，
        // 否则这些行永远清理不到（原来的 Java 写法则会在拆箱时抛 NPE）。
        List<VideoRecordFile> expired = superManager.list(expiredWrap(plan.getId(), expireTime)
                .select(VideoRecordFile::getId, VideoRecordFile::getFileId));
        if (CollUtil.isEmpty(expired)) {
            return new PlanCleanupOutcome(0, false);
        }

        // 先删物理文件再标状态：反过来的话一旦删除失败，这批行已经是"已过期"，
        // 下一轮就选不中它们，OSS 上的文件永远留着，保留天数等于没生效。
        boolean storageFailed = !deleteStoredFiles(plan.getId(), expired);

        VideoRecordFile patch = new VideoRecordFile();
        patch.setFileStatus(FILE_STATUS_EXPIRED);
        if (!superManager.update(patch, expiredWrap(plan.getId(), expireTime))) {
            log.warn("录像文件标记过期未更新: planId={}, 待处理={}", plan.getId(), expired.size());
            return new PlanCleanupOutcome(0, true);
        }
        log.info("过期录像已清理: planId={}, 数量={}, 过期界={}", plan.getId(), expired.size(), expireTime);
        return new PlanCleanupOutcome(expired.size(), storageFailed);
    }

    /**
     * 孤儿录像的保留天数。
     * <p>不跟随任何计划：孤儿本来就是没有计划的那些。取一个明显宽于常见计划保留期的值，
     * 让它只在"确实没人认领、也确实过了很久"时才动手。
     */
    private static final int ORPHAN_RETENTION_DAYS = 30;

    /**
     * 清理不属于任何计划的过期录像。
     * <p>判据只有 plan_id 为空，不看设备通道：设备通道能反查回来（见录像落库那条链路），
     * 但 plan_id 反查不回来——流不是计划起的，就永远不属于任何计划。
     * <p>与按计划清理分开：那个方法的结果是**计划维度**的聚合（processed 指处理了几条计划），
     * 把孤儿当成一条伪计划塞进去会把两件事混在同一个计数里。调度上两者挂同一个任务。
     */
    @Override
    public RecordCleanupResult cleanExpiredOrphanFiles(Long tenantId) {
        requirePositive(tenantId, "tenantId");
        Map<String, String> originalContext = new HashMap<>(ContextUtil.getLocalMap());
        Map<String, String> originalMdc = MDC.getCopyOfContextMap();
        try {
            ContextUtil.remove();
            MDC.clear();
            ContextUtil.setTenantId(tenantId);
            MDC.put(ContextConstants.TENANT_ID_HEADER, String.valueOf(tenantId));
            PlanCleanupOutcome outcome = doCleanExpiredOrphanFiles();
            log.info("孤儿录像清理完成: tenantId={}, cleanedCount={}, failed={}",
                    tenantId, outcome.cleaned(), outcome.failed());
            return new RecordCleanupResult(1, outcome.failed() ? 0 : 1, outcome.failed() ? 1 : 0,
                    outcome.cleaned());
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

    private PlanCleanupOutcome doCleanExpiredOrphanFiles() {
        LocalDateTime expireTime = LocalDateTime.now().minusDays(ORPHAN_RETENTION_DAYS);
        List<VideoRecordFile> expired = superManager.list(orphanExpiredWrap(expireTime)
                .select(VideoRecordFile::getId, VideoRecordFile::getFileId));
        if (CollUtil.isEmpty(expired)) {
            return new PlanCleanupOutcome(0, false);
        }
        // 与按计划清理同一个顺序：先删对象存储那份，再标状态。反过来一旦删失败，
        // 这批行已经是"已过期"，下一轮选不中，文件就永远留着了。
        boolean storageFailed = !deleteStoredFiles(null, expired);
        VideoRecordFile patch = new VideoRecordFile();
        patch.setFileStatus(FILE_STATUS_EXPIRED);
        if (!superManager.update(patch, orphanExpiredWrap(expireTime))) {
            log.warn("孤儿录像标记过期未更新: 待处理={}", expired.size());
            return new PlanCleanupOutcome(0, true);
        }
        log.info("孤儿录像已清理: 数量={}, 过期界={}", expired.size(), expireTime);
        return new PlanCleanupOutcome(expired.size(), storageFailed);
    }

    private LbQueryWrap<VideoRecordFile> orphanExpiredWrap(LocalDateTime expireTime) {
        return Wraps.<VideoRecordFile>lbQ()
                .isNull(VideoRecordFile::getPlanId)
                .lt(VideoRecordFile::getCreatedTime, expireTime)
                .and(w -> w.isNull(VideoRecordFile::getFileStatus)
                        .or().ne(VideoRecordFile::getFileStatus, FILE_STATUS_EXPIRED));
    }

    private LbQueryWrap<VideoRecordFile> expiredWrap(Long planId, LocalDateTime expireTime) {
        return Wraps.<VideoRecordFile>lbQ()
                .eq(VideoRecordFile::getPlanId, planId)
                .lt(VideoRecordFile::getCreatedTime, expireTime)
                .and(w -> w.isNull(VideoRecordFile::getFileStatus)
                        .or().ne(VideoRecordFile::getFileStatus, FILE_STATUS_EXPIRED));
    }

    /** 删除 OSS 上的实体文件；返回是否全部删除成功。没有关联文件的行直接算成功。 */
    private boolean deleteStoredFiles(Long planId, List<VideoRecordFile> expired) {
        List<Long> fileIds = expired.stream()
                .map(VideoRecordFile::getFileId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        if (fileIds.isEmpty()) {
            return true;
        }
        try {
            R<Boolean> deleted = fileFacade.deleteByIds(fileIds);
            if (deleted != null && deleted.getIsSuccess() && Boolean.TRUE.equals(deleted.getData())) {
                return true;
            }
            log.warn("过期录像文件删除失败: planId={}, 文件数={}, msg={}",
                    planId, fileIds.size(), deleted == null ? null : deleted.getMsg());
            return false;
        } catch (Exception e) {
            log.warn("过期录像文件删除异常: planId={}, 文件数={}, errorType={}",
                    planId, fileIds.size(), e.getClass().getSimpleName());
            return false;
        }
    }

    private static void requirePositive(Long value, String name) {
        if (value == null || value <= 0L) {
            throw new IllegalArgumentException(name + " must be positive");
        }
    }

    private record PlanCleanupOutcome(int cleaned, boolean failed) {
    }

    // ======================== 录像补传与本地回收 ========================

    /** 录像文件状态：0 = 录制中（也是"已登记但还没进对象存储"） */
    private static final int FILE_STATUS_PENDING = 0;
    /** 录像文件状态：1 = 已完成 */
    private static final int FILE_STATUS_COMPLETED = 1;
    /** 大段录像的读超时：按 1 小时分片、几百 MB 起步，60s 必然半路断 */
    private static final int DOWNLOAD_READ_TIMEOUT_MS = 600_000;
    /** 首次失败后至少隔这么久才补传，避开 Hook 链路自己还在重试的窗口 */
    private static final int INITIAL_RETRY_DELAY_MINUTES = 5;
    /** 超过这个天数就不再补传：节点上的文件多半已被它自己的保留策略清掉 */
    private static final int RETRY_WINDOW_DAYS = 3;
    /** 单轮最多处理多少条，避免一次任务把节点带宽占满 */
    private static final int RETRY_BATCH_LIMIT = 200;
    /** 退避上限（分钟） */
    private static final long MAX_BACKOFF_MINUTES = 60L;
    /** 节点录像路径里的日期段，用来把相对路径收敛成"日期/文件名" */
    private static final Pattern RECORD_DATE_SEGMENT = Pattern.compile("\\d{4}-\\d{2}-\\d{2}");

    @Override
    public Long uploadRecordToStorage(String mediaIdentification, String zlmRecordUrl, String fileName,
                                      Long expectedSize) {
        if (StrUtil.hasBlank(mediaIdentification, zlmRecordUrl)) {
            throw new IllegalArgumentException("mediaIdentification and zlmRecordUrl are required");
        }
        VideoMediaServerResultVO mediaServer = videoMediaServerService.getOneByMediaIdentification(mediaIdentification);
        if (mediaServer == null) {
            throw new IllegalStateException("media server not found: " + mediaIdentification);
        }
        VideoMediaServer entity = toMediaEntity(mediaServer);
        String downloadUrl = MediaUrlUtils.buildFileUrl(mediaServer.getHost(), mediaServer.getHttpPort(),
                toHttpRecordPath(entity, zlmRecordUrl));
        String safeName = StrUtil.blankToDefault(fileName, "record.mp4");

        // 落临时文件再上传，不把整段 MP4 读进堆：默认分片 3600 秒，一段就是几百 MB 到 GB 级，
        // 几路并发就能把堆打满。
        File tempDir = FileUtil.mkdir(FileUtil.file(FileUtil.getTmpDir(), "thinglinks-video-record"));
        File tempFile = FileUtil.file(tempDir, IdUtil.fastSimpleUUID() + "-" + safeName);
        try {
            // 必须看状态码。流媒体节点对不存在的路径回的是一个 200 字节上下的 HTML 404 页面，
            // 而 writeBody 不管状态码照写不误——不校验的话，那张错误页会被当成录像传上对象存储，
            // 元数据、时长、大小全都还是原来那份的，看上去完全正常，直到有人去点播。
            try (var response = HttpUtil.createGet(downloadUrl)
                    .setConnectionTimeout(10_000)
                    .setReadTimeout(DOWNLOAD_READ_TIMEOUT_MS)
                    .execute()) {
                if (!response.isOk()) {
                    throw new IllegalStateException("record download failed: status=" + response.getStatus()
                            + ", file=" + safeName);
                }
                response.writeBody(tempFile);
            }

            // 再比一次大小。节点声明过这段录像有多大，对不上就说明下回来的不是它，
            // 传上去等于用一份坏数据顶掉本地那份好的——后面紧跟着就是删本地文件。
            long downloaded = FileUtil.size(tempFile);
            if (expectedSize != null && expectedSize > 0 && downloaded != expectedSize) {
                throw new IllegalStateException("record size mismatch: expected=" + expectedSize
                        + ", downloaded=" + downloaded + ", file=" + safeName);
            }

            MultipartFile multipartFile = FileUploadUtils.toMultipartFile(tempFile);
            FileResultVO result = fileFacade.upload(multipartFile, FileBizType.VIDEO_RECORD.getValue(), "", null);
            if (result == null || result.getId() == null) {
                throw new IllegalStateException("file service returned no file id: " + safeName);
            }
            log.info("录像文件上传对象存储成功: fileName={}, fileId={}, size={}",
                    safeName, result.getId(), FileUtil.size(tempFile));
            return result.getId();
        } catch (RuntimeException failure) {
            throw failure;
        } catch (Exception failure) {
            throw new IllegalStateException("record upload failed: " + safeName, failure);
        } finally {
            FileUtil.del(tempFile);
        }
    }

    @Override
    public boolean deleteLocalRecordAndMark(Long recordFileId, String mediaIdentification,
                                            String app, String stream, String zlmRecordUrl) {
        if (recordFileId == null || StrUtil.hasBlank(mediaIdentification, app, stream, zlmRecordUrl)) {
            return false;
        }
        boolean deleted = false;
        try {
            String period = toRecordPeriod(zlmRecordUrl);
            if (period == null) {
                // 解析不出"日期/文件名"就什么都不删。退化成删上一级目录会连带删掉同一天里
                // 还没上传的其他分片，那是拿别人的录像换自己的磁盘。
                log.warn("[录像本地回收] 相对路径解析不出文件段，跳过删除: recordFileId={}, url={}",
                        recordFileId, zlmRecordUrl);
            } else {
                VideoMediaServerResultVO mediaServer =
                        videoMediaServerService.getOneByMediaIdentification(mediaIdentification);
                if (mediaServer == null) {
                    log.warn("[录像本地回收] 流媒体节点不存在，跳过删除: recordFileId={}, media={}",
                            recordFileId, mediaIdentification);
                } else {
                    VideoMediaServer entity = toMediaEntity(mediaServer);
                    var nodeService = mediaNodeServiceFactory.getService(entity);
                    if (!nodeService.supports(MediaServerCapabilityEnum.RECORD_DELETE)) {
                        log.info("[录像本地回收] 节点不支持删除录像，保留本地副本: recordFileId={}, media={}",
                                recordFileId, mediaIdentification);
                    } else {
                        deleted = nodeService.deleteRecordFile(entity, app, stream, period);
                    }
                }
            }
        } catch (Exception failure) {
            log.warn("[录像本地回收] 删除异常，保留本地副本: recordFileId={}, errorType={}",
                    recordFileId, failure.getClass().getSimpleName());
        }
        markLocalDeleted(recordFileId, deleted);
        return deleted;
    }

    @Override
    public RecordUploadRetryResult retryPendingUploads(Long tenantId) {
        requirePositive(tenantId, "tenantId");
        Map<String, String> originalContext = new HashMap<>(ContextUtil.getLocalMap());
        Map<String, String> originalMdc = MDC.getCopyOfContextMap();
        try {
            ContextUtil.remove();
            MDC.clear();
            ContextUtil.setTenantId(tenantId);
            MDC.put(ContextConstants.TENANT_ID_HEADER, String.valueOf(tenantId));

            LocalDateTime now = LocalDateTime.now();
            List<VideoRecordFile> pending = superManager.list(Wraps.<VideoRecordFile>lbQ()
                    .isNull(VideoRecordFile::getFileId)
                    .and(w -> w.isNull(VideoRecordFile::getFileStatus)
                            .or().eq(VideoRecordFile::getFileStatus, FILE_STATUS_PENDING))
                    .gt(VideoRecordFile::getCreatedTime, now.minusDays(RETRY_WINDOW_DAYS))
                    .lt(VideoRecordFile::getCreatedTime, now.minusMinutes(INITIAL_RETRY_DELAY_MINUTES))
                    .orderByAsc(VideoRecordFile::getCreatedTime)
                    .last("limit " + RETRY_BATCH_LIMIT));
            if (CollUtil.isEmpty(pending)) {
                return new RecordUploadRetryResult(0, 0, 0, 0);
            }

            int processed = 0;
            int succeeded = 0;
            int failed = 0;
            int localDeleted = 0;
            long nowMillis = System.currentTimeMillis();
            for (VideoRecordFile record : pending) {
                VideoRecordFileExtendParams params = extendParamsOf(record);
                if (params.getNextRetryTime() != null && params.getNextRetryTime() > nowMillis) {
                    continue;
                }
                processed++;
                if (retryOne(record, params)) {
                    succeeded++;
                    if (deleteLocalRecordAndMark(record.getId(), record.getMediaIdentification(),
                            record.getApp(), record.getStreamIdentification(), params.getZlmRecordUrl())) {
                        localDeleted++;
                    }
                } else {
                    failed++;
                }
            }
            log.info("录像补传完成: tenantId={}, processed={}, succeeded={}, failed={}, localDeleted={}",
                    tenantId, processed, succeeded, failed, localDeleted);
            return new RecordUploadRetryResult(processed, succeeded, failed, localDeleted);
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
     * 补传一条。与 Hook 链路抢同一把按文件名的租户级锁：同一段录像不能被两条路径同时往上传，
     * 否则对象存储上会留下两份，而只有后写的那个 fileId 进得了库。
     */
    private boolean retryOne(VideoRecordFile record, VideoRecordFileExtendParams params) {
        if (StrUtil.isBlank(params.getZlmRecordUrl())) {
            // Hook 那次没留下相对路径（老数据），补传无从下手。记明原因并退避，别每轮都重来。
            recordFailure(record, params, "MISSING_RECORD_URL");
            return false;
        }
        CacheKey lockKey = VideoLockKeyBuilder.forRecordFileSave(
                ContextUtil.getTenantId(), record.getFileName());
        var lockResult = distributedLock.tryLockAndRun(
                lockKey.getKey(), lockKey.getExpire().getSeconds(), TimeUnit.SECONDS,
                () -> {
                    Long fileId = uploadRecordToStorage(record.getMediaIdentification(),
                            params.getZlmRecordUrl(), record.getFileName(), record.getFileSize());
                    VideoRecordFile patch = new VideoRecordFile();
                    patch.setId(record.getId());
                    patch.setFileId(fileId);
                    patch.setFileStatus(FILE_STATUS_COMPLETED);
                    patch.setExtendParams(params.toBuilder()
                            .uploadRetryCount(nextRetryCount(params))
                            .uploadLastErrorType(null)
                            .nextRetryTime(null)
                            .build()
                            .toJsonString());
                    superManager.updateById(patch);
                    return fileId;
                });
        if (lockResult.isSuccess()) {
            return true;
        }
        // 没抢到锁与执行抛异常在 LockRunResult 里都是 locked=false，靠 exception 是否为空区分：
        // 前者说明 Hook 链路正在处理同一段，本轮跳过就行，不该记成失败去累加退避。
        Throwable failure = lockResult.getException();
        if (failure == null) {
            log.debug("录像补传跳过，另一路径正在处理: fileName={}", record.getFileName());
            return false;
        }
        recordFailure(record, params, failure.getClass().getSimpleName());
        return false;
    }

    /** 写回失败次数与下次可重试时间；退避按次数翻倍，封顶 1 小时。 */
    private void recordFailure(VideoRecordFile record, VideoRecordFileExtendParams params, String errorType) {
        int retryCount = nextRetryCount(params);
        long backoffMinutes = Math.min(1L << Math.min(retryCount, 6), MAX_BACKOFF_MINUTES);
        VideoRecordFile patch = new VideoRecordFile();
        patch.setId(record.getId());
        patch.setExtendParams(params.toBuilder()
                .uploadRetryCount(retryCount)
                .uploadLastErrorType(errorType)
                .nextRetryTime(System.currentTimeMillis() + backoffMinutes * 60_000L)
                .build()
                .toJsonString());
        superManager.updateById(patch);
        log.warn("录像补传失败: recordFileId={}, fileName={}, 第{}次, errorType={}, 下次{}分钟后",
                record.getId(), record.getFileName(), retryCount, errorType, backoffMinutes);
    }

    private int nextRetryCount(VideoRecordFileExtendParams params) {
        return params.getUploadRetryCount() == null ? 1 : params.getUploadRetryCount() + 1;
    }

    private VideoRecordFileExtendParams extendParamsOf(VideoRecordFile record) {
        VideoRecordFileExtendParams params =
                VideoRecordFileExtendParams.fromJson(record == null ? null : record.getExtendParams());
        return params == null ? VideoRecordFileExtendParams.builder().build() : params;
    }

    /** 只改 localFileDeleted 一个字段，其余扩展参数原样保留。 */
    private void markLocalDeleted(Long recordFileId, boolean deleted) {
        try {
            VideoRecordFile current = superManager.getById(recordFileId);
            if (current == null) {
                return;
            }
            VideoRecordFile patch = new VideoRecordFile();
            patch.setId(recordFileId);
            patch.setExtendParams(extendParamsOf(current).toBuilder()
                    .localFileDeleted(deleted)
                    .build()
                    .toJsonString());
            superManager.updateById(patch);
        } catch (RuntimeException failure) {
            log.warn("[录像本地回收] 回写删除标记失败: recordFileId={}, errorType={}",
                    recordFileId, failure.getClass().getSimpleName());
        }
    }

    /**
     * 把回调里的录像相对路径转成能直接下载的 HTTP 路径。
     * <p>
     * 回调里的 {@code url} 是相对**录像存放目录**的，而 HTTP 服务的根是另一个目录，两者之间通常还差一层。
     * 直接拿回调的 url 去下载会 404，而节点对 404 回的是一张 HTML 错误页——不校验就会把那张页面
     * 当成录像存进对象存储。差的这一层按节点自己的配置算出来，不写死目录名：
     * {@code protocol.mp4_save_path} 相对 {@code http.rootPath} 的部分就是它。
     * <p>取不到配置时原样返回，由调用方的状态码与大小校验兜底。
     */
    private String toHttpRecordPath(VideoMediaServer mediaServer, String zlmRecordUrl) {
        try {
            var config = mediaNodeServiceFactory.getService(mediaServer).getServerConfig(mediaServer);
            var items = config == null ? null : config.getJSONArray("data");
            if (items == null || items.isEmpty()) {
                return zlmRecordUrl;
            }
            var node = items.getJSONObject(0);
            String prefix = relativizePath(node.getString("http.rootPath"),
                    node.getString("protocol.mp4_save_path"));
            return StrUtil.isBlank(prefix) ? zlmRecordUrl : prefix + "/" + zlmRecordUrl;
        } catch (Exception configFailure) {
            log.warn("[录像下载] 读取节点录像路径配置失败，按原始相对路径下载: errorType={}",
                    configFailure.getClass().getSimpleName());
            return zlmRecordUrl;
        }
    }

    /** {@code savePath} 位于 {@code rootPath} 之下时返回两者之差，否则返回空。 */
    static String relativizePath(String rootPath, String savePath) {
        if (StrUtil.hasBlank(rootPath, savePath)) {
            return null;
        }
        String root = StrUtil.removeSuffix(normalizePath(rootPath), "/");
        String save = StrUtil.removeSuffix(normalizePath(savePath), "/");
        if (!save.startsWith(root)) {
            return null;
        }
        return StrUtil.strip(save.substring(root.length()), "/");
    }

    private static String normalizePath(String path) {
        String trimmed = path.trim();
        return trimmed.startsWith("./") ? trimmed.substring(2) : trimmed;
    }

    /**
     * 把节点回调里的相对路径收敛成 {@code 日期/文件名}。
     * <p>找不到日期段就返回 null——宁可不删，也不能把路径截到目录级别交给节点。
     */
    static String toRecordPeriod(String zlmRecordUrl) {
        if (StrUtil.isBlank(zlmRecordUrl)) {
            return null;
        }
        String path = StrUtil.subBefore(zlmRecordUrl, "?", false);
        String[] segments = StrUtil.splitToArray(path, '/');
        if (segments.length < 2) {
            return null;
        }
        String fileSegment = segments[segments.length - 1];
        String dateSegment = segments[segments.length - 2];
        if (StrUtil.isBlank(fileSegment) || !RECORD_DATE_SEGMENT.matcher(dateSegment).matches()) {
            return null;
        }
        return dateSegment + "/" + fileSegment;
    }

    private VideoMediaServer toMediaEntity(VideoMediaServerResultVO vo) {
        VideoMediaServer entity = new VideoMediaServer();
        entity.setHost(vo.getHost());
        entity.setHttpPort(vo.getHttpPort());
        entity.setSecret(vo.getSecret());
        entity.setType(vo.getType());
        return entity;
    }
}
