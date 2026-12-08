package com.mqttsnet.thinglinks.video.gb28181.service.cascade;

import cn.hutool.core.util.StrUtil;
import com.google.common.net.InetAddresses;
import com.mqttsnet.basic.cache.lock.DistributedLock;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.context.ContextConstants;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.thinglinks.common.lock.video.VideoLockKeyBuilder;
import com.mqttsnet.thinglinks.common.utils.SensitiveLogSanitizer;
import com.mqttsnet.thinglinks.video.dto.gb28181.SendRtpInfo;
import com.mqttsnet.thinglinks.video.dto.media.VideoMediaServerResultDTO;
import com.mqttsnet.thinglinks.video.entity.media.VideoMediaServer;
import com.mqttsnet.thinglinks.video.entity.platform.VideoPlatform;
import com.mqttsnet.thinglinks.video.enumeration.media.MediaServerCapabilityEnum;
import com.mqttsnet.thinglinks.video.gb28181.platform.PlatformRegisterService;
import com.mqttsnet.thinglinks.video.gb28181.platform.PlatformCascadeCommander;
import com.mqttsnet.thinglinks.video.service.stream.SsrcPoolService;
import com.mqttsnet.thinglinks.video.manager.stream.OutboundRtpResourceLeaseCoordinator;
import com.mqttsnet.thinglinks.video.manager.stream.SendRtpInfoManager;
import com.mqttsnet.thinglinks.video.manager.stream.SendRtpPortManager;
import com.mqttsnet.thinglinks.video.media.common.MediaApiResult;
import com.mqttsnet.thinglinks.video.media.common.MediaNodeService;
import com.mqttsnet.thinglinks.video.media.common.MediaNodeServiceFactory;
import com.mqttsnet.thinglinks.video.media.common.MediaRestConfig;
import com.mqttsnet.thinglinks.video.service.media.VideoMediaServerService;
import com.mqttsnet.thinglinks.video.service.platform.VideoPlatformService;
import com.mqttsnet.thinglinks.video.service.stream.VideoMediaServerConverter;
import gov.nist.javax.sip.message.SIPRequest;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import javax.sip.address.SipURI;
import javax.sip.header.CSeqHeader;
import javax.sip.header.FromHeader;
import javax.sip.header.ToHeader;
import javax.sip.message.Request;
import java.net.InetAddress;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Arrays;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.Executor;
import java.util.function.Supplier;

/**
 * Owns the upper-platform outbound RTP state machine after an INVITE session is cached.
 * ACK, BYE, ZLM stop hook and timeout all converge on the same owner-CAS cleanup path.
 */
@Slf4j
@Service
public class OutboundRtpSessionService {

    public static final String TIMEOUT_SCHEDULER_BEAN = "outboundRtpSessionScheduler";
    private static final Duration DEFAULT_ACK_TIMEOUT = Duration.ofSeconds(20);
    private static final Duration DEFAULT_START_TIMEOUT = Duration.ofSeconds(90);
    private static final Duration MEDIA_OPERATION_MARGIN = Duration.ofSeconds(10);
    private static final long MAX_MEDIA_RETRY_INTERVAL_MILLIS = 60_000L;
    private static final int MAX_SERIAL_MEDIA_CALLS_PER_LOCK = 3;
    private static final int CLEANUP_RETRY_LIMIT = 3;
    private static final long SENDING_PROBE_INTERVAL_MILLIS = 60_000L;
    private static final int MAX_SESSIONS_PER_RECONCILE = 32;

    private final SendRtpInfoManager sessions;
    private final SendRtpPortManager ports;
    private final SsrcPoolService ssrcPool;
    private final VideoMediaServerService mediaServers;
    private final MediaNodeServiceFactory mediaFactory;
    private final VideoPlatformService platforms;
    private final PlatformRegisterService registrations;
    private final PlatformCascadeCommander cascadeCommander;
    private final SuperiorChannelAuthorizationService channelAuthorization;
    private final CleanupLockRunner cleanupLocks;
    private final TimeoutScheduler timeoutScheduler;
    private final Duration ackTimeout;
    private final Duration startTimeout;
    private final Executor recoveryExecutor;
    private final OutboundRtpResourceLeaseCoordinator leaseCoordinator;

    @Autowired
    public OutboundRtpSessionService(SendRtpInfoManager sessions,
                                     SendRtpPortManager ports,
                                     SsrcPoolService ssrcPool,
                                     VideoMediaServerService mediaServers,
                                     MediaNodeServiceFactory mediaFactory,
                                     VideoPlatformService platforms,
                                     PlatformRegisterService registrations,
                                     PlatformCascadeCommander cascadeCommander,
                                     SuperiorChannelAuthorizationService channelAuthorization,
                                     OutboundRtpResourceLeaseCoordinator leaseCoordinator,
                                     MediaRestConfig mediaRestConfig,
                                     DistributedLock distributedLock,
                                     @Qualifier(TIMEOUT_SCHEDULER_BEAN)
                                     ScheduledExecutorService timeoutExecutor,
                                     @Qualifier(OutboundRtpExecutorConfiguration.RECOVERY_EXECUTOR_BEAN)
                                     Executor recoveryExecutor) {
        this(sessions, ports, ssrcPool, mediaServers, mediaFactory, platforms, registrations,
                cascadeCommander, channelAuthorization,
                leaseCoordinator,
                new DistributedCleanupLockRunner(
                        distributedLock, mediaOperationLockLease(mediaRestConfig)),
                (task, delay) -> timeoutExecutor.schedule(
                        task, delay.toMillis(), TimeUnit.MILLISECONDS),
                DEFAULT_ACK_TIMEOUT,
                mediaStartDeadline(mediaRestConfig), recoveryExecutor);
    }

    OutboundRtpSessionService(SendRtpInfoManager sessions,
                              SendRtpPortManager ports,
                              SsrcPoolService ssrcPool,
                              VideoMediaServerService mediaServers,
                              MediaNodeServiceFactory mediaFactory,
                              VideoPlatformService platforms,
                              PlatformRegisterService registrations,
                              PlatformCascadeCommander cascadeCommander,
                              SuperiorChannelAuthorizationService channelAuthorization,
                              OutboundRtpResourceLeaseCoordinator leaseCoordinator,
                              CleanupLockRunner cleanupLocks,
                              TimeoutScheduler timeoutScheduler,
                              Duration ackTimeout) {
        this(sessions, ports, ssrcPool, mediaServers, mediaFactory, platforms, registrations,
                cascadeCommander, channelAuthorization, leaseCoordinator,
                cleanupLocks, timeoutScheduler, ackTimeout,
                DEFAULT_START_TIMEOUT, Runnable::run);
    }

    OutboundRtpSessionService(SendRtpInfoManager sessions,
                              SendRtpPortManager ports,
                              SsrcPoolService ssrcPool,
                              VideoMediaServerService mediaServers,
                              MediaNodeServiceFactory mediaFactory,
                              VideoPlatformService platforms,
                              PlatformRegisterService registrations,
                              PlatformCascadeCommander cascadeCommander,
                              SuperiorChannelAuthorizationService channelAuthorization,
                              OutboundRtpResourceLeaseCoordinator leaseCoordinator,
                              CleanupLockRunner cleanupLocks,
                              TimeoutScheduler timeoutScheduler,
                              Duration ackTimeout,
                              Duration startTimeout,
                              Executor recoveryExecutor) {
        this.sessions = Objects.requireNonNull(sessions, "sessions");
        this.ports = Objects.requireNonNull(ports, "ports");
        this.ssrcPool = Objects.requireNonNull(ssrcPool, "ssrcPool");
        this.mediaServers = Objects.requireNonNull(mediaServers, "mediaServers");
        this.mediaFactory = Objects.requireNonNull(mediaFactory, "mediaFactory");
        this.platforms = Objects.requireNonNull(platforms, "platforms");
        this.registrations = Objects.requireNonNull(registrations, "registrations");
        this.cascadeCommander = Objects.requireNonNull(cascadeCommander, "cascadeCommander");
        this.channelAuthorization = Objects.requireNonNull(
                channelAuthorization, "channelAuthorization");
        this.leaseCoordinator = Objects.requireNonNull(leaseCoordinator, "leaseCoordinator");
        this.cleanupLocks = Objects.requireNonNull(cleanupLocks, "cleanupLocks");
        this.timeoutScheduler = Objects.requireNonNull(timeoutScheduler, "timeoutScheduler");
        this.ackTimeout = Objects.requireNonNull(ackTimeout, "ackTimeout");
        this.startTimeout = Objects.requireNonNull(startTimeout, "startTimeout");
        this.recoveryExecutor = Objects.requireNonNull(recoveryExecutor, "recoveryExecutor");
    }

