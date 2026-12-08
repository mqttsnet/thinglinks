package com.mqttsnet.thinglinks.video.manager.stream;

import com.mqttsnet.basic.cache.lock.DistributedLock;
import com.mqttsnet.basic.cache.redis2.CacheResult;
import com.mqttsnet.basic.cache.redis2.RedisOps;
import com.mqttsnet.basic.cache.repository.CachePlusOps;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.model.cache.CacheHashKey;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.basic.utils.BeanPlusUtil;
import com.mqttsnet.thinglinks.common.cache.video.stream.SendRtpInfoCacheKeyBuilder;
import com.mqttsnet.thinglinks.common.lock.video.VideoLockKeyBuilder;
import com.mqttsnet.thinglinks.common.utils.SensitiveLogSanitizer;
import com.mqttsnet.thinglinks.video.dto.gb28181.SendRtpInfo;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.connection.ReturnType;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.serializer.RedisSerializer;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * 出站 RTP 推流会话管理器。
 *
 * <p>每租户一个 Redis Hash，field 由媒体节点与 SSRC 无歧义组成。
 * 会话创建在租户注册表锁下校验 Call-ID 唯一性，状态迁移在会话锁下做读改写。</p>
 */
@Slf4j
@Component
public class SendRtpInfoManager {

    private static final int LOCK_RETRY_TIMES = 25;
    private static final long LOCK_RETRY_SLEEP_MILLIS = 20L;

    private final Store store;
    private final LockRunner lockRunner;

    @Autowired
    public SendRtpInfoManager(CachePlusOps cachePlusOps, RedisOps redisOps,
                              DistributedLock distributedLock) {
        this(new RedisStore(cachePlusOps, redisOps), new DistributedLockRunner(distributedLock));
    }

    SendRtpInfoManager(Store store, LockRunner lockRunner) {
        this.store = Objects.requireNonNull(store, "store");
        this.lockRunner = Objects.requireNonNull(lockRunner, "lockRunner");
    }

    /**
     * 新建等待 ACK 的会话。同 tuple 或同租户重复 Call-ID 均拒绝覆盖。
     */
    public boolean put(SendRtpInfo session) {
        validateSession(session);
        long tenantId = requireTenantId();
        CacheKey lockKey = VideoLockKeyBuilder.forSendRtpRegistry(tenantId);
        return lockRunner.withLock(lockKey.getKey(), lockKey.getExpire(), () -> {
            if (store.get(tenantId, session.getMediaIdentification(), session.getSsrc()) != null) {
                return false;
            }
            boolean duplicateCallId = store.getAll(tenantId).stream()
                    .anyMatch(existing -> Objects.equals(session.getCallId(), existing.getCallId()));
            if (duplicateCallId) {
                return false;
            }
            session.setStatus(SessionStatus.WAIT_ACK.code());
            touchForCreate(session);
            store.put(tenantId, session);
            return true;
        });
    }

    /**
     * Returns at most {@code limit} recovery candidates from the current tenant Hash.
     *
     * <p>The cursor is process-local. Restart or another node may repeat candidates, which is
     * safe because recovery state transitions are owner-CAS/idempotent; a stable Hash is revisited
     * from cursor zero after every completed cycle. Redis HSCAN COUNT is only a hint, so this
     * contract bounds the upper-layer page and per-entry deserialization, not Redis' internal
     * reply allocation.</p>
     */
    public List<SendRtpInfo> scanCurrentTenantSessionsPage(int limit) {
        if (limit <= 0 || limit > 256) {
            throw new IllegalArgumentException("invalid session page limit");
        }
        return List.copyOf(store.scanPage(requireTenantId(), limit));
    }

    /**
     * Hook 主查询：按 (mediaIdentification, ssrc) O(1) 定位。
     */
    public SendRtpInfo getBySsrc(String mediaIdentification, String ssrc) {
        long tenantId = requireTenantId();
        String media = requireText(mediaIdentification, "mediaIdentification");
        String streamSsrc = requireText(ssrc, "ssrc");
        SendRtpInfo session = store.get(tenantId, media, streamSsrc);
        if (session == null) {
            return null;
        }
        if (!Objects.equals(media, session.getMediaIdentification())
                || !Objects.equals(streamSsrc, session.getSsrc())) {
            log.warn("拒绝读取标识不匹配的出站RTP会话: tenantId={}, mediaIdentification={}, ssrc={}",
                    tenantId, media, streamSsrc);
            throw new CorruptSessionException();
        }
        return session;
    }

