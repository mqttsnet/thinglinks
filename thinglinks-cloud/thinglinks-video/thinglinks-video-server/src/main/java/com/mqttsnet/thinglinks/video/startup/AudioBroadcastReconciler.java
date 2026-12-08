package com.mqttsnet.thinglinks.video.startup;

import com.mqttsnet.thinglinks.video.service.stream.talk.TalkMediaStarter;
import com.mqttsnet.thinglinks.video.service.stream.talk.TalkMediaStarterRegistry;
import cn.hutool.core.util.StrUtil;
import cn.hutool.core.util.IdUtil;
import com.mqttsnet.basic.cache.lock.DistributedLock;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.thinglinks.common.lock.video.VideoLockKeyBuilder;
import com.mqttsnet.thinglinks.common.utils.SensitiveLogSanitizer;
import com.mqttsnet.thinglinks.video.cache.TenantSipConfig;
import com.mqttsnet.thinglinks.video.cache.TenantSipConfigHolder;
import com.mqttsnet.thinglinks.video.dto.gb28181.audio.AudioBroadcastSession;
import com.mqttsnet.thinglinks.video.enumeration.gb28181.AudioBroadcastCatchStatusEnum;
import com.mqttsnet.thinglinks.video.gb28181.TenantSipConfigProvider;
import com.mqttsnet.thinglinks.video.gb28181.service.talk.AudioTalkCleanupService;
import com.mqttsnet.thinglinks.video.gb28181.service.talk.AudioTalkCleanupDispatcher;
import com.mqttsnet.thinglinks.video.gb28181.service.talk.AudioTalkMediaRecoveryService;
import com.mqttsnet.thinglinks.video.manager.audio.AudioBroadcastManager;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongSupplier;

/**
 * Bounded startup/periodic audit for durable audio-broadcast recovery records.
 *
 * <p>This reconciler advances ordinary cache lifecycle only from exact recovery snapshots and
 * delegates due double-barrier WAITING, STARTING and ACTIVE tasks to the media recovery service.
 * After delegation it never mutates the old task; it may only submit an authoritative cleanup
 * command returned after the media operation lock has been released.</p>
 */
@Slf4j
@Component
public class AudioBroadcastReconciler {

    static final int MAX_TENANTS_PER_ROUND = 16;
    static final int MAX_DUE_PER_TENANT = 64;
    static final long RETRY_DELAY_MILLIS = 5_000L;

    private final AudioBroadcastManager sessions;
    private final TenantSipConfigProvider sipConfigs;
    private final AudioTalkCleanupService cleanup;
    private final AudioTalkCleanupDispatcher cleanupDispatcher;
    private final AudioTalkMediaRecoveryService mediaRecovery;
    private final Executor executor;
    /** 跨副本互斥。{@link #scanning} 只防同 JVM 重入，多副本要靠这把锁。 */
    private final DistributedLock distributedLock;
    private final TalkMediaStarterRegistry talkMediaStarterRegistry;
    private final LongSupplier currentTimeMillis;
    private final AtomicBoolean scanning = new AtomicBoolean();
    private final Set<TaskIdentity> inFlight = ConcurrentHashMap.newKeySet();

    @Autowired
    public AudioBroadcastReconciler(
            AudioBroadcastManager sessions,
            TenantSipConfigProvider sipConfigs,
            AudioTalkCleanupService cleanup,
            AudioTalkCleanupDispatcher cleanupDispatcher,
            AudioTalkMediaRecoveryService mediaRecovery,
            @Qualifier(AudioBroadcastRecoveryExecutorConfiguration.EXECUTOR_BEAN)
            Executor executor,
            DistributedLock distributedLock,
            TalkMediaStarterRegistry talkMediaStarterRegistry) {
        this(sessions, sipConfigs, cleanup, cleanupDispatcher, mediaRecovery,
                executor, distributedLock, talkMediaStarterRegistry, System::currentTimeMillis);
    }