    /** Starts outbound RTP exactly once after strict dialog and registered-peer validation. */
    public AckOutcome handleAck(SIPRequest request) {
        String callId = callId(request);
        if (callId == null) {
            return AckOutcome.REJECTED;
        }
        SendRtpInfo session;
        try {
            session = sessions.getByCallId(callId);
        } catch (RuntimeException lookupFailure) {
            log.warn("[国标级联] ACK会话查询失败: callId={}, error={}", callId,
                    SensitiveLogSanitizer.sanitize(lookupFailure.getMessage()));
            return AckOutcome.REJECTED;
        }
        if (session == null) {
            return AckOutcome.NOT_OUTBOUND;
        }
        if (!validAckDialogPeer(request, session)) {
            log.warn("[国标级联] ACK来源或Dialog校验失败: callId={}", callId);
            return AckOutcome.REJECTED;
        }
        AckOutcome outcome;
        try {
            outcome = cleanupLocks.withLock(session, () -> startAfterAckLocked(request, session));
            if (outcome == null) {
                // Another ACK/start/termination operation already owns the session lock. Treat
                // this delivery as an in-flight duplicate: it must never send BYE or terminalize
                // a session whose first ACK may still be inside the typed start call.
                return AckOutcome.ALREADY_HANDLED;
            }
        } catch (RuntimeException lockFailure) {
            log.warn("[国标级联] ACK会话操作锁失败: callId={}, error={}", callId,
                    SensitiveLogSanitizer.sanitize(lockFailure.getMessage()));
            // Lock/backend failure happens outside the typed start failure boundary. State may be
            // concurrently progressing, so retain the session and let ACK retry/timeout reconcile.
            return AckOutcome.ALREADY_HANDLED;
        }
        if (outcome == AckOutcome.STARTED) {
            log.info("[国标级联] ACK启动出站RTP成功: platform={}, callId={}, media={}, ssrc={}",
                    session.getTargetId(), callId, session.getMediaIdentification(), session.getSsrc());
            return AckOutcome.STARTED;
        }
        if (outcome == AckOutcome.EXPIRED) {
            log.warn("[国标级联] ACK到达时WAIT_ACK已过期: callId={}", callId);
            return AckOutcome.EXPIRED;
        }
        if (outcome == AckOutcome.FAILED) {
            log.warn("[国标级联] ACK启动出站RTP失败: callId={}", callId);
            try {
                VideoPlatform platform = platforms.getByServerGbId(session.getTargetId());
                if (platform != null) {
                    cascadeCommander.byeAcceptedInvite(platform, session);
                }
            } catch (RuntimeException byeLookupFailure) {
                log.warn("[国标级联] ACK失败后的BYE准备失败，继续本地清理: callId={}", callId);
            } finally {
                terminate(session, false);
            }
        }
        return outcome;
    }

    /** Recognizes a superior-platform BYE without ever touching the shared underlying Play session. */
    public ByeOutcome handleRemoteBye(SIPRequest request) {
        String callId = callId(request);
        if (callId == null) {
            return ByeOutcome.NOT_OUTBOUND;
        }
        SendRtpInfo session;
        try {
            session = sessions.getByCallId(callId);
        } catch (RuntimeException lookupFailure) {
            log.warn("[国标级联] BYE出站会话查询不可用: callId={}", callId);
            return ByeOutcome.LOOKUP_UNAVAILABLE;
        }
        if (session == null) {
            return ByeOutcome.NOT_OUTBOUND;
        }
        if (!validRemoteByeDialogPeer(request, session)) {
            return ByeOutcome.REJECTED;
        }
        try {
            ByeLockResult result = cleanupLocks.withLock(session, () -> {
                SendRtpInfo current = sessions.getBySsrc(
                        session.getMediaIdentification(), session.getSsrc());
                if (!sameSessionIdentity(session, current)
                        || !validRemoteByeDialogPeer(request, current)) {
                    return ByeLockResult.rejected();
                }
                long remoteCseq = request.getCSeqHeader().getSeqNumber();
                if (!acceptRemoteByeCseq(current, remoteCseq)) {
                    return ByeLockResult.rejected();
                }
                return new ByeLockResult(true, cleanup(current, false, false));
            });
            if (result == null) {
                return ByeOutcome.LOOKUP_UNAVAILABLE;
            }
            if (!result.accepted()) {
                return ByeOutcome.REJECTED;
            }
            if (!result.cleanupComplete()) {
                scheduleCleanupRetry(session, false, CLEANUP_RETRY_LIMIT);
            }
            // Remote BYE is acknowledged by the processor; never send a reverse BYE.
            return ByeOutcome.HANDLED;
        } catch (RuntimeException operationFailure) {
            log.warn("[国标级联] BYE会话操作不可用: callId={}", callId);
            return ByeOutcome.LOOKUP_UNAVAILABLE;
        }
    }

    /**
     * ZLM proves the sender is already stopped. The hook has no Call-ID, so lookup is strictly
     * (mediaServerId, SSRC) and app/stream must match the cached owner before cleanup.
     */
    public boolean handleSendRtpStopped(String mediaIdentification, String ssrc,
                                        String app, String stream) {
        if (StrUtil.hasBlank(mediaIdentification, ssrc, app, stream)) {
            return false;
        }
        SendRtpInfo session;
        try {
            session = sessions.getBySsrc(mediaIdentification, ssrc);
        } catch (RuntimeException lookupFailure) {
            log.warn("[国标级联] 停止Hook会话查询失败: media={}, ssrc={}", mediaIdentification, ssrc);
            scheduleStoppedHookLookupRetry(
                    mediaIdentification, ssrc, app, stream, CLEANUP_RETRY_LIMIT);
            return false;
        }
        if (session == null || !Objects.equals(app, session.getApp())
                || !Objects.equals(stream, session.getStream())) {
            return false;
        }
        HookStopResult result = processStoppedHookOwner(session, app, stream);
        if (result == HookStopResult.RETRY) {
            scheduleCleanupRetry(session, true, CLEANUP_RETRY_LIMIT);
        } else if (result == HookStopResult.UNAVAILABLE) {
            scheduleStoppedHookLookupRetry(
                    mediaIdentification, ssrc, app, stream, CLEANUP_RETRY_LIMIT);
        }
        return result == HookStopResult.HANDLED;
    }

    private HookStopResult processStoppedHookOwner(SendRtpInfo session,
                                                   String app, String stream) {
        try {
            HookStopResult result = cleanupLocks.withLock(session, () -> {
                SendRtpInfo current = sessions.getBySsrc(
                        session.getMediaIdentification(), session.getSsrc());
                if (!sameSessionIdentity(session, current)
                        || !Objects.equals(app, current.getApp())
                        || !Objects.equals(stream, current.getStream())) {
                    return HookStopResult.IGNORED;
                }
                int status = current.getStatus();
                if (status < SendRtpInfoManager.SessionStatus.TERMINAL.code()) {
                    OutboundRtpResourceLeaseCoordinator.Outcome leaseState =
                            leaseCoordinator.verifyAttached(current);
                    if (leaseState != OutboundRtpResourceLeaseCoordinator.Outcome.APPLIED) {
                        boolean retired = removeStaleSessionOnOwnerMismatch(
                                current, leaseState, true);
                        return leaseState == OutboundRtpResourceLeaseCoordinator.Outcome.LOCK_UNAVAILABLE
                                ? HookStopResult.UNAVAILABLE
                                : retired ? HookStopResult.HANDLED : HookStopResult.RETRY;
                    }
                }
                if (status == SendRtpInfoManager.SessionStatus.WAIT_ACK.code()) {
                    // A sender did not exist for this generation; this is necessarily an old hook.
                    return HookStopResult.IGNORED;
                }
                if (status == SendRtpInfoManager.SessionStatus.STARTING.code()
                        || status == SendRtpInfoManager.SessionStatus.SENDING.code()) {
                    MediaContext media = mediaContext(current, false);
                    MediaNodeService.OutboundSenderState sender =
                            media.node().inspectSendRtp(media.server(), current);
                    if (sender != MediaNodeService.OutboundSenderState.ABSENT) {
                        // ACTIVE proves an ABA replacement; UNKNOWN must retain every credential.
                        return HookStopResult.IGNORED;
                    }
                } else if (status < SendRtpInfoManager.SessionStatus.TERMINAL.code()) {
                    return HookStopResult.IGNORED;
                }
                return cleanup(current, true, false)
                        ? HookStopResult.HANDLED : HookStopResult.RETRY;
            });
            return result == null ? HookStopResult.UNAVAILABLE : result;
        } catch (RuntimeException operationFailure) {
            log.warn("[国标级联] 停止Hook会话操作失败并保留凭据: media={}, ssrc={}",
                    session.getMediaIdentification(), session.getSsrc());
            return HookStopResult.UNAVAILABLE;
        }
    }