    /**
     * ACK 查询：只 HGETALL 当前租户的单个会话 Hash。
     */
    public SendRtpInfo getByCallId(String callId) {
        long tenantId = requireTenantId();
        String expectedCallId = requireText(callId, "callId");
        SendRtpInfo found = null;
        for (SendRtpInfo session : store.getAll(tenantId)) {
            if (!Objects.equals(expectedCallId, session.getCallId())) {
                continue;
            }
            if (found != null) {
                log.warn("拒绝不唯一的出站RTP Call-ID: tenantId={}, callId={}", tenantId, expectedCallId);
                throw new AmbiguousSessionException();
            }
            found = session;
        }
        return found;
    }

    /** Claims the durable WAIT_ACK -> STARTING intent with a unique fencing token. */
    public boolean claimStarting(String mediaIdentification, String ssrc, String callId,
                                 String attemptId, long startDeadlineEpochMillis) {
        String expectedAttempt = requireText(attemptId, "attemptId");
        if (startDeadlineEpochMillis <= System.currentTimeMillis()) {
            throw new IllegalArgumentException("startDeadlineEpochMillis must be in the future");
        }
        long tenantId = requireTenantId();
        String media = requireText(mediaIdentification, "mediaIdentification");
        String streamSsrc = requireText(ssrc, "ssrc");
        String expectedCallId = requireText(callId, "callId");
        CacheKey lockKey = VideoLockKeyBuilder.forSendRtpSession(tenantId, media, streamSsrc);
        return lockRunner.withLock(lockKey.getKey(), lockKey.getExpire(), () -> {
            SendRtpInfo current = store.get(tenantId, media, streamSsrc);
            if (!isOwnedBy(current, expectedCallId)
                    || current.getStatus() != SessionStatus.WAIT_ACK.code()
                    || current.getAckDeadlineEpochMillis() <= System.currentTimeMillis()) {
                return false;
            }
            current.setStatus(SessionStatus.STARTING.code());
            current.setStartAttemptId(expectedAttempt);
            current.setStartDeadlineEpochMillis(startDeadlineEpochMillis);
            touch(current);
            store.put(tenantId, current);
            return true;
        });
    }

    /** Checkpoints typed start success; only the STARTING fencing token may win. */
    public boolean markSending(String mediaIdentification, String ssrc, String callId,
                               String attemptId) {
        String expectedAttempt = requireText(attemptId, "attemptId");
        long tenantId = requireTenantId();
        String media = requireText(mediaIdentification, "mediaIdentification");
        String streamSsrc = requireText(ssrc, "ssrc");
        String expectedCallId = requireText(callId, "callId");
        CacheKey lockKey = VideoLockKeyBuilder.forSendRtpSession(tenantId, media, streamSsrc);
        return lockRunner.withLock(lockKey.getKey(), lockKey.getExpire(), () -> {
            SendRtpInfo current = store.get(tenantId, media, streamSsrc);
            if (!isOwnedBy(current, expectedCallId)
                    || !Objects.equals(expectedAttempt, current.getStartAttemptId())) {
                return false;
            }
            if (current.getStatus() == SessionStatus.SENDING.code()) {
                return true;
            }
            if (current.getStatus() != SessionStatus.STARTING.code()) {
                return false;
            }
            current.setStatus(SessionStatus.SENDING.code());
            current.setStartDeadlineEpochMillis(0L);
            touch(current);
            store.put(tenantId, current);
            return true;
        });
    }

    /**
     * 会话进入终态；允许从等待 ACK 或发送中收口，重复收口返回 false。
     */
    public boolean transitionToTerminal(String mediaIdentification, String ssrc, String callId) {
        TerminationClaim claim = claimTermination(mediaIdentification, ssrc, callId);
        return claim != null && claim.firstClaim();
    }