    AudioBroadcastReconciler(AudioBroadcastManager sessions,
                             TenantSipConfigProvider sipConfigs,
                             AudioTalkCleanupService cleanup,
                             AudioTalkCleanupDispatcher cleanupDispatcher,
                             AudioTalkMediaRecoveryService mediaRecovery,
                             Executor executor,
                             DistributedLock distributedLock,
                             TalkMediaStarterRegistry talkMediaStarterRegistry,
                             LongSupplier currentTimeMillis) {
        this.sessions = Objects.requireNonNull(sessions, "sessions");
        this.sipConfigs = Objects.requireNonNull(sipConfigs, "sipConfigs");
        this.cleanup = Objects.requireNonNull(cleanup, "cleanup");
        this.cleanupDispatcher = Objects.requireNonNull(
                cleanupDispatcher, "cleanupDispatcher");
        this.mediaRecovery = Objects.requireNonNull(mediaRecovery, "mediaRecovery");
        this.executor = Objects.requireNonNull(executor, "executor");
        this.distributedLock = Objects.requireNonNull(distributedLock, "distributedLock");
        this.talkMediaStarterRegistry = Objects.requireNonNull(
                talkMediaStarterRegistry, "talkMediaStarterRegistry");
        this.currentTimeMillis = Objects.requireNonNull(
                currentTimeMillis, "currentTimeMillis");
    }

    /** Periodic path; scheduling threads only submit bounded work. */
    @Scheduled(fixedDelayString =
            "${video.gb28181.audio-broadcast-reconcile-interval-ms:5000}")
    public void scheduledReconcile() {
        trigger();
    }

    /** Startup and scheduled entry point. */
    public void trigger() {
        if (!scanning.compareAndSet(false, true)) {
            return;
        }
        try {
            executor.execute(() -> {
                try {
                    reconcileRound();
                } finally {
                    scanning.set(false);
                }
            });
        } catch (RuntimeException rejected) {
            scanning.set(false);
            log.warn("语音对讲恢复扫描提交失败，等待下轮: errorType={}",
                    rejected.getClass().getName());
        }
    }

    void reconcileRound() {
        // 对账必须单点执行：多个副本同时扫同一份租户注册表，会对同一批待恢复会话
        // 重复执行恢复动作。拿不到锁说明别的副本正在跑，跳过本轮即可。
        CacheKey lockKey = VideoLockKeyBuilder.forAudioBroadcastReconcile();
        if (!distributedLock.lock(lockKey.getKey(), lockKey.getExpire().toMillis(), 0, 0L)) {
            log.debug("语音对讲恢复本轮由其他节点执行，跳过");
            return;
        }
        try {
            reconcileRoundLocked();
        } finally {
            distributedLock.releaseLock(lockKey.getKey());
        }
    }

    private void reconcileRoundLocked() {
        List<Long> tenantIds;
        try {
            tenantIds = validTenantPage(
                    sessions.listTenantIds(MAX_TENANTS_PER_ROUND));
        } catch (RuntimeException registryFailure) {
            log.warn("语音对讲恢复租户注册表读取失败，等待下轮: errorType={}",
                    registryFailure.getClass().getName());
            return;
        }
        for (Long tenantId : tenantIds) {
            reconcileTenant(tenantId);
        }
    }

    private void reconcileTenant(long tenantId) {
        List<AudioBroadcastManager.RecoveryTask> due;
        try {
            due = sessions.listDueForTenant(tenantId, MAX_DUE_PER_TENANT);
        } catch (RuntimeException tenantFailure) {
            log.warn("语音对讲租户恢复扫描失败: tenantId={}, errorType={}",
                    tenantId, tenantFailure.getClass().getName());
            return;
        }
        if (due == null) {
            return;
        }
        for (AudioBroadcastManager.RecoveryTask task : due) {
            dispatch(task);
        }
    }

    private void dispatch(AudioBroadcastManager.RecoveryTask task) {
        TaskIdentity identity;
        try {
            identity = TaskIdentity.of(task);
        } catch (RuntimeException corrupt) {
            log.warn("隔离损坏的语音对讲恢复任务: errorType={}",
                    corrupt.getClass().getName());
            return;
        }
        if (!inFlight.add(identity)) {
            return;
        }
        try {
            executor.execute(() -> {
                try {
                    runTask(task);
                } finally {
                    inFlight.remove(identity);
                }
            });
        } catch (RuntimeException rejected) {
            inFlight.remove(identity);
            if (!isMediaRecoveryTask(task)) {
                rescheduleExact(task, "executor-rejected");
            }
        }
    }