    /** Used when 200 could not be sent and outbound RTP has never started. */
    public boolean terminateBeforeStart(SendRtpInfo session) {
        // SIP send failure is outcome-uncertain: the peer may have received 200 and already sent
        // ACK. A WAIT_ACK claim naturally skips stop; a concurrent SENDING claim must typed-stop.
        return terminate(session, false);
    }

    /**
     * Terminal cleanup is serialized by a cluster lock and remains retryable after partial failure.
     * A false owner-CAS release means the lease is already free/reassigned; it is safe to continue,
     * while an exception retains the terminal session for a later retry.
     */
    public boolean terminate(SendRtpInfo session, boolean mediaAlreadyStopped) {
        validateSession(session);
        boolean complete = runCleanup(session, mediaAlreadyStopped, false);
        if (!complete) {
            scheduleCleanupRetry(session, mediaAlreadyStopped, CLEANUP_RETRY_LIMIT);
        }
        return complete;
    }

    /** Schedules the narrow WAIT_ACK-only transition with an explicit tenant/org context snapshot. */
    public void scheduleWaitAckTimeout(SendRtpInfo session) {
        validateSession(session);
        stampWaitAckDeadline(session);
        Map<String, String> capturedContext = new HashMap<>(ContextUtil.getLocalMap());
        timeoutScheduler.schedule(() -> dispatchRecovery(capturedContext, () -> {
            if (runCleanup(session, true, true)) {
                log.info("[国标级联] WAIT_ACK会话超时清理完成: callId={}", session.getCallId());
            } else {
                retryTimedOutSessionIfApplicable(session, CLEANUP_RETRY_LIMIT);
            }
        }), Duration.ofMillis(Math.max(0L,
                session.getAckDeadlineEpochMillis() - System.currentTimeMillis())));
    }

    /** Stamps the durable WAIT_ACK deadline before the session is first written to Redis. */
    public void stampWaitAckDeadline(SendRtpInfo session) {
        validateSession(session);
        if (session.getAckDeadlineEpochMillis() <= 0L) {
            session.setAckDeadlineEpochMillis(System.currentTimeMillis() + ackTimeout.toMillis());
        }
    }

    /** Re-arms or resumes every durable session for the current tenant after restart. */
    public int recoverCurrentTenantSessions() {
        var durable = sessions.scanCurrentTenantSessionsPage(MAX_SESSIONS_PER_RECONCILE);
        int accepted = 0;
        for (SendRtpInfo session : durable) {
            if (session == null) {
                continue;
            }
            Map<String, String> scoped = new HashMap<>(ContextUtil.getLocalMap());
            scoped.put(ContextConstants.CURRENT_COMPANY_ID_HEADER,
                    String.valueOf(session.getCreatedOrgId()));
            scoped.put(ContextConstants.CURRENT_DEPT_ID_HEADER,
                    String.valueOf(session.getCreatedOrgId()));
            try {
                withContext(scoped, () -> recoverDurableSession(session));
            } catch (RuntimeException sessionFailure) {
                log.warn("[国标级联] 单个持久会话恢复失败并隔离: callId={}", session.getCallId());
            }
            accepted++;
        }
        return accepted;
    }

    private void recoverDurableSession(SendRtpInfo session) {
        int status = session.getStatus();
        if (status < SendRtpInfoManager.SessionStatus.TERMINAL.code()) {
            OutboundRtpResourceLeaseCoordinator.Outcome leaseState =
                    leaseCoordinator.ensureAttached(session);
            if (leaseState != OutboundRtpResourceLeaseCoordinator.Outcome.APPLIED) {
                retireStaleSessionOrSchedule(session, leaseState, false);
                return;
            }
        }
        if (status == SendRtpInfoManager.SessionStatus.WAIT_ACK.code()) {
            if (session.getAckDeadlineEpochMillis() <= System.currentTimeMillis()) {
                if (!runCleanup(session, true, true)) {
                    retryTimedOutSessionIfApplicable(session, CLEANUP_RETRY_LIMIT);
                }
            } else {
                scheduleWaitAckTimeout(session);
            }
            return;
        }
        if (status == SendRtpInfoManager.SessionStatus.STARTING.code()) {
            if (session.getStartDeadlineEpochMillis() <= System.currentTimeMillis()) {
                recoverStartingSession(session);
            } else {
                scheduleStartingRecovery(session);
            }
            return;
        }
        if (status == SendRtpInfoManager.SessionStatus.SENDING.code()) {
            if (System.currentTimeMillis() - session.getUpdatedAtEpochMillis()
                    >= SENDING_PROBE_INTERVAL_MILLIS) {
                recoverSendingSession(session);
            }
            return;
        }
        if (status == SendRtpInfoManager.SessionStatus.TERMINAL_SENDING.code()) {
            terminate(session, false);
        } else if (status >= SendRtpInfoManager.SessionStatus.TERMINAL.code()) {
            terminate(session, true);
        }
    }

    private void recoverSendingSession(SendRtpInfo expected) {
        try {
            SendingRecoveryResult result = cleanupLocks.withLock(expected, () -> {
                SendRtpInfo current = sessions.getBySsrc(
                        expected.getMediaIdentification(), expected.getSsrc());
                if (!sameSessionIdentity(expected, current)
                        || current.getStatus() != SendRtpInfoManager.SessionStatus.SENDING.code()) {
                    return SendingRecoveryResult.COMPLETE;
                }
                OutboundRtpResourceLeaseCoordinator.Outcome leaseState =
                        leaseCoordinator.verifyAttached(current);
                if (leaseState != OutboundRtpResourceLeaseCoordinator.Outcome.APPLIED) {
                    retireStaleSessionOrSchedule(current, leaseState, false);
                    return SendingRecoveryResult.COMPLETE;
                }
                AuthorizationCheck authorization = checkPersistedAuthorization(current);
                if (authorization.state() == PersistedAuthorization.UNKNOWN) {
                    sessions.touchOwnedSession(current.getMediaIdentification(), current.getSsrc(),
                            current.getCallId());
                    return SendingRecoveryResult.COMPLETE;
                }
                if (authorization.state() == PersistedAuthorization.DENIED) {
                    sendRecoveryBye(authorization.platform(), current);
                    return cleanup(current, false, false)
                            ? SendingRecoveryResult.COMPLETE
                            : SendingRecoveryResult.RETRY_NEEDS_STOP;
                }
                MediaContext media = mediaContext(current, false);
                MediaNodeService.OutboundSenderState state =
                        media.node().inspectSendRtp(media.server(), current);
                if (state == MediaNodeService.OutboundSenderState.ABSENT) {
                    return cleanup(current, true, false)
                            ? SendingRecoveryResult.COMPLETE
                            : SendingRecoveryResult.RETRY_ALREADY_STOPPED;
                }
                sessions.touchOwnedSession(current.getMediaIdentification(), current.getSsrc(),
                        current.getCallId());
                return SendingRecoveryResult.COMPLETE;
            });
            if (result == SendingRecoveryResult.RETRY_NEEDS_STOP) {
                scheduleCleanupRetry(expected, false, CLEANUP_RETRY_LIMIT);
            } else if (result == SendingRecoveryResult.RETRY_ALREADY_STOPPED) {
                scheduleCleanupRetry(expected, true, CLEANUP_RETRY_LIMIT);
            }
        } catch (RuntimeException probeFailure) {
            log.warn("[国标级联] SENDING持久探测暂不可用，保留会话: callId={}",
                    expected.getCallId());
        }
    }