    /**
     * 原子认领一次终止，并保留终止前状态供清理编排判断是否需要 stop。
     *
     * <p>首个竞争者把 WAIT_ACK/SENDING 写成对应终态。相同 owner 的后续调用会返回
     * {@code firstClaim=false} 的同源状态，允许 stop/端口/SSRC/删除任一步骤异常后重试；
     * 不匹配 owner、未知状态和替换会话返回 {@code null}。</p>
     */
    public TerminationClaim claimTermination(String mediaIdentification, String ssrc, String callId) {
        return claimTermination(mediaIdentification, ssrc, callId, false);
    }

    /**
     * ACK 等待超时专用认领。只能把 WAIT_ACK 收口，绝不触碰已经进入 SENDING 的会话。
     */
    public TerminationClaim claimWaitAckTimeout(String mediaIdentification, String ssrc, String callId) {
        return claimTermination(mediaIdentification, ssrc, callId, true);
    }

    /**
     * Records that typed outbound stop is complete (or the hook proved it already stopped).
     * This owner-CAS checkpoint makes later port/SSRC cleanup retries safe without issuing a
     * second stop that could report false merely because the first stop already succeeded.
     */
    public boolean markStopCompleted(String mediaIdentification, String ssrc, String callId) {
        long tenantId = requireTenantId();
        String media = requireText(mediaIdentification, "mediaIdentification");
        String streamSsrc = requireText(ssrc, "ssrc");
        String expectedCallId = requireText(callId, "callId");
        CacheKey lockKey = VideoLockKeyBuilder.forSendRtpSession(tenantId, media, streamSsrc);
        return lockRunner.withLock(lockKey.getKey(), lockKey.getExpire(), () -> {
            SendRtpInfo current = store.get(tenantId, media, streamSsrc);
            if (!isOwnedBy(current, expectedCallId)) {
                return false;
            }
            if (current.getStatus() == SessionStatus.TERMINAL_STOPPED.code()) {
                return true;
            }
            if (current.getStatus() != SessionStatus.TERMINAL_SENDING.code()) {
                return false;
            }
            current.setStatus(SessionStatus.TERMINAL_STOPPED.code());
            touch(current);
            store.put(tenantId, current);
            return true;
        });
    }

    /** Atomically accepts a strictly increasing remote in-dialog CSeq. */
    public boolean advanceRemoteDialogCseq(String mediaIdentification, String ssrc,
                                           String callId, long remoteCseq) {
        if (remoteCseq <= 0L) {
            return false;
        }
        long tenantId = requireTenantId();
        String media = requireText(mediaIdentification, "mediaIdentification");
        String streamSsrc = requireText(ssrc, "ssrc");
        String expectedCallId = requireText(callId, "callId");
        CacheKey lockKey = VideoLockKeyBuilder.forSendRtpSession(tenantId, media, streamSsrc);
        return lockRunner.withLock(lockKey.getKey(), lockKey.getExpire(), () -> {
            SendRtpInfo current = store.get(tenantId, media, streamSsrc);
            if (!isOwnedBy(current, expectedCallId)
                    || remoteCseq <= current.getRemoteDialogCseq()
                    || current.getStatus() >= SessionStatus.TERMINAL.code()) {
                return false;
            }
            current.setRemoteDialogCseq(remoteCseq);
            touch(current);
            store.put(tenantId, current);
            return true;
        });
    }

    /** Owner-CAS heartbeat used to throttle durable SENDING probes without changing state. */
    public boolean touchOwnedSession(String mediaIdentification, String ssrc, String callId) {
        long tenantId = requireTenantId();
        String media = requireText(mediaIdentification, "mediaIdentification");
        String streamSsrc = requireText(ssrc, "ssrc");
        String expectedCallId = requireText(callId, "callId");
        CacheKey lockKey = VideoLockKeyBuilder.forSendRtpSession(tenantId, media, streamSsrc);
        return lockRunner.withLock(lockKey.getKey(), lockKey.getExpire(), () -> {
            SendRtpInfo current = store.get(tenantId, media, streamSsrc);
            if (!isOwnedBy(current, expectedCallId)) {
                return false;
            }
            touch(current);
            store.put(tenantId, current);
            return true;
        });
    }