    private void runTask(AudioBroadcastManager.RecoveryTask task) {
        try {
            withTaskContext(task, () -> processDueTask(task));
        } catch (RuntimeException isolatedFailure) {
            log.warn("语音对讲恢复任务失败并隔离: tenantId={}, sessionId={}, errorType={}",
                    task == null ? null : task.tenantId(),
                    safeSessionId(task), isolatedFailure.getClass().getName());
            if (!isMediaRecoveryTask(task)) {
                rescheduleExact(task, "task-failed");
            }
        }
    }

    private void processDueTask(AudioBroadcastManager.RecoveryTask task) {
        AudioBroadcastSession snapshot = Objects.requireNonNull(
                task.session(), "task.session");
        String stage = snapshot.getLifecycleStage();
        if (AudioBroadcastSession.STAGE_WAITING.equals(stage)
                && snapshot.isDeviceReady() && snapshot.isPublishReady()) {
            processMediaRecovery(task);
            return;
        }
        if (AudioBroadcastSession.STAGE_CREATING.equals(stage)
                || AudioBroadcastSession.STAGE_WAITING.equals(stage)) {
            processWaiting(task, snapshot);
            return;
        }
        if (AudioBroadcastSession.STAGE_TERMINAL.equals(stage)) {
            processTerminal(task, snapshot);
            return;
        }
        if (AudioBroadcastSession.STAGE_STARTING.equals(stage)
                || AudioBroadcastSession.STAGE_ACTIVE.equals(stage)) {
            processMediaRecovery(task);
            return;
        }
        rescheduleExact(task, "unknown-stage");
    }

    private void processWaiting(AudioBroadcastManager.RecoveryTask task,
                                AudioBroadcastSession snapshot) {
        // The exact due-task failure primitive is supplied by AudioBroadcastManager. Until that
        // call succeeds, the durable record remains authoritative and must only be rescheduled.
        failExactWaitingTask(task, snapshot);
    }

    private void processMediaRecovery(AudioBroadcastManager.RecoveryTask task) {
        final AudioTalkMediaRecoveryService.RecoveryResult result;
        try {
            result = mediaRecovery.recover(task);
        } catch (RuntimeException unavailable) {
            // The service may have held the long operation lock or completed an exact Manager
            // write before the response was lost. Never mutate the old due task here.
            log.warn("语音对讲媒体恢复结果未知，保留精确due任务: tenantId={}, sessionId={}, errorType={}",
                    task.tenantId(), safeSessionId(task),
                    unavailable.getClass().getName());
            return;
        }
        if (result == null || result.disposition() == null) {
            log.warn("语音对讲媒体恢复缺少类型化结果，保留精确due任务: tenantId={}, sessionId={}",
                    task.tenantId(), safeSessionId(task));
            return;
        }
        AudioTalkCleanupService.CleanupCommand command = result.cleanupCommand();
        if (command == null) return;
        try {
            if (!cleanupDispatcher.submit(command)) {
                log.warn("语音对讲媒体恢复cleanup未被执行器接收，等待终态扫描: tenantId={}, sessionId={}",
                        task.tenantId(), safeSessionId(task));
            }
        } catch (RuntimeException rejected) {
            // Terminal state and the original cleanup due are already durable. A later scan will
            // rediscover the authoritative terminal snapshot; never rewrite the delegated task.
            log.warn("语音对讲媒体恢复cleanup提交失败，等待终态扫描: tenantId={}, sessionId={}, errorType={}",
                    task.tenantId(), safeSessionId(task),
                    rejected.getClass().getName());
        }
    }

    private void failExactWaitingTask(AudioBroadcastManager.RecoveryTask task,
                                      AudioBroadcastSession snapshot) {
        AudioBroadcastManager.DueWaitingOutcome outcome =
                sessions.failDueWaiting(task);
        if (outcome == null) {
            rescheduleExact(task, "due-failure-outcome-missing");
            return;
        }
        switch (outcome) {
            case FAILED, STALE -> {
                // FAILED has already installed the terminal 60-second due checkpoint. STALE means
                // a newer barrier/recovery snapshot owns scheduling; never move it with old work.
            }
            case API_MISSING -> {
                log.warn("语音对讲API投影无法安全恢复，保留持久记录: tenantId={}, sessionId={}",
                        task.tenantId(), safe(snapshot.getSessionId()));
                rescheduleExact(task, "api-projection-missing");
            }
            case NOT_ELIGIBLE -> rescheduleExact(task, "waiting-not-eligible");
        }
    }