    private void scheduleStartingRecovery(SendRtpInfo session) {
        Map<String, String> capturedContext = new HashMap<>(ContextUtil.getLocalMap());
        Duration delay = Duration.ofMillis(Math.max(0L,
                session.getStartDeadlineEpochMillis() - System.currentTimeMillis()));
        try {
            timeoutScheduler.schedule(() -> dispatchRecovery(
                    capturedContext, () -> recoverStartingSession(session)), delay);
        } catch (RuntimeException rejected) {
            log.warn("[国标级联] STARTING恢复调度被拒绝，保留持久状态: callId={}",
                    session.getCallId());
        }
    }

    private void recoverStartingSession(SendRtpInfo expected) {
        try {
            StartingRecoveryResult result = cleanupLocks.withLock(expected, () -> {
                SendRtpInfo current = sessions.getBySsrc(
                        expected.getMediaIdentification(), expected.getSsrc());
                if (!sameSessionIdentity(expected, current)
                        || current.getStatus() != SendRtpInfoManager.SessionStatus.STARTING.code()
                        || current.getStartDeadlineEpochMillis() > System.currentTimeMillis()) {
                    return StartingRecoveryResult.NOT_APPLICABLE;
                }
                OutboundRtpResourceLeaseCoordinator.Outcome leaseState =
                        leaseCoordinator.verifyAttached(current);
                if (leaseState != OutboundRtpResourceLeaseCoordinator.Outcome.APPLIED) {
                    retireStaleSessionOrSchedule(current, leaseState, false);
                    return StartingRecoveryResult.NOT_APPLICABLE;
                }
                MediaContext media = mediaContext(current, false);
                MediaNodeService.OutboundSenderState sender =
                        media.node().inspectSendRtp(media.server(), current);
                if (sender == MediaNodeService.OutboundSenderState.ACTIVE) {
                    AuthorizationCheck authorization = checkPersistedAuthorization(current);
                    if (authorization.state() == PersistedAuthorization.UNKNOWN) {
                        return StartingRecoveryResult.RETRY;
                    }
                    if (authorization.state() == PersistedAuthorization.DENIED) {
                        sendRecoveryBye(authorization.platform(), current);
                        return cleanup(current, false, false)
                                ? StartingRecoveryResult.COMPLETE
                                : StartingRecoveryResult.CLEANUP_RETRY_NEEDS_STOP;
                    }
                    return sessions.markSending(current.getMediaIdentification(), current.getSsrc(),
                            current.getCallId(), current.getStartAttemptId())
                            ? StartingRecoveryResult.COMPLETE : StartingRecoveryResult.RETRY;
                }
                if (sender == MediaNodeService.OutboundSenderState.UNKNOWN) {
                    return StartingRecoveryResult.RETRY;
                }
                try {
                    sendRecoveryBye(platforms.getByServerGbId(current.getTargetId()), current);
                } catch (RuntimeException platformLookupFailure) {
                    log.warn("[国标级联] STARTING恢复BYE准备失败，继续本地清理: callId={}",
                            current.getCallId());
                }
                return cleanup(current, true, false)
                        ? StartingRecoveryResult.COMPLETE
                        : StartingRecoveryResult.CLEANUP_RETRY_ALREADY_STOPPED;
            });
            if (result == StartingRecoveryResult.CLEANUP_RETRY_NEEDS_STOP) {
                scheduleCleanupRetry(expected, false, CLEANUP_RETRY_LIMIT);
            } else if (result == StartingRecoveryResult.CLEANUP_RETRY_ALREADY_STOPPED) {
                scheduleCleanupRetry(expected, true, CLEANUP_RETRY_LIMIT);
            }
        } catch (RuntimeException recoveryFailure) {
            log.warn("[国标级联] STARTING恢复暂不可用，保留持久状态: callId={}",
                    expected.getCallId());
        }
    }

    /**
     * Re-reads a non-terminal owner and performs a retransmit response while holding the same
     * tuple operation lock used by ACK/BYE/Hook/timeout. This closes the stale-200 cleanup race.
     */
    public boolean withLiveSession(SendRtpInfo expected, LiveSessionAction action)
            throws Exception {
        validateSession(expected);
        Objects.requireNonNull(action, "action");
        try {
            Boolean handled = cleanupLocks.withLock(expected, () -> {
                SendRtpInfo current = sessions.getBySsrc(
                        expected.getMediaIdentification(), expected.getSsrc());
                if (!sameSessionIdentity(expected, current)
                        || current.getStatus() >= SendRtpInfoManager.SessionStatus.TERMINAL.code()) {
                    return false;
                }
                if (current.getStatus() == SendRtpInfoManager.SessionStatus.WAIT_ACK.code()
                        && current.getAckDeadlineEpochMillis() <= System.currentTimeMillis()) {
                    if (!cleanup(current, true, true)) {
                        scheduleCleanupRetry(current, true, CLEANUP_RETRY_LIMIT);
                    }
                    return false;
                }
                OutboundRtpResourceLeaseCoordinator.Outcome leaseState =
                        leaseCoordinator.ensureAttached(current);
                if (leaseState != OutboundRtpResourceLeaseCoordinator.Outcome.APPLIED) {
                    retireStaleSessionOrSchedule(current, leaseState, false);
                    return false;
                }
                try {
                    action.run(current);
                    return true;
                } catch (Exception actionFailure) {
                    throw new LiveSessionActionFailure(actionFailure);
                }
            });
            return Boolean.TRUE.equals(handled);
        } catch (LiveSessionActionFailure wrapped) {
            throw wrapped.cause();
        }
    }

    private boolean cleanup(SendRtpInfo expected, boolean mediaAlreadyStopped, boolean waitAckOnly) {
        try {
            SendRtpInfo currentOwner = sessions.getBySsrc(
                    expected.getMediaIdentification(), expected.getSsrc());
            if (!sameSessionIdentity(expected, currentOwner)) {
                return false;
            }
            if (currentOwner.getStatus()
                    < SendRtpInfoManager.SessionStatus.TERMINAL.code()) {
                OutboundRtpResourceLeaseCoordinator.Outcome leaseState =
                        leaseCoordinator.ensureAttached(currentOwner);
                if (leaseState != OutboundRtpResourceLeaseCoordinator.Outcome.APPLIED) {
                    return removeStaleSessionOnOwnerMismatch(
                            currentOwner, leaseState, mediaAlreadyStopped);
                }
            }
            SendRtpInfoManager.TerminationClaim claim = waitAckOnly
                    ? sessions.claimWaitAckTimeout(expected.getMediaIdentification(), expected.getSsrc(),
                    expected.getCallId())
                    : sessions.claimTermination(expected.getMediaIdentification(), expected.getSsrc(),
                    expected.getCallId());
            if (claim == null) {
                return false;
            }
            SendRtpInfo owned = claim.session();
            int status = owned.getStatus();
            if (status == SendRtpInfoManager.SessionStatus.TERMINAL_SENDING.code()) {
                OutboundRtpResourceLeaseCoordinator.Outcome leaseState =
                        leaseCoordinator.ensureAttached(owned);
                if (leaseState != OutboundRtpResourceLeaseCoordinator.Outcome.APPLIED) {
                    return removeStaleSessionOnOwnerMismatch(
                            owned, leaseState, mediaAlreadyStopped);
                }
                if (!mediaAlreadyStopped) {
                    MediaContext media = mediaContext(owned, false);
                    if (!media.node().stopSendRtp(media.server(), owned)) {
                        MediaNodeService.OutboundSenderState senderState =
                                media.node().inspectSendRtp(media.server(), owned);
                        if (senderState != MediaNodeService.OutboundSenderState.ABSENT) {
                            // ACTIVE/UNKNOWN may still be sending and must retain both leases.
                            return false;
                        }
                    }
                }
                if (!sessions.markStopCompleted(
                        owned.getMediaIdentification(), owned.getSsrc(), owned.getCallId())) {
                    return false;
                }
                owned.setStatus(SendRtpInfoManager.SessionStatus.TERMINAL_STOPPED.code());
                status = owned.getStatus();
            }

            if (status == SendRtpInfoManager.SessionStatus.TERMINAL.code()
                    || status == SendRtpInfoManager.SessionStatus.TERMINAL_STOPPED.code()) {
                if (owned.getLocalPort() > 0 && !ports.release(
                        owned.getMediaIdentification(), owned.getLocalPort(), owned)) {
                    // prepare is the actual owner-CAS boundary; false must retain all later credentials.
                    return false;
                }
                if (!sessions.markPortReleasePrepared(
                        owned.getMediaIdentification(), owned.getSsrc(), owned.getCallId())) {
                    return false;
                }
                owned.setStatus(SendRtpInfoManager.SessionStatus.PORT_RELEASE_PREPARED.code());
                status = owned.getStatus();
            }

            if (status == SendRtpInfoManager.SessionStatus.PORT_RELEASE_PREPARED.code()) {
                if (owned.getLocalPort() > 0 && !ports.commitRelease(
                        owned.getMediaIdentification(), owned.getLocalPort(), owned)) {
                    // The durable checkpoint proves prepare succeeded while the tombstone was not
                    // claimable. A different owner can therefore only appear after an earlier
                    // successful commit; never mutate it and continue to the remaining credential.
                    log.debug("[国标级联] 发送端口提交已完成或已安全转移: callId={}, port={}",
                            owned.getCallId(), owned.getLocalPort());
                }
                if (!ssrcPool.releaseOutboundSsrc(
                        owned.getMediaIdentification(), owned.getSsrc(),
                        owned.getResourceLeaseId(), owned.getCallId())) {
                    return false;
                }
                if (!sessions.markSsrcReleasePrepared(
                        owned.getMediaIdentification(), owned.getSsrc(), owned.getCallId())) {
                    return false;
                }
                owned.setStatus(SendRtpInfoManager.SessionStatus.SSRC_RELEASE_PREPARED.code());
                status = owned.getStatus();
            }

            if (status == SendRtpInfoManager.SessionStatus.SSRC_RELEASE_PREPARED.code()) {
                if (!ssrcPool.commitOutboundSsrcRelease(
                        owned.getMediaIdentification(), owned.getSsrc(),
                        owned.getResourceLeaseId(), owned.getCallId())) {
                    // Same checkpoint invariant as the send port: false cannot release a replacement.
                    log.debug("[国标级联] 出站SSRC提交已完成或已安全转移: callId={}, ssrc={}",
                            owned.getCallId(), owned.getSsrc());
                }
            }
            return sessions.removeExactLease(owned.getMediaIdentification(), owned.getSsrc(),
                    owned.getCallId(), owned.getResourceLeaseId());
        } catch (RuntimeException cleanupFailure) {
            log.warn("[国标级联] 出站RTP终止保留待重试: callId={}, error={}", expected.getCallId(),
                    SensitiveLogSanitizer.sanitize(cleanupFailure.getMessage()));
            return false;
        }
    }