    /** Checkpoints a successful owner-CAS port release preparation before it becomes reusable. */
    public boolean markPortReleasePrepared(String mediaIdentification, String ssrc, String callId) {
        return checkpoint(mediaIdentification, ssrc, callId,
                new int[]{SessionStatus.TERMINAL.code(), SessionStatus.TERMINAL_STOPPED.code()},
                SessionStatus.PORT_RELEASE_PREPARED);
    }

    /** Checkpoints a successful owner-CAS SSRC release preparation before it becomes reusable. */
    public boolean markSsrcReleasePrepared(String mediaIdentification, String ssrc, String callId) {
        return checkpoint(mediaIdentification, ssrc, callId,
                new int[]{SessionStatus.PORT_RELEASE_PREPARED.code()},
                SessionStatus.SSRC_RELEASE_PREPARED);
    }

    /**
     * 只删除 tuple 与 Call-ID 都匹配的会话，迟到的旧会话不会删掉替换者。
     */
    public boolean remove(String mediaIdentification, String ssrc, String callId) {
        long tenantId = requireTenantId();
        String media = requireText(mediaIdentification, "mediaIdentification");
        String streamSsrc = requireText(ssrc, "ssrc");
        String expectedCallId = requireText(callId, "callId");
        CacheKey lockKey = VideoLockKeyBuilder.forSendRtpSession(tenantId, media, streamSsrc);
        return lockRunner.withLock(lockKey.getKey(), lockKey.getExpire(), () -> {
            SendRtpInfo current = store.get(tenantId, media, streamSsrc);
            if (!isOwnedBy(current, expectedCallId)) {
                return false;
            }
            store.remove(tenantId, media, streamSsrc);
            return true;
        });
    }

    /** 删除 tuple、Call-ID 与资源租约代次都精确匹配的会话。 */
    public boolean removeExactLease(String mediaIdentification, String ssrc,
                                    String callId, String resourceLeaseId) {
        long tenantId = requireTenantId();
        String media = requireText(mediaIdentification, "mediaIdentification");
        String streamSsrc = requireText(ssrc, "ssrc");
        String expectedCallId = requireText(callId, "callId");
        String expectedLeaseId = requireText(resourceLeaseId, "resourceLeaseId");
        CacheKey lockKey = VideoLockKeyBuilder.forSendRtpSession(tenantId, media, streamSsrc);
        return lockRunner.withLock(lockKey.getKey(), lockKey.getExpire(), () -> {
            SendRtpInfo current = store.get(tenantId, media, streamSsrc);
            if (!isOwnedBy(current, expectedCallId)
                    || !Objects.equals(expectedLeaseId, current.getResourceLeaseId())) {
                return false;
            }
            store.remove(tenantId, media, streamSsrc);
            return true;
        });
    }

    private boolean transition(String mediaIdentification, String ssrc, String callId,
                               SessionStatus expected, SessionStatus target) {
        long tenantId = requireTenantId();
        String media = requireText(mediaIdentification, "mediaIdentification");
        String streamSsrc = requireText(ssrc, "ssrc");
        String expectedCallId = requireText(callId, "callId");
        CacheKey lockKey = VideoLockKeyBuilder.forSendRtpSession(tenantId, media, streamSsrc);
        return lockRunner.withLock(lockKey.getKey(), lockKey.getExpire(), () -> {
            SendRtpInfo current = store.get(tenantId, media, streamSsrc);
            if (!isOwnedBy(current, expectedCallId) || current.getStatus() != expected.code()) {
                return false;
            }
            current.setStatus(target.code());
            touch(current);
            store.put(tenantId, current);
            return true;
        });
    }

    private static boolean isOwnedBy(SendRtpInfo session, String callId) {
        return session != null && Objects.equals(callId, session.getCallId());
    }