    private void processTerminal(AudioBroadcastManager.RecoveryTask task,
                                 AudioBroadcastSession snapshot) {
        if (task.nextActionEpochMillis() > currentTimeMillis.getAsLong()) {
            return;
        }
        if (!isTerminalStatus(snapshot.getStatus())) {
            rescheduleExact(task, "terminal-status-invalid");
            return;
        }
        Optional<TalkMediaStarter> starter = talkMediaStarterRegistry.resolve(snapshot);
        if (starter.isPresent()) {
            // 非国标会话在这里既证不了「国标资源已释放」（那几个标记它压根不用），
            // 也没有 Call-ID 可挂断，按下面的原路一律被隔离——持久恢复记录清不掉，
            // 设备维度的占用就一直留着，同一台车再也发不起第二次对讲。
            releaseProtocolResources(starter.get(), snapshot);
            completeOrReschedule(task, snapshot);
            return;
        }
        if (isResourceCompletionProven(snapshot)) {
            completeOrReschedule(task, snapshot);
            return;
        }
        if (!StrUtil.isNotBlank(snapshot.getInviteCallId())) {
            log.warn("隔离不完整的语音对讲终态资源快照: tenantId={}, sessionId={}",
                    task.tenantId(), safe(snapshot.getSessionId()));
            return;
        }
        try {
            boolean notifyDevice = snapshot.getRemoteDialogCseq()
                    <= snapshot.getOriginalInviteCseq();
            AudioTalkCleanupService.CleanupOutcome outcome = cleanup.cleanup(
                    new AudioTalkCleanupService.CleanupCommand(
                            snapshot.getSessionId(), snapshot.getInviteCallId(),
                            notifyDevice, snapshot.isCleanupSenderAlreadyStopped()));
            if (outcome == AudioTalkCleanupService.CleanupOutcome.NOT_FOUND
                    || outcome == AudioTalkCleanupService.CleanupOutcome.CONFLICT) {
                log.warn("隔离语音对讲终态cleanup owner冲突: tenantId={}, sessionId={}, outcome={}",
                        task.tenantId(), safe(snapshot.getSessionId()), outcome);
            }
            // COMPLETE/PENDING/UNKNOWN deliberately leave the original due member untouched. The
            // next five-second scan rereads the cleanup checkpoint and only RELEASED may complete.
        } catch (RuntimeException cleanupUnknown) {
            log.warn("语音对讲终态cleanup结果未知: tenantId={}, sessionId={}, errorType={}",
                    task.tenantId(), safe(snapshot.getSessionId()),
                    cleanupUnknown.getClass().getName());
        }
    }

    private void rescheduleExact(AudioBroadcastManager.RecoveryTask task,
                                 String reason) {
        if (task == null) {
            return;
        }
        long retryAt;
        try {
            retryAt = Math.addExact(currentTimeMillis.getAsLong(), RETRY_DELAY_MILLIS);
            sessions.reschedule(task, retryAt);
        } catch (RuntimeException rescheduleUnknown) {
            log.warn("语音对讲恢复任务续期结果未知: tenantId={}, sessionId={}, reason={}, errorType={}",
                    task.tenantId(), safeSessionId(task), safe(reason),
                    rescheduleUnknown.getClass().getName());
        }
    }

