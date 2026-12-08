package com.mqttsnet.thinglinks.video.manager.stream;

import com.mqttsnet.basic.cache.lock.DistributedLock;
import com.mqttsnet.basic.cache.repository.CachePlusOps;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.thinglinks.common.lock.video.VideoLockKeyBuilder;
import com.mqttsnet.thinglinks.video.dto.gb28181.SendRtpInfo;
import com.mqttsnet.thinglinks.video.entity.media.VideoMediaServer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

/**
 * 出站 RTP {@code src_port} 租约管理器。
 *
 * <p>只读取 {@link VideoMediaServer#getSendRtpPortRange()}，不回退到接收 RTP
 * 端口范围。初始化、分配与释放均在租户+媒体节点锁下完成。</p>
 */
@Slf4j
@Component
public class SendRtpPortManager {

    private static final String FREE = "free";
    private static final String FREE_OWNER_PREFIX = "free:";
    private static final String RANGE_CONFIG_VERSION = "v1";
    private static final int MAX_PORT_COUNT = 4096;
    private static final int LOCK_RETRY_TIMES = 25;
    private static final long LOCK_RETRY_SLEEP_MILLIS = 20L;


    private final Store store;
    private final LockRunner lockRunner;

    @Autowired
    public SendRtpPortManager(CachePlusOps cachePlusOps, DistributedLock distributedLock) {
        this(new CachePlusSendRtpPortStore(cachePlusOps, distributedLock),
                new DistributedLockRunner(distributedLock));
    }

    SendRtpPortManager(Store store, LockRunner lockRunner) {
        this.store = Objects.requireNonNull(store, "store");
        this.lockRunner = Objects.requireNonNull(lockRunner, "lockRunner");
    }

    /**
     * 纯配置预检；不读取租户上下文、不访问 Redis。级联 INVITE 必须在认领 SSRC 前调用，
     * 避免无效端口范围留下永久中间态。
     */
    public void validateConfiguration(VideoMediaServer mediaServer) {
        requireMedia(mediaServer);
        parseRange(mediaServer.getSendRtpPortRange());
    }

    /**
     * 确保 sendRtpPortRange 中的偶数端口存在于池中。
     * 只补齐缺失 field，不清空、不改写已有 owner。
     */
    public void ensurePool(VideoMediaServer mediaServer) {
        String mediaIdentification = requireMedia(mediaServer);
        PortRange configuredRange = parseRange(mediaServer.getSendRtpPortRange());
        long tenantId = requireTenantId();
        CacheKey lockKey = VideoLockKeyBuilder.forSendRtpPortPool(tenantId, mediaIdentification);
        lockRunner.withLock(lockKey.getKey(), lockKey.getExpire(), () -> {
            store.ensureRange(tenantId, mediaIdentification, configuredRange, false);
            return null;
        });
    }

    /** 分配一个显式偶数 {@code src_port}；业务重传由 durable session 层处理。 */
    public int allocate(VideoMediaServer mediaServer, SendRtpInfo session) {
        String mediaIdentification = requireMedia(mediaServer);
        validateSession(mediaIdentification, session);
        PortRange configuredRange = parseRange(mediaServer.getSendRtpPortRange());
        String expectedOwner = owner(mediaIdentification, session);
        long tenantId = requireTenantId();
        ensureRangeUnderMaintenanceLock(
                tenantId, mediaIdentification, configuredRange, false, expectedOwner);
        int leasedPort = store.claim(
                tenantId, mediaIdentification, configuredRange, expectedOwner);
        if (leasedPort <= 0) {
            ensureRangeUnderMaintenanceLock(
                    tenantId, mediaIdentification, configuredRange, true, expectedOwner);
            leasedPort = store.claim(
                    tenantId, mediaIdentification, configuredRange, expectedOwner);
            if (leasedPort <= 0) {
                throw new IllegalStateException(
                        "send RTP port pool exhausted: mediaIdentification=" + mediaIdentification);
            }
        }
        session.setLocalPort(leasedPort);
        return leasedPort;
    }