    private TerminationClaim claimTermination(String mediaIdentification, String ssrc,
                                              String callId, boolean waitAckOnly) {
        long tenantId = requireTenantId();
        String media = requireText(mediaIdentification, "mediaIdentification");
        String streamSsrc = requireText(ssrc, "ssrc");
        String expectedCallId = requireText(callId, "callId");
        CacheKey lockKey = VideoLockKeyBuilder.forSendRtpSession(tenantId, media, streamSsrc);
        return lockRunner.withLock(lockKey.getKey(), lockKey.getExpire(), () -> {
            SendRtpInfo current = store.get(tenantId, media, streamSsrc);
            if (!isOwnedBy(current, expectedCallId)) {
                return null;
            }
            if (current.getStatus() == SessionStatus.WAIT_ACK.code()) {
                current.setStatus(SessionStatus.TERMINAL.code());
                touch(current);
                store.put(tenantId, current);
                return new TerminationClaim(current, SessionStatus.WAIT_ACK, true);
            }
            if (current.getStatus() == SessionStatus.STARTING.code()
                    || current.getStatus() == SessionStatus.SENDING.code()) {
                if (waitAckOnly) {
                    return null;
                }
                SessionStatus previous = current.getStatus() == SessionStatus.STARTING.code()
                        ? SessionStatus.STARTING : SessionStatus.SENDING;
                current.setStatus(SessionStatus.TERMINAL_SENDING.code());
                touch(current);
                store.put(tenantId, current);
                return new TerminationClaim(current, previous, true);
            }
            if (current.getStatus() == SessionStatus.TERMINAL.code()) {
                return new TerminationClaim(current, SessionStatus.WAIT_ACK, false);
            }
            if (!waitAckOnly && current.getStatus() == SessionStatus.TERMINAL_SENDING.code()) {
                return new TerminationClaim(current, SessionStatus.SENDING, false);
            }
            if (!waitAckOnly && current.getStatus() == SessionStatus.TERMINAL_STOPPED.code()) {
                return new TerminationClaim(current, SessionStatus.SENDING, false);
            }
            if (!waitAckOnly && (current.getStatus() == SessionStatus.PORT_RELEASE_PREPARED.code()
                    || current.getStatus() == SessionStatus.SSRC_RELEASE_PREPARED.code())) {
                return new TerminationClaim(current, SessionStatus.WAIT_ACK, false);
            }
            return null;
        });
    }

    private boolean checkpoint(String mediaIdentification, String ssrc, String callId,
                               int[] allowedSources, SessionStatus target) {
        long tenantId = requireTenantId();
        String media = requireText(mediaIdentification, "mediaIdentification");
        String streamSsrc = requireText(ssrc, "ssrc");
        String expectedCallId = requireText(callId, "callId");
        CacheKey lockKey = VideoLockKeyBuilder.forSendRtpSession(tenantId, media, streamSsrc);
        return lockRunner.withLock(lockKey.getKey(), lockKey.getExpire(), () -> {
            SendRtpInfo current = store.get(tenantId, media, streamSsrc);
            if (!isOwnedBy(current, expectedCallId)) {
                return false;
            }
            if (current.getStatus() == target.code()) {
                return true;
            }
            boolean allowed = false;
            for (int source : allowedSources) {
                allowed |= current.getStatus() == source;
            }
            if (!allowed) {
                return false;
            }
            current.setStatus(target.code());
            touch(current);
            store.put(tenantId, current);
            return true;
        });
    }

    private static void touchForCreate(SendRtpInfo session) {
        long now = System.currentTimeMillis();
        if (session.getCreatedAtEpochMillis() <= 0L) {
            session.setCreatedAtEpochMillis(now);
        }
        session.setUpdatedAtEpochMillis(now);
    }

    private static void touch(SendRtpInfo session) {
        session.setUpdatedAtEpochMillis(System.currentTimeMillis());
    }