    private boolean sameSessionIdentity(SendRtpInfo expected, SendRtpInfo current) {
        return current != null
                && Objects.equals(expected.getMediaIdentification(), current.getMediaIdentification())
                && Objects.equals(expected.getSsrc(), current.getSsrc())
                && Objects.equals(expected.getCallId(), current.getCallId())
                && Objects.equals(expected.getFromTag(), current.getFromTag())
                && Objects.equals(expected.getToTag(), current.getToTag())
                && Objects.equals(expected.getTargetId(), current.getTargetId())
                && Objects.equals(expected.getChannelIdentification(),
                current.getChannelIdentification())
                && Objects.equals(expected.getSourceDeviceIdentification(),
                current.getSourceDeviceIdentification())
                && Objects.equals(expected.getSourceChannelIdentification(),
                current.getSourceChannelIdentification())
                && sameResourceGeneration(expected, current);
    }

    private boolean sameResourceGeneration(SendRtpInfo expected, SendRtpInfo current) {
        return StrUtil.isNotBlank(expected.getResourceLeaseId())
                && Objects.equals(expected.getResourceLeaseId(), current.getResourceLeaseId());
    }

    private boolean removeStaleSessionOnOwnerMismatch(
            SendRtpInfo session, OutboundRtpResourceLeaseCoordinator.Outcome leaseState,
            boolean senderAlreadyStopped) {
        if (leaseState != OutboundRtpResourceLeaseCoordinator.Outcome.OWNER_MISMATCH
                && leaseState
                != OutboundRtpResourceLeaseCoordinator.Outcome.FENCE_LOST_AFTER_WRITE) {
            return false;
        }
        try {
            if (!senderAlreadyStopped && mayHaveStartedSender(session)) {
                MediaContext media = mediaContext(session, false);
                if (!media.node().stopSendRtp(media.server(), session)) {
                    MediaNodeService.OutboundSenderState senderState =
                            media.node().inspectSendRtp(media.server(), session);
                    if (senderState != MediaNodeService.OutboundSenderState.ABSENT) {
                        return false;
                    }
                }
            }
            sessions.removeExactLease(session.getMediaIdentification(), session.getSsrc(),
                    session.getCallId(), session.getResourceLeaseId());
            return true;
        } catch (RuntimeException removalFailure) {
            log.warn("[国标级联] stale会话精确删除失败并保留待重试: callId={}",
                    session.getCallId());
            return false;
        }
    }

    private boolean mayHaveStartedSender(SendRtpInfo session) {
        int status = session == null ? -1 : session.getStatus();
        return status == SendRtpInfoManager.SessionStatus.STARTING.code()
                || status == SendRtpInfoManager.SessionStatus.SENDING.code()
                || status == SendRtpInfoManager.SessionStatus.TERMINAL_SENDING.code();
    }

    private void retireStaleSessionOrSchedule(
            SendRtpInfo session, OutboundRtpResourceLeaseCoordinator.Outcome leaseState,
            boolean senderAlreadyStopped) {
        if (leaseState != OutboundRtpResourceLeaseCoordinator.Outcome.OWNER_MISMATCH
                && leaseState
                != OutboundRtpResourceLeaseCoordinator.Outcome.FENCE_LOST_AFTER_WRITE) {
            return;
        }
        if (!removeStaleSessionOnOwnerMismatch(session, leaseState, senderAlreadyStopped)) {
            scheduleStaleSessionRetirement(
                    session, senderAlreadyStopped, CLEANUP_RETRY_LIMIT);
        }
    }

    private void scheduleStaleSessionRetirement(
            SendRtpInfo session, boolean senderAlreadyStopped, int remainingAttempts) {
        if (remainingAttempts <= 0) {
            log.warn("[国标级联] stale会话终止重试耗尽，保留凭据: callId={}", session.getCallId());
            return;
        }
        Map<String, String> capturedContext = new HashMap<>(ContextUtil.getLocalMap());
        try {
            timeoutScheduler.schedule(() -> dispatchRecovery(capturedContext, () -> {
                boolean complete;
                try {
                    Boolean retired = cleanupLocks.withLock(session, () -> {
                        SendRtpInfo current = sessions.getBySsrc(
                                session.getMediaIdentification(), session.getSsrc());
                        if (!sameSessionIdentity(session, current)) return true;
                        OutboundRtpResourceLeaseCoordinator.Outcome currentLease =
                                leaseCoordinator.verifyAttached(current);
                        if (currentLease == OutboundRtpResourceLeaseCoordinator.Outcome.APPLIED) {
                            return true;
                        }
                        return removeStaleSessionOnOwnerMismatch(
                                current, currentLease, senderAlreadyStopped);
                    });
                    complete = Boolean.TRUE.equals(retired);
                } catch (RuntimeException unavailable) {
                    complete = false;
                }
                if (!complete) {
                    scheduleStaleSessionRetirement(
                            session, senderAlreadyStopped, remainingAttempts - 1);
                }
            }), Duration.ofSeconds(1));
        } catch (RuntimeException rejected) {
            log.warn("[国标级联] stale会话终止调度被拒绝，保留凭据: callId={}",
                    session.getCallId());
        }
    }

    private boolean runCleanup(SendRtpInfo session, boolean mediaAlreadyStopped, boolean waitAckOnly) {
        try {
            Boolean result = cleanupLocks.withLock(session,
                    () -> cleanup(session, mediaAlreadyStopped, waitAckOnly));
            return Boolean.TRUE.equals(result);
        } catch (RuntimeException lockFailure) {
            log.warn("[国标级联] 出站RTP清理锁失败并保留凭据: callId={}, error={}",
                    session.getCallId(), SensitiveLogSanitizer.sanitize(lockFailure.getMessage()));
            return false;
        }
    }