    /** 分配端口并返回后续跨资源 fence 所需的精确租约快照。 */
    public PortLeaseClaim allocateLease(VideoMediaServer mediaServer, SendRtpInfo session) {
        String mediaIdentification = requireMedia(mediaServer);
        validateSession(mediaIdentification, session);
        requireText(session.getResourceLeaseId(), "session.resourceLeaseId");
        PortRange configuredRange = parseRange(mediaServer.getSendRtpPortRange());
        String expectedOwner = owner(mediaIdentification, session);
        long tenantId = requireTenantId();
        ensureRangeUnderMaintenanceLock(
                tenantId, mediaIdentification, configuredRange, false, expectedOwner);
        Store.ClaimedLease claimed = store.claimLease(
                tenantId, mediaIdentification, configuredRange, expectedOwner);
        if (claimed == null) {
            ensureRangeUnderMaintenanceLock(
                    tenantId, mediaIdentification, configuredRange, true, expectedOwner);
            claimed = store.claimLease(
                    tenantId, mediaIdentification, configuredRange, expectedOwner);
            if (claimed == null) {
                throw new IllegalStateException(
                        "send RTP port pool exhausted: mediaIdentification=" + mediaIdentification);
            }
        }
        session.setLocalPort(claimed.port());
        return new PortLeaseClaim(tenantId, mediaIdentification, claimed.port(),
                expectedOwner, claimed.claimedAtEpochMillis());
    }

    /** 在单端口锁内复核 CLAIMED 快照，并把受限句柄交给 coordinator。 */
    public <T> T withClaimedLease(
            PortLeaseClaim expected,
            OutboundRtpLeaseValueCodec.LockedLeaseAction<T> action) {
        Objects.requireNonNull(expected, "expected");
        Objects.requireNonNull(action, "action");
        long tenantId = requireTenantId();
        if (tenantId != expected.tenantId()) {
            throw new IllegalArgumentException("port lease tenant does not match current context");
        }
        return store.withLease(expected,
                Set.of(OutboundRtpLeaseValueCodec.State.CLAIMED), true, action);
    }

    /** Resume/check the post-write fence while the exact lease is PERSISTING or ATTACHED. */
    public <T> T withPersistingOrAttachedLease(
            PortLeaseClaim expected,
            OutboundRtpLeaseValueCodec.LockedLeaseAction<T> action) {
        Objects.requireNonNull(expected, "expected");
        Objects.requireNonNull(action, "action");
        long tenantId = requireTenantId();
        if (tenantId != expected.tenantId()) {
            throw new IllegalArgumentException("port lease tenant does not match current context");
        }
        return store.withLease(expected, Set.of(
                OutboundRtpLeaseValueCodec.State.PERSISTING,
                OutboundRtpLeaseValueCodec.State.ATTACHED), false, action);
    }

    /** Read an exact occupied port lease into a stable snapshot for session-side fencing. */
    public PortLeaseClaim snapshotLease(String mediaIdentification, int port,
                                        SendRtpInfo session) {
        String media = requireText(mediaIdentification, "mediaIdentification");
        validatePort(port);
        validateSession(media, session);
        requireText(session.getResourceLeaseId(), "session.resourceLeaseId");
        long tenantId = requireTenantId();
        String expectedOwner = owner(media, session);
        Store.ClaimedLease snapshot = store.snapshotLease(
                tenantId, media, port, expectedOwner);
        if (snapshot == null) return null;
        return new PortLeaseClaim(tenantId, media, port, expectedOwner,
                snapshot.claimedAtEpochMillis());
    }

    public PortLeaseScan scanLeaseCandidates(String mediaIdentification) {
        return store.scanLeaseCandidates(
                requireTenantId(), requireText(mediaIdentification, "mediaIdentification"));
    }

    public PortReconcileBeginResult beginReconcile(PortLeaseCandidate candidate) {
        Objects.requireNonNull(candidate, "candidate");
        if (candidate.claim().tenantId() != requireTenantId()) {
            throw new IllegalArgumentException("port reconcile tenant does not match context");
        }
        try {
            return store.beginReconcile(candidate);
        } catch (OutboundRtpLeaseValueCodec.LeaseGuardException failure) {
            return new PortReconcileBeginResult(
                    failure.failure() == OutboundRtpLeaseValueCodec.GuardFailure.LOCK_UNAVAILABLE
                            ? ReconcileBeginStatus.LOCK_UNAVAILABLE
                            : ReconcileBeginStatus.FAILED,
                    null);
        } catch (RuntimeException failure) {
            return new PortReconcileBeginResult(ReconcileBeginStatus.FAILED, null);
        }
    }