    private static void validateSession(SendRtpInfo session) {
        Objects.requireNonNull(session, "session");
        requireText(session.getMediaIdentification(), "session.mediaIdentification");
        requireText(session.getSsrc(), "session.ssrc");
        requireText(session.getCallId(), "session.callId");
        requireText(session.getTargetId(), "session.targetId");
        if (session.isSendToPlatform()) {
            requireText(session.getFromTag(), "session.fromTag");
            requireText(session.getToTag(), "session.toTag");
            requireText(session.getOfferSsrc(), "session.offerSsrc");
            requireText(session.getChannelIdentification(), "session.channelIdentification");
            requireText(session.getSourceDeviceIdentification(),
                    "session.sourceDeviceIdentification");
            requireText(session.getSourceChannelIdentification(),
                    "session.sourceChannelIdentification");
            requireText(session.getRemoteSipHost(), "session.remoteSipHost");
            requireText(session.getRemoteSipTransport(), "session.remoteSipTransport");
            requireText(session.getLocalSipHost(), "session.localSipHost");
            requireText(session.getLocalSipDomain(), "session.localSipDomain");
            requireText(session.getLocalSipTransport(), "session.localSipTransport");
            requireText(session.getLocalPlatformDeviceGbId(), "session.localPlatformDeviceGbId");
            requireText(session.getResourceLeaseId(), "session.resourceLeaseId");
            if (session.getOriginalInviteCseq() <= 0L
                    || session.getRemoteDialogCseq() < session.getOriginalInviteCseq()
                    || session.getAckDeadlineEpochMillis() <= 0L
                    || session.getLocalSipPort() <= 0 || session.getLocalSipPort() > 65535
                    || session.getRemoteSipPort() <= 0 || session.getRemoteSipPort() > 65535) {
                throw new IllegalArgumentException("outbound platform session metadata is incomplete");
            }
        }
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }

    private static long requireTenantId() {
        Long tenantId = ContextUtil.getTenantId();
        if (tenantId == null || tenantId <= 0) {
            throw new IllegalStateException("outbound RTP session requires a positive tenant context");
        }
        return tenantId;
    }

    public enum SessionStatus {
        WAIT_ACK(1),
        /** ACK was validated and typed start is in-flight/outcome-uncertain. */
        STARTING(2),
        SENDING(3),
        /** Terminal session that never started outbound RTP. */
        TERMINAL(4),
        /** Terminal session that may still need a typed stop before lease release. */
        TERMINAL_SENDING(5),
        /** Typed stop completed; cleanup retries may continue directly with owner leases. */
        TERMINAL_STOPPED(6),
        /** Port owner tombstone is durable; cleanup may make the port available. */
        PORT_RELEASE_PREPARED(7),
        /** SSRC owner tombstone is durable; cleanup may make the SSRC available then remove session. */
        SSRC_RELEASE_PREPARED(8);

        private final int code;

        SessionStatus(int code) {
            this.code = code;
        }

        public int code() {
            return code;
        }
    }

    /** The durable registry contains more than one tuple for a Call-ID; absence is unknowable. */
    public static final class AmbiguousSessionException extends IllegalStateException {
        public AmbiguousSessionException() {
            super("outbound RTP Call-ID is ambiguous");
        }
    }

    /** The tuple field and serialized owner disagree; callers must retain all credentials. */
    public static final class CorruptSessionException extends IllegalStateException {
        public CorruptSessionException() {
            super("outbound RTP session tuple is corrupt");
        }
    }

    /** Detached cleanup decision returned while the session lock is held. */
    public record TerminationClaim(SendRtpInfo session,
                                   SessionStatus previousStatus,
                                   boolean firstClaim) {
    }

    interface Store {
        SendRtpInfo get(long tenantId, String mediaIdentification, String ssrc);

        List<SendRtpInfo> scanPage(long tenantId, int limit);

        List<SendRtpInfo> getAll(long tenantId);

        void put(long tenantId, SendRtpInfo session);

        void remove(long tenantId, String mediaIdentification, String ssrc);
    }

    interface LockRunner {
        <T> T withLock(String key, Duration lease, Supplier<T> action);
    }

    static final class RedisStore implements Store {
        private static final String HASH_SCAN_SCRIPT = """
                return redis.call('hscan', KEYS[1], ARGV[1], 'count', ARGV[2])
                """;

        private final CachePlusOps cachePlusOps;
        private final StringRedisTemplate strings;
        private final RedisTemplate<String, Object> objects;
        private final Object sessionScanLock = new Object();
        private final Map<Long, String> sessionScanCursors = new HashMap<>();
        private final Map<Long, List<String>> sessionScanPending = new HashMap<>();

        RedisStore(CachePlusOps cachePlusOps) {
            this(cachePlusOps, null);
        }

        RedisStore(CachePlusOps cachePlusOps, RedisOps redisOps) {
            this.cachePlusOps = Objects.requireNonNull(cachePlusOps, "cachePlusOps");
            this.strings = redisOps == null ? null : Objects.requireNonNull(
                    redisOps.getStringRedisTemplate(), "stringRedisTemplate");
            this.objects = redisOps == null ? null : Objects.requireNonNull(
                    redisOps.getRedisTemplate(), "redisTemplate");
        }