    private void withTaskContext(AudioBroadcastManager.RecoveryTask task,
                                 Runnable action) {
        AudioBroadcastSession snapshot = Objects.requireNonNull(
                task.session(), "task.session");
        long tenantId = requirePositive(task.tenantId(), "task.tenantId");
        Long createdOrgId = snapshot.getCreatedOrgId();
        Map<String, String> previousContext =
                new HashMap<>(ContextUtil.getLocalMap());
        Map<String, String> previousMdc = MDC.getCopyOfContextMap();
        TenantSipConfig previousSip = TenantSipConfigHolder.get();
        try {
            ContextUtil.remove();
            MDC.clear();
            TenantSipConfigHolder.remove();
            ContextUtil.setTenantId(tenantId);
            if (createdOrgId != null) {
                ContextUtil.setCurrentCompanyId(createdOrgId);
                ContextUtil.setCurrentDeptId(createdOrgId);
            }
            ContextUtil.setLogTraceId(IdUtil.fastSimpleUUID());
            TenantSipConfig localSip = Objects.requireNonNull(
                    sipConfigs.resolve(), "tenantSipConfig");
            TenantSipConfigHolder.set(localSip);
            action.run();
        } finally {
            ContextUtil.remove();
            MDC.clear();
            TenantSipConfigHolder.remove();
            if (!previousContext.isEmpty()) {
                ContextUtil.setLocalMap(new HashMap<>(previousContext));
            }
            if (previousMdc != null) {
                MDC.setContextMap(new HashMap<>(previousMdc));
            }
            if (previousSip != null) {
                TenantSipConfigHolder.set(previousSip);
            }
        }
    }

    private static List<Long> validTenantPage(List<Long> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        LinkedHashSet<Long> valid = new LinkedHashSet<>();
        for (Long tenantId : raw) {
            if (tenantId != null && tenantId > 0L) {
                valid.add(tenantId);
                if (valid.size() == MAX_TENANTS_PER_ROUND) {
                    break;
                }
            }
        }
        return List.copyOf(valid);
    }

    private static boolean isTerminalStatus(AudioBroadcastCatchStatusEnum status) {
        return status == AudioBroadcastCatchStatusEnum.Ended
                || status == AudioBroadcastCatchStatusEnum.Failed;
    }

    private void completeOrReschedule(AudioBroadcastManager.RecoveryTask task,
                                      AudioBroadcastSession snapshot) {
        try {
            if (!sessions.completeRecovery(task)) {
                rescheduleExact(task, "terminal-completion-not-applied");
            }
        } catch (RuntimeException completionUnknown) {
            // Exact completion may have applied. Preserve the response-unknown outcome; a later
            // scan observes either no task or the same still-due snapshot.
            log.warn("语音对讲终态恢复清理结果未知: tenantId={}, sessionId={}, errorType={}",
                    task.tenantId(), safe(snapshot.getSessionId()),
                    completionUnknown.getClass().getName());
        }
    }

    /** 收回协议自己占的媒体资源。会话已经是终态，这一步失败不改变结论，只记一笔。 */
    private void releaseProtocolResources(TalkMediaStarter starter,
                                          AudioBroadcastSession snapshot) {
        try {
            starter.stop(snapshot);
        } catch (RuntimeException unavailable) {
            log.warn("语音对讲协议资源回收未确认: sessionId={}, errorType={}",
                    safe(snapshot.getSessionId()), unavailable.getClass().getName());
        }
    }

    private static boolean isResourceCompletionProven(
            AudioBroadcastSession snapshot) {
        if (AudioBroadcastSession.RESOURCE_STAGE_RELEASED.equals(
                snapshot.getResourceStage())) {
            return hasCompleteBoundResourceSnapshot(snapshot)
                    && snapshot.isStopCompleted()
                    && snapshot.isPortReleasePrepared()
                    && snapshot.isSsrcReleasePrepared()
                    && !snapshot.isRtpStarted();
        }
        return !hasAnyResourceSnapshot(snapshot)
                && !snapshot.isRtpStarted()
                && snapshot.getSipTransactionInfo() == null;
    }

    private static boolean hasCompleteBoundResourceSnapshot(
            AudioBroadcastSession snapshot) {
        return StrUtil.isNotBlank(snapshot.getInviteCallId())
                && StrUtil.isNotBlank(snapshot.getRemoteFromTag())
                && StrUtil.isNotBlank(snapshot.getLocalToTag())
                && snapshot.getOriginalInviteCseq() > 0L
                && snapshot.getRemoteDialogCseq() > 0L
                && snapshot.getLocalDialogCseq() > 0L
                && StrUtil.isNotBlank(snapshot.getRemoteSipHost())
                && snapshot.getRemoteSipPort() > 0
                && StrUtil.isNotBlank(snapshot.getRemoteSipTransport())
                && StrUtil.isNotBlank(snapshot.getLocalSipId())
                && StrUtil.isNotBlank(snapshot.getLocalSipHost())
                && snapshot.getLocalSipPort() > 0
                && StrUtil.isNotBlank(snapshot.getLocalSipDomain())
                && StrUtil.isNotBlank(snapshot.getLocalSipTransport())
                && StrUtil.isNotBlank(snapshot.getSsrc())
                && snapshot.getLocalRtpPort() > 0
                && StrUtil.isNotBlank(snapshot.getRemoteRtpHost())
                && snapshot.getRemoteRtpPort() > 0
                && snapshot.getPayloadType() > 0
                && snapshot.isOnlyAudio();
    }