    private void scheduleCleanupRetry(SendRtpInfo session, boolean mediaAlreadyStopped,
                                      int remainingAttempts) {
        if (remainingAttempts <= 0) {
            log.warn("[国标级联] 出站RTP清理重试耗尽，保留终态凭据: callId={}", session.getCallId());
            return;
        }
        Map<String, String> capturedContext = new HashMap<>(ContextUtil.getLocalMap());
        int attempt = CLEANUP_RETRY_LIMIT - remainingAttempts + 1;
        Duration delay = Duration.ofSeconds(1L << Math.min(attempt - 1, 2));
        try {
            timeoutScheduler.schedule(() -> dispatchRecovery(capturedContext, () -> {
                if (!runCleanup(session, mediaAlreadyStopped, false)) {
                    scheduleCleanupRetry(session, mediaAlreadyStopped, remainingAttempts - 1);
                }
            }), delay);
        } catch (RuntimeException rejected) {
            log.warn("[国标级联] 出站RTP清理重试调度被拒绝，保留凭据: callId={}", session.getCallId());
        }
    }

    private void retryTimedOutSessionIfApplicable(SendRtpInfo session, int remainingAttempts) {
        if (remainingAttempts <= 0) {
            log.warn("[国标级联] WAIT_ACK超时清理重试耗尽，保留会话凭据: callId={}",
                    session.getCallId());
            return;
        }
        SendRtpInfo current;
        try {
            current = sessions.getBySsrc(session.getMediaIdentification(), session.getSsrc());
        } catch (RuntimeException lookupFailure) {
            current = session;
        }
        if (!sameSessionIdentity(session, current)) {
            return;
        }
        if (current.getStatus() == SendRtpInfoManager.SessionStatus.STARTING.code()
                || current.getStatus() == SendRtpInfoManager.SessionStatus.SENDING.code()) {
            // ACK won before the narrow timeout transition; timeout is no longer applicable.
            return;
        }
        if (current.getStatus() == SendRtpInfoManager.SessionStatus.TERMINAL_SENDING.code()) {
            // Another BYE/Hook/ACK-failure path owns a SENDING cleanup and must perform typed stop.
            // The original WAIT_ACK timer must never relabel that media as already stopped.
            return;
        }
        if (current.getStatus() == SendRtpInfoManager.SessionStatus.TERMINAL.code()
                || current.getStatus() >= SendRtpInfoManager.SessionStatus.TERMINAL_STOPPED.code()) {
            scheduleCleanupRetry(session, true, remainingAttempts);
            return;
        }
        if (current.getStatus() != SendRtpInfoManager.SessionStatus.WAIT_ACK.code()) {
            return;
        }
        Map<String, String> capturedContext = new HashMap<>(ContextUtil.getLocalMap());
        try {
            timeoutScheduler.schedule(() -> dispatchRecovery(capturedContext, () -> {
                if (!runCleanup(session, true, true)) {
                    retryTimedOutSessionIfApplicable(session, remainingAttempts - 1);
                }
            }), Duration.ofSeconds(1));
        } catch (RuntimeException rejected) {
            log.warn("[国标级联] WAIT_ACK清理重试调度被拒绝，保留凭据: callId={}",
                    session.getCallId());
        }
    }

    private void scheduleStoppedHookLookupRetry(String mediaIdentification, String ssrc,
                                                String app, String stream,
                                                int remainingAttempts) {
        if (remainingAttempts <= 0) {
            log.warn("[国标级联] 停止Hook会话查询重试耗尽，保留凭据: media={}, ssrc={}",
                    mediaIdentification, ssrc);
            return;
        }
        Map<String, String> capturedContext = new HashMap<>(ContextUtil.getLocalMap());
        try {
            timeoutScheduler.schedule(() -> dispatchRecovery(capturedContext, () -> {
                SendRtpInfo current;
                try {
                    current = sessions.getBySsrc(mediaIdentification, ssrc);
                } catch (RuntimeException lookupFailure) {
                    scheduleStoppedHookLookupRetry(
                            mediaIdentification, ssrc, app, stream, remainingAttempts - 1);
                    return;
                }
                // Missing/replaced/mismatched sessions are definitive and must not be guessed by stream.
                if (current == null || !Objects.equals(app, current.getApp())
                        || !Objects.equals(stream, current.getStream())) {
                    return;
                }
                HookStopResult result = processStoppedHookOwner(current, app, stream);
                if (result == HookStopResult.RETRY) {
                    scheduleCleanupRetry(current, true, remainingAttempts - 1);
                } else if (result == HookStopResult.UNAVAILABLE) {
                    scheduleStoppedHookLookupRetry(
                            mediaIdentification, ssrc, app, stream,
                            remainingAttempts - 1);
                }
            }), Duration.ofSeconds(1));
        } catch (RuntimeException rejected) {
            log.warn("[国标级联] 停止Hook会话查询重试调度被拒绝，保留凭据: media={}, ssrc={}",
                    mediaIdentification, ssrc);
        }
    }

    private AckOutcome startAfterAckLocked(SIPRequest request, SendRtpInfo expected) {
        SendRtpInfo current = sessions.getByCallId(expected.getCallId());
        if (current == null || !Objects.equals(expected.getMediaIdentification(), current.getMediaIdentification())
                || !Objects.equals(expected.getSsrc(), current.getSsrc())) {
            return AckOutcome.ALREADY_HANDLED;
        }
        if (!validAckDialogPeer(request, current)) {
            return AckOutcome.REJECTED;
        }
        if (current.getStatus() == SendRtpInfoManager.SessionStatus.WAIT_ACK.code()
                && current.getAckDeadlineEpochMillis() <= System.currentTimeMillis()) {
            if (!cleanup(current, true, true)) {
                scheduleCleanupRetry(current, true, CLEANUP_RETRY_LIMIT);
            }
            return AckOutcome.EXPIRED;
        }
        OutboundRtpResourceLeaseCoordinator.Outcome leaseState =
                leaseCoordinator.ensureAttached(current);
        if (leaseState != OutboundRtpResourceLeaseCoordinator.Outcome.APPLIED) {
            retireStaleSessionOrSchedule(current, leaseState, false);
            return AckOutcome.ALREADY_HANDLED;
        }
        try {
            SuperiorChannelAuthorizationService.AuthorizedChannel authorized =
                    channelAuthorization.requireUnique(
                    platforms.getByServerGbId(current.getTargetId()),
                    current.getChannelIdentification());
            if (authorized == null
                    || !Objects.equals(current.getSourceDeviceIdentification(),
                    authorized.deviceIdentification())
                    || !Objects.equals(current.getSourceChannelIdentification(),
                    authorized.channelIdentification())) {
                return AckOutcome.FAILED;
            }
        } catch (RuntimeException authorizationFailure) {
            return AckOutcome.FAILED;
        }
        String attemptId = java.util.UUID.randomUUID().toString();
        long startDeadline = System.currentTimeMillis() + startTimeout.toMillis();
        if (!sessions.claimStarting(current.getMediaIdentification(), current.getSsrc(),
                current.getCallId(), attemptId, startDeadline)) {
            SendRtpInfo reread = sessions.getBySsrc(
                    current.getMediaIdentification(), current.getSsrc());
            if (sameSessionIdentity(current, reread)
                    && reread.getStatus() == SendRtpInfoManager.SessionStatus.WAIT_ACK.code()
                    && reread.getAckDeadlineEpochMillis() <= System.currentTimeMillis()) {
                if (!cleanup(reread, true, true)) {
                    scheduleCleanupRetry(reread, true, CLEANUP_RETRY_LIMIT);
                }
                return AckOutcome.EXPIRED;
            }
            return AckOutcome.ALREADY_HANDLED;
        }
        current.setStatus(SendRtpInfoManager.SessionStatus.STARTING.code());
        current.setStartAttemptId(attemptId);
        current.setStartDeadlineEpochMillis(startDeadline);
        scheduleStartingRecovery(current);
        try {
            MediaContext media = mediaContext(current, true);
            MediaApiResult result = media.node().startSendRtp(media.server(), current);
            if (result == null || !result.isSuccess()) {
                return AckOutcome.FAILED;
            }
            // The 200 SDP already advertised our explicitly leased src_port. Every supported
            // ZLM send mode (UDP, TCP active and TCP passive) returns the actual local_port; a
            // missing or drifting value would make the established dialog send to the wrong port.
            int returnedPort = result.getData() == null
                    ? 0 : result.getData().getIntValue("local_port");
            if (returnedPort != current.getLocalPort()) {
                return AckOutcome.FAILED;
            }
            OutboundRtpResourceLeaseCoordinator.Outcome postStartFence =
                    leaseCoordinator.verifyAttached(current);
            if (postStartFence != OutboundRtpResourceLeaseCoordinator.Outcome.APPLIED) {
                retireStaleSessionOrSchedule(current, postStartFence, false);
                return AckOutcome.ALREADY_HANDLED;
            }
            try {
                if (sessions.markSending(current.getMediaIdentification(), current.getSsrc(),
                        current.getCallId(), attemptId)) {
                    return AckOutcome.STARTED;
                }
            } catch (RuntimeException checkpointFailure) {
                // The Redis write may have succeeded before the client observed a timeout.
            }
            SendRtpInfo checkpoint;
            try {
                checkpoint = sessions.getBySsrc(
                        current.getMediaIdentification(), current.getSsrc());
            } catch (RuntimeException lookupFailure) {
                return AckOutcome.ALREADY_HANDLED;
            }
            if (sameSessionIdentity(current, checkpoint)
                    && Objects.equals(attemptId, checkpoint.getStartAttemptId())) {
                if (checkpoint.getStatus() == SendRtpInfoManager.SessionStatus.SENDING.code()) {
                    return AckOutcome.STARTED;
                }
                if (checkpoint.getStatus() == SendRtpInfoManager.SessionStatus.STARTING.code()) {
                    // Do not stop an outcome-uncertain successful start. Persistent reconciliation
                    // will probe the exact sender and finish SENDING or terminal cleanup.
                    return AckOutcome.ALREADY_HANDLED;
                }
            }
            return AckOutcome.FAILED;
        } catch (RuntimeException startFailure) {
            return AckOutcome.FAILED;
        }
    }