        @Override
        public SendRtpInfo get(long tenantId, String mediaIdentification, String ssrc) {
            CacheResult<Object> result = cachePlusOps.hGet(
                    SendRtpInfoCacheKeyBuilder.builder(tenantId, mediaIdentification, ssrc));
            return result == null ? null : toSession(result.getRawValue());
        }

        @Override
        public List<SendRtpInfo> scanPage(long tenantId, int limit) {
            requireRedisScanSupport();
            List<String> fields = scanSessionFields(tenantId, limit);
            if (fields.isEmpty()) {
                return List.of();
            }
            String hashKey = SendRtpInfoCacheKeyBuilder.builder(tenantId).getKey();
            List<SendRtpInfo> sessions = new ArrayList<>(fields.size());
            for (String field : fields) {
                try {
                    Object raw = objects.opsForHash().get(hashKey, field);
                    SendRtpInfo session = toSession(raw);
                    if (session == null || session.getCallId() == null
                            || session.getCallId().isBlank()
                            || !Objects.equals(field, SendRtpInfoCacheKeyBuilder.tupleField(
                            session.getMediaIdentification(), session.getSsrc()))) {
                        throw new IllegalStateException(
                                "outbound RTP session field/payload mismatch");
                    }
                    sessions.add(session);
                } catch (RuntimeException corruptEntry) {
                    log.warn("跳过不可反序列化的出站RTP会话缓存: tenantId={}, field={}, error={}",
                            tenantId, SensitiveLogSanitizer.sanitize(field),
                            corruptEntry.getClass().getSimpleName());
                }
            }
            return sessions;
        }

        @Override
        public List<SendRtpInfo> getAll(long tenantId) {
            Map<Object, CacheResult<Object>> entries = cachePlusOps.hGetAll(
                    SendRtpInfoCacheKeyBuilder.builder(tenantId));
            if (entries == null || entries.isEmpty()) {
                return List.of();
            }
            List<SendRtpInfo> sessions = new ArrayList<>(entries.size());
            for (Map.Entry<Object, CacheResult<Object>> entry : entries.entrySet()) {
                String field = String.valueOf(entry.getKey());
                try {
                    CacheResult<Object> result = entry.getValue();
                    SendRtpInfo session = result == null ? null : toSession(result.getRawValue());
                    if (session == null || session.getMediaIdentification() == null
                            || session.getMediaIdentification().isBlank()
                            || session.getSsrc() == null || session.getSsrc().isBlank()
                            || session.getCallId() == null || session.getCallId().isBlank()
                            || !Objects.equals(field, SendRtpInfoCacheKeyBuilder.tupleField(
                            session.getMediaIdentification(), session.getSsrc()))) {
                        log.warn("跳过损坏的出站RTP会话缓存: tenantId={}, field={}",
                                tenantId, field);
                        continue;
                    }
                    sessions.add(session);
                } catch (RuntimeException corruptEntry) {
                    log.warn("跳过不可反序列化的出站RTP会话缓存: tenantId={}, field={}",
                            tenantId, field);
                }
            }
            return sessions;
        }

        @Override
        public void put(long tenantId, SendRtpInfo session) {
            CacheHashKey fieldKey = SendRtpInfoCacheKeyBuilder.builder(
                    tenantId, session.getMediaIdentification(), session.getSsrc());
            cachePlusOps.hSet(fieldKey, session);
        }

        @Override
        public void remove(long tenantId, String mediaIdentification, String ssrc) {
            cachePlusOps.hDel(SendRtpInfoCacheKeyBuilder.builder(
                    tenantId, mediaIdentification, ssrc));
        }