    public PortReconcileFinishResult finishReconcile(PortReconcileToken token, boolean release) {
        Objects.requireNonNull(token, "token");
        if (token.claim().tenantId() != requireTenantId()) {
            throw new IllegalArgumentException("port reconcile tenant does not match context");
        }
        try {
            return store.finishReconcile(token, release);
        } catch (OutboundRtpLeaseValueCodec.LeaseGuardException failure) {
            return new PortReconcileFinishResult(
                    failure.failure() == OutboundRtpLeaseValueCodec.GuardFailure.LOCK_UNAVAILABLE
                            ? ReconcileFinishStatus.LOCK_UNAVAILABLE
                            : ReconcileFinishStatus.FAILED);
        } catch (RuntimeException failure) {
            return new PortReconcileFinishResult(ReconcileFinishStatus.FAILED);
        }
    }

    /**
     * 仅当当前 owner 匹配时，把租约原子推进为不可分配的 prepared tombstone。
     * 同 owner 重试返回 true；旧 owner 在端口已被重新分配后返回 false。
     * 调用方持久化释放 checkpoint 后必须继续调用 {@link #commitRelease}，端口才会重新可分配。
     */
    public boolean release(String mediaIdentification, int port, SendRtpInfo session) {
        String media = requireText(mediaIdentification, "mediaIdentification");
        validatePort(port);
        validateSession(media, session);
        String expectedOwner = owner(media, session);
        long tenantId = requireTenantId();
        return store.release(tenantId, media, port, expectedOwner);
    }

    /** 持久化释放 checkpoint 后提交 prepared tombstone，使端口重新可分配。 */
    public boolean commitRelease(String mediaIdentification, int port, SendRtpInfo session) {
        String media = requireText(mediaIdentification, "mediaIdentification");
        validatePort(port);
        validateSession(media, session);
        String expectedOwner = owner(media, session);
        long tenantId = requireTenantId();
        return store.commitRelease(tenantId, media, port, expectedOwner);
    }

    public int getAvailableCount(String mediaIdentification) {
        long tenantId = requireTenantId();
        String media = requireText(mediaIdentification, "mediaIdentification");
        Map<Integer, String> pool = store.getAll(tenantId, media);
        validatePool(pool);
        return (int) pool.values().stream()
                .filter(SendRtpPortManager::isFree)
                .count();
    }

    static String owner(String mediaIdentification, SendRtpInfo session) {
        String media = requireText(mediaIdentification, "mediaIdentification");
        Objects.requireNonNull(session, "session");
        String ssrc = requireText(session.getSsrc(), "session.ssrc");
        String callId = requireText(session.getCallId(), "session.callId");
        String resourceLeaseId = requireText(
                session.getResourceLeaseId(), "session.resourceLeaseId");
        return OutboundRtpLeaseValueCodec.portOwner(resourceLeaseId, ssrc, callId);
    }

    private static boolean isFree(String owner) {
        return FREE.equals(owner) || (owner != null && owner.startsWith(FREE_OWNER_PREFIX));
    }

    private static void validatePool(Map<Integer, String> pool) {
        for (Map.Entry<Integer, String> entry : pool.entrySet()) {
            Integer port = entry.getKey();
            String currentOwner = entry.getValue();
            if (port == null || port <= 0 || port > 65535 || (port & 1) != 0) {
                throw new IllegalStateException("send RTP port pool contains an invalid port: " + port);
            }
            if (currentOwner == null || currentOwner.isBlank()) {
                throw new IllegalStateException("send RTP port pool contains an empty owner: port=" + port);
            }
        }
    }