    private static boolean hasAnyResourceSnapshot(
            AudioBroadcastSession snapshot) {
        return StrUtil.isNotBlank(snapshot.getInviteCallId())
                || StrUtil.isNotBlank(snapshot.getRemoteFromTag())
                || StrUtil.isNotBlank(snapshot.getLocalToTag())
                || snapshot.getOriginalInviteCseq() != 0L
                || snapshot.getRemoteDialogCseq() != 0L
                || snapshot.getLocalDialogCseq() != 0L
                || StrUtil.isNotBlank(snapshot.getRemoteSipHost())
                || snapshot.getRemoteSipPort() != 0
                || StrUtil.isNotBlank(snapshot.getRemoteSipTransport())
                || StrUtil.isNotBlank(snapshot.getLocalSipId())
                || StrUtil.isNotBlank(snapshot.getLocalSipHost())
                || snapshot.getLocalSipPort() != 0
                || StrUtil.isNotBlank(snapshot.getLocalSipDomain())
                || StrUtil.isNotBlank(snapshot.getLocalSipTransport())
                || StrUtil.isNotBlank(snapshot.getSsrc())
                || StrUtil.isNotBlank(snapshot.getPeerSsrc())
                || snapshot.getLocalRtpPort() != 0
                || StrUtil.isNotBlank(snapshot.getRemoteRtpHost())
                || snapshot.getRemoteRtpPort() != 0
                || snapshot.getPayloadType() != 0
                || snapshot.isTcp()
                || snapshot.isTcpActive()
                || snapshot.isOnlyAudio()
                || StrUtil.isNotBlank(snapshot.getResourceStage())
                || snapshot.isStopCompleted()
                || snapshot.isPortReleasePrepared()
                || snapshot.isSsrcReleasePrepared();
    }

    private static long requirePositive(Long value, String name) {
        if (value == null || value <= 0L) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return value;
    }

    private static long requirePositive(long value, String name) {
        if (value <= 0L) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return value;
    }

        private static boolean isMediaRecoveryTask(
            AudioBroadcastManager.RecoveryTask task) {
        if (task == null) return false;
        try {
            AudioBroadcastSession session = task.session();
            if (session == null) return false;
            String stage = session.getLifecycleStage();
            return AudioBroadcastSession.STAGE_STARTING.equals(stage)
                    || AudioBroadcastSession.STAGE_ACTIVE.equals(stage)
                    || AudioBroadcastSession.STAGE_WAITING.equals(stage)
                    && session.isDeviceReady() && session.isPublishReady();
        } catch (RuntimeException corrupt) {
            return false;
        }
    }

    private static String safeSessionId(AudioBroadcastManager.RecoveryTask task) {
        try {
            AudioBroadcastSession snapshot = task == null ? null : task.session();
            return safe(snapshot == null ? null : snapshot.getSessionId());
        } catch (RuntimeException ignored) {
            return "";
        }
    }

    private static String safe(String value) {
        return SensitiveLogSanitizer.sanitize(value);
    }

    private record TaskIdentity(long tenantId, String sessionId) {

        private static TaskIdentity of(AudioBroadcastManager.RecoveryTask task) {
            Objects.requireNonNull(task, "task");
            AudioBroadcastSession snapshot = Objects.requireNonNull(
                    task.session(), "task.session");
            requirePositive(task.nextActionEpochMillis(),
                    "task.nextActionEpochMillis");
            return new TaskIdentity(
                    requirePositive(task.tenantId(), "task.tenantId"),
                    Objects.requireNonNull(snapshot.getSessionId(), "task.sessionId"));
        }
    }
}