        /**
         * Stateful per-tenant HSCAN. Overflow returned by Redis is retained before advancing the
         * cursor, so the upper-layer page is bounded without permanently dropping a stable field.
         */
        private List<String> scanSessionFields(long tenantId, int limit) {
            synchronized (sessionScanLock) {
                List<String> available = sessionScanPending.getOrDefault(tenantId, List.of());
                String cursor = sessionScanCursors.getOrDefault(tenantId, "0");
                String nextCursor = cursor;
                if (available.isEmpty()) {
                    RawHashFieldScan scan = parseHashScanFields(evalHashScan(
                            SendRtpInfoCacheKeyBuilder.builder(tenantId).getKey(),
                            cursor, limit));
                    available = scan.fields();
                    nextCursor = scan.nextCursor();
                }
                int end = Math.min(available.size(), limit);
                List<String> selected = List.copyOf(available.subList(0, end));
                List<String> pending = end == available.size()
                        ? List.of() : List.copyOf(available.subList(end, available.size()));
                if (pending.isEmpty()) sessionScanPending.remove(tenantId);
                else sessionScanPending.put(tenantId, pending);
                if (pending.isEmpty() && "0".equals(nextCursor)) {
                    sessionScanCursors.remove(tenantId);
                } else {
                    sessionScanCursors.put(tenantId, nextCursor);
                }
                return selected;
            }
        }

        private Object evalHashScan(String key, String cursor, int limit) {
            RedisSerializer<String> serializer = strings.getStringSerializer();
            return strings.execute((RedisCallback<Object>) connection -> connection.eval(
                    serializer.serialize(HASH_SCAN_SCRIPT), ReturnType.MULTI, 1,
                    serializer.serialize(key), serializer.serialize(cursor),
                    serializer.serialize(Integer.toString(limit))));
        }

        private RawHashFieldScan parseHashScanFields(Object raw) {
            if (!(raw instanceof List<?> outer) || outer.size() != 2) {
                throw new IllegalStateException("Redis HSCAN returned malformed result");
            }
            String nextCursor = text(outer.get(0));
            if (!asciiNonNegative(nextCursor)) {
                throw new IllegalStateException("Redis HSCAN cursor is corrupt");
            }
            if (!(outer.get(1) instanceof List<?> values) || (values.size() & 1) != 0) {
                throw new IllegalStateException("Redis HSCAN payload is malformed");
            }
            List<String> fields = new ArrayList<>(values.size() / 2);
            for (int index = 0; index < values.size(); index += 2) {
                fields.add(text(values.get(index)));
            }
            return new RawHashFieldScan(nextCursor, fields);
        }

        private static String text(Object value) {
            return value instanceof byte[] bytes
                    ? new String(bytes, StandardCharsets.UTF_8) : String.valueOf(value);
        }

        private static boolean asciiNonNegative(String value) {
            if (value == null || value.isEmpty()) return false;
            for (int index = 0; index < value.length(); index++) {
                char character = value.charAt(index);
                if (character < '0' || character > '9') return false;
            }
            return true;
        }

        private void requireRedisScanSupport() {
            if (strings == null || objects == null) {
                throw new IllegalStateException(
                        "outbound RTP session paging requires the RedisOps constructor");
            }
        }

        private record RawHashFieldScan(String nextCursor, List<String> fields) { }

        private static SendRtpInfo toSession(Object rawValue) {
            if (rawValue == null) {
                return null;
            }
            if (rawValue instanceof SendRtpInfo session) {
                return session;
            }
            return BeanPlusUtil.toBeanIgnoreError(rawValue, SendRtpInfo.class);
        }
    }

    private static final class DistributedLockRunner implements LockRunner {
        private final DistributedLock distributedLock;

        private DistributedLockRunner(DistributedLock distributedLock) {
            this.distributedLock = Objects.requireNonNull(distributedLock, "distributedLock");
        }

        @Override
        public <T> T withLock(String key, Duration lease, Supplier<T> action) {
            boolean locked = distributedLock.lock(
                    key, lease.toMillis(), LOCK_RETRY_TIMES, LOCK_RETRY_SLEEP_MILLIS);
            if (!locked) {
                throw new IllegalStateException("unable to acquire outbound RTP session lock: " + key);
            }
            try {
                return action.get();
            } finally {
                try {
                    if (!distributedLock.releaseLock(key)) {
                        log.warn("释放出站RTP会话锁失败（已过期或非当前持有者）: key={}", key);
                    }
                } catch (RuntimeException releaseFailure) {
                    log.warn("释放出站RTP会话锁异常: key={}, error={}", key, releaseFailure.getMessage());
                }
            }
        }
    }
}