    private static PortRange parseRange(String range) {
        String configuredRange = requireText(range, "sendRtpPortRange");
        String[] parts = configuredRange.split(",", -1);
        if (parts.length != 2) {
            throw new IllegalArgumentException(
                    "sendRtpPortRange must use startPort,endPort: " + configuredRange);
        }
        final int start;
        final int end;
        try {
            start = Integer.parseInt(parts[0].trim());
            end = Integer.parseInt(parts[1].trim());
        } catch (NumberFormatException invalidNumber) {
            throw new IllegalArgumentException(
                    "sendRtpPortRange contains a non-numeric port: " + configuredRange, invalidNumber);
        }
        if (start < 1024 || end > 65535 || start > end) {
            throw new IllegalArgumentException(
                    "sendRtpPortRange must satisfy 1024 <= start <= end <= 65535: " + configuredRange);
        }
        int firstEven = (start & 1) == 0 ? start : start + 1;
        if (firstEven > end) {
            throw new IllegalArgumentException(
                    "sendRtpPortRange contains no even source port: " + configuredRange);
        }
        int portCount = (end - firstEven) / 2 + 1;
        if (portCount > MAX_PORT_COUNT) {
            throw new IllegalArgumentException(
                    "sendRtpPortRange contains more than " + MAX_PORT_COUNT + " even ports: "
                            + configuredRange);
        }
        return new PortRange(firstEven, end, portCount,
                RANGE_CONFIG_VERSION + ":" + firstEven + ":" + end);
    }

    private static String requireMedia(VideoMediaServer mediaServer) {
        Objects.requireNonNull(mediaServer, "mediaServer");
        return requireText(mediaServer.getMediaIdentification(), "mediaServer.mediaIdentification");
    }

    private static void validateSession(String mediaIdentification, SendRtpInfo session) {
        Objects.requireNonNull(session, "session");
        String sessionMedia = requireText(session.getMediaIdentification(), "session.mediaIdentification");
        if (!Objects.equals(mediaIdentification, sessionMedia)) {
            throw new IllegalArgumentException("session.mediaIdentification does not match media server");
        }
        requireText(session.getSsrc(), "session.ssrc");
        requireText(session.getCallId(), "session.callId");
        requireText(session.getResourceLeaseId(), "session.resourceLeaseId");
    }

    private static void validatePort(int port) {
        if (port <= 0 || port > 65535 || (port & 1) != 0) {
            throw new IllegalArgumentException("port must be an even value in 1..65535");
        }
    }