    private boolean validAckDialogPeer(SIPRequest request, SendRtpInfo session) {
        CSeqHeader cseq = request == null ? null : request.getCSeqHeader();
        return validDialogPeerBase(request, session)
                && cseq != null
                && Request.ACK.equalsIgnoreCase(cseq.getMethod())
                && cseq.getSeqNumber() == session.getOriginalInviteCseq();
    }

    private boolean validRemoteByeDialogPeer(SIPRequest request, SendRtpInfo session) {
        CSeqHeader cseq = request == null ? null : request.getCSeqHeader();
        return validDialogPeerBase(request, session)
                && cseq != null
                && Request.BYE.equalsIgnoreCase(cseq.getMethod())
                && cseq.getSeqNumber() > session.getOriginalInviteCseq()
                && cseq.getSeqNumber() >= session.getRemoteDialogCseq();
    }

    private boolean acceptRemoteByeCseq(SendRtpInfo current, long remoteCseq) {
        if (remoteCseq == current.getRemoteDialogCseq()
                && remoteCseq > current.getOriginalInviteCseq()) {
            return true;
        }
        try {
            if (sessions.advanceRemoteDialogCseq(current.getMediaIdentification(), current.getSsrc(),
                    current.getCallId(), remoteCseq)) {
                current.setRemoteDialogCseq(remoteCseq);
                return true;
            }
        } catch (RuntimeException outcomeUncertain) {
            // Re-read below; the CAS write may have committed before the client timed out.
        }
        SendRtpInfo reread = sessions.getBySsrc(
                current.getMediaIdentification(), current.getSsrc());
        return sameSessionIdentity(current, reread)
                && reread.getRemoteDialogCseq() == remoteCseq;
    }

    private boolean validDialogPeerBase(SIPRequest request, SendRtpInfo session) {
        try {
            FromHeader from = (FromHeader) request.getHeader(FromHeader.NAME);
            ToHeader to = (ToHeader) request.getHeader(ToHeader.NAME);
            String fromUser = sipUser(from == null ? null : from.getAddress());
            String requestUser = request.getRequestURI() instanceof SipURI sipUri
                    ? sipUri.getUser() : null;
            String peerIp = peerIp(request);
            VideoPlatform platform = platforms.getByServerGbId(session.getTargetId());
            Long currentOrg = ContextUtil.getCurrentCompanyId();
            return platform != null && platform.getId() != null
                    && Boolean.TRUE.equals(platform.getEnable())
                    && Objects.equals(session.getTargetId(), platform.getServerGbId())
                    && Objects.equals(session.getTargetId(), fromUser)
                    && Objects.equals(session.getLocalPlatformDeviceGbId(), requestUser)
                    && Objects.equals(session.getFromTag(), from == null ? null : from.getTag())
                    && Objects.equals(session.getToTag(), to == null ? null : to.getTag())
                    && samePeerAddress(peerIp, session.getRemoteSipHost())
                    && registrations.isRegisteredPeer(
                    platform.getId(), session.getRemoteSipHost());
        } catch (RuntimeException invalidRequest) {
            return false;
        }
    }

    private AuthorizationCheck checkPersistedAuthorization(SendRtpInfo session) {
        try {
            VideoPlatform platform = platforms.getByServerGbId(session.getTargetId());
            Long currentOrg = ContextUtil.getCurrentCompanyId();
            if (platform == null || platform.getId() == null || !Boolean.TRUE.equals(platform.getEnable())
                    || !Objects.equals(platform.getServerGbId(), session.getTargetId())
                    || !registrations.isRegisteredPeer(
                    platform.getId(), session.getRemoteSipHost())) {
                return new AuthorizationCheck(PersistedAuthorization.DENIED, platform);
            }
            SuperiorChannelAuthorizationService.AuthorizedChannel authorized =
                    channelAuthorization.requireUnique(platform, session.getChannelIdentification());
            if (authorized == null
                    || !Objects.equals(session.getSourceDeviceIdentification(),
                    authorized.deviceIdentification())
                    || !Objects.equals(session.getSourceChannelIdentification(),
                    authorized.channelIdentification())) {
                return new AuthorizationCheck(PersistedAuthorization.DENIED, platform);
            }
            return new AuthorizationCheck(PersistedAuthorization.AUTHORIZED, platform);
        } catch (SuperiorChannelAuthorizationService.AuthorizationException denied) {
            return new AuthorizationCheck(PersistedAuthorization.DENIED, null);
        } catch (RuntimeException unavailable) {
            return new AuthorizationCheck(PersistedAuthorization.UNKNOWN, null);
        }
    }

    private void sendRecoveryBye(VideoPlatform platform, SendRtpInfo session) {
        if (platform == null) {
            return;
        }
        try {
            cascadeCommander.byeAcceptedInvite(platform, session);
        } catch (RuntimeException byeFailure) {
            log.warn("[国标级联] 持久恢复BYE失败，继续本地清理: callId={}", session.getCallId());
        }
    }

    private MediaContext mediaContext(SendRtpInfo session, boolean requireStartCapability) {
        VideoMediaServerResultDTO dto = mediaServers.getVideoMediaServerResultDTO(
                session.getMediaIdentification());
        if (dto == null || StrUtil.isBlank(dto.getType())) {
            throw new IllegalStateException("outbound media node is unavailable");
        }
        MediaNodeService node = mediaFactory.getServiceByType(dto.getType());
        if (!node.supports(MediaServerCapabilityEnum.STOP_SEND_RTP)) {
            throw new IllegalStateException("media node does not support typed outbound stop");
        }
        if (requireStartCapability) {
            MediaServerCapabilityEnum required = session.isTcpActive()
                    ? MediaServerCapabilityEnum.RTP_SEND_PASSIVE
                    : MediaServerCapabilityEnum.RTP_SEND_ACTIVE;
            if (!node.supports(required)) {
                throw new IllegalStateException("media node does not support requested outbound mode");
            }
        }
        return new MediaContext(VideoMediaServerConverter.toEntity(dto), node);
    }

    private String callId(SIPRequest request) {
        return request == null || request.getCallIdHeader() == null
                ? null : StrUtil.trim(request.getCallIdHeader().getCallId());
    }

    private String sipUser(javax.sip.address.Address address) {
        return address != null && address.getURI() instanceof SipURI sipUri
                ? sipUri.getUser() : null;
    }