    private void ensureRangeUnderMaintenanceLock(long tenantId, String mediaIdentification,
                                                 PortRange range, boolean force,
                                                 String guardedOwner) {
        CacheKey lockKey = VideoLockKeyBuilder.forSendRtpPortPool(tenantId, mediaIdentification);
        lockRunner.withLock(lockKey.getKey(), lockKey.getExpire(), () -> {
            store.ensureRange(tenantId, mediaIdentification, range, force, guardedOwner);
            return null;
        });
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
            throw new IllegalStateException("send RTP port pool requires a positive tenant context");
        }
        return tenantId;
    }

    record PortRange(int firstEven, int endInclusive, int count, String fingerprint) {
        boolean contains(int port) {
            return port >= firstEven && port <= endInclusive && (port & 1) == 0;
        }
    }

    public record PortLeaseClaim(long tenantId, String mediaIdentification, int port,
                                 String owner, long claimedAtEpochMillis) {
        public PortLeaseClaim {
            if (tenantId <= 0L) throw new IllegalArgumentException("tenantId must be positive");
            requireText(mediaIdentification, "mediaIdentification");
            validatePort(port);
            requireText(owner, "owner");
            if (claimedAtEpochMillis <= 0L) {
                throw new IllegalArgumentException("claimedAtEpochMillis must be positive");
            }
        }
    }

    public record PortLeaseCandidate(PortLeaseClaim claim,
                                     OutboundRtpLeaseValueCodec.State state,
                                     OutboundRtpLeaseValueCodec.State reconcileOrigin) {
        public PortLeaseCandidate {
            Objects.requireNonNull(claim, "claim");
            Objects.requireNonNull(state, "state");
            if ((state == OutboundRtpLeaseValueCodec.State.RECONCILING)
                    != (reconcileOrigin != null)) {
                throw new IllegalArgumentException("reconcile origin must match marker state");
            }
        }
    }

    public record PortLeaseScan(List<PortLeaseCandidate> candidates, int failed) {
        public PortLeaseScan {
            candidates = List.copyOf(Objects.requireNonNull(candidates, "candidates"));
            if (failed < 0) throw new IllegalArgumentException("failed must not be negative");
        }
    }

    public enum ReconcileBeginStatus {
        MARKED,
        RESUMED,
        SNAPSHOT_CHANGED,
        NOT_DUE,
        LOCK_UNAVAILABLE,
        FAILED
    }

    public record PortReconcileBeginResult(
            ReconcileBeginStatus status, PortReconcileToken token) {
        public PortReconcileBeginResult {
            Objects.requireNonNull(status, "status");
            boolean hasToken = status == ReconcileBeginStatus.MARKED
                    || status == ReconcileBeginStatus.RESUMED;
            if (hasToken != (token != null)) {
                throw new IllegalArgumentException("begin token must match begin status");
            }
        }
    }

    public enum ReconcileFinishStatus {
        RELEASED,
        RESTORED,
        MARKER_CHANGED,
        LOCK_UNAVAILABLE,
        FAILED
    }

    public record PortReconcileFinishResult(ReconcileFinishStatus status) {
        public PortReconcileFinishResult {
            Objects.requireNonNull(status, "status");
        }
    }

    public record PortReconcileToken(PortLeaseClaim claim,
                                     OutboundRtpLeaseValueCodec.State originalState) {
        public PortReconcileToken {
            Objects.requireNonNull(claim, "claim");
            if (originalState == null || originalState == OutboundRtpLeaseValueCodec.State.FREE
                    || originalState == OutboundRtpLeaseValueCodec.State.RECONCILING) {
                throw new IllegalArgumentException("occupied reconcile origin is required");
            }
        }
    }

    interface Store {
        record ClaimedLease(int port, long claimedAtEpochMillis) {
        }

        Map<Integer, String> getAll(long tenantId, String mediaIdentification);

        default void ensureRange(long tenantId, String mediaIdentification,
                                 PortRange range, boolean force) {
            ensureRange(tenantId, mediaIdentification, range, force, null);
        }

        void ensureRange(long tenantId, String mediaIdentification, PortRange range,
                         boolean force, String guardedOwner);

        int claim(long tenantId, String mediaIdentification, PortRange range, String owner);

        default ClaimedLease claimLease(long tenantId, String mediaIdentification,
                                        PortRange range, String owner) {
            throw new UnsupportedOperationException("exact port lease snapshots are unavailable");
        }

        boolean release(long tenantId, String mediaIdentification, int port, String owner);

        boolean commitRelease(long tenantId, String mediaIdentification, int port, String owner);

        default ClaimedLease snapshotLease(long tenantId, String mediaIdentification,
                                           int port, String owner) {
            throw new UnsupportedOperationException("exact port lease snapshots are unavailable");
        }

        default PortLeaseScan scanLeaseCandidates(
                long tenantId, String mediaIdentification) {
            throw new UnsupportedOperationException("port lease listing is unavailable");
        }

        default PortReconcileBeginResult beginReconcile(PortLeaseCandidate candidate) {
            throw new UnsupportedOperationException("port reconcile is unavailable");
        }

        default PortReconcileFinishResult finishReconcile(
                PortReconcileToken token, boolean release) {
            throw new UnsupportedOperationException("port reconcile is unavailable");
        }

        default <T> T withLease(
                PortLeaseClaim expected, Set<OutboundRtpLeaseValueCodec.State> allowedStates,
                boolean enforcePersistDeadline,
                OutboundRtpLeaseValueCodec.LockedLeaseAction<T> action) {
            throw new UnsupportedOperationException("exact port lease guard is unavailable");
        }
    }

    interface LockRunner {
        <T> T withLock(String key, Duration lease, Supplier<T> action);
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
                throw new IllegalStateException("unable to acquire send RTP port pool lock: " + key);
            }
            try {
                return action.get();
            } finally {
                try {
                    if (!distributedLock.releaseLock(key)) {
                        log.warn("释放发送RTP端口池锁失败（已过期或非当前持有者）: key={}", key);
                    }
                } catch (RuntimeException releaseFailure) {
                    log.warn("释放发送RTP端口池锁异常: key={}, error={}", key, releaseFailure.getMessage());
                }
            }
        }
    }
}