    private String peerIp(SIPRequest request) {
        InetAddress peer = request == null ? null : request.getPeerPacketSourceAddress();
        return peer == null ? null : peer.getHostAddress();
    }

    private boolean samePeerAddress(String left, String right) {
        try {
            return Arrays.equals(normalizePeerAddress(left), normalizePeerAddress(right));
        } catch (RuntimeException invalidAddress) {
            return false;
        }
    }

    private byte[] normalizePeerAddress(String value) {
        if (StrUtil.isBlank(value) || value.indexOf('%') >= 0
                || !InetAddresses.isInetAddress(value)) {
            throw new IllegalArgumentException("IP literal required");
        }
        byte[] address = InetAddresses.forString(value).getAddress();
        if (address.length == 16) {
            boolean mapped = true;
            for (int index = 0; index < 10; index++) {
                mapped &= address[index] == 0;
            }
            mapped &= address[10] == (byte) 0xff && address[11] == (byte) 0xff;
            if (mapped) {
                return Arrays.copyOfRange(address, 12, 16);
            }
        }
        return address;
    }

    void withContext(Map<String, String> captured, Runnable action) {
        Map<String, String> previous = new HashMap<>(ContextUtil.getLocalMap());
        Map<String, String> previousMdc = MDC.getCopyOfContextMap();
        try {
            ContextUtil.remove();
            MDC.clear();
            Map<String, String> scoped = captured == null
                    ? new HashMap<>() : new HashMap<>(captured);
            if (!scoped.isEmpty()) {
                ContextUtil.setLocalMap(new HashMap<>(scoped));
                MDC.setContextMap(new HashMap<>(scoped));
            }
            action.run();
        } finally {
            ContextUtil.remove();
            if (!previous.isEmpty()) {
                ContextUtil.setLocalMap(new HashMap<>(previous));
            }
            MDC.clear();
            if (previousMdc != null) {
                MDC.setContextMap(new HashMap<>(previousMdc));
            }
        }
    }

    private void dispatchRecovery(Map<String, String> capturedContext, Runnable action) {
        try {
            recoveryExecutor.execute(() -> withContext(capturedContext, action));
        } catch (RuntimeException rejected) {
            log.warn("[国标级联] 持久会话恢复任务提交被拒绝，保留Redis状态待下轮reconcile");
        }
    }

    private void validateSession(SendRtpInfo session) {
        if (session == null || StrUtil.hasBlank(session.getMediaIdentification(),
                session.getSsrc(), session.getCallId())) {
            throw new IllegalArgumentException("outbound RTP session identity is incomplete");
        }
    }

    /**
     * Upper-bounds one retrying media REST call and adds a scheduling/network margin. The
     * operation lock must cover this whole interval because ACK start and BYE/Hook stop share it.
     */
    static Duration mediaOperationLockLease(MediaRestConfig config) {
        try {
            return Duration.ofMillis(Math.addExact(
                    Math.multiplyExact(mediaSingleCallBudget(config).toMillis(),
                            MAX_SERIAL_MEDIA_CALLS_PER_LOCK),
                    MEDIA_OPERATION_MARGIN.toMillis()));
        } catch (ArithmeticException overflow) {
            throw new IllegalArgumentException(
                    "media.media-rest operation lock budget is too large", overflow);
        }
    }

    private static Duration mediaStartDeadline(MediaRestConfig config) {
        return mediaSingleCallBudget(config).plus(MEDIA_OPERATION_MARGIN);
    }

    private static Duration mediaSingleCallBudget(MediaRestConfig config) {
        Objects.requireNonNull(config, "mediaRestConfig");
        if (config.getConnectTimeout() <= 0 || config.getReadTimeout() <= 0
                || config.getRetryMaxAttempts() < 0
                || config.getRetryInitialInterval() < 0
                || !Double.isFinite(config.getRetryMultiplier())
                || config.getRetryMultiplier() < 1.0) {
            throw new IllegalArgumentException("invalid media.media-rest timeout/retry configuration");
        }
        try {
            long oneAttempt = Math.addExact(
                    (long) config.getConnectTimeout(), config.getReadTimeout());
            long attempts = Math.addExact((long) config.getRetryMaxAttempts(), 1L);
            long budget = Math.multiplyExact(oneAttempt, attempts);
            long interval = config.getRetryInitialInterval();
            for (int retry = 0; retry < config.getRetryMaxAttempts(); retry++) {
                budget = Math.addExact(budget, interval);
                double next = interval * config.getRetryMultiplier();
                interval = next >= MAX_MEDIA_RETRY_INTERVAL_MILLIS
                        ? MAX_MEDIA_RETRY_INTERVAL_MILLIS : (long) next;
            }
            return Duration.ofMillis(budget);
        } catch (ArithmeticException overflow) {
            throw new IllegalArgumentException(
                    "media.media-rest retry budget is too large", overflow);
        }
    }

    public enum AckOutcome {
        NOT_OUTBOUND,
        REJECTED,
        ALREADY_HANDLED,
        STARTED,
        EXPIRED,
        FAILED
    }

    public enum ByeOutcome {
        NOT_OUTBOUND,
        LOOKUP_UNAVAILABLE,
        REJECTED,
        HANDLED
    }

    private record MediaContext(VideoMediaServer server, MediaNodeService node) {
    }

    private record ByeLockResult(boolean accepted, boolean cleanupComplete) {
        private static ByeLockResult rejected() {
            return new ByeLockResult(false, false);
        }
    }

    private enum StartingRecoveryResult {
        NOT_APPLICABLE,
        COMPLETE,
        RETRY,
        CLEANUP_RETRY_NEEDS_STOP,
        CLEANUP_RETRY_ALREADY_STOPPED
    }

    private enum HookStopResult {
        IGNORED,
        HANDLED,
        RETRY,
        UNAVAILABLE
    }

    private enum SendingRecoveryResult {
        COMPLETE,
        RETRY_NEEDS_STOP,
        RETRY_ALREADY_STOPPED
    }

    private enum PersistedAuthorization {
        AUTHORIZED,
        DENIED,
        UNKNOWN
    }

    private record AuthorizationCheck(PersistedAuthorization state, VideoPlatform platform) {
    }

    @FunctionalInterface
    interface CleanupLockRunner {
        <T> T withLock(SendRtpInfo session, Supplier<T> action);
    }

    @FunctionalInterface
    interface TimeoutScheduler {
        void schedule(Runnable task, Duration delay);
    }

    @FunctionalInterface
    public interface LiveSessionAction {
        void run(SendRtpInfo session) throws Exception;
    }

    private static final class LiveSessionActionFailure extends RuntimeException {
        private final Exception cause;

        private LiveSessionActionFailure(Exception cause) {
            super(cause);
            this.cause = cause;
        }

        private Exception cause() {
            return cause;
        }
    }

    private static final class DistributedCleanupLockRunner implements CleanupLockRunner {
        private static final int RETRY_TIMES = 25;
        private static final long RETRY_SLEEP_MILLIS = 20L;
        private final DistributedLock distributedLock;
        private final Duration configuredLease;

        private DistributedCleanupLockRunner(DistributedLock distributedLock,
                                             Duration configuredLease) {
            this.distributedLock = Objects.requireNonNull(distributedLock, "distributedLock");
            this.configuredLease = Objects.requireNonNull(configuredLease, "configuredLease");
        }

        @Override
        public <T> T withLock(SendRtpInfo session, Supplier<T> action) {
            Long tenantId = ContextUtil.getTenantId();
            if (tenantId == null || tenantId <= 0) {
                throw new IllegalStateException("outbound cleanup requires a positive tenant context");
            }
            CacheKey key = VideoLockKeyBuilder.forSendRtpCleanup(
                    tenantId, session.getMediaIdentification(), session.getSsrc());
            Duration lease = configuredLease.compareTo(key.getExpire()) > 0
                    ? configuredLease : key.getExpire();
            boolean locked = distributedLock.lock(
                    key.getKey(), lease.toMillis(), RETRY_TIMES, RETRY_SLEEP_MILLIS);
            if (!locked) {
                return null;
            }
            try {
                return action.get();
            } finally {
                try {
                    distributedLock.releaseLock(key.getKey());
                } catch (RuntimeException releaseFailure) {
                    log.warn("[国标级联] 释放出站RTP清理锁失败: key={}", key.getKey());
                }
            }
        }
    }
}
