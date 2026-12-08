package com.mqttsnet.thinglinks.video.manager.audio;

import cn.hutool.core.util.StrUtil;
import com.alibaba.fastjson2.JSON;
import com.google.common.net.InetAddresses;
import com.mqttsnet.basic.cache.redis2.CacheResult;
import com.mqttsnet.basic.cache.redis2.RedisOps;
import com.mqttsnet.basic.cache.lock.DistributedLock;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.basic.utils.BeanPlusUtil;
import com.mqttsnet.thinglinks.common.cache.video.audio.AudioBroadcastSessionCacheKeyBuilder;
import com.mqttsnet.thinglinks.common.exception.code.BusinessExceptionCode;
import com.mqttsnet.thinglinks.common.lock.video.VideoLockKeyBuilder;
import com.mqttsnet.thinglinks.video.dto.gb28181.audio.AudioBroadcastSession;
import com.mqttsnet.thinglinks.video.enumeration.gb28181.AudioBroadcastCatchStatusEnum;
import com.mqttsnet.thinglinks.video.service.support.ZlmHookMediaIdentityValidator;
import com.mqttsnet.thinglinks.video.utils.gb28181.DirectSipUriNormalizer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.connection.ReturnType;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.data.redis.serializer.RedisSerializer;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.net.InetAddress;
import java.util.Objects;
import java.util.UUID;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import java.util.function.LongSupplier;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

/**
 * 语音对讲会话的 Redis 原子原语所有者。
 */
@Component
@Slf4j
public class AudioBroadcastManager {

    static final Duration WAITING_TTL = Duration.ofSeconds(20);
    static final Duration BUSINESS_WAIT_TIMEOUT = Duration.ofSeconds(10);
    static final Duration STARTING_TTL = Duration.ofSeconds(60);
    static final Duration ACTIVE_TTL = Duration.ofMinutes(5);
    static final Duration TERMINAL_TTL = Duration.ofSeconds(60);
    static final Duration PUBLISH_TOKEN_TTL = Duration.ofSeconds(60);
    static final Duration PUBLISH_RESERVATION_TTL = Duration.ofSeconds(5);
    static final Duration MEDIA_RECOVERY_RETRY = Duration.ofSeconds(5);

    private static final int MAX_PUBLISH_TOKEN_LENGTH = 256;
    private static final int MAX_START_CLAIM_RETRIES = 16;
    private static final int MAX_RECOVERY_BATCH = 64;
    private static final String SHA_256 = "SHA-256";
    private static final char[] LOWER_HEX = "0123456789abcdef".toCharArray();

    private static final String COMPARE_AND_DELETE_SCRIPT = """
            if redis.call('get', KEYS[1]) == ARGV[1] then
                return redis.call('del', KEYS[1])
            else
                return 0
            end
            """;

    private static final String COMPARE_AND_EXPIRE_SCRIPT = """
            if redis.call('get', KEYS[1]) == ARGV[1] then
                return redis.call('pexpire', KEYS[1], ARGV[2])
            else
                return 0
            end
            """;

    private static final String COMPARE_AND_SET_SCRIPT = """
            if redis.call('get', KEYS[1]) == ARGV[1] then
                redis.call('set', KEYS[1], ARGV[2], 'KEEPTTL')
                return 1
            else
                return 0
            end
            """;

    private static final String COMPARE_AND_SET_SESSION_SCRIPT = """
            if redis.call('get', KEYS[1]) == ARGV[1] then
                redis.call('set', KEYS[1], ARGV[2], 'PX', ARGV[3])
                return 1
            else
                return 0
            end
            """;

    private static final String COMPARE_AND_DELETE_SESSION_SCRIPT = """
            if redis.call('get', KEYS[1]) == ARGV[1] then
                return redis.call('del', KEYS[1])
            else
                return 0
            end
            """;

    private static final String INCREMENT_PERSISTENT_SCRIPT = """
            local value = redis.call('incr', KEYS[1])
            redis.call('persist', KEYS[1])
            return value
            """;

    private static final String REGISTER_TENANT_SCRIPT = """
            redis.call('hsetnx', KEYS[1], ARGV[1], ARGV[2])
            redis.call('persist', KEYS[1])
            return 1
            """;

    private static final String BEGIN_RECOVERY_SCRIPT = """
            if redis.call('hexists', KEYS[1], ARGV[1]) == 1 then return 1 end
            if redis.call('hexists', KEYS[1], ARGV[3]) == 1 then return 2 end
            if redis.call('hexists', KEYS[1], ARGV[4]) == 1 then return 3 end
            if redis.call('hexists', KEYS[1], ARGV[5]) == 1
                    or redis.call('hexists', KEYS[1], ARGV[6]) == 1 then return 4 end
            redis.call('hset', KEYS[1],
                    ARGV[1], ARGV[2],
                    ARGV[3], ARGV[7],
                    ARGV[4], ARGV[7],
                    ARGV[5], ARGV[7],
                    ARGV[6], ARGV[7])
            redis.call('persist', KEYS[1])
            return 0
            """;

    private static final String COMPENSATE_CREATION_RECOVERY_SCRIPT = """
            if redis.call('hget', KEYS[1], ARGV[1]) ~= ARGV[2] then return 0 end
            if redis.call('hget', KEYS[1], ARGV[3]) ~= ARGV[7]
                    or redis.call('hget', KEYS[1], ARGV[4]) ~= ARGV[7]
                    or redis.call('hget', KEYS[1], ARGV[5]) ~= ARGV[7]
                    or redis.call('hget', KEYS[1], ARGV[6]) ~= ARGV[7] then return 0 end
            redis.call('hdel', KEYS[1], ARGV[1], ARGV[3], ARGV[4], ARGV[5], ARGV[6])
            redis.call('persist', KEYS[1])
            return 1
            """;

    private static final String CLAIM_RESOURCE_OWNERS_SCRIPT = """
            if redis.call('hget', KEYS[1], ARGV[1]) ~= ARGV[2] then return 2 end
            local callOwner = redis.call('hget', KEYS[1], ARGV[3])
            local senderOwner = redis.call('hget', KEYS[1], ARGV[4])
            if (callOwner and callOwner ~= ARGV[5])
                    or (senderOwner and senderOwner ~= ARGV[5]) then return 1 end
            redis.call('hset', KEYS[1], ARGV[3], ARGV[5], ARGV[4], ARGV[5])
            redis.call('persist', KEYS[1])
            return 0
            """;

    private static final String RELEASE_RESOURCE_OWNERS_SCRIPT = """
            if redis.call('hget', KEYS[1], ARGV[1]) ~= ARGV[2] then return 0 end
            if redis.call('hget', KEYS[1], ARGV[3]) ~= ARGV[5]
                    or redis.call('hget', KEYS[1], ARGV[4]) ~= ARGV[5] then return 0 end
            redis.call('hdel', KEYS[1], ARGV[3], ARGV[4])
            redis.call('persist', KEYS[1])
            return 1
            """;

    private static final String COMPARE_AND_SET_RECOVERY_SCRIPT = """
            if redis.call('hget', KEYS[1], ARGV[1]) ~= ARGV[2] then return 0 end
            redis.call('hset', KEYS[1], ARGV[1], ARGV[3])
            redis.call('persist', KEYS[1])
            return 1
            """;

    private static final String RESCHEDULE_RECOVERY_SCRIPT = """
            if redis.call('hget', KEYS[1], ARGV[1]) ~= ARGV[2] then return 0 end
            redis.call('hset', KEYS[1], ARGV[1], ARGV[3])
            redis.call('persist', KEYS[1])
            return 1
            """;

    private static final String COMPLETE_RECOVERY_SCRIPT = """
            if redis.call('hget', KEYS[1], ARGV[1]) ~= ARGV[2] then return 0 end
            for index = 3, #ARGV, 2 do
                if ARGV[index] ~= '' and redis.call('hget', KEYS[1], ARGV[index]) ~= ARGV[index + 1]
                        then return 0 end
            end
            local fields = {ARGV[1]}
            for index = 3, #ARGV, 2 do
                if ARGV[index] ~= '' then table.insert(fields, ARGV[index]) end
            end
            redis.call('hdel', KEYS[1], unpack(fields))
            redis.call('persist', KEYS[1])
            return 1
            """;

    private static final String REMOVE_DUE_IF_SCORE_SCRIPT = """
            local score = redis.call('zscore', KEYS[1], ARGV[1])
            if not score or tonumber(score) ~= tonumber(ARGV[2]) then return 0 end
            return redis.call('zrem', KEYS[1], ARGV[1])
            """;

    private static final String REPLACE_DUE_IF_SCORE_SCRIPT = """
            local score = redis.call('zscore', KEYS[1], ARGV[1])
            if not score or tonumber(score) ~= tonumber(ARGV[2]) then return 0 end
            redis.call('zadd', KEYS[1], ARGV[3], ARGV[1])
            redis.call('persist', KEYS[1])
            return 1
            """;

    private static final String HASH_SCAN_SCRIPT = """
            return redis.call('hscan', KEYS[1], ARGV[1], 'count', ARGV[2])
            """;

    private static final String RECOVERY_HASH_SCAN_SCRIPT = """
            return redis.call('hscan', KEYS[1], ARGV[1], 'match', 'S:*', 'count', ARGV[2])
            """;

    private final Store store;
    private final DistributedLock distributedLock;
    private final LongSupplier currentTimeMillis;
    private final Supplier<String> attemptIds;

    @Autowired
    public AudioBroadcastManager(RedisOps redisOps, DistributedLock distributedLock) {
        this(new RedisStore(redisOps), distributedLock,
                System::currentTimeMillis, () -> UUID.randomUUID().toString());
    }

    AudioBroadcastManager(Store store, DistributedLock distributedLock) {
        this(store, distributedLock, System::currentTimeMillis,
                () -> UUID.randomUUID().toString());
    }

    AudioBroadcastManager(Store store, DistributedLock distributedLock,
                          LongSupplier currentTimeMillis, Supplier<String> attemptIds) {
        this.store = Objects.requireNonNull(store, "store");
        this.distributedLock = Objects.requireNonNull(distributedLock, "distributedLock");
        this.currentTimeMillis = Objects.requireNonNull(currentTimeMillis, "currentTimeMillis");
        this.attemptIds = Objects.requireNonNull(attemptIds, "attemptIds");
    }

    /** Backward-compatible boolean entry point; missing durable fields are normalized locally. */
    public boolean tryCreateSession(AudioBroadcastSession session, String publishToken) {
        AudioBroadcastSession compatible = copySession(
                Objects.requireNonNull(session, "session"));
        long tenantId = currentTenant();
        compatible.setTenantId(tenantId);
        if (compatible.getCreatedOrgId() == null) {
            compatible.setCreatedOrgId(ContextUtil.getCurrentCompanyId());
        }
        if (compatible.getBroadcastSn() == null || compatible.getBroadcastSn() <= 0L) {
            compatible.setBroadcastSn(nextBroadcastSn());
        }
        if (!StrUtil.isNotBlank(compatible.getPlayCallId())) {
            compatible.setPlayCallId("legacy-" + requireText(
                    compatible.getSessionId(), "session.sessionId"));
        }
        compatible.setStatus(AudioBroadcastCatchStatusEnum.Ready);
        compatible.setConnectedAt(null);
        compatible.setPublishAttemptId(null);
        compatible.setStartAttemptId(null);
        compatible.setPublishReady(false);
        compatible.setDeviceReady(false);
        compatible.setRtpStarted(false);
        compatible.setCleanupSenderAlreadyStopped(false);
        compatible.setErrorCode(null);
        compatible.setErrorMsg(null);
        return createRecoverableSession(compatible, publishToken).created();
    }

    /**
     * Durable creation entry point used by the new BroadcastService flow.
     * The implementation is upgraded below without changing the legacy boolean signature.
     */
    public CreationResult tryCreateRecoverableSession(AudioBroadcastSession session,
                                                       String publishToken) {
        return createRecoverableSession(session, publishToken);
    }

    private CreationResult createRecoverableSession(AudioBroadcastSession candidate,
                                                     String publishToken) {
        long tenantId = currentTenant();
        long now = currentTimeMillis.getAsLong();
        AudioBroadcastSession creating = normalizeCreationCandidate(candidate, tenantId, now);
        AudioBroadcastSession waiting = copySession(creating);
        waiting.setLifecycleStage(AudioBroadcastSession.STAGE_WAITING);
        waiting.setCleanupSenderAlreadyStopped(false);
        String sessionId = waiting.getSessionId();
        String availableTokenState = PublishTokenState.available(
                publishTokenVerifier(publishToken)).encode();
        long dueAt = waiting.getWaitDeadlineEpochMillis();

        requireAppliedOrConfirmed(
                () -> store.registerTenant(tenantRegistryKey(), tenantId, now),
                () -> store.isTenantRegistered(tenantRegistryKey(), tenantId),
                "audio tenant registry");
        PersistentCreationStatus persistentClaim = store.beginRecovery(
                recoveryKey(tenantId), dueKey(tenantId), sessionId, creating, dueAt);
        if (persistentClaim != PersistentCreationStatus.CREATED) {
            return new CreationResult(null, switch (persistentClaim) {
                case SESSION_CONFLICT -> CreationStatus.SESSION_CONFLICT;
                case DEVICE_BUSY -> CreationStatus.DEVICE_BUSY;
                case CHANNEL_BUSY -> CreationStatus.CHANNEL_BUSY;
                case INDEX_BUSY -> CreationStatus.INDEX_BUSY;
                case CREATED -> throw new IllegalStateException("unreachable creation status");
            });
        }
        CreationStatus collision = null;
        RuntimeException creationFailure = null;
        try {
            if (!store.putIfAbsent(deviceKey(tenantId, waiting.getDeviceIdentification()),
                    sessionId, WAITING_TTL)) {
                collision = CreationStatus.DEVICE_BUSY;
            } else if (!store.putIfAbsent(channelKey(waiting), sessionId, WAITING_TTL)) {
                collision = CreationStatus.CHANNEL_BUSY;
            } else if (!store.putIfAbsent(playKey(tenantId, waiting.getPlayCallId()),
                    sessionId, WAITING_TTL)
                    || !store.putIfAbsent(notifyKey(tenantId,
                    waiting.getDeviceIdentification(), waiting.getBroadcastSn()),
                    sessionId, WAITING_TTL)
                    || !store.putObjectIfAbsent(sessionKey(tenantId, sessionId),
                    waiting, WAITING_TTL)
                    || !store.putIfAbsent(tokenKey(tenantId, sessionId),
                    availableTokenState, PUBLISH_TOKEN_TTL)) {
                collision = CreationStatus.INDEX_BUSY;
            }
            if (collision == null) {
                AudioBroadcastSession observedSession = toSession(store.getObject(
                        sessionKey(tenantId, sessionId)));
                if (!Objects.equals(waiting, observedSession)
                        || !allRequiredOwnersMatch(waiting)) {
                    collision = CreationStatus.INDEX_BUSY;
                }
            }
            if (collision == null) {
                boolean waitingRecovery = confirmAfterUncertain(
                        () -> store.compareAndSetRecovery(recoveryKey(tenantId), dueKey(tenantId),
                                sessionId, creating, waiting, dueAt),
                        () -> sameSnapshotAndDue(tenantId, waiting, dueAt));
                if (!waitingRecovery) {
                    throw new SessionFenceLostException(
                            "audio creation recovery fence changed");
                }
                return new CreationResult(copySession(waiting), CreationStatus.CREATED);
            }
        } catch (RuntimeException failed) {
            creationFailure = failed;
        }

        RuntimeException compensationCarrier = creationFailure == null
                ? new SessionFenceLostException("audio creation index collision")
                : creationFailure;
        compensateFailedCreation(tenantId, creating, waiting,
                availableTokenState, compensationCarrier);
        if (creationFailure != null) {
            throw creationFailure;
        }
        return new CreationResult(null, collision);
    }

    /** Allocates a positive, never-expiring tenant Broadcast SN. */
    public long nextBroadcastSn() {
        long tenantId = currentTenant();
        long sequence = store.incrementPersistent(
                AudioBroadcastSessionCacheKeyBuilder.buildSequence(tenantId).getKey());
        if (sequence <= 0L) {
            throw new IllegalStateException("audio broadcast sequence overflow/corruption");
        }
        return sequence;
    }

    /** Resolves the unique device owner and revalidates the complete session tuple. */
    public AudioBroadcastSession getSessionByDevice(String deviceIdentification) {
        long tenantId = currentTenant();
        String device = requireText(deviceIdentification, "deviceIdentification");
        return resolveByOwner(tenantId, deviceKey(tenantId, device),
                persistentDeviceField(device), session -> Objects.equals(device,
                        session.getDeviceIdentification()));
    }

    /** Fail-closed lookup for SIP admission: absence is distinct from backend uncertainty. */
    public DeviceSessionLookup lookupSessionByDevice(String deviceIdentification) {
        long tenantId = currentTenant();
        String device = requireText(deviceIdentification, "deviceIdentification");
        try {
            AudioBroadcastSession session = resolveByOwnerStrict(tenantId, deviceKey(tenantId, device),
                    persistentDeviceField(device), candidate -> Objects.equals(device,
                            candidate.getDeviceIdentification()));
            return session == null ? DeviceSessionLookup.absent() : DeviceSessionLookup.found(session);
        } catch (RuntimeException unavailable) {
            log.warn("audio device session lookup unavailable; errorType={}",
                    unavailable.getClass().getName());
            return DeviceSessionLookup.unavailable();
        }
    }

    /** Resolves the attached preview PLAY transaction and revalidates its session tuple. */
    public AudioBroadcastSession getSessionByPlayCallId(String playCallId) {
        long tenantId = currentTenant();
        String callId = requireText(playCallId, "playCallId");
        return resolveByOwner(tenantId, playKey(tenantId, callId),
                persistentPlayField(callId),
                session -> Objects.equals(callId, session.getPlayCallId()));
    }

    /** Three-state exact preview PLAY owner lookup; uncertainty never becomes absence. */
    public OwnerSessionLookup lookupSessionByPlayCallId(String playCallId) {
        long tenantId = currentTenant();
        String callId = requireBoundedText(playCallId, "playCallId", 256);
        return lookupOwner(tenantId, playKey(tenantId, callId), persistentPlayField(callId),
                session -> Objects.equals(tenantId, session.getTenantId())
                        && Objects.equals(callId, session.getPlayCallId()));
    }

    /** Resolves the waiting Broadcast Notify by canonical positive decimal SN. */
    public AudioBroadcastSession getSessionByNotify(String deviceIdentification,
                                                    long broadcastSn) {
        long tenantId = currentTenant();
        String device = requireText(deviceIdentification, "deviceIdentification");
        requirePositive(broadcastSn, "broadcastSn");
        return resolveByOwner(tenantId, notifyKey(tenantId, device, broadcastSn),
                persistentNotifyField(device, broadcastSn),
                session -> requiresNotifyIndex(session)
                        && Objects.equals(device, session.getDeviceIdentification())
                        && Objects.equals(broadcastSn, session.getBroadcastSn()));
    }

    /** Resolves the exact device INVITE Call-ID owner and revalidates its durable tuple. */
    public AudioBroadcastSession getSessionByInviteCallId(String inviteCallId) {
        long tenantId = currentTenant();
        String callId = requireText(inviteCallId, "inviteCallId");
        return resolveByOwner(tenantId, callKey(tenantId, callId),
                persistentCallField(callId),
                session -> hasBoundInviteResources(session)
                        && Objects.equals(callId, session.getInviteCallId()));
    }

    /** Three-state Call-ID lookup for future SIP routing; uncertainty never becomes absence. */
    public OwnerSessionLookup lookupSessionByInviteCallId(String inviteCallId) {
        long tenantId = currentTenant();
        String callId = requireText(inviteCallId, "inviteCallId");
        return lookupOwner(tenantId, callKey(tenantId, callId), persistentCallField(callId),
                session -> hasBoundInviteResources(session)
                        && Objects.equals(tenantId, session.getTenantId())
                        && Objects.equals(callId, session.getInviteCallId()));
    }

    /**
     * Cleanup-only persistent owner lookup. It never restores an expired API projection and never
     * exposes a snapshot owned by another tenant, session, or Call-ID.
     *
     * <p>隔离只到租户为止:归属判定用的是 tenantId + sessionId + inviteCallId。
     * 不接收只传不判的 createdOrgId 参数:它不参与判断,却会让人误以为做了组织级隔离。
     */
    public CleanupSessionLookup lookupCleanupSession(String sessionId,
                                                      String inviteCallId) {
        long tenantId = currentTenant();
        String id = requireBoundedText(sessionId, "sessionId", 128);
        String callId = requireBoundedText(inviteCallId, "inviteCallId", 256);
        try {
            CleanupRead read = readPersistentCleanup(
                    tenantId, id, callId);
            return switch (read.status()) {
                case FOUND -> CleanupSessionLookup.found(read.session());
                case ABSENT -> CleanupSessionLookup.absent();
                case CONFLICT -> CleanupSessionLookup.conflict();
                case UNAVAILABLE -> CleanupSessionLookup.unavailable();
            };
        } catch (RuntimeException unavailable) {
            log.warn("audio cleanup owner lookup unavailable; errorType={}",
                    unavailable.getClass().getName());
            return CleanupSessionLookup.unavailable();
        }
    }

    /** Resolves the exact media+SSRC sender owner and rejects tuple/corrupt-owner mismatches. */
    public AudioBroadcastSession getSessionBySender(String mediaIdentification, String ssrc) {
        long tenantId = currentTenant();
        String media = requireText(mediaIdentification, "mediaIdentification");
        String senderSsrc = requireRealtimeSsrc(ssrc, "ssrc");
        return resolveByOwner(tenantId, senderKey(tenantId, media, senderSsrc),
                persistentSenderField(media, senderSsrc),
                session -> hasBoundInviteResources(session)
                        && Objects.equals(media, session.getMediaIdentification())
                        && Objects.equals(senderSsrc, session.getSsrc()));
    }

    /** Three-state media+SSRC lookup for future Hook routing. */
    public OwnerSessionLookup lookupSessionBySender(String mediaIdentification, String ssrc) {
        long tenantId = currentTenant();
        String media = requireText(mediaIdentification, "mediaIdentification");
        String senderSsrc = requireRealtimeSsrc(ssrc, "ssrc");
        return lookupOwner(tenantId, senderKey(tenantId, media, senderSsrc),
                persistentSenderField(media, senderSsrc), session -> hasBoundInviteResources(session)
                        && Objects.equals(tenantId, session.getTenantId())
                        && Objects.equals(media, session.getMediaIdentification())
                        && Objects.equals(senderSsrc, session.getSsrc()));
    }

    private OwnerSessionLookup lookupOwner(long tenantId, String volatileKey,
                                           String persistentField,
                                           Predicate<AudioBroadcastSession> exactTuple) {
        try {
            AudioBroadcastSession session = resolveByOwnerStrict(
                    tenantId, volatileKey, persistentField, exactTuple);
            return session == null ? OwnerSessionLookup.absent() : OwnerSessionLookup.found(session);
        } catch (RuntimeException unavailable) {
            log.warn("audio resource owner lookup unavailable; errorType={}",
                    unavailable.getClass().getName());
            return OwnerSessionLookup.unavailable();
        }
    }

    /**
     * Binds the first valid device INVITE to the waiting session and durably owns its Call-ID and
     * sender tuple. Exact retransmissions reuse the original To-tag/resources; every variant is
     * rejected without allocating or replacing anything.
     */
    public ResourceBindResult bindInviteResources(String sessionId,
                                                  String deviceIdentification,
                                                  String channelIdentification,
                                                  ResourceBinding binding) {
        String id = requireBoundedText(sessionId, "sessionId", 128);
        String device = requireBoundedText(
                deviceIdentification, "deviceIdentification", 128);
        String channel = requireBoundedText(
                channelIdentification, "channelIdentification", 128);
        ResourceBinding validated = validateResourceBinding(
                Objects.requireNonNull(binding, "binding"));
        try {
            return withSessionLock(id, () -> bindInviteResourcesLocked(id,
                    device, channel, validated));
        } catch (RuntimeException unavailable) {
            log.warn("audio INVITE resource binding failed closed; sessionId={}, errorType={}",
                    id, unavailable.getClass().getName());
            return ResourceBindResult.of(ResourceBindStatus.UNKNOWN, null);
        }
    }

    private ResourceBindResult bindInviteResourcesLocked(String sessionId,
                                                         String deviceIdentification,
                                                         String channelIdentification,
                                                         ResourceBinding binding) {
        AudioBroadcastSession current = getSessionStrict(sessionId);
        if (current == null) {
            Object rawProjection = store.getObject(
                    sessionKey(currentTenant(), sessionId));
            return ResourceBindResult.of(rawProjection == null
                    ? ResourceBindStatus.NOT_FOUND : ResourceBindStatus.UNKNOWN, null);
        }
        if (!Objects.equals(deviceIdentification, current.getDeviceIdentification())
                || !Objects.equals(channelIdentification, current.getChannelIdentification())
                || !Objects.equals(binding.mediaIdentification(),
                current.getMediaIdentification())
                || ZlmHookMediaIdentityValidator.require(binding.mediaIdentification())
                .tenantId() != current.getTenantId()
                || binding.broadcastPushAfterAck() != current.isBroadcastPushAfterAck()
                || binding.talkUsePs() != current.isTalkUsePs()) {
            return ResourceBindResult.of(ResourceBindStatus.NOT_FOUND, null);
        }
        validateDialogUriRoleConsistency(parseCanonicalDialogUri(
                binding.remoteContactUri(), "binding.remoteContactUri"), parseCanonicalDialogUri(
                binding.remoteFromUri(), "binding.remoteFromUri"), parseCanonicalDialogUri(
                binding.localToUri(), "binding.localToUri"), parseCanonicalDialogUri(
                binding.localContactUri(), "binding.localContactUri"),
                current.getDeviceIdentification(), current.getLocalSipId() == null
                        ? binding.localSipId() : current.getLocalSipId(),
                binding.remoteSipHost(), binding.remoteSipPort(), binding.remoteSipTransport(),
                binding.localSipHost(), binding.localSipPort(), binding.localSipTransport());
        if (isTerminal(current)) {
            return ResourceBindResult.of(ResourceBindStatus.CONFLICT, current);
        }
        // A retransmitted initial INVITE belongs to the already-bound dialog even after the
        // session advanced to STARTING/ACTIVE or its original wait deadline elapsed. Reuse the
        // exact durable To-tag/resources first; only a variant is a conflict. The waiting/deadline
        // gate below applies exclusively to the first resource bind.
        if (hasAnyInviteResource(current) || current.getSipTransactionInfo() != null) {
            return matchesResourceBinding(current, binding)
                    ? ResourceBindResult.of(ResourceBindStatus.RETRANSMISSION, current)
                    : ResourceBindResult.of(ResourceBindStatus.CONFLICT, current);
        }
        if (!AudioBroadcastSession.STAGE_WAITING.equals(current.getLifecycleStage())
                || (current.getStatus() != AudioBroadcastCatchStatusEnum.Ready
                && current.getStatus() != AudioBroadcastCatchStatusEnum.WaiteInvite)) {
            return ResourceBindResult.of(ResourceBindStatus.CONFLICT, current);
        }
        if (current.getWaitDeadlineEpochMillis() <= currentTimeMillis.getAsLong()) {
            return ResourceBindResult.of(ResourceBindStatus.EXPIRED, current);
        }

        long tenantId = requirePositive(current.getTenantId(), "session.tenantId");
        ResourceOwnerClaimStatus persistentClaim = store.claimResourceOwners(
                recoveryKey(tenantId), current, binding.inviteCallId(),
                binding.mediaIdentification(), binding.ssrc());
        if (persistentClaim == ResourceOwnerClaimStatus.CONFLICT) {
            return ResourceBindResult.of(ResourceBindStatus.CONFLICT, current);
        }
        if (persistentClaim == ResourceOwnerClaimStatus.STALE) {
            return ResourceBindResult.of(ResourceBindStatus.UNKNOWN, null);
        }

        String callKey = callKey(tenantId, binding.inviteCallId());
        String senderKey = senderKey(tenantId,
                binding.mediaIdentification(), binding.ssrc());
        Duration ttl = lifecycleTtl(current);
        boolean volatileClaimed = ensureVolatileOwner(callKey, sessionId, ttl)
                && ensureVolatileOwner(senderKey, sessionId, ttl);
        if (!volatileClaimed) {
            boolean released = store.releaseResourceOwners(recoveryKey(tenantId), current,
                    binding.inviteCallId(), binding.mediaIdentification(), binding.ssrc());
            boolean volatileReleased = false;
            if (released) {
                boolean callReleased = revokeOwnerOrConfirmAbsent(callKey, sessionId);
                boolean senderReleased = revokeOwnerOrConfirmAbsent(senderKey, sessionId);
                volatileReleased = callReleased && senderReleased;
            }
            return ResourceBindResult.of(released && volatileReleased
                    ? ResourceBindStatus.CONFLICT : ResourceBindStatus.UNKNOWN, null);
        }

        AudioBroadcastSession bound = copySession(current);
        applyResourceBinding(bound, binding);
        SessionPersistResult persisted = persistSessionAndChannelFencedDetailed(
                current, bound, WAITING_TTL, true);
        if (persisted.ownerValid() && persisted.exactReplacement()
                && persisted.authoritative() != null
                && matchesResourceBinding(persisted.authoritative(), binding)) {
            return ResourceBindResult.of(ResourceBindStatus.BOUND,
                    persisted.authoritative());
        }
        if (!persisted.sessionApplied()) {
            boolean released = store.releaseResourceOwners(recoveryKey(tenantId), current,
                    binding.inviteCallId(), binding.mediaIdentification(), binding.ssrc());
            if (released) {
                boolean callReleased = revokeOwnerOrConfirmAbsent(callKey, sessionId);
                boolean senderReleased = revokeOwnerOrConfirmAbsent(senderKey, sessionId);
                boolean volatileReleased = callReleased && senderReleased;
                return ResourceBindResult.of(volatileReleased
                        ? ResourceBindStatus.CONFLICT : ResourceBindStatus.UNKNOWN, null);
            }
        }
        return ResourceBindResult.of(ResourceBindStatus.UNKNOWN, null);
    }

    /** Exact owner renewal for the preview PLAY index using the session lifecycle TTL. */
    public boolean renewPlayIndex(String playCallId, String sessionId) {
        AudioBroadcastSession session = getSessionByPlayCallId(playCallId);
        return session != null && Objects.equals(sessionId, session.getSessionId())
                && renewOwner(playKey(currentTenant(), playCallId), sessionId,
                lifecycleTtl(session));
    }

    /** Exact owner removal; a replacement owner is never deleted. */
    public boolean revokePlayIndex(String playCallId, String sessionId) {
        return store.compareAndDelete(playKey(currentTenant(), playCallId),
                requireText(sessionId, "sessionId"));
    }

    /** Waiting-only exact owner renewal for the Broadcast Notify index. */
    public boolean renewNotifyIndex(String deviceIdentification, long broadcastSn,
                                    String sessionId) {
        AudioBroadcastSession session = getSessionByNotify(deviceIdentification, broadcastSn);
        return session != null && Objects.equals(sessionId, session.getSessionId())
                && renewOwner(notifyKey(currentTenant(), deviceIdentification, broadcastSn),
                sessionId, lifecycleTtl(session));
    }

    /** Exact waiting-index removal; a replacement owner is never deleted. */
    public boolean revokeNotifyIndex(String deviceIdentification, long broadcastSn,
                                     String sessionId) {
        return store.compareAndDelete(
                notifyKey(currentTenant(), deviceIdentification, broadcastSn),
                requireText(sessionId, "sessionId"));
    }

    /** Bounded append-only tenant registry page (at most 64 entries per invocation). */
    public List<Long> listTenantIds() {
        return listTenantIds(MAX_RECOVERY_BATCH);
    }

    public List<Long> listTenantIds(int limit) {
        requireRecoveryLimit(limit);
        return store.listTenantIds(tenantRegistryKey(), limit);
    }

    /** Reads a persistent recovery snapshot without depending on ambient tenant context. */
    public AudioBroadcastSession getRecovery(long tenantId, String sessionId) {
        requirePositive(tenantId, "tenantId");
        String id = requireText(sessionId, "sessionId");
        AudioBroadcastSession snapshot = store.getRecovery(recoveryKey(tenantId), id);
        if (snapshot == null) {
            return null;
        }
        validateRecoverySnapshot(snapshot, tenantId, id);
        return copySession(snapshot);
    }

    private AudioBroadcastSession resolveByOwner(long tenantId,
                                                 String volatileOwnerKey,
                                                 String persistentOwnerField,
                                                 Predicate<AudioBroadcastSession> exactTuple) {
        Objects.requireNonNull(exactTuple, "exactTuple");
        try {
            return resolveByOwnerStrict(tenantId, volatileOwnerKey, persistentOwnerField, exactTuple);
        } catch (RuntimeException unavailableOrCorrupt) {
            log.warn("audio owner resolution failed closed; errorType={}",
                    unavailableOrCorrupt.getClass().getName());
            return null;
        }
    }

    private AudioBroadcastSession resolveByOwnerStrict(long tenantId,
                                                       String volatileOwnerKey,
                                                       String persistentOwnerField,
                                                       Predicate<AudioBroadcastSession> exactTuple) {
        Objects.requireNonNull(exactTuple, "exactTuple");
        String volatileOwner = store.getString(volatileOwnerKey);
            if (volatileOwner != null) {
                AudioBroadcastSession projected = getSessionStrict(volatileOwner);
                if (projected == null || !exactTuple.test(projected)) {
                    throw new OwnerResolutionUncertain();
                }
                return projected;
            }
            String persistentOwner = store.getPersistentOwner(
                    recoveryKey(tenantId), persistentOwnerField);
            if (persistentOwner == null) return null;
            if (!StrUtil.isNotBlank(persistentOwner)) throw new OwnerResolutionUncertain();
            AudioBroadcastSession recovery = getRecovery(tenantId, persistentOwner);
            if (recovery == null || !exactTuple.test(recovery)) throw new OwnerResolutionUncertain();
            Long due = store.getDueScore(dueKey(tenantId), persistentOwner);
            if (!Objects.equals(recovery.getNextActionEpochMillis(), due)) throw new OwnerResolutionUncertain();
            RecoveryTask task = new RecoveryTask(tenantId, recovery, due);
            ProjectionRestoreOutcome restored = restoreProjection(task);
            if (restored != ProjectionRestoreOutcome.RESTORED
                    && restored != ProjectionRestoreOutcome.ALREADY_PRESENT) {
                throw new OwnerResolutionUncertain();
            }
            AudioBroadcastSession projected = getSessionStrict(persistentOwner);
        if (projected == null || !exactTuple.test(projected)) throw new OwnerResolutionUncertain();
        return projected;
    }

    /** Returns only due members and isolates only a member proven missing/corrupt under its fence. */
    public List<RecoveryTask> listDueForTenant(long tenantId, int limit) {
        requirePositive(tenantId, "tenantId");
        requireRecoveryLimit(limit);
        long now = currentTimeMillis.getAsLong();
        repairDueIndexFromRecovery(tenantId, limit);
        List<RecoveryTask> tasks = new ArrayList<>();
        for (StoreDueReference reference : store.listDue(
                dueKey(tenantId), now, limit)) {
            DueReferenceResolution resolution = resolveDueReference(
                    tenantId, reference, now);
            if (resolution.status() == DueReferenceResolutionStatus.RESOLVED) {
                tasks.add(resolution.task());
            }
        }
        return List.copyOf(tasks);
    }

    private DueReferenceResolution resolveDueReference(
            long tenantId, StoreDueReference reference, long nowEpochMillis) {
        try {
            requireBoundedText(reference.sessionId(), "recovery.sessionId", 128);
        } catch (RuntimeException invalidMember) {
            try {
                store.removeDueIfScore(dueKey(tenantId), reference.sessionId(),
                        reference.nextActionEpochMillis());
            } catch (RuntimeException removalUnknown) {
                log.warn("非法语音对讲due成员隔离结果未知: tenantId={}, errorType={}",
                        tenantId, removalUnknown.getClass().getName());
            }
            return DueReferenceResolution.discarded();
        }
        SessionScanResult<DueReferenceResolution> scan = tryWithSessionScanLock(
                tenantId, reference.sessionId(), () -> {
            final AudioBroadcastSession snapshot;
            try {
                snapshot = store.getRecovery(
                        recoveryKey(tenantId), reference.sessionId());
            } catch (CorruptRecoverySnapshotException corrupt) {
                log.warn("隔离已证实损坏的语音对讲恢复JSON: tenantId={}, sessionId={}",
                        tenantId, reference.sessionId());
                store.removeDueIfScore(dueKey(tenantId), reference.sessionId(),
                        reference.nextActionEpochMillis());
                return DueReferenceResolution.discarded();
            }
            if (snapshot == null) {
                log.warn("隔离缺少恢复快照的语音对讲due引用: tenantId={}, sessionId={}",
                        tenantId, reference.sessionId());
                store.removeDueIfScore(dueKey(tenantId), reference.sessionId(),
                        reference.nextActionEpochMillis());
                return DueReferenceResolution.discarded();
            }
            try {
                validateRecoverySnapshot(snapshot, tenantId, reference.sessionId());
            } catch (RuntimeException corrupt) {
                log.warn("隔离已证实损坏的语音对讲恢复记录: tenantId={}, sessionId={}, errorType={}",
                        tenantId, reference.sessionId(), corrupt.getClass().getName());
                store.removeDueIfScore(dueKey(tenantId), reference.sessionId(),
                        reference.nextActionEpochMillis());
                return DueReferenceResolution.discarded();
            }
            Long score = store.getDueScore(dueKey(tenantId), reference.sessionId());
            if (!Objects.equals(snapshot.getNextActionEpochMillis(), score)
                    && !repairDueScoreLocked(tenantId, snapshot, score)) {
                return DueReferenceResolution.skipped();
            }
            AudioBroadcastSession confirmed = store.getRecovery(
                    recoveryKey(tenantId), reference.sessionId());
            Long confirmedScore = store.getDueScore(
                    dueKey(tenantId), reference.sessionId());
            if (!Objects.equals(snapshot, confirmed)
                    || !Objects.equals(snapshot.getNextActionEpochMillis(), confirmedScore)
                    || snapshot.getNextActionEpochMillis() > nowEpochMillis) {
                return DueReferenceResolution.skipped();
            }
            return DueReferenceResolution.resolved(new RecoveryTask(
                    tenantId, snapshot, snapshot.getNextActionEpochMillis()));
        });
        if (scan.status() == SessionScanStatus.COMPLETED) {
            return scan.value();
        }
        if (scan.status() == SessionScanStatus.UNKNOWN) {
            log.warn("语音对讲due读取结果未知，保留原记录: tenantId={}, sessionId={}, errorType={}",
                    tenantId, reference.sessionId(), scan.failure().getClass().getName());
        }
        return DueReferenceResolution.skipped();
    }

    /** Exact snapshot+score reschedule; stale workers cannot move a replacement due entry. */
    public boolean reschedule(RecoveryTask task, long nextActionEpochMillis) {
        validateRecoveryTask(task);
        if (nextActionEpochMillis <= currentTimeMillis.getAsLong()) {
            throw new IllegalArgumentException("nextActionEpochMillis must be in the future");
        }
        AudioBroadcastSession session = task.session();
        return withExplicitSessionLock(task.tenantId(), session.getSessionId(), () -> {
            if (!sameSnapshotAndDue(task.tenantId(), session,
                    task.nextActionEpochMillis())) {
                return false;
            }
            AudioBroadcastSession replacement = copySession(session);
            replacement.setUpdatedAtEpochMillis(currentTimeMillis.getAsLong());
            replacement.setNextActionEpochMillis(nextActionEpochMillis);
            replacement.setRecoveryVersion(Math.addExact(
                    session.getRecoveryVersion(), 1L));
            return store.rescheduleRecovery(recoveryKey(task.tenantId()),
                    dueKey(task.tenantId()), session.getSessionId(),
                    session, replacement);
        });
    }

    /**
     * Exact snapshot+score completion. Under the same lifecycle lock, volatile owners are
     * owner-CAS cleaned while the recovery owner still blocks session-id reuse, then the
     * authoritative Hash entry is HDEL-if-equal; a stale due member is harmless and pruned later.
     */
    public boolean completeRecovery(RecoveryTask task) {
        validateRecoveryTask(task);
        if (task.nextActionEpochMillis() > currentTimeMillis.getAsLong()) {
            return false;
        }
        AudioBroadcastSession session = task.session();
        return withExplicitSessionLock(task.tenantId(), session.getSessionId(), () -> {
            if (!sameSnapshotAndDue(task.tenantId(), session,
                    task.nextActionEpochMillis())) {
                return false;
            }
            if (hasBoundInviteResources(session) && !resourceCleanupComplete(session)) {
                return false;
            }
            cleanupVolatileOwners(task.tenantId(), session);
            boolean completed = store.completeRecovery(
                    recoveryKey(task.tenantId()), dueKey(task.tenantId()),
                    session.getSessionId(), session);
            return completed;
        });
    }

    /**
     * Rebuilds only the volatile API/index projection from an exact persistent recovery task.
     * A different session snapshot or owner is never overwritten.
     */
    public ProjectionRestoreOutcome restoreProjection(RecoveryTask task) {
        validateRecoveryTask(task);
        AudioBroadcastSession snapshot = task.session();
        try {
            return withExplicitSessionLock(task.tenantId(), snapshot.getSessionId(), () -> {
                return restoreProjectionLocked(task, false, lifecycleTtl(snapshot), null);
            });
        } catch (RuntimeException unavailable) {
            log.warn("audio projection restore failed closed; tenantId={}, sessionId={}, errorType={}",
                    task.tenantId(), snapshot.getSessionId(), unavailable.getClass().getName());
            return ProjectionRestoreOutcome.UNKNOWN;
        }
    }

    /** Persistent-only exact owner reread used after acquiring the long media operation lock. */
    public RecoveryOwnerLookup inspectRecoveryOwner(RecoveryTask task) {
        validateRecoveryTask(task);
        try {
            RecoveryOwnerLookup owner = inspectRecoveryOwnerInternal(task);
            if (owner.status() == RecoveryOwnerStatus.CURRENT
                    && task.nextActionEpochMillis() > currentTimeMillis.getAsLong()) {
                return new RecoveryOwnerLookup(RecoveryOwnerStatus.PENDING, null);
            }
            return owner;
        } catch (RuntimeException unavailable) {
            log.warn("audio recovery owner read unavailable; tenantId={}, sessionId={}, errorType={}",
                    task.tenantId(), task.session().getSessionId(),
                    unavailable.getClass().getName());
            return new RecoveryOwnerLookup(RecoveryOwnerStatus.UNKNOWN, null);
        }
    }

    /** Recovers only the exact due, double-barrier WAITING crash window. */
    public RecoveryActionResult recoverDueWaiting(RecoveryTask task) {
        validateRecoveryTask(task);
        if (task.nextActionEpochMillis() > currentTimeMillis.getAsLong()) {
            return recoveryResult(RecoveryActionStatus.PENDING, task, null);
        }
        try {
            return withExplicitSessionLock(task.tenantId(), task.session().getSessionId(),
                    () -> recoverDueWaitingLocked(task));
        } catch (RuntimeException unavailable) {
            log.warn("audio due waiting media recovery unavailable; tenantId={}, sessionId={}, errorType={}",
                    task.tenantId(), task.session().getSessionId(),
                    unavailable.getClass().getName());
            return recoveryResult(RecoveryActionStatus.UNKNOWN, null, null);
        }
    }

    /** Exact recovery-owned five-second retry; business stateVersion is unchanged. */
    public RecoveryActionResult rescheduleMediaRecovery(RecoveryTask task) {
        validateRecoveryTask(task);
        if (task.nextActionEpochMillis() > currentTimeMillis.getAsLong()) {
            return recoveryResult(RecoveryActionStatus.PENDING, task, null);
        }
        try {
            return withExplicitSessionLock(task.tenantId(), task.session().getSessionId(),
                    () -> rescheduleMediaRecoveryLocked(task));
        } catch (RuntimeException unavailable) {
            log.warn("audio media recovery reschedule unavailable; tenantId={}, sessionId={}, errorType={}",
                    task.tenantId(), task.session().getSessionId(),
                    unavailable.getClass().getName());
            return recoveryResult(RecoveryActionStatus.UNKNOWN, null, null);
        }
    }

    /** Commits ACTIVE for only the exact persistent STARTING owner. */
    public RecoveryActionResult commitRecoveredRtpStarted(RecoveryTask task,
                                                           String connectedAt) {
        validateRecoveryTask(task);
        requireBoundedText(connectedAt, "connectedAt", 128);
        if (task.nextActionEpochMillis() > currentTimeMillis.getAsLong()) {
            return recoveryResult(RecoveryActionStatus.PENDING, task, null);
        }
        try {
            return withExplicitSessionLock(task.tenantId(), task.session().getSessionId(),
                    () -> commitRecoveredRtpStartedLocked(task, connectedAt));
        } catch (RuntimeException unavailable) {
            log.warn("audio recovered RTP success unavailable; tenantId={}, sessionId={}, errorType={}",
                    task.tenantId(), task.session().getSessionId(),
                    unavailable.getClass().getName());
            return recoveryResult(RecoveryActionStatus.UNKNOWN, null, null);
        }
    }

    /** Terminalizes only the exact due STARTING/ACTIVE media owner. */
    public RecoveryActionResult failRecoveredMedia(RecoveryTask task,
                                                    String errorCode,
                                                    String errorMessage) {
        return failRecoveredMedia(task, errorCode, errorMessage, false);
    }

    /** Terminalizes while durably freezing whether cleanup may skip sender stop. */
    public RecoveryActionResult failRecoveredMedia(RecoveryTask task,
                                                    String errorCode,
                                                    String errorMessage,
                                                    boolean senderAlreadyStopped) {
        validateRecoveryTask(task);
        requireErrorCode(errorCode);
        if (task.nextActionEpochMillis() > currentTimeMillis.getAsLong()) {
            return recoveryResult(RecoveryActionStatus.PENDING, task, null);
        }
        try {
            return withExplicitSessionLock(task.tenantId(), task.session().getSessionId(),
                    () -> failRecoveredMediaLocked(task, errorCode, errorMessage,
                            senderAlreadyStopped));
        } catch (RuntimeException unavailable) {
            log.warn("audio recovered media failure unavailable; tenantId={}, sessionId={}, errorType={}",
                    task.tenantId(), task.session().getSessionId(),
                    unavailable.getClass().getName());
            return recoveryResult(RecoveryActionStatus.UNKNOWN, null, null);
        }
    }

    /** Healthy ACTIVE refresh; volatile projection/owners are confirmed before five-minute due. */
    public RecoveryActionResult refreshRecoveredActive(RecoveryTask task) {
        validateRecoveryTask(task);
        if (task.nextActionEpochMillis() > currentTimeMillis.getAsLong()) {
            return recoveryResult(RecoveryActionStatus.PENDING, task, null);
        }
        try {
            return withExplicitSessionLock(task.tenantId(), task.session().getSessionId(),
                    () -> refreshRecoveredActiveLocked(task));
        } catch (RuntimeException unavailable) {
            log.warn("audio active recovery refresh unavailable; tenantId={}, sessionId={}, errorType={}",
                    task.tenantId(), task.session().getSessionId(),
                    unavailable.getClass().getName());
            return recoveryResult(RecoveryActionStatus.UNKNOWN, null, null);
        }
    }

    /** Immediate success for the single-use claim created by due WAITING recovery. */
    public RecoveryActionResult commitClaimedRtpStarted(
            ImmediateStartClaim claim, String connectedAt) {
        ImmediateStartClaim authority = Objects.requireNonNull(claim, "claim");
        requireBoundedText(connectedAt, "connectedAt", 128);
        return useImmediateStartClaim(authority,
                task -> commitRecoveredRtpStartedLocked(task, connectedAt));
    }

    /** Immediate uncertainty retry for the single-use due-WAITING start claim. */
    public RecoveryActionResult rescheduleClaimedMediaRecovery(
            ImmediateStartClaim claim) {
        return useImmediateStartClaim(Objects.requireNonNull(claim, "claim"),
                this::rescheduleMediaRecoveryLocked);
    }

    /** Immediate terminal failure for the single-use due-WAITING start claim. */
    public RecoveryActionResult failClaimedMedia(
            ImmediateStartClaim claim, String errorCode, String errorMessage) {
        return failClaimedMedia(claim, errorCode, errorMessage, false);
    }

    /** Immediate terminal failure with the durable sender-stop cleanup hint. */
    public RecoveryActionResult failClaimedMedia(
            ImmediateStartClaim claim, String errorCode, String errorMessage,
            boolean senderAlreadyStopped) {
        requireErrorCode(errorCode);
        return useImmediateStartClaim(Objects.requireNonNull(claim, "claim"),
                task -> failRecoveredMediaLocked(task, errorCode, errorMessage,
                        senderAlreadyStopped));
    }

    private RecoveryActionResult useImmediateStartClaim(
            ImmediateStartClaim claim,
            java.util.function.Function<RecoveryTask, RecoveryActionResult> action) {
        RecoveryTask task = claim.task();
        if (currentTenant() != task.tenantId()) {
            return recoveryResult(RecoveryActionStatus.CONFLICT, null, null);
        }
        try {
            return withExplicitSessionLock(task.tenantId(), task.session().getSessionId(), () -> {
                if (!claim.consume()) {
                    return recoveryResult(RecoveryActionStatus.CONFLICT, null, null);
                }
                return action.apply(task);
            });
        } catch (RuntimeException unavailable) {
            log.warn("audio immediate recovered start action unavailable; tenantId={}, sessionId={}, errorType={}",
                    task.tenantId(), task.session().getSessionId(),
                    unavailable.getClass().getName());
            return recoveryResult(RecoveryActionStatus.UNKNOWN, null, null);
        }
    }

    private RecoveryActionResult recoverDueWaitingLocked(RecoveryTask task) {
        if (task.nextActionEpochMillis() > currentTimeMillis.getAsLong()) {
            return recoveryResult(RecoveryActionStatus.PENDING, task, null);
        }
        RecoveryOwnerLookup owner = inspectRecoveryOwnerInternal(task);
        if (owner.status() != RecoveryOwnerStatus.CURRENT) {
            return recoveryResult(mapOwnerStatus(owner.status()), null, null);
        }
        AudioBroadcastSession current = owner.session();
        if (!AudioBroadcastSession.STAGE_WAITING.equals(current.getLifecycleStage())
                || isTerminal(current) || !current.isPublishReady() || !current.isDeviceReady()
                || !StrUtil.isNotBlank(current.getPublishAttemptId()) || StrUtil.isNotBlank(current.getStartAttemptId())
                || current.isRtpStarted() || !hasBoundInviteResources(current)) {
            return recoveryResult(RecoveryActionStatus.CONFLICT, null, null);
        }

        final String rawToken;
        try {
            rawToken = store.getString(tokenKey(task.tenantId(), current.getSessionId()));
        } catch (RuntimeException rawUnavailable) {
            return rescheduleMediaRecoveryLocked(task);
        }
        if (rawToken == null) {
            if (current.getWaitDeadlineEpochMillis() > currentTimeMillis.getAsLong()) {
                return rescheduleMediaRecoveryLocked(task);
            }
            return terminalizeRecoveryLocked(task,
                    Integer.toString(BusinessExceptionCode
                            .VIDEO_TALK_PUBLISH_CREDENTIAL_INVALID.getCode()),
                    BusinessExceptionCode.VIDEO_TALK_PUBLISH_CREDENTIAL_INVALID.getMsg(),
                    true);
        }
        PublishTokenState tokenState = PublishTokenState.decode(rawToken);
        if (tokenState == null) {
            return rescheduleMediaRecoveryLocked(task);
        }
        if (tokenState.status() != PublishTokenStatus.GRANTED
                || !Objects.equals(current.getPublishAttemptId(), tokenState.attemptId())) {
            return recoveryResult(RecoveryActionStatus.CONFLICT, null, null);
        }

        AudioBroadcastSession starting = copySession(current);
        starting.setStatus(AudioBroadcastCatchStatusEnum.Starting);
        starting.setRtpStarted(true);
        starting.setStartAttemptId(requireAttemptId(attemptIds.get()));
        starting.setLifecycleStage(AudioBroadcastSession.STAGE_STARTING);
        starting.setResourceStage(AudioBroadcastSession.RESOURCE_STAGE_STARTING);
        starting.setCleanupSenderAlreadyStopped(false);
        long now = currentTimeMillis.getAsLong();
        starting.setUpdatedAtEpochMillis(now);
        starting.setNextActionEpochMillis(Math.addExact(now, STARTING_TTL.toMillis()));
        starting.setStateVersion(Math.addExact(current.getStateVersion(), 1L));
        starting.setRecoveryVersion(Math.addExact(current.getRecoveryVersion(), 1L));
        RecoveryTask replacement = new RecoveryTask(task.tenantId(), starting,
                starting.getNextActionEpochMillis());
        ExactRecoveryWriteOutcome write = writeRecoveryExactLocked(task, replacement);
        if (write != ExactRecoveryWriteOutcome.APPLIED) {
            return recoveryResult(mapWriteStatus(write), null, null);
        }
        restoreProjectionTransitionLocked(task, replacement, STARTING_TTL);
        revokeOwnerOrConfirmAbsent(notifyKey(task.tenantId(), current.getDeviceIdentification(),
                current.getBroadcastSn()), current.getSessionId());
        return new RecoveryActionResult(RecoveryActionStatus.APPLIED,
                replacement, null, new ImmediateStartClaim(replacement));
    }

    private RecoveryActionResult rescheduleMediaRecoveryLocked(RecoveryTask task) {
        RecoveryOwnerLookup owner = inspectRecoveryOwnerInternal(task);
        if (owner.status() != RecoveryOwnerStatus.CURRENT) {
            return recoveryResult(mapOwnerStatus(owner.status()), null, null);
        }
        AudioBroadcastSession current = owner.session();
        if (!List.of(AudioBroadcastSession.STAGE_WAITING,
                AudioBroadcastSession.STAGE_STARTING,
                AudioBroadcastSession.STAGE_ACTIVE).contains(current.getLifecycleStage())
                || isTerminal(current)) {
            return recoveryResult(RecoveryActionStatus.CONFLICT, null, null);
        }
        long now = currentTimeMillis.getAsLong();
        AudioBroadcastSession replacement = copySession(current);
        replacement.setUpdatedAtEpochMillis(now);
        replacement.setNextActionEpochMillis(Math.addExact(
                now, MEDIA_RECOVERY_RETRY.toMillis()));
        replacement.setRecoveryVersion(Math.addExact(current.getRecoveryVersion(), 1L));
        RecoveryTask next = new RecoveryTask(task.tenantId(), replacement,
                replacement.getNextActionEpochMillis());
        ExactRecoveryWriteOutcome write = writeRecoveryExactLocked(task, next);
        if (write != ExactRecoveryWriteOutcome.APPLIED) {
            return recoveryResult(mapWriteStatus(write), null, null);
        }
        Duration ttl = AudioBroadcastSession.STAGE_ACTIVE.equals(
                replacement.getLifecycleStage()) ? ACTIVE_TTL : STARTING_TTL;
        restoreProjectionLocked(next, true, ttl, null);
        return recoveryResult(RecoveryActionStatus.PENDING, next, null);
    }

    private RecoveryActionResult commitRecoveredRtpStartedLocked(
            RecoveryTask task, String connectedAt) {
        RecoveryOwnerLookup owner = inspectRecoveryOwnerInternal(task);
        if (owner.status() != RecoveryOwnerStatus.CURRENT) {
            return recoveryResult(mapOwnerStatus(owner.status()), null, null);
        }
        AudioBroadcastSession current = owner.session();
        if (!isDurableStartOwner(current)
                || !Objects.equals(task.session().getStartAttemptId(),
                current.getStartAttemptId())) {
            return recoveryResult(RecoveryActionStatus.CONFLICT, null, null);
        }
        long now = currentTimeMillis.getAsLong();
        AudioBroadcastSession active = copySession(current);
        active.setStatus(AudioBroadcastCatchStatusEnum.Ok);
        active.setLifecycleStage(AudioBroadcastSession.STAGE_ACTIVE);
        active.setResourceStage(AudioBroadcastSession.RESOURCE_STAGE_ACTIVE);
        active.setCleanupSenderAlreadyStopped(false);
        active.setRtpStarted(true);
        active.setConnectedAt(connectedAt);
        active.setErrorCode(null);
        active.setErrorMsg(null);
        active.setUpdatedAtEpochMillis(now);
        // ACTIVE is first made recoverable on a short due. Five minutes is installed only after
        // projection and every volatile owner are positively confirmed.
        active.setNextActionEpochMillis(Math.addExact(
                now, MEDIA_RECOVERY_RETRY.toMillis()));
        active.setStateVersion(Math.addExact(current.getStateVersion(), 1L));
        active.setRecoveryVersion(Math.addExact(current.getRecoveryVersion(), 1L));
        RecoveryTask shortDue = new RecoveryTask(task.tenantId(), active,
                active.getNextActionEpochMillis());
        ExactRecoveryWriteOutcome write = writeRecoveryExactLocked(task, shortDue);
        if (write != ExactRecoveryWriteOutcome.APPLIED) {
            return recoveryResult(mapWriteStatus(write), null, null);
        }
        restoreProjectionTransitionLocked(task, shortDue, ACTIVE_TTL);
        RecoveryActionResult refreshed = refreshRecoveredActiveLocked(shortDue);
        if (refreshed.status() == RecoveryActionStatus.APPLIED) return refreshed;
        return recoveryResult(RecoveryActionStatus.APPLIED, shortDue, null);
    }

    private RecoveryActionResult failRecoveredMediaLocked(
            RecoveryTask task, String errorCode, String errorMessage,
            boolean senderAlreadyStopped) {
        RecoveryOwnerLookup owner = inspectRecoveryOwnerInternal(task);
        if (owner.status() != RecoveryOwnerStatus.CURRENT) {
            return recoveryResult(mapOwnerStatus(owner.status()), null, null);
        }
        AudioBroadcastSession current = owner.session();
        if (!List.of(AudioBroadcastSession.STAGE_STARTING,
                AudioBroadcastSession.STAGE_ACTIVE).contains(current.getLifecycleStage())
                || isTerminal(current) || !hasBoundInviteResources(current)) {
            return recoveryResult(RecoveryActionStatus.CONFLICT, null, null);
        }
        return terminalizeRecoveryLocked(
                task, errorCode, errorMessage, senderAlreadyStopped);
    }

    private RecoveryActionResult terminalizeRecoveryLocked(
            RecoveryTask task, String errorCode, String errorMessage,
            boolean senderAlreadyStopped) {
        AudioBroadcastSession current = task.session();
        long now = currentTimeMillis.getAsLong();
        AudioBroadcastSession terminal = copySession(current);
        terminal.setStatus(AudioBroadcastCatchStatusEnum.Failed);
        terminal.setLifecycleStage(AudioBroadcastSession.STAGE_TERMINAL);
        terminal.setResourceStage(AudioBroadcastSession.RESOURCE_STAGE_STOPPING);
        terminal.setCleanupSenderAlreadyStopped(senderAlreadyStopped);
        terminal.setRtpStarted(false);
        terminal.setErrorCode(errorCode);
        terminal.setErrorMsg(errorMessage);
        terminal.setUpdatedAtEpochMillis(now);
        terminal.setNextActionEpochMillis(Math.addExact(now, TERMINAL_TTL.toMillis()));
        terminal.setStateVersion(Math.addExact(current.getStateVersion(), 1L));
        terminal.setRecoveryVersion(Math.addExact(current.getRecoveryVersion(), 1L));
        RecoveryTask replacement = new RecoveryTask(task.tenantId(), terminal,
                terminal.getNextActionEpochMillis());
        ExactRecoveryWriteOutcome write = writeRecoveryExactLocked(task, replacement);
        if (write != ExactRecoveryWriteOutcome.APPLIED) {
            return recoveryResult(mapWriteStatus(write), null, null);
        }
        restoreProjectionTransitionLocked(task, replacement, TERMINAL_TTL);
        tryCleanup(() -> store.delete(tokenKey(task.tenantId(), terminal.getSessionId())));
        return recoveryResult(RecoveryActionStatus.APPLIED, null, terminal);
    }

    private RecoveryActionResult refreshRecoveredActiveLocked(RecoveryTask task) {
        RecoveryOwnerLookup owner = inspectRecoveryOwnerInternal(task);
        if (owner.status() != RecoveryOwnerStatus.CURRENT) {
            return recoveryResult(mapOwnerStatus(owner.status()), null, null);
        }
        AudioBroadcastSession current = owner.session();
        if (!AudioBroadcastSession.STAGE_ACTIVE.equals(current.getLifecycleStage())
                || current.getStatus() != AudioBroadcastCatchStatusEnum.Ok
                || !current.isRtpStarted() || !StrUtil.isNotBlank(current.getConnectedAt())
                || !StrUtil.isNotBlank(current.getStartAttemptId())
                || !AudioBroadcastSession.RESOURCE_STAGE_ACTIVE.equals(
                current.getResourceStage())) {
            return recoveryResult(RecoveryActionStatus.CONFLICT, null, null);
        }
        long managerNow = currentTimeMillis.getAsLong();
        long healthyDue = Math.addExact(managerNow, ACTIVE_TTL.toMillis());
        ProjectionRestoreOutcome projection = restoreProjectionLocked(
                task, true, ACTIVE_TTL, healthyDue);
        if (projection == ProjectionRestoreOutcome.OWNER_CONFLICT) {
            return recoveryResult(RecoveryActionStatus.CONFLICT, null, null);
        }
        if (projection != ProjectionRestoreOutcome.RESTORED
                && projection != ProjectionRestoreOutcome.ALREADY_PRESENT) {
            return rescheduleMediaRecoveryLocked(task);
        }
        if (healthyDue <= currentTimeMillis.getAsLong()) {
            return rescheduleMediaRecoveryLocked(task);
        }
        AudioBroadcastSession replacement = copySession(current);
        replacement.setUpdatedAtEpochMillis(managerNow);
        replacement.setNextActionEpochMillis(healthyDue);
        replacement.setRecoveryVersion(Math.addExact(current.getRecoveryVersion(), 1L));
        RecoveryTask healthy = new RecoveryTask(task.tenantId(), replacement, healthyDue);
        ExactRecoveryWriteOutcome write = writeRecoveryExactLocked(task, healthy);
        if (write == ExactRecoveryWriteOutcome.APPLIED) {
            // Durable recovery-only fields may now be ahead of the projection; repair that exact
            // lag without refreshing owners past the already captured cutoff.
            restoreProjectionLocked(healthy, true, ACTIVE_TTL, null);
            return recoveryResult(RecoveryActionStatus.APPLIED, healthy, null);
        }
        return recoveryResult(mapWriteStatus(write), null, null);
    }

    /**
     * Fails only the exact due waiting snapshot. A barrier/start transition that wins first changes
     * the recovery version, so the stale timeout worker cannot fail the newer session.
     */
    public DueWaitingOutcome failDueWaiting(RecoveryTask task) {
        validateRecoveryTask(task);
        AudioBroadcastSession dueSnapshot = task.session();
        if (task.nextActionEpochMillis() > currentTimeMillis.getAsLong()) {
            return DueWaitingOutcome.NOT_ELIGIBLE;
        }
        try {
            return withExplicitSessionLock(task.tenantId(), dueSnapshot.getSessionId(), () -> {
                if (!sameSnapshotAndDue(task.tenantId(), dueSnapshot,
                        task.nextActionEpochMillis())) {
                    return DueWaitingOutcome.STALE;
                }
                if ((!AudioBroadcastSession.STAGE_CREATING.equals(
                        dueSnapshot.getLifecycleStage())
                        && !AudioBroadcastSession.STAGE_WAITING.equals(
                        dueSnapshot.getLifecycleStage()))
                        || isTerminal(dueSnapshot)
                        || dueSnapshot.getWaitDeadlineEpochMillis()
                        > currentTimeMillis.getAsLong()) {
                    return DueWaitingOutcome.NOT_ELIGIBLE;
                }
                String errorCode;
                String errorMessage;
                if (!dueSnapshot.isDeviceReady()) {
                    errorCode = String.valueOf(
                            BusinessExceptionCode.VIDEO_TALK_DEVICE_NO_RESPONSE.getCode());
                    errorMessage = BusinessExceptionCode
                            .VIDEO_TALK_DEVICE_NO_RESPONSE.getMsg();
                } else if (!dueSnapshot.isPublishReady()) {
                    errorCode = String.valueOf(BusinessExceptionCode
                            .VIDEO_TALK_PUBLISH_CREDENTIAL_INVALID.getCode());
                    errorMessage = BusinessExceptionCode
                            .VIDEO_TALK_PUBLISH_CREDENTIAL_INVALID.getMsg();
                } else {
                    return DueWaitingOutcome.NOT_ELIGIBLE;
                }

                String apiKey = sessionKey(task.tenantId(), dueSnapshot.getSessionId());
                if (store.getObject(apiKey) == null) {
                    ProjectionRestoreOutcome restored = restoreProjectionLocked(
                            task, false, lifecycleTtl(dueSnapshot), null);
                    if (restored != ProjectionRestoreOutcome.RESTORED
                            && restored != ProjectionRestoreOutcome.ALREADY_PRESENT) {
                        return DueWaitingOutcome.API_MISSING;
                    }
                }
                AudioBroadcastSession current = getSessionStrict(
                        task.tenantId(), dueSnapshot.getSessionId());
                if (!Objects.equals(dueSnapshot, current)
                        || !sameSnapshotAndDue(task.tenantId(), dueSnapshot,
                        task.nextActionEpochMillis())) {
                    return DueWaitingOutcome.STALE;
                }
                AudioBroadcastSession failed = copySession(current);
                failed.setStatus(AudioBroadcastCatchStatusEnum.Failed);
                failed.setRtpStarted(false);
                failed.setErrorCode(errorCode);
                failed.setErrorMsg(errorMessage);
                if (hasBoundInviteResources(failed)) {
                    failed.setResourceStage(AudioBroadcastSession.RESOURCE_STAGE_STOPPING);
                }
                try {
                    saveTerminalSession(current, failed);
                    return DueWaitingOutcome.FAILED;
                } catch (SessionFenceLostException stale) {
                    return DueWaitingOutcome.STALE;
                }
            });
        } catch (RuntimeException unavailable) {
            log.warn("audio due waiting failure could not be proven; tenantId={}, sessionId={}, errorType={}",
                    task.tenantId(), dueSnapshot.getSessionId(),
                    unavailable.getClass().getName());
            return DueWaitingOutcome.API_MISSING;
        }
    }

    private boolean restoreVolatileOwners(AudioBroadcastSession snapshot, Duration ttl) {
        long tenantId = requirePositive(snapshot.getTenantId(), "snapshot.tenantId");
        String sessionId = snapshot.getSessionId();
        boolean restored = ensureVolatileOwner(channelKey(snapshot), sessionId, ttl)
                && ensureVolatileOwner(deviceKey(tenantId,
                snapshot.getDeviceIdentification()), sessionId, ttl)
                && ensureVolatileOwner(playKey(tenantId, snapshot.getPlayCallId()),
                sessionId, ttl);
        if (requiresNotifyIndex(snapshot)) {
            restored = restored && ensureVolatileOwner(notifyKey(tenantId,
                    snapshot.getDeviceIdentification(), snapshot.getBroadcastSn()),
                    sessionId, ttl);
        }
        if (hasBoundInviteResources(snapshot)) {
            restored = restored && ensureVolatileOwner(callKey(tenantId,
                    snapshot.getInviteCallId()), sessionId, ttl)
                    && ensureVolatileOwner(senderKey(tenantId,
                    snapshot.getMediaIdentification(), snapshot.getSsrc()), sessionId, ttl);
        }
        return restored;
    }

    private boolean ensureVolatileOwner(String key, String sessionId, Duration ttl) {
        String observed = store.getString(key);
        if (observed == null) {
            if (store.putIfAbsent(key, sessionId, ttl)) return true;
            observed = store.getString(key);
        }
        return Objects.equals(sessionId, observed) && renewOwner(key, sessionId, ttl);
    }

    /** Session-lock-only projection repair; never call a public lock-acquiring method here. */
    private ProjectionRestoreOutcome restoreProjectionLocked(
            RecoveryTask task, boolean allowRecoveryLag, Duration ttl,
            Long ownerDeadlineEpochMillis) {
        AudioBroadcastSession snapshot = task.session();
        if (!sameSnapshotAndDue(task.tenantId(), snapshot,
                task.nextActionEpochMillis())) {
            return ProjectionRestoreOutcome.STALE;
        }
        if (!allPersistentOwnersMatch(snapshot)) {
            return ProjectionRestoreOutcome.OWNER_CONFLICT;
        }
        if (ttl == null || ttl.isZero() || ttl.isNegative()) {
            return ProjectionRestoreOutcome.STALE;
        }
        String key = sessionKey(task.tenantId(), snapshot.getSessionId());
        final AudioBroadcastSession observed;
        try {
            observed = toSession(store.getObject(key));
        } catch (RuntimeException unavailable) {
            return ProjectionRestoreOutcome.UNKNOWN;
        }
        boolean alreadyPresent = observed != null;
        if (observed == null) {
            try {
                if (!store.putObjectIfAbsent(key, snapshot, ttl)
                        && !Objects.equals(snapshot, toSession(store.getObject(key)))) {
                    return ProjectionRestoreOutcome.OWNER_CONFLICT;
                }
            } catch (RuntimeException uncertainInsert) {
                try {
                    if (!Objects.equals(snapshot, toSession(store.getObject(key)))) {
                        return ProjectionRestoreOutcome.UNKNOWN;
                    }
                } catch (RuntimeException unavailableRead) {
                    return ProjectionRestoreOutcome.UNKNOWN;
                }
            }
            alreadyPresent = false;
        } else if (!Objects.equals(snapshot, observed)) {
            if (!allowRecoveryLag || !projectionBehindOnlyInRecovery(observed, snapshot)) {
                return ProjectionRestoreOutcome.OWNER_CONFLICT;
            }
            ProjectionWriteOutcome promoted = writeProjectionExact(
                    key, observed, snapshot, ttl);
            if (promoted == ProjectionWriteOutcome.CONFLICT) {
                return ProjectionRestoreOutcome.OWNER_CONFLICT;
            }
            if (promoted == ProjectionWriteOutcome.UNKNOWN) {
                return ProjectionRestoreOutcome.UNKNOWN;
            }
        }
        ProjectionWriteOutcome renewed = writeProjectionExact(
                key, snapshot, snapshot, ttl);
        if (renewed == ProjectionWriteOutcome.CONFLICT) {
            return ProjectionRestoreOutcome.OWNER_CONFLICT;
        }
        if (renewed == ProjectionWriteOutcome.UNKNOWN) {
            return ProjectionRestoreOutcome.UNKNOWN;
        }
        ProjectionRestoreOutcome owners = ownerDeadlineEpochMillis == null
                ? (restoreVolatileOwners(snapshot, ttl)
                ? ProjectionRestoreOutcome.RESTORED
                : ProjectionRestoreOutcome.OWNER_CONFLICT)
                : restoreVolatileOwnersThrough(snapshot, ttl,
                ownerDeadlineEpochMillis);
        if (owners != ProjectionRestoreOutcome.RESTORED) return owners;
        if (!sameSnapshotAndDue(task.tenantId(), snapshot,
                task.nextActionEpochMillis()) || !allRequiredOwnersMatch(snapshot)) {
            return ProjectionRestoreOutcome.STALE;
        }
        return alreadyPresent ? ProjectionRestoreOutcome.ALREADY_PRESENT
                : ProjectionRestoreOutcome.RESTORED;
    }

    private ProjectionRestoreOutcome restoreProjectionTransitionLocked(
            RecoveryTask expected, RecoveryTask replacement, Duration ttl) {
        if (!sameSnapshotAndDue(replacement.tenantId(), replacement.session(),
                replacement.nextActionEpochMillis())) {
            return ProjectionRestoreOutcome.STALE;
        }
        AudioBroadcastSession desired = replacement.session();
        if (!allPersistentOwnersMatch(desired)) {
            return ProjectionRestoreOutcome.OWNER_CONFLICT;
        }
        String key = sessionKey(replacement.tenantId(), desired.getSessionId());
        AudioBroadcastSession projected;
        try {
            projected = toSession(store.getObject(key));
        } catch (RuntimeException unavailable) {
            return ProjectionRestoreOutcome.UNKNOWN;
        }
        boolean absent = projected == null;
        if (absent) {
            try {
                if (!store.putObjectIfAbsent(key, desired, ttl)
                        && !Objects.equals(desired, toSession(store.getObject(key)))) {
                    return ProjectionRestoreOutcome.OWNER_CONFLICT;
                }
            } catch (RuntimeException uncertainInsert) {
                try {
                    if (!Objects.equals(desired, toSession(store.getObject(key)))) {
                        return ProjectionRestoreOutcome.UNKNOWN;
                    }
                } catch (RuntimeException unavailableRead) {
                    return ProjectionRestoreOutcome.UNKNOWN;
                }
            }
        } else if (!Objects.equals(desired, projected)) {
            AudioBroadcastSession old = expected.session();
            if (!Objects.equals(old, projected)
                    && !projectionBehindOnlyInRecovery(projected, old)) {
                return ProjectionRestoreOutcome.OWNER_CONFLICT;
            }
            ProjectionWriteOutcome promoted = writeProjectionExact(
                    key, projected, desired, ttl);
            if (promoted == ProjectionWriteOutcome.CONFLICT) {
                return ProjectionRestoreOutcome.OWNER_CONFLICT;
            }
            if (promoted == ProjectionWriteOutcome.UNKNOWN) {
                return ProjectionRestoreOutcome.UNKNOWN;
            }
        }
        if (!restoreVolatileOwners(desired, ttl)) {
            return ProjectionRestoreOutcome.OWNER_CONFLICT;
        }
        return absent ? ProjectionRestoreOutcome.RESTORED
                : ProjectionRestoreOutcome.ALREADY_PRESENT;
    }

    private ProjectionWriteOutcome writeProjectionExact(
            String key, AudioBroadcastSession expected,
            AudioBroadcastSession replacement, Duration ttl) {
        try {
            if (store.compareAndSetSession(key, expected, replacement, ttl)) {
                return ProjectionWriteOutcome.APPLIED;
            }
        } catch (RuntimeException uncertain) {
            // A response-lost write is accepted only after an exact reread and a second owner-CAS
            // renewal. The second call is idempotent and confirms the TTL rather than guessing.
        }
        final AudioBroadcastSession observed;
        try {
            observed = toSession(store.getObject(key));
        } catch (RuntimeException unavailable) {
            return ProjectionWriteOutcome.UNKNOWN;
        }
        if (!Objects.equals(replacement, observed)) {
            return ProjectionWriteOutcome.CONFLICT;
        }
        try {
            return store.compareAndSetSession(key, replacement, replacement, ttl)
                    ? ProjectionWriteOutcome.APPLIED : ProjectionWriteOutcome.CONFLICT;
        } catch (RuntimeException retryUnknown) {
            return ProjectionWriteOutcome.UNKNOWN;
        }
    }

    private ProjectionRestoreOutcome restoreVolatileOwnersThrough(
            AudioBroadcastSession snapshot, Duration insertTtl,
            long deadlineEpochMillis) {
        long tenantId = requirePositive(snapshot.getTenantId(), "snapshot.tenantId");
        String sessionId = snapshot.getSessionId();
        for (String key : volatileOwnerKeys(snapshot)) {
            OwnerRefreshOutcome refreshed = ensureVolatileOwnerThrough(
                    key, sessionId, insertTtl, deadlineEpochMillis);
            if (refreshed == OwnerRefreshOutcome.CONFLICT) {
                return ProjectionRestoreOutcome.OWNER_CONFLICT;
            }
            if (refreshed == OwnerRefreshOutcome.UNKNOWN) {
                return ProjectionRestoreOutcome.UNKNOWN;
            }
        }
        if (requiresNotifyIndex(snapshot)) {
            OwnerRefreshOutcome notify = ensureVolatileOwnerThrough(
                    notifyKey(tenantId, snapshot.getDeviceIdentification(),
                            snapshot.getBroadcastSn()), sessionId, insertTtl,
                    deadlineEpochMillis);
            if (notify == OwnerRefreshOutcome.CONFLICT) {
                return ProjectionRestoreOutcome.OWNER_CONFLICT;
            }
            if (notify == OwnerRefreshOutcome.UNKNOWN) {
                return ProjectionRestoreOutcome.UNKNOWN;
            }
        }
        return ProjectionRestoreOutcome.RESTORED;
    }

    private List<String> volatileOwnerKeys(AudioBroadcastSession snapshot) {
        long tenantId = requirePositive(snapshot.getTenantId(), "snapshot.tenantId");
        List<String> keys = new ArrayList<>(5);
        keys.add(channelKey(snapshot));
        keys.add(deviceKey(tenantId, snapshot.getDeviceIdentification()));
        keys.add(playKey(tenantId, snapshot.getPlayCallId()));
        if (hasBoundInviteResources(snapshot)) {
            keys.add(callKey(tenantId, snapshot.getInviteCallId()));
            keys.add(senderKey(tenantId, snapshot.getMediaIdentification(), snapshot.getSsrc()));
        }
        return keys;
    }

    private OwnerRefreshOutcome ensureVolatileOwnerThrough(
            String key, String sessionId, Duration insertTtl,
            long deadlineEpochMillis) {
        final String observed;
        try {
            String current = store.getString(key);
            if (current == null) {
                try {
                    store.putIfAbsent(key, sessionId, insertTtl);
                } catch (RuntimeException uncertainInsert) {
                    // The exact read below resolves a response-lost SET NX without exposing data.
                }
                current = store.getString(key);
            }
            observed = current;
        } catch (RuntimeException unavailable) {
            return OwnerRefreshOutcome.UNKNOWN;
        }
        if (!Objects.equals(sessionId, observed)) {
            return OwnerRefreshOutcome.CONFLICT;
        }
        try {
            if (deadlineEpochMillis <= currentTimeMillis.getAsLong()) {
                return OwnerRefreshOutcome.UNKNOWN;
            }
            if (store.compareAndExpire(key, sessionId, insertTtl)) {
                return OwnerRefreshOutcome.APPLIED;
            }
        } catch (RuntimeException uncertainExpiry) {
            // Retry the idempotent owner-relative TTL renewal below.
        }
        try {
            if (!Objects.equals(sessionId, store.getString(key))) {
                return OwnerRefreshOutcome.CONFLICT;
            }
            if (deadlineEpochMillis <= currentTimeMillis.getAsLong()) {
                return OwnerRefreshOutcome.UNKNOWN;
            }
            return store.compareAndExpire(key, sessionId, insertTtl)
                    ? OwnerRefreshOutcome.APPLIED : OwnerRefreshOutcome.UNKNOWN;
        } catch (RuntimeException unavailable) {
            return OwnerRefreshOutcome.UNKNOWN;
        }
    }

    private static boolean projectionBehindOnlyInRecovery(
            AudioBroadcastSession projected, AudioBroadcastSession durable) {
        return projected != null && durable != null
                && projected.getStateVersion() == durable.getStateVersion()
                && projected.getRecoveryVersion() < durable.getRecoveryVersion()
                && sameBusinessState(projected, durable);
    }

    private RecoveryOwnerLookup inspectRecoveryOwnerInternal(RecoveryTask task) {
        AudioBroadcastSession expected = task.session();
        AudioBroadcastSession observed = store.getRecovery(
                recoveryKey(task.tenantId()), expected.getSessionId());
        Long due = store.getDueScore(dueKey(task.tenantId()), expected.getSessionId());
        if (observed == null || due == null) {
            return new RecoveryOwnerLookup(RecoveryOwnerStatus.STALE, null);
        }
        validateRecoverySnapshot(observed, task.tenantId(), expected.getSessionId());
        if (!Objects.equals(expected, observed)
                || !Objects.equals(task.nextActionEpochMillis(), due)) {
            return new RecoveryOwnerLookup(
                    sameBaseRecoveryTuple(expected, observed)
                            && sameResourceIdentity(expected, observed)
                            ? RecoveryOwnerStatus.STALE : RecoveryOwnerStatus.CONFLICT,
                    null);
        }
        if (!allPersistentOwnersMatch(observed)) {
            return new RecoveryOwnerLookup(RecoveryOwnerStatus.CONFLICT, null);
        }
        return new RecoveryOwnerLookup(RecoveryOwnerStatus.CURRENT, observed);
    }

    /**
     * Cluster-safe ordered exact write. Recovery Hash and due ZSET are not co-slotted, so this
     * deliberately uses two one-key CAS operations and resolves every partial/response-lost state
     * by exact reread and an idempotent due repair.
     */
    private ExactRecoveryWriteOutcome writeRecoveryExactLocked(
            RecoveryTask expected, RecoveryTask replacement) {
        RecoveryOwnerLookup current = inspectRecoveryOwnerInternal(expected);
        if (current.status() != RecoveryOwnerStatus.CURRENT) {
            return switch (current.status()) {
                case STALE -> ExactRecoveryWriteOutcome.STALE;
                case CONFLICT -> ExactRecoveryWriteOutcome.CONFLICT;
                case PENDING, UNKNOWN -> ExactRecoveryWriteOutcome.UNKNOWN;
                case CURRENT -> throw new IllegalStateException("unreachable recovery owner status");
            };
        }
        RuntimeException snapshotFailure = null;
        try {
            store.compareAndSetRecoverySnapshot(recoveryKey(expected.tenantId()),
                    expected.session().getSessionId(), expected.session(), replacement.session());
        } catch (RuntimeException uncertain) {
            snapshotFailure = uncertain;
        }
        AudioBroadcastSession observed;
        Long due;
        try {
            observed = store.getRecovery(recoveryKey(expected.tenantId()),
                    expected.session().getSessionId());
            due = store.getDueScore(dueKey(expected.tenantId()),
                    expected.session().getSessionId());
        } catch (RuntimeException unavailable) {
            if (snapshotFailure != null) snapshotFailure.addSuppressed(unavailable);
            return ExactRecoveryWriteOutcome.UNKNOWN;
        }
        if (!Objects.equals(replacement.session(), observed)) {
            if (Objects.equals(expected.session(), observed)
                    && Objects.equals(expected.nextActionEpochMillis(), due)) {
                return snapshotFailure == null
                        ? ExactRecoveryWriteOutcome.STALE
                        : ExactRecoveryWriteOutcome.UNKNOWN;
            }
            return sameBaseRecoveryTuple(expected.session(), observed)
                    && sameResourceIdentity(expected.session(), observed)
                    ? ExactRecoveryWriteOutcome.STALE
                    : ExactRecoveryWriteOutcome.CONFLICT;
        }
        if (Objects.equals(replacement.nextActionEpochMillis(), due)) {
            return ExactRecoveryWriteOutcome.APPLIED;
        }
        if (!Objects.equals(expected.nextActionEpochMillis(), due)) {
            return ExactRecoveryWriteOutcome.UNKNOWN;
        }
        try {
            store.replaceDueIfScore(dueKey(expected.tenantId()),
                    expected.session().getSessionId(), expected.nextActionEpochMillis(),
                    replacement.nextActionEpochMillis());
        } catch (RuntimeException uncertainDue) {
            // Exact reread below distinguishes an applied response loss from an incomplete pair.
        }
        try {
            AudioBroadcastSession confirmed = store.getRecovery(
                    recoveryKey(expected.tenantId()), expected.session().getSessionId());
            Long confirmedDue = store.getDueScore(dueKey(expected.tenantId()),
                    expected.session().getSessionId());
            if (Objects.equals(replacement.session(), confirmed)
                    && Objects.equals(replacement.nextActionEpochMillis(), confirmedDue)) {
                return ExactRecoveryWriteOutcome.APPLIED;
            }
            if (Objects.equals(replacement.session(), confirmed)
                    && Objects.equals(expected.nextActionEpochMillis(), confirmedDue)) {
                try {
                    if (store.replaceDueIfScore(dueKey(expected.tenantId()),
                            expected.session().getSessionId(), expected.nextActionEpochMillis(),
                            replacement.nextActionEpochMillis())
                            && Objects.equals(replacement.nextActionEpochMillis(),
                            store.getDueScore(dueKey(expected.tenantId()),
                                    expected.session().getSessionId()))) {
                        return ExactRecoveryWriteOutcome.APPLIED;
                    }
                } catch (RuntimeException retryUnknown) {
                    return ExactRecoveryWriteOutcome.UNKNOWN;
                }
            }
            return ExactRecoveryWriteOutcome.UNKNOWN;
        } catch (RuntimeException unavailable) {
            return ExactRecoveryWriteOutcome.UNKNOWN;
        }
    }

    private static RecoveryActionResult recoveryResult(
            RecoveryActionStatus status, RecoveryTask task,
            AudioBroadcastSession terminalSnapshot) {
        return new RecoveryActionResult(status, task, terminalSnapshot);
    }

    private static RecoveryActionStatus mapOwnerStatus(RecoveryOwnerStatus status) {
        return switch (status) {
            case CURRENT -> RecoveryActionStatus.APPLIED;
            case PENDING -> RecoveryActionStatus.PENDING;
            case STALE -> RecoveryActionStatus.STALE;
            case CONFLICT -> RecoveryActionStatus.CONFLICT;
            case UNKNOWN -> RecoveryActionStatus.UNKNOWN;
        };
    }

    private static RecoveryActionStatus mapWriteStatus(ExactRecoveryWriteOutcome status) {
        return switch (status) {
            case APPLIED -> RecoveryActionStatus.APPLIED;
            case STALE -> RecoveryActionStatus.STALE;
            case CONFLICT -> RecoveryActionStatus.CONFLICT;
            case UNKNOWN -> RecoveryActionStatus.UNKNOWN;
        };
    }

    private enum ExactRecoveryWriteOutcome { APPLIED, STALE, CONFLICT, UNKNOWN }

    private enum ProjectionWriteOutcome { APPLIED, CONFLICT, UNKNOWN }

    private enum OwnerRefreshOutcome { APPLIED, CONFLICT, UNKNOWN }

    private enum DueReferenceResolutionStatus { RESOLVED, DISCARDED, SKIPPED }

    private record DueReferenceResolution(DueReferenceResolutionStatus status,
                                          RecoveryTask task) {
        private static DueReferenceResolution resolved(RecoveryTask task) {
            return new DueReferenceResolution(
                    DueReferenceResolutionStatus.RESOLVED,
                    Objects.requireNonNull(task, "task"));
        }

        private static DueReferenceResolution discarded() {
            return new DueReferenceResolution(
                    DueReferenceResolutionStatus.DISCARDED, null);
        }

        private static DueReferenceResolution skipped() {
            return new DueReferenceResolution(
                    DueReferenceResolutionStatus.SKIPPED, null);
        }
    }

    private enum SessionScanStatus { COMPLETED, BUSY, UNKNOWN }

    private record SessionScanResult<T>(SessionScanStatus status,
                                        T value,
                                        RuntimeException failure) {
    }

    private void repairDueIndexFromRecovery(long tenantId, int limit) {
        String recoveryKey = recoveryKey(tenantId);
        for (String sessionId : store.listRecoverySessionIds(recoveryKey, limit)) {
            try {
                requireBoundedText(sessionId, "recovery.sessionId", 128);
            } catch (RuntimeException invalidSessionId) {
                continue;
            }
            SessionScanResult<Boolean> scan = tryWithSessionScanLock(
                    tenantId, sessionId, () -> {
                    final AudioBroadcastSession snapshot;
                    try {
                        snapshot = store.getRecovery(recoveryKey, sessionId);
                    } catch (CorruptRecoverySnapshotException corrupt) {
                        // A due reference, if present, is isolated by resolveDueReference while
                        // still holding this same session fence.
                        return true;
                    }
                    if (snapshot == null) return true;
                    validateRecoverySnapshot(snapshot, tenantId, sessionId);
                    Long score = store.getDueScore(dueKey(tenantId), sessionId);
                    if (!Objects.equals(snapshot.getNextActionEpochMillis(), score)
                            && !repairDueScoreLocked(tenantId, snapshot, score)) {
                        log.warn("audio recovery due repair could not be proven: tenantId={}, sessionId={}",
                                tenantId, sessionId);
                    }
                    return true;
                });
            if (scan.status() == SessionScanStatus.UNKNOWN) {
                log.warn("语音对讲恢复审计结果未知，保留原记录: tenantId={}, sessionId={}, errorType={}",
                        tenantId, sessionId, scan.failure().getClass().getName());
            }
        }
    }

    /** Session-lock-only repair for the non-co-slotted recovery Hash and due ZSET pair. */
    private boolean repairDueScoreLocked(long tenantId,
                                         AudioBroadcastSession expectedSnapshot,
                                         Long observedScore) {
        String dueKey = dueKey(tenantId);
        String sessionId = expectedSnapshot.getSessionId();
        long desired = expectedSnapshot.getNextActionEpochMillis();
        try {
            if (observedScore == null) {
                store.scheduleDue(dueKey, sessionId, desired);
            } else {
                store.replaceDueIfScore(dueKey, sessionId, observedScore, desired);
            }
        } catch (RuntimeException uncertain) {
            // The exact reread below resolves response loss. A mismatching pair is retained for a
            // later audit rather than being overwritten without its session fence.
        }
        AudioBroadcastSession confirmed = store.getRecovery(
                recoveryKey(tenantId), sessionId);
        Long confirmedScore = store.getDueScore(dueKey, sessionId);
        if (Objects.equals(expectedSnapshot, confirmed)
                && Objects.equals(desired, confirmedScore)) {
            return true;
        }
        if (!Objects.equals(expectedSnapshot, confirmed)
                || !Objects.equals(observedScore, confirmedScore)) {
            return false;
        }
        try {
            boolean repaired = observedScore == null
                    ? store.scheduleDue(dueKey, sessionId, desired)
                    : store.replaceDueIfScore(
                            dueKey, sessionId, observedScore, desired);
            return repaired
                    && Objects.equals(expectedSnapshot, store.getRecovery(
                    recoveryKey(tenantId), sessionId))
                    && Objects.equals(desired, store.getDueScore(dueKey, sessionId));
        } catch (RuntimeException retryUnknown) {
            return false;
        }
    }

    /**
     * talk on_publish 的唯一授权原语。tuple/session/channel owner 校验、token reservation、
     * publish barrier 与 token commit 全部在同一 session 分布式锁中串行化。
     *
     * <p>这不是跨 key 原子命令：D5 冻结要求 channel/session/token 分键。token key 的
     * AVAILABLE→RESERVED→COMMITTED→GRANTED 仅用单 key CAS；session 保存 attemptId 作为恢复日志。
     * 进程在 reservation 或 session/channel 持久化后退出时，同一 bearer 可按 verifier
     * 与 attemptId 恢复；最终 GRANTED CAS 只有真赢家返回授权，错误 bearer 与重放始终拒绝。</p>
     */
    public TalkPublishAuthorization authorizeTalkPublish(String sessionId,
                                                          String presentedToken,
                                                          String mediaIdentification,
                                                          String app,
                                                          String stream) {
        String presentedVerifier = publishTokenVerifier(presentedToken);
        return withSessionLock(sessionId, () -> authorizeTalkPublishLocked(
                sessionId, presentedVerifier, mediaIdentification, app, stream));
    }

    private TalkPublishAuthorization authorizeTalkPublishLocked(String sessionId,
                                                                 String presentedVerifier,
                                                                 String mediaIdentification,
                                                                 String app,
                                                                 String stream) {
        AudioBroadcastSession current = getSession(sessionId);
        if (!matchesTalkTuple(current, sessionId, mediaIdentification, app, stream)) {
            return TalkPublishAuthorization.denied();
        }
        String tokenKey = tokenKey(sessionId);
        String encodedState = store.getString(tokenKey);
        PublishTokenState tokenState = PublishTokenState.decode(encodedState);
        if (tokenState == null || !verifierMatches(tokenState.verifier(), presentedVerifier)) {
            return TalkPublishAuthorization.denied();
        }
        if (tokenState.status() == PublishTokenStatus.GRANTED) {
            return TalkPublishAuthorization.denied();
        }
        if (tokenState.status() == PublishTokenStatus.COMMITTED) {
            if (Objects.equals(current.getPublishAttemptId(), tokenState.attemptId())
                    && current.isPublishReady()) {
                return claimFinalGrant(tokenKey, encodedState, tokenState, current);
            }
            return TalkPublishAuthorization.denied();
        }

        if (tokenState.status() == PublishTokenStatus.RESERVED
                && Objects.equals(current.getPublishAttemptId(), tokenState.attemptId())
                && current.isPublishReady()) {
            return commitRecoveredReservation(tokenKey, encodedState, tokenState, current);
        }

        long now = currentTimeMillis.getAsLong();
        if (tokenState.status() == PublishTokenStatus.RESERVED
                && tokenState.deadlineMillis() > now) {
            return TalkPublishAuthorization.denied();
        }
        if (!isBarrierEligible(current) || current.isPublishReady()
                || StrUtil.isNotBlank(current.getPublishAttemptId())) {
            return TalkPublishAuthorization.denied();
        }

        String attemptId = requireAttemptId(attemptIds.get());
        PublishTokenState reserved = PublishTokenState.reserved(
                presentedVerifier, attemptId, now + PUBLISH_RESERVATION_TTL.toMillis());
        if (!store.compareAndSet(tokenKey, encodedState, reserved.encode())) {
            throw new IllegalStateException("audio publish token reservation contention");
        }

        AudioBroadcastSession merged = copySession(current);
        merged.setPublishAttemptId(attemptId);
        merged.setPublishReady(true);
        SessionPersistResult persisted = persistSessionAndChannelFencedDetailed(
                current, merged, WAITING_TTL);
        AudioBroadcastSession authoritative = persisted.authoritative();
        if (!persisted.ownerValid() || authoritative == null
                || !authoritative.isPublishReady()
                || !Objects.equals(attemptId, authoritative.getPublishAttemptId())
                || isTerminal(authoritative)) {
            rollbackReservation(tokenKey, reserved,
                    new SessionFenceLostException("audio publish session fence changed"));
            return TalkPublishAuthorization.denied();
        }
        return commitReservation(tokenKey, reserved, authoritative);
    }

    private TalkPublishAuthorization commitRecoveredReservation(String tokenKey,
                                                                 String encodedReserved,
                                                                 PublishTokenState reserved,
                                                                 AudioBroadcastSession session) {
        return commitReservation(tokenKey, encodedReserved, reserved, session);
    }

    private TalkPublishAuthorization commitReservation(String tokenKey,
                                                        PublishTokenState reserved,
                                                        AudioBroadcastSession session) {
        return commitReservation(tokenKey, reserved.encode(), reserved, session);
    }

    private TalkPublishAuthorization commitReservation(String tokenKey,
                                                        String encodedReserved,
                                                        PublishTokenState reserved,
                                                        AudioBroadcastSession session) {
        String committed = PublishTokenState.committed(
                reserved.verifier(), reserved.attemptId()).encode();
        if (!store.compareAndSet(tokenKey, encodedReserved, committed)) {
            String observed = store.getString(tokenKey);
            if (!Objects.equals(committed, observed)) {
                if (PublishTokenState.granted(
                        reserved.verifier(), reserved.attemptId()).encode().equals(observed)) {
                    return TalkPublishAuthorization.denied();
                }
                AudioBroadcastSession latest = getSession(session.getSessionId());
                if (latest == null || isTerminal(latest)) {
                    return TalkPublishAuthorization.denied();
                }
                throw new IllegalStateException("audio publish token commit failed");
            }
        }
        return claimFinalGrant(tokenKey, committed,
                PublishTokenState.committed(reserved.verifier(), reserved.attemptId()),
                session);
    }

    private TalkPublishAuthorization claimFinalGrant(String tokenKey,
                                                      String encodedCommitted,
                                                      PublishTokenState committed,
                                                      AudioBroadcastSession session) {
        String granted = PublishTokenState.granted(
                committed.verifier(), committed.attemptId()).encode();
        // Only the caller that receives CAS=true owns the grant. Observing GRANTED is replay,
        // never success. An uncertain final CAS is deliberately fail-closed.
        if (!store.compareAndSet(tokenKey, encodedCommitted, granted)) {
            return TalkPublishAuthorization.denied();
        }
        StartClaimResult startClaim = claimStartIfGrantedAndReady(
                session.getSessionId(), committed.attemptId());
        AudioBroadcastSession latest = startClaim.session();
        if (latest == null || isTerminal(latest)
                || !Objects.equals(latest.getPublishAttemptId(), committed.attemptId())) {
            return TalkPublishAuthorization.denied();
        }
        return new TalkPublishAuthorization(latest, true, startClaim.shouldStartRtp());
    }

    private void rollbackReservation(String tokenKey,
                                     PublishTokenState reserved,
                                     RuntimeException originalFailure) {
        String available = PublishTokenState.available(reserved.verifier()).encode();
        try {
            if (!store.compareAndSet(tokenKey, reserved.encode(), available)) {
                originalFailure.addSuppressed(new IllegalStateException(
                        "audio publish reservation owner changed before rollback"));
            }
        } catch (RuntimeException rollbackFailure) {
            originalFailure.addSuppressed(rollbackFailure);
            throw originalFailure;
        }
    }

    /**
     * 在会话分布式锁内合并浏览器推流屏障。返回值只授予一个调用方 RTP 启动资格；
     * 本方法本身不执行任何媒体节点调用。
     */
    BarrierResult markPublishReady(String sessionId) {
        return markBarrier(sessionId, Barrier.PUBLISH);
    }

    /**
     * 在会话分布式锁内合并设备 INVITE/ACK 屏障。返回值只授予一个调用方 RTP 启动资格；
     * 本方法本身不执行任何媒体节点调用。
     */
    @Deprecated
    BarrierResult markDeviceReady(String sessionId) {
        return markBarrier(sessionId, Barrier.DEVICE);
    }

    /**
     * Commits the post-200 device barrier only for a dialog configured to start before ACK.
     * A true {@code expectedStartAfterAck} is deliberately rejected; that path must use the
     * tag/CSeq/peer-fenced ACK primitive below.
     */
    public BarrierResult markDeviceReadyForDialog(String sessionId,
                                                  String inviteCallId,
                                                  boolean expectedStartAfterAck) {
        String id = requireBoundedText(sessionId, "sessionId", 128);
        String callId = requireBoundedText(inviteCallId, "inviteCallId", 256);
        if (expectedStartAfterAck) return new BarrierResult(null, false);
        return withSessionLock(id, () -> {
            AudioBroadcastSession current = getSessionStrict(id);
            if (!matchesBoundDialog(current, callId)
                    || current.isBroadcastPushAfterAck()) {
                return new BarrierResult(null, false);
            }
            return markBarrierLocked(id, Barrier.DEVICE);
        });
    }

    /** ACK-only barrier for sessions whose frozen configuration requires post-ACK media start. */
    public BarrierResult markTalkAckReady(String sessionId, AckBinding ackBinding) {
        String id = requireBoundedText(sessionId, "sessionId", 128);
        AckBinding ack = validateAckBinding(Objects.requireNonNull(ackBinding, "ackBinding"));
        return withSessionLock(id, () -> {
            AudioBroadcastSession current = getSessionStrict(id);
            if (!matchesAckBinding(current, ack) || !current.isBroadcastPushAfterAck()) {
                return new BarrierResult(null, false);
            }
            return markBarrierLocked(id, Barrier.DEVICE);
        });
    }

    /**
     * RTP 启动调用成功后的 owner-fenced 提交。只有 {@link AudioBroadcastCatchStatusEnum#Starting}
     * 能推进为通话中，迟到成功回调不会复活失败/结束会话。
     */
    public boolean markRtpStartedSuccess(String sessionId,
                                         String expectedStartAttemptId,
                                         String connectedAt) {
        String id = requireBoundedText(sessionId, "sessionId", 128);
        String attemptId = requireAttemptId(expectedStartAttemptId);
        if (!StrUtil.isNotBlank(connectedAt)) {
            throw new IllegalArgumentException("connectedAt must not be blank");
        }
        ensureDurableStartProjection(id, attemptId);
        return withSessionLock(id, () -> {
            AudioBroadcastSession current = getSession(id);
            if (!isDurableStartOwner(current)
                    || !Objects.equals(attemptId, current.getStartAttemptId())) {
                return false;
            }
            AudioBroadcastSession connected = copySession(current);
            connected.setStatus(AudioBroadcastCatchStatusEnum.Ok);
            connected.setRtpStarted(true);
            connected.setConnectedAt(connectedAt);
            if (hasBoundInviteResources(connected)) {
                connected.setResourceStage(AudioBroadcastSession.RESOURCE_STAGE_ACTIVE);
            }
            return persistSessionAndChannelFenced(current, connected, ACTIVE_TTL);
        });
    }

    /** Package-local compatibility for pre-resource tests; production must pass the fence. */
    @Deprecated
    boolean markRtpStartedSuccess(String sessionId, String connectedAt) {
        if (!StrUtil.isNotBlank(connectedAt)) {
            throw new IllegalArgumentException("connectedAt must not be blank");
        }
        AudioBroadcastSession current = getSession(sessionId);
        return current != null && StrUtil.isNotBlank(current.getStartAttemptId())
                && markRtpStartedSuccess(sessionId, current.getStartAttemptId(), connectedAt);
    }

    /**
     * RTP 启动失败后的 owner-fenced 提交。只有尚未提交成功的 Starting 会话可失败，
     * 成功后的迟到异常不能把活动会话覆盖成终态。
     */
    public boolean markRtpStartFailed(String sessionId,
                                      String expectedStartAttemptId,
                                      String errorCode,
                                      String errorMsg) {
        String id = requireBoundedText(sessionId, "sessionId", 128);
        String attemptId = requireAttemptId(expectedStartAttemptId);
        requireErrorCode(errorCode);
        ensureDurableStartProjection(id, attemptId);
        return withSessionLock(id, () -> {
            AudioBroadcastSession current = getSession(id);
            if (!isDurableStartOwner(current)
                    || !Objects.equals(attemptId, current.getStartAttemptId())) {
                return false;
            }
            AudioBroadcastSession failed = copySession(current);
            failed.setRtpStarted(false);
            failed.setStatus(AudioBroadcastCatchStatusEnum.Failed);
            failed.setCleanupSenderAlreadyStopped(false);
            failed.setErrorCode(errorCode);
            failed.setErrorMsg(errorMsg);
            if (hasBoundInviteResources(failed)) {
                failed.setResourceStage(AudioBroadcastSession.RESOURCE_STAGE_STOPPING);
            }
            try {
                saveTerminalSession(current, failed);
                return true;
            } catch (SessionFenceLostException stale) {
                return false;
            }
        });
    }

    /** Package-local compatibility for pre-resource tests; production must pass the fence. */
    @Deprecated
    boolean markRtpStartFailed(String sessionId, String errorCode, String errorMsg) {
        requireErrorCode(errorCode);
        AudioBroadcastSession current = getSession(sessionId);
        return current != null && StrUtil.isNotBlank(current.getStartAttemptId())
                && markRtpStartFailed(sessionId, current.getStartAttemptId(),
                errorCode, errorMsg);
    }

    /**
     * on_publish 通过业务校验、但后续事件分发失败时的补偿终态。
     * <p>只允许仍属于本会话且已经置 publishReady 的非终态记录进入 Failed；
     * 同锁状态检查阻止迟到补偿覆盖已结束/失败记录。</p>
     */
    public boolean markPublishEventFailed(String sessionId, String errorCode, String errorMsg) {
        requireErrorCode(errorCode);
        return withSessionLock(sessionId, () -> {
            AudioBroadcastSession current = getSession(sessionId);
            if (current == null || !current.isPublishReady()
                    || StrUtil.isNotBlank(current.getConnectedAt())
                    || current.getStatus() == AudioBroadcastCatchStatusEnum.Ended
                    || current.getStatus() == AudioBroadcastCatchStatusEnum.Failed) {
                return false;
            }
            AudioBroadcastSession failed = copySession(current);
            failed.setRtpStarted(false);
            failed.setStatus(AudioBroadcastCatchStatusEnum.Failed);
            failed.setCleanupSenderAlreadyStopped(false);
            failed.setErrorCode(errorCode);
            failed.setErrorMsg(errorMsg);
            try {
                saveTerminalSession(current, failed);
                return true;
            } catch (SessionFenceLostException stale) {
                return false;
            }
        });
    }

    /** Owner/session-fenced normal terminal transition; terminal replay is a no-op and keeps TTL. */
    public boolean markEnded(String sessionId) {
        return withSessionLock(sessionId, () -> {
            AudioBroadcastSession current = getSession(sessionId);
            if (current == null || isTerminal(current)) {
                return false;
            }
            AudioBroadcastSession ended = copySession(current);
            ended.setStatus(AudioBroadcastCatchStatusEnum.Ended);
            ended.setRtpStarted(false);
            ended.setCleanupSenderAlreadyStopped(false);
            ended.setErrorCode(null);
            ended.setErrorMsg(null);
            try {
                saveTerminalSession(current, ended);
                return true;
            } catch (SessionFenceLostException stale) {
                return false;
            }
        });
    }

    /**
     * Atomically ends only the exact resource-free waiting tuple used by user stop.
     * The tuple and resource predicates are evaluated under the same session lock as all barriers.
     */
    public EndWaitingOutcome markEndedIfResourceFree(String sessionId,
                                                     String expectedDeviceIdentification,
                                                     String expectedChannelIdentification) {
        requireText(expectedDeviceIdentification, "expectedDeviceIdentification");
        requireText(expectedChannelIdentification, "expectedChannelIdentification");
        return withSessionLock(sessionId, () -> {
            AudioBroadcastSession current = getSession(sessionId);
            if (current == null
                    || !Objects.equals(expectedDeviceIdentification,
                    current.getDeviceIdentification())
                    || !Objects.equals(expectedChannelIdentification,
                    current.getChannelIdentification())) {
                return EndWaitingOutcome.NOT_FOUND;
            }
            boolean hasResources = current.isRtpStarted()
                    || current.isDeviceReady()
                    || current.isPublishReady()
                    || StrUtil.isNotBlank(current.getPublishAttemptId())
                    || StrUtil.isNotBlank(current.getStartAttemptId())
                    || current.getSipTransactionInfo() != null
                    || hasAnyInviteResource(current);
            if (hasResources) {
                return EndWaitingOutcome.RESOURCE_PRESENT;
            }
            if (isTerminal(current)) return EndWaitingOutcome.ALREADY_TERMINAL;
            AudioBroadcastCatchStatusEnum status = current.getStatus();
            if ((status != AudioBroadcastCatchStatusEnum.Ready
                    && status != AudioBroadcastCatchStatusEnum.WaiteInvite)) {
                return EndWaitingOutcome.RESOURCE_PRESENT;
            }
            AudioBroadcastSession ended = copySession(current);
            ended.setStatus(AudioBroadcastCatchStatusEnum.Ended);
            ended.setRtpStarted(false);
            ended.setCleanupSenderAlreadyStopped(false);
            ended.setErrorCode(null);
            ended.setErrorMsg(null);
            try {
                saveTerminalSession(current, ended);
                return EndWaitingOutcome.ENDED;
            } catch (SessionFenceLostException stale) {
                return EndWaitingOutcome.NOT_FOUND;
            }
        });
    }

    /**
     * Atomically terminalizes the exact user-stop owner while retaining every frozen resource
     * field for the durable cleanup saga. A terminal replay only returns the current snapshot and
     * never rewrites its deadline or dialog sequence.
     */
    public UserStopTerminalResult terminalizeForUserStop(
            String sessionId,
            String expectedDeviceIdentification,
            String expectedChannelIdentification) {
        requireText(expectedDeviceIdentification, "expectedDeviceIdentification");
        requireText(expectedChannelIdentification, "expectedChannelIdentification");
        try {
            return withSessionLock(sessionId, () -> {
                AudioBroadcastSession current = getSession(sessionId);
                if (current == null
                            || !Objects.equals(expectedDeviceIdentification,
                        current.getDeviceIdentification())
                        || !Objects.equals(expectedChannelIdentification,
                        current.getChannelIdentification())) {
                    return UserStopTerminalResult.notFound();
                }
                if (isTerminal(current)) {
                    return UserStopTerminalResult.alreadyTerminal(current);
                }
                AudioBroadcastSession ended = copySession(current);
                ended.setStatus(AudioBroadcastCatchStatusEnum.Ended);
                ended.setRtpStarted(false);
                ended.setCleanupSenderAlreadyStopped(false);
                ended.setErrorCode(null);
                ended.setErrorMsg(null);
                try {
                    AudioBroadcastSession authoritative =
                            saveTerminalSession(current, ended);
                    return UserStopTerminalResult.terminalized(authoritative);
                } catch (SessionFenceLostException stale) {
                    return UserStopTerminalResult.unknown();
                }
            });
        } catch (RuntimeException unavailable) {
            log.warn("audio user-stop terminal transition unavailable; errorType={}",
                    unavailable.getClass().getName());
            return UserStopTerminalResult.unknown();
        }
    }

    /** Atomically fails only the exact audio sender owner observed by a stopped Hook. */
    public CleanupSignalTerminalResult terminalizeForUnexpectedSenderStop(
            String sessionId,
            String expectedMediaIdentification, String expectedSsrc,
            String expectedApp, String expectedStream,
            String errorCode, String errorMsg) {
        return terminalizeForUnexpectedSenderStop(sessionId, null,
                expectedMediaIdentification, expectedSsrc, expectedApp, expectedStream,
                errorCode, errorMsg);
    }

    /** Strict post-probe variant; a state change after the exact owner reread is retained. */
    public CleanupSignalTerminalResult terminalizeForUnexpectedSenderStop(
            String sessionId, long expectedStateVersion,
            String expectedMediaIdentification, String expectedSsrc,
            String expectedApp, String expectedStream,
            String errorCode, String errorMsg) {
        if (expectedStateVersion <= 0L) {
            throw new IllegalArgumentException("expectedStateVersion must be positive");
        }
        return terminalizeForUnexpectedSenderStop(sessionId, Long.valueOf(expectedStateVersion),
                expectedMediaIdentification, expectedSsrc,
                expectedApp, expectedStream, errorCode, errorMsg);
    }

    private CleanupSignalTerminalResult terminalizeForUnexpectedSenderStop(
            String sessionId, Long expectedStateVersion,
            String expectedMediaIdentification, String expectedSsrc,
            String expectedApp, String expectedStream,
            String errorCode, String errorMsg) {
        String id = requireBoundedText(sessionId, "sessionId", 128);
        String media = requireBoundedText(
                expectedMediaIdentification, "expectedMediaIdentification", 256);
        String ssrc = requireRealtimeSsrc(expectedSsrc, "expectedSsrc");
        String app = requireBoundedText(expectedApp, "expectedApp", 128);
        String stream = requireBoundedText(expectedStream, "expectedStream", 256);
        requireErrorCode(errorCode);
        return terminalizeForCleanupSignal(id, current ->
                        (expectedStateVersion == null
                                || expectedStateVersion == current.getStateVersion())
                                && Objects.equals(media, current.getMediaIdentification())
                                && Objects.equals(ssrc, current.getSsrc())
                                && Objects.equals(app, current.getApp())
                                && Objects.equals(stream, current.getStream()),
                AudioBroadcastCatchStatusEnum.Failed, errorCode, errorMsg,
                true,
                "audio sender-stop terminal transition unavailable");
    }

    /** Atomically ends only the exact audio owner attached to the closed preview PLAY. */
    public CleanupSignalTerminalResult terminalizeForPreviewClose(
            String sessionId, String expectedPlayCallId,
            String expectedDeviceIdentification, String expectedChannelIdentification,
            String expectedMediaIdentification) {
        String id = requireBoundedText(sessionId, "sessionId", 128);
        String callId = requireBoundedText(expectedPlayCallId, "expectedPlayCallId", 256);
        String device = requireBoundedText(
                expectedDeviceIdentification, "expectedDeviceIdentification", 128);
        String channel = requireBoundedText(
                expectedChannelIdentification, "expectedChannelIdentification", 128);
        String media = requireBoundedText(
                expectedMediaIdentification, "expectedMediaIdentification", 256);
        return terminalizeForCleanupSignal(id, current ->
                        Objects.equals(callId, current.getPlayCallId())
                                && Objects.equals(device, current.getDeviceIdentification())
                                && Objects.equals(channel, current.getChannelIdentification())
                                && Objects.equals(media, current.getMediaIdentification()),
                AudioBroadcastCatchStatusEnum.Ended, null, null,
                false,
                "audio preview-close terminal transition unavailable");
    }

    private CleanupSignalTerminalResult terminalizeForCleanupSignal(
            String sessionId, Predicate<AudioBroadcastSession> exactOwner,
            AudioBroadcastCatchStatusEnum terminalStatus, String errorCode, String errorMsg,
            boolean senderAlreadyStopped,
            String unavailableLog) {
        try {
            return withSessionLock(sessionId, () -> {
                AudioBroadcastSession current = getSessionStrict(sessionId);
                if (current == null || !Objects.equals(currentTenant(), current.getTenantId())
                        || !exactOwner.test(current)) {
                    return CleanupSignalTerminalResult.notFound();
                }
                if (isTerminal(current)) {
                    return CleanupSignalTerminalResult.alreadyTerminal(current);
                }
                AudioBroadcastSession terminal = copySession(current);
                terminal.setStatus(terminalStatus);
                terminal.setRtpStarted(false);
                terminal.setCleanupSenderAlreadyStopped(senderAlreadyStopped);
                terminal.setErrorCode(errorCode);
                terminal.setErrorMsg(errorMsg);
                try {
                    return CleanupSignalTerminalResult.terminalized(
                            saveCleanupSignalTerminalSession(current, terminal));
                } catch (SessionFenceLostException stale) {
                    return CleanupSignalTerminalResult.unknown();
                }
            });
        } catch (RuntimeException unavailable) {
            log.warn("{}; errorType={}", unavailableLog, unavailable.getClass().getName());
            return CleanupSignalTerminalResult.unknown();
        }
    }

    /** Owner/session-fenced failure transition; terminal replay is a no-op and keeps TTL. */
    public boolean markFailed(String sessionId, String errorCode, String errorMsg) {
        requireErrorCode(errorCode);
        return withSessionLock(sessionId, () -> {
            AudioBroadcastSession current = getSession(sessionId);
            if (current == null || isTerminal(current)) {
                return false;
            }
            AudioBroadcastSession failed = copySession(current);
            failed.setStatus(AudioBroadcastCatchStatusEnum.Failed);
            failed.setRtpStarted(false);
            failed.setCleanupSenderAlreadyStopped(false);
            failed.setErrorCode(errorCode);
            failed.setErrorMsg(errorMsg);
            try {
                saveTerminalSession(current, failed);
                return true;
            } catch (SessionFenceLostException stale) {
                return false;
            }
        });
    }

    /**
     * Compatibility facade for existing callers. New cleanup code must consume the typed durable
     * outcome so projection state can never be mistaken for a recovery-journal checkpoint.
     */
    public boolean advanceResourceCleanup(String sessionId,
                                          String inviteCallId,
                                          ResourceCleanupCheckpoint checkpoint) {
        String id = requireBoundedText(sessionId, "sessionId", 128);
        String callId = requireBoundedText(inviteCallId, "inviteCallId", 256);
        Objects.requireNonNull(checkpoint, "checkpoint");
        DurableCleanupCheckpointOutcome outcome = advanceResourceCleanupDurably(
                id, callId, checkpoint);
        return outcome == DurableCleanupCheckpointOutcome.APPLIED
                || outcome == DurableCleanupCheckpointOutcome.ALREADY_APPLIED;
    }

    /**
     * Advances an exact cleanup checkpoint in persistent recovery first. The original due score is
     * immutable; an API projection is synchronized only as a best-effort view before it expires.
     */
    public DurableCleanupCheckpointOutcome advanceResourceCleanupDurably(
            String sessionId,
            String inviteCallId,
            ResourceCleanupCheckpoint checkpoint) {
        String id = requireBoundedText(sessionId, "sessionId", 128);
        String callId = requireBoundedText(inviteCallId, "inviteCallId", 256);
        Objects.requireNonNull(checkpoint, "checkpoint");
        try {
            return withSessionLock(id, () -> advanceResourceCleanupDurablyLocked(
                    id, callId, checkpoint));
        } catch (RuntimeException unavailable) {
            log.warn("audio durable cleanup checkpoint unavailable; checkpoint={}, errorType={}",
                    checkpoint, unavailable.getClass().getName());
            return DurableCleanupCheckpointOutcome.UNKNOWN;
        }
    }

    private DurableCleanupCheckpointOutcome advanceResourceCleanupDurablyLocked(
            String sessionId,
            String inviteCallId,
            ResourceCleanupCheckpoint checkpoint) {
        long tenantId = currentTenant();
        CleanupRead read = readPersistentCleanup(
                tenantId, sessionId, inviteCallId);
        if (read.status() == CleanupReadStatus.ABSENT) {
            return DurableCleanupCheckpointOutcome.NOT_FOUND;
        }
        if (read.status() == CleanupReadStatus.CONFLICT) {
            return DurableCleanupCheckpointOutcome.STALE;
        }
        if (read.status() == CleanupReadStatus.UNAVAILABLE) {
            return DurableCleanupCheckpointOutcome.UNKNOWN;
        }
        AudioBroadcastSession current = read.session();
        if (!isTerminal(current)
                || (!AudioBroadcastSession.RESOURCE_STAGE_STOPPING.equals(
                current.getResourceStage())
                && !AudioBroadcastSession.RESOURCE_STAGE_RELEASED.equals(
                current.getResourceStage()))) {
            return DurableCleanupCheckpointOutcome.STALE;
        }
        if (!validCleanupCheckpointOrder(current)) {
            return DurableCleanupCheckpointOutcome.UNKNOWN;
        }
        if (cleanupCheckpointApplied(current, checkpoint)) {
            return DurableCleanupCheckpointOutcome.ALREADY_APPLIED;
        }
        if (!cleanupCheckpointPrerequisitesMet(current, checkpoint)) {
            return DurableCleanupCheckpointOutcome.STALE;
        }

        AudioBroadcastSession replacement = copySession(current);
        applyCleanupCheckpoint(replacement, checkpoint);
        replacement.setUpdatedAtEpochMillis(currentTimeMillis.getAsLong());
        replacement.setStateVersion(Math.addExact(current.getStateVersion(), 1L));
        replacement.setRecoveryVersion(Math.addExact(current.getRecoveryVersion(), 1L));
        long originalDue = current.getNextActionEpochMillis();

        try {
            store.compareAndSetRecovery(recoveryKey(tenantId), dueKey(tenantId),
                    sessionId, current, replacement, originalDue);
        } catch (RuntimeException uncertain) {
            CleanupRead observed = readPersistentCleanup(
                    tenantId, sessionId, inviteCallId);
            if (observed.status() == CleanupReadStatus.FOUND
                    && Objects.equals(replacement, observed.session())) {
                bestEffortProjectCleanup(current, replacement);
                return DurableCleanupCheckpointOutcome.APPLIED;
            }
            return DurableCleanupCheckpointOutcome.UNKNOWN;
        }

        CleanupRead observed = readPersistentCleanup(
                tenantId, sessionId, inviteCallId);
        if (observed.status() == CleanupReadStatus.FOUND
                && Objects.equals(replacement, observed.session())) {
            bestEffortProjectCleanup(current, replacement);
            return DurableCleanupCheckpointOutcome.APPLIED;
        }
        if (observed.status() == CleanupReadStatus.ABSENT) {
            return DurableCleanupCheckpointOutcome.NOT_FOUND;
        }
        if (observed.status() == CleanupReadStatus.CONFLICT) {
            return DurableCleanupCheckpointOutcome.STALE;
        }
        return DurableCleanupCheckpointOutcome.UNKNOWN;
    }

    /** Atomically claims the first exact device BYE and preserves all cleanup owners. */
    public RemoteByeClaimOutcome claimRemoteBye(String sessionId, RemoteByeBinding binding) {
        String id = requireBoundedText(sessionId, "sessionId", 128);
        RemoteByeBinding validated = Objects.requireNonNull(binding, "binding");
        try {
            return withSessionLock(id, () -> claimRemoteByeLocked(id, validated));
        } catch (RuntimeException unavailable) {
            log.warn("audio remote BYE claim failed closed; sessionId={}, errorType={}",
                    id, unavailable.getClass().getName());
            return RemoteByeClaimOutcome.UNKNOWN;
        }
    }

    private RemoteByeClaimOutcome claimRemoteByeLocked(String sessionId,
                                                       RemoteByeBinding binding) {
        AudioBroadcastSession current = getSessionStrict(sessionId);
        if (current == null) {
            return store.getObject(sessionKey(currentTenant(), sessionId)) == null
                    ? RemoteByeClaimOutcome.NOT_FOUND : RemoteByeClaimOutcome.UNKNOWN;
        }
        if (!matchesRemoteByeFacts(current, binding)) return RemoteByeClaimOutcome.CONFLICT;
        if (isTerminal(current)) {
            return AudioBroadcastSession.STAGE_TERMINAL.equals(current.getLifecycleStage())
                    && AudioBroadcastSession.RESOURCE_STAGE_STOPPING.equals(current.getResourceStage())
                    && current.getRemoteDialogCseq() > current.getOriginalInviteCseq()
                    && current.getRemoteDialogCseq() == binding.cseq()
                    && current.getStatus() == AudioBroadcastCatchStatusEnum.Ended
                    ? RemoteByeClaimOutcome.RETRANSMISSION
                    : RemoteByeClaimOutcome.CONFLICT;
        }
        if (current.getRemoteDialogCseq() >= 4_294_967_295L
                || binding.cseq() != current.getRemoteDialogCseq() + 1L) {
            return RemoteByeClaimOutcome.CONFLICT;
        }
        AudioBroadcastSession terminal = copySession(current);
        terminal.setRemoteDialogCseq(binding.cseq());
        terminal.setStatus(AudioBroadcastCatchStatusEnum.Ended);
        terminal.setRtpStarted(false);
        terminal.setCleanupSenderAlreadyStopped(false);
        terminal.setErrorCode(null);
        terminal.setErrorMsg(null);
        terminal.setResourceStage(AudioBroadcastSession.RESOURCE_STAGE_STOPPING);
        SessionPersistResult persisted = persistSessionAndChannelFencedDetailed(
                current, terminal, TERMINAL_TTL, false, DialogTransition.REMOTE_BYE, true);
        return persisted.ownerValid() && persisted.exactReplacement()
                ? RemoteByeClaimOutcome.ACCEPTED : RemoteByeClaimOutcome.UNKNOWN;
    }

    /** Freezes exactly one local BYE CSeq/branch for a terminal STOPPING session. */
    public LocalByePreparation prepareLocalBye(String sessionId, String inviteCallId,
                                               String proposedBranch) {
        String id = requireBoundedText(sessionId, "sessionId", 128);
        String callId = requireBoundedText(inviteCallId, "inviteCallId", 256);
        String branch = requireByeBranch(proposedBranch, "proposedBranch");
        try {
            return withSessionLock(id, () -> prepareLocalByeLocked(id, callId, branch));
        } catch (RuntimeException unavailable) {
            log.warn("audio local BYE preparation failed closed; sessionId={}, errorType={}",
                    id, unavailable.getClass().getName());
            return LocalByePreparation.of(LocalByePreparationStatus.UNKNOWN, 0L, null);
        }
    }

    private LocalByePreparation prepareLocalByeLocked(String sessionId, String inviteCallId,
                                                       String proposedBranch) {
        AudioBroadcastSession current = getSessionStrict(sessionId);
        if (current == null) {
            return LocalByePreparation.of(store.getObject(sessionKey(currentTenant(), sessionId)) == null
                    ? LocalByePreparationStatus.NOT_FOUND : LocalByePreparationStatus.UNKNOWN,
                    0L, null);
        }
        if (!Objects.equals(inviteCallId, current.getInviteCallId())
                || !isTerminal(current)
                || !AudioBroadcastSession.RESOURCE_STAGE_STOPPING.equals(current.getResourceStage())) {
            return LocalByePreparation.of(LocalByePreparationStatus.CONFLICT, 0L, null);
        }
        if (current.isLocalByePrepared()) {
            return LocalByePreparation.of(LocalByePreparationStatus.ALREADY_PREPARED,
                    current.getLocalByeCseq(), current.getLocalByeBranch());
        }
        if (current.getLocalDialogCseq() >= 4_294_967_295L) {
            return LocalByePreparation.of(LocalByePreparationStatus.CONFLICT, 0L, null);
        }
        AudioBroadcastSession prepared = copySession(current);
        long cseq = current.getLocalDialogCseq() + 1L;
        prepared.setLocalDialogCseq(cseq);
        prepared.setLocalByeCseq(cseq);
        prepared.setLocalByeBranch(proposedBranch);
        prepared.setLocalByePrepared(true);
        prepared.setLocalByeDispatched(false);
        SessionPersistResult persisted = persistSessionAndChannelFencedDetailed(current, prepared,
                TERMINAL_TTL, false, DialogTransition.PREPARE_LOCAL_BYE, true);
        return persisted.ownerValid() && persisted.exactReplacement()
                ? LocalByePreparation.of(LocalByePreparationStatus.PREPARED, cseq, proposedBranch)
                : LocalByePreparation.of(LocalByePreparationStatus.UNKNOWN, 0L, null);
    }

    /** Monotonic transaction-boundary checkpoint; exact replay is a no-write success. */
    public LocalByeDispatchOutcome markLocalByeDispatched(String sessionId, String inviteCallId,
                                                          long expectedCseq,
                                                          String expectedBranch) {
        String id = requireBoundedText(sessionId, "sessionId", 128);
        String callId = requireBoundedText(inviteCallId, "inviteCallId", 256);
        String branch = requireByeBranch(expectedBranch, "expectedBranch");
        try {
            return withSessionLock(id, () -> markLocalByeDispatchedLocked(
                    id, callId, expectedCseq, branch));
        } catch (RuntimeException unavailable) {
            log.warn("audio local BYE dispatch checkpoint failed closed; sessionId={}, errorType={}",
                    id, unavailable.getClass().getName());
            return LocalByeDispatchOutcome.UNKNOWN;
        }
    }

    private LocalByeDispatchOutcome markLocalByeDispatchedLocked(
            String sessionId, String inviteCallId, long expectedCseq, String expectedBranch) {
        AudioBroadcastSession current = getSessionStrict(sessionId);
        if (current == null) {
            return store.getObject(sessionKey(currentTenant(), sessionId)) == null
                    ? LocalByeDispatchOutcome.NOT_FOUND : LocalByeDispatchOutcome.UNKNOWN;
        }
        if (!Objects.equals(inviteCallId, current.getInviteCallId())
                || !current.isLocalByePrepared()
                || current.getLocalByeCseq() != expectedCseq
                || !Objects.equals(current.getLocalByeBranch(), expectedBranch)) {
            return LocalByeDispatchOutcome.CONFLICT;
        }
        if (current.isLocalByeDispatched()) return LocalByeDispatchOutcome.ALREADY_DISPATCHED;
        AudioBroadcastSession dispatched = copySession(current);
        dispatched.setLocalByeDispatched(true);
        SessionPersistResult persisted = persistSessionAndChannelFencedDetailed(current, dispatched,
                TERMINAL_TTL, false, DialogTransition.DISPATCH_LOCAL_BYE, true);
        return persisted.ownerValid() && persisted.exactReplacement()
                ? LocalByeDispatchOutcome.DISPATCHED : LocalByeDispatchOutcome.UNKNOWN;
    }

    /** Only a connected Ok session may slide the active TTL; terminal/waiting sessions are untouched. */
    public boolean touchConnectedSession(String sessionId) {
        return withSessionLock(sessionId, () -> {
            AudioBroadcastSession session = getSession(sessionId);
            return session != null && session.getStatus() == AudioBroadcastCatchStatusEnum.Ok
                    && session.isPublishReady() && session.isDeviceReady() && session.isRtpStarted()
                    && StrUtil.isNotBlank(session.getConnectedAt())
                    && !StrUtil.isNotBlank(session.getErrorCode()) && !StrUtil.isNotBlank(session.getErrorMsg())
                    && touchActiveSession(session);
        });
    }

    void saveWaitingSession(AudioBroadcastSession session) {
        saveRawSession(session, WAITING_TTL);
    }

    void saveActiveSession(AudioBroadcastSession session) {
        saveRawSession(session, ACTIVE_TTL);
    }

    /**
     * 由明确知道会话正处于活动期的调用方读取并滑动续期；不从不完整状态枚举推断终态。
     */
    private AudioBroadcastSession getActiveSession(String sessionId) {
        AudioBroadcastSession session = getSession(sessionId);
        return session != null && touchActiveSession(session) ? session : null;
    }

    private boolean touchActiveSession(String sessionId) {
        AudioBroadcastSession session = getSession(sessionId);
        return session != null && touchActiveSession(session);
    }

    void saveTerminalSession(AudioBroadcastSession session) {
        if (session.getStatus() != AudioBroadcastCatchStatusEnum.Failed
                && session.getStatus() != AudioBroadcastCatchStatusEnum.Ended) {
            session.setStatus(StrUtil.isNotBlank(session.getErrorCode()) || StrUtil.isNotBlank(session.getErrorMsg())
                    ? AudioBroadcastCatchStatusEnum.Failed : AudioBroadcastCatchStatusEnum.Ended);
        }
        AudioBroadcastSession expected = getSession(session.getSessionId());
        if (expected == null) {
            throw new SessionFenceLostException("audio terminal session fence changed");
        }
        persistTerminal(expected, session);
    }

    private AudioBroadcastSession saveTerminalSession(AudioBroadcastSession expected,
                                                      AudioBroadcastSession terminal) {
        return persistTerminal(expected, terminal);
    }

    private AudioBroadcastSession saveCleanupSignalTerminalSession(
            AudioBroadcastSession expected, AudioBroadcastSession terminal) {
        return persistTerminal(expected, terminal, true);
    }

    private AudioBroadcastSession persistTerminal(AudioBroadcastSession expected,
                                                  AudioBroadcastSession terminal) {
        return persistTerminal(expected, terminal, false);
    }

    private AudioBroadcastSession persistTerminal(AudioBroadcastSession expected,
                                                  AudioBroadcastSession terminal,
                                                  boolean strictWriteUncertainty) {
        inheritDurableIdentity(expected, terminal);
        if (hasBoundInviteResources(terminal)
                && !AudioBroadcastSession.RESOURCE_STAGE_RELEASED.equals(
                terminal.getResourceStage())) {
            terminal.setResourceStage(AudioBroadcastSession.RESOURCE_STAGE_STOPPING);
        }
        SessionPersistResult persisted = persistSessionAndChannelFencedDetailed(
                expected, terminal, TERMINAL_TTL, false,
                DialogTransition.NONE, strictWriteUncertainty);
        if (persisted.sessionApplied()) {
            store.delete(tokenKey(expected.getTenantId(), terminal.getSessionId()));
        }
        if (!persisted.ownerValid() || !persisted.exactReplacement()) {
            throw new SessionFenceLostException("audio terminal session fence changed");
        }
        return Objects.requireNonNull(persisted.authoritative(),
                "authoritative terminal session");
    }

    private void saveRawSession(AudioBroadcastSession replacement, Duration ttl) {
        AudioBroadcastSession expected = getSession(replacement.getSessionId());
        if (expected != null) {
            inheritDurableIdentity(expected, replacement);
        }
        if (expected == null || !persistSessionAndChannelFenced(expected, replacement, ttl)) {
            throw new SessionFenceLostException("audio session fence changed");
        }
    }

    /** Reads the API projection and proves every required owner plus the durable recovery tuple. */
    public AudioBroadcastSession getSession(String sessionId) {
        try {
            return getSessionStrict(sessionId);
        } catch (RuntimeException unavailableOrCorrupt) {
            log.warn("audio broadcast session owner/recovery validation failed closed; errorType={}",
                    unavailableOrCorrupt.getClass().getName());
            return null;
        }
    }

    /**
     * Reads one exact direct-RTP start owner without exposing publish-token state. The returned
     * ELIGIBLE status proves the post-claim durable session/resource and publish/start-attempt
     * tuple belongs to the supplied attempt. The short-lived publish grant is pre-claim only.
     */
    public RtpStartOwnerLookup inspectRtpStartOwner(String sessionId,
                                                    String expectedStartAttemptId) {
        String id = requireBoundedText(sessionId, "sessionId", 128);
        String attempt = requireAttemptId(expectedStartAttemptId);
        final AudioBroadcastSession current;
        try {
            Object projection = store.getObject(sessionKey(currentTenant(), id));
            current = projection == null
                    ? readDurableStartOwner(currentTenant(), id)
                    : getSessionStrict(id);
        } catch (RuntimeException unavailable) {
            return RtpStartOwnerLookup.of(RtpStartOwnerLookupStatus.UNKNOWN, null);
        }
        if (current == null) {
            return RtpStartOwnerLookup.of(RtpStartOwnerLookupStatus.UNKNOWN, null);
        }
        if (!Objects.equals(current.getSessionId(), id)
                || !Objects.equals(current.getStartAttemptId(), attempt)) {
            return RtpStartOwnerLookup.of(RtpStartOwnerLookupStatus.CONFLICT, null);
        }
        if (current.getStatus() == AudioBroadcastCatchStatusEnum.Ok
                && AudioBroadcastSession.STAGE_ACTIVE.equals(current.getLifecycleStage())
                && AudioBroadcastSession.RESOURCE_STAGE_ACTIVE.equals(current.getResourceStage())
                && current.isRtpStarted()) {
            return RtpStartOwnerLookup.of(RtpStartOwnerLookupStatus.ALREADY_HANDLED, current);
        }
        if (isTerminal(current)) {
            return RtpStartOwnerLookup.of(RtpStartOwnerLookupStatus.ALREADY_HANDLED, current);
        }
        if (!isDurableStartOwner(current)) {
            return RtpStartOwnerLookup.of(RtpStartOwnerLookupStatus.CONFLICT, null);
        }
        return RtpStartOwnerLookup.of(RtpStartOwnerLookupStatus.ELIGIBLE, current);
    }

    private AudioBroadcastSession readDurableStartOwner(long tenantId, String sessionId) {
        AudioBroadcastSession durable = store.getRecovery(recoveryKey(tenantId), sessionId);
        if (durable == null) return null;
        validateRecoverySnapshot(durable, tenantId, sessionId);
        Long dueScore = store.getDueScore(dueKey(tenantId), sessionId);
        if (!Objects.equals(durable.getNextActionEpochMillis(), dueScore)
                || !allPersistentOwnersMatch(durable)) {
            return null;
        }
        return durable;
    }

    private void ensureDurableStartProjection(String sessionId, String expectedStartAttemptId) {
        long tenantId = currentTenant();
        if (store.getObject(sessionKey(tenantId, sessionId)) != null) return;
        final AudioBroadcastSession durable;
        try {
            durable = readDurableStartOwner(tenantId, sessionId);
        } catch (RuntimeException unavailable) {
            return;
        }
        if (!isDurableStartOwner(durable)
                || !Objects.equals(expectedStartAttemptId, durable.getStartAttemptId())) {
            return;
        }
        restoreProjection(new RecoveryTask(tenantId, durable,
                durable.getNextActionEpochMillis()));
    }

    private AudioBroadcastSession getSessionStrict(String sessionId) {
        return getSessionStrict(currentTenant(), sessionId);
    }

    private AudioBroadcastSession getSessionStrict(long tenantId, String sessionId) {
        String id = requireText(sessionId, "sessionId");
        requirePositive(tenantId, "tenantId");
        AudioBroadcastSession session = toSession(store.getObject(sessionKey(tenantId, id)));
        if (session == null) {
            return null;
        }
        validateRecoverySnapshot(session, tenantId, id);
        AudioBroadcastSession alignedRecovery = alignRecoveryToApi(tenantId, session);
        if (alignedRecovery == null) {
            return null;
        }
        validateRecoverySnapshot(alignedRecovery, tenantId, id);
        Long dueScore = store.getDueScore(dueKey(tenantId), id);
        if (!Objects.equals(alignedRecovery.getNextActionEpochMillis(), dueScore)
                || !sameRecoveryTuple(session, alignedRecovery)
                || !allRequiredOwnersMatch(session)) {
            return null;
        }
        return session;
    }

    /**
     * 不经 SIP dialog 直接置「设备就绪」。
     *
     * <p>给没有 INVITE/ACK 握手的协议用：车载终端收到 0x9101 之后不会回一个新的会话邀请，
     * 指令写进已建立的信令连接就等于送达。没有这个入口，这类会话会一直停在等待态，
     * 到点被恢复任务当成「设备没响应」收走——现象是坐席刚要推流就被告知会话不存在。
     *
     * <p>国标不要走这条：它必须等设备 INVITE 带上 callId 才算就绪，
     * 提前放行会让推流授权在设备还没接通时就打开。
     *
     * @param sessionId 会话标识
     * @return barrier 结果，可据此判断是否该启动媒体
     */
    public BarrierResult markDeviceReadyWithoutDialog(String sessionId) {
        return markBarrier(requireBoundedText(sessionId, "sessionId", 128), Barrier.DEVICE);
    }

    private BarrierResult markBarrier(String sessionId, Barrier barrier) {
        return withSessionLock(sessionId, () -> markBarrierLocked(sessionId, barrier));
    }

    private BarrierResult markBarrierLocked(String sessionId, Barrier barrier) {
            AudioBroadcastSession current = getSession(sessionId);
            if (current == null) {
                return new BarrierResult(null, false);
            }
            if (current.getStatus() == AudioBroadcastCatchStatusEnum.Starting
                    && current.isRtpStarted()) {
                return new BarrierResult(current, false);
            }
            if (current.getStatus() == AudioBroadcastCatchStatusEnum.Ok) {
                if (current.isPublishReady() && current.isDeviceReady() && current.isRtpStarted()
                        && StrUtil.isNotBlank(current.getConnectedAt())
                        && !StrUtil.isNotBlank(current.getErrorCode()) && !StrUtil.isNotBlank(current.getErrorMsg())) {
                    AudioBroadcastSession active = copySession(current);
                    return persistSessionAndChannelFenced(current, active, ACTIVE_TTL)
                            ? new BarrierResult(active, false) : new BarrierResult(null, false);
                }
                return new BarrierResult(null, false);
            }
            if (!isBarrierEligible(current)) {
                return new BarrierResult(null, false);
            }
            AudioBroadcastSession merged = copySession(current);
            if (barrier == Barrier.PUBLISH) {
                merged.setPublishReady(true);
            } else {
                merged.setDeviceReady(true);
            }
            SessionPersistResult persisted = persistSessionAndChannelFencedDetailed(
                    current, merged, WAITING_TTL);
            AudioBroadcastSession authoritative = persisted.authoritative();
            if (!persisted.ownerValid() || authoritative == null
                    || isTerminal(authoritative)
                    || (barrier == Barrier.PUBLISH && !authoritative.isPublishReady())
                    || (barrier == Barrier.DEVICE && !authoritative.isDeviceReady())) {
                return new BarrierResult(null, false);
            }
            if (!StrUtil.isNotBlank(authoritative.getPublishAttemptId())) {
                return new BarrierResult(authoritative, false);
            }
            StartClaimResult startClaim = claimStartIfGrantedAndReady(
                    sessionId, authoritative.getPublishAttemptId());
            return new BarrierResult(startClaim.session(), startClaim.shouldStartRtp());
    }

    /**
     * final token grant 与 device barrier 共用的唯一 start claim。
     * 每次候选写入随机 startAttemptId；session CAS 响应不确定时只认本次 ID，
     * 因此观察到他人的 Starting 永远不会冒领 shouldStartRtp。
     */
    private StartClaimResult claimStartIfGrantedAndReady(String sessionId,
                                                          String publishAttemptId) {
        for (int retry = 0; retry < MAX_START_CLAIM_RETRIES; retry++) {
            AudioBroadcastSession latest = getSession(sessionId);
            if (latest == null || isTerminal(latest)
                    || !Objects.equals(publishAttemptId, latest.getPublishAttemptId())) {
                return new StartClaimResult(latest, false);
            }
            PublishTokenState tokenState = PublishTokenState.decode(
                    store.getString(tokenKey(sessionId)));
            if (tokenState == null || tokenState.status() != PublishTokenStatus.GRANTED
                    || !Objects.equals(publishAttemptId, tokenState.attemptId())) {
                return new StartClaimResult(latest, false);
            }
            if (latest.getStatus() == AudioBroadcastCatchStatusEnum.Starting
                    && latest.isRtpStarted() && StrUtil.isNotBlank(latest.getStartAttemptId())) {
                return new StartClaimResult(latest, false);
            }
            if (!isStartClaimEligible(latest)) {
                return new StartClaimResult(latest, false);
            }

            String startAttemptId = UUID.randomUUID().toString();
            AudioBroadcastSession starting = copySession(latest);
            starting.setStatus(AudioBroadcastCatchStatusEnum.Starting);
            starting.setRtpStarted(true);
            starting.setStartAttemptId(startAttemptId);
            if (hasBoundInviteResources(starting)) {
                starting.setResourceStage(AudioBroadcastSession.RESOURCE_STAGE_STARTING);
            }

            SessionPersistResult persisted = persistSessionAndChannelFencedDetailed(
                    latest, starting, STARTING_TTL);
            if (persisted.ownerValid() && persisted.exactReplacement()
                    && persisted.authoritative() != null
                    && Objects.equals(startAttemptId,
                    persisted.authoritative().getStartAttemptId())) {
                return new StartClaimResult(persisted.authoritative(), true);
            }
            if (persisted.sessionApplied()) {
                return new StartClaimResult(null, false);
            }

            AudioBroadcastSession observed = getSession(sessionId);
            if (observed == null || isTerminal(observed)
                    || !Objects.equals(publishAttemptId, observed.getPublishAttemptId())) {
                return new StartClaimResult(observed, false);
            }
            if (observed.getStatus() == AudioBroadcastCatchStatusEnum.Starting
                    && observed.isRtpStarted()) {
                return new StartClaimResult(observed,
                        Objects.equals(startAttemptId, observed.getStartAttemptId()));
            }
        }
        throw new IllegalStateException("audio start claim CAS retry exhausted");
    }

    private <T> T withSessionLock(String sessionId, Supplier<T> action) {
        Objects.requireNonNull(sessionId, "sessionId");
        Objects.requireNonNull(action, "action");
        Long tenantId = ContextUtil.getTenantId();
        if (tenantId == null || tenantId <= 0L) {
            throw new IllegalStateException("positive tenant context is required for audio broadcast barrier");
        }
        return withExplicitSessionLock(tenantId, sessionId, action);
    }

    private <T> T withExplicitSessionLock(long tenantId, String sessionId, Supplier<T> action) {
        CacheKey lockKey = VideoLockKeyBuilder.forAudioBroadcastSession(
                tenantId, requireText(sessionId, "sessionId"));
        AtomicReference<T> result = new AtomicReference<>();
        AtomicBoolean executed = new AtomicBoolean();
        boolean locked = distributedLock.tryLockAndRun(
                lockKey.getKey(), 3L, lockKey.getExpire().getSeconds(), TimeUnit.SECONDS, () -> {
                    result.set(action.get());
                    executed.set(true);
                });
        if (!locked || !executed.get()) {
            throw new IllegalStateException("audio broadcast barrier lock unavailable");
        }
        return result.get();
    }

    /** Audit/read paths never queue behind a live state mutation. */
    private <T> SessionScanResult<T> tryWithSessionScanLock(
            long tenantId, String sessionId, Supplier<T> action) {
        Objects.requireNonNull(action, "action");
        AtomicReference<T> result = new AtomicReference<>();
        AtomicBoolean executed = new AtomicBoolean();
        try {
            CacheKey lockKey = VideoLockKeyBuilder.forAudioBroadcastSession(
                    tenantId, requireBoundedText(sessionId, "sessionId", 128));
            boolean locked = distributedLock.tryLockAndRun(
                    lockKey.getKey(), 0L, lockKey.getExpire().getSeconds(),
                    TimeUnit.SECONDS, () -> {
                        result.set(action.get());
                        executed.set(true);
                    });
            if (!locked || !executed.get()) {
                return new SessionScanResult<>(SessionScanStatus.BUSY, null, null);
            }
            return new SessionScanResult<>(
                    SessionScanStatus.COMPLETED, result.get(), null);
        } catch (RuntimeException unavailable) {
            return new SessionScanResult<>(
                    SessionScanStatus.UNKNOWN, null, unavailable);
        }
    }

    private boolean isBarrierEligible(AudioBroadcastSession session) {
        if (session == null
                || !AudioBroadcastSession.STAGE_WAITING.equals(session.getLifecycleStage())
                || session.getWaitDeadlineEpochMillis() <= currentTimeMillis.getAsLong()) {
            return false;
        }
        AudioBroadcastCatchStatusEnum status = session.getStatus();
        return !StrUtil.isNotBlank(session.getErrorCode()) && !StrUtil.isNotBlank(session.getErrorMsg())
                && (status == AudioBroadcastCatchStatusEnum.Ready
                || status == AudioBroadcastCatchStatusEnum.WaiteInvite);
    }

    private static boolean isTerminal(AudioBroadcastSession session) {
        return session.getStatus() == AudioBroadcastCatchStatusEnum.Ended
                || session.getStatus() == AudioBroadcastCatchStatusEnum.Failed;
    }

    private static boolean isStartCompletionEligible(AudioBroadcastSession session) {
        if (session == null || isTerminal(session)
                || !session.isPublishReady() || !session.isDeviceReady()
                || !session.isRtpStarted() || !StrUtil.isNotBlank(session.getStartAttemptId())
                || StrUtil.isNotBlank(session.getErrorCode()) || StrUtil.isNotBlank(session.getErrorMsg())) {
            return false;
        }
        return session.getStatus() == AudioBroadcastCatchStatusEnum.Starting;
    }

    /** Post-claim ownership is fully durable; the short-lived publish token is pre-claim only. */
    private static boolean isDurableStartOwner(AudioBroadcastSession session) {
        return isStartCompletionEligible(session)
                && StrUtil.isNotBlank(session.getPublishAttemptId())
                && AudioBroadcastSession.STAGE_STARTING.equals(session.getLifecycleStage())
                && (!hasBoundInviteResources(session)
                || AudioBroadcastSession.RESOURCE_STAGE_STARTING.equals(session.getResourceStage()));
    }

    private boolean isStartClaimEligible(AudioBroadcastSession session) {
        return session != null && isBarrierEligible(session)
                && session.isPublishReady() && session.isDeviceReady()
                && !session.isRtpStarted() && !StrUtil.isNotBlank(session.getStartAttemptId())
                && !StrUtil.isNotBlank(session.getConnectedAt());
    }

    private boolean isGrantedPublishAttempt(AudioBroadcastSession session) {
        PublishTokenState tokenState = PublishTokenState.decode(
                store.getString(tokenKey(session.getSessionId())));
        return tokenState != null && tokenState.status() == PublishTokenStatus.GRANTED
                && Objects.equals(session.getPublishAttemptId(), tokenState.attemptId());
    }

        private static void requireErrorCode(String errorCode) {
        if (!StrUtil.isNotBlank(errorCode)) {
            throw new IllegalArgumentException("errorCode must not be blank");
        }
    }

    static AudioBroadcastSession copySession(AudioBroadcastSession source) {
        return AudioBroadcastSession.builder()
                .tenantId(source.getTenantId())
                .createdOrgId(source.getCreatedOrgId())
                .broadcastSn(source.getBroadcastSn())
                .waitDeadlineEpochMillis(source.getWaitDeadlineEpochMillis())
                .updatedAtEpochMillis(source.getUpdatedAtEpochMillis())
                .nextActionEpochMillis(source.getNextActionEpochMillis())
                .stateVersion(source.getStateVersion())
                .recoveryVersion(source.getRecoveryVersion())
                .lifecycleStage(source.getLifecycleStage())
                .broadcastPushAfterAck(source.isBroadcastPushAfterAck())
                .accessProtocol(source.getAccessProtocol())
                .talkUsePs(source.isTalkUsePs())
                .deviceIdentification(source.getDeviceIdentification())
                .channelIdentification(source.getChannelIdentification())
                .mediaIdentification(source.getMediaIdentification())
                .app(source.getApp())
                .stream(source.getStream())
                .isFromPlatform(source.isFromPlatform())
                .status(source.getStatus())
                .sipTransactionInfo(source.getSipTransactionInfo())
                .sessionId(source.getSessionId())
                .createdAt(source.getCreatedAt())
                .connectedAt(source.getConnectedAt())
                .playCallId(source.getPlayCallId())
                .inviteCallId(source.getInviteCallId())
                .remoteFromTag(source.getRemoteFromTag())
                .localToTag(source.getLocalToTag())
                .remoteContactUri(source.getRemoteContactUri())
                .remoteFromUri(source.getRemoteFromUri())
                .localToUri(source.getLocalToUri())
                .localContactUri(source.getLocalContactUri())
                .originalInviteCseq(source.getOriginalInviteCseq())
                .remoteDialogCseq(source.getRemoteDialogCseq())
                .localDialogCseq(source.getLocalDialogCseq())
                .localByeCseq(source.getLocalByeCseq())
                .localByeBranch(source.getLocalByeBranch())
                .localByePrepared(source.isLocalByePrepared())
                .localByeDispatched(source.isLocalByeDispatched())
                .remoteSipHost(source.getRemoteSipHost())
                .remoteSipPort(source.getRemoteSipPort())
                .remoteSipTransport(source.getRemoteSipTransport())
                .localSipId(source.getLocalSipId())
                .localSipHost(source.getLocalSipHost())
                .localRtpHost(source.getLocalRtpHost())
                .offerSdpSha256(source.getOfferSdpSha256())
                .localSipPort(source.getLocalSipPort())
                .localSipDomain(source.getLocalSipDomain())
                .localSipTransport(source.getLocalSipTransport())
                .ssrc(source.getSsrc())
                .peerSsrc(source.getPeerSsrc())
                .localRtpPort(source.getLocalRtpPort())
                .remoteRtpHost(source.getRemoteRtpHost())
                .remoteRtpPort(source.getRemoteRtpPort())
                .payloadType(source.getPayloadType())
                .tcp(source.isTcp())
                .tcpActive(source.isTcpActive())
                .onlyAudio(source.isOnlyAudio())
                .resourceStage(source.getResourceStage())
                .cleanupSenderAlreadyStopped(source.isCleanupSenderAlreadyStopped())
                .stopCompleted(source.isStopCompleted())
                .portReleasePrepared(source.isPortReleasePrepared())
                .ssrcReleasePrepared(source.isSsrcReleasePrepared())
                .publishAttemptId(source.getPublishAttemptId())
                .startAttemptId(source.getStartAttemptId())
                .publishReady(source.isPublishReady())
                .deviceReady(source.isDeviceReady())
                .rtpStarted(source.isRtpStarted())
                .errorCode(source.getErrorCode())
                .errorMsg(source.getErrorMsg())
                .build();
    }

    private boolean touchActiveSession(AudioBroadcastSession session) {
        return persistSessionAndChannelFenced(session, copySession(session), ACTIVE_TTL);
    }

    /** All RMW transitions CAS the API projection, then durably journal recovery and prove owners. */
    private boolean persistSessionAndChannelFenced(AudioBroadcastSession expected,
                                                   AudioBroadcastSession replacement,
                                                   Duration ttl) {
        SessionPersistResult result = persistSessionAndChannelFencedDetailed(
                expected, replacement, ttl);
        return result.ownerValid() && result.exactReplacement();
    }

    private SessionPersistResult persistSessionAndChannelFencedDetailed(
            AudioBroadcastSession expected,
            AudioBroadcastSession replacement,
            Duration ttl) {
        return persistSessionAndChannelFencedDetailed(expected, replacement, ttl, false,
                DialogTransition.NONE, false);
    }

    private SessionPersistResult persistSessionAndChannelFencedDetailed(
            AudioBroadcastSession expected,
            AudioBroadcastSession replacement,
            Duration ttl,
            boolean allowNewResourceBinding) {
        return persistSessionAndChannelFencedDetailed(expected, replacement, ttl,
                allowNewResourceBinding, DialogTransition.NONE, false);
    }

    private SessionPersistResult persistSessionAndChannelFencedDetailed(
            AudioBroadcastSession expected,
            AudioBroadcastSession replacement,
            Duration ttl,
            boolean allowNewResourceBinding,
            DialogTransition dialogTransition,
            boolean failOnSessionCasUncertainty) {
        Objects.requireNonNull(expected, "expected");
        Objects.requireNonNull(replacement, "replacement");
        Objects.requireNonNull(dialogTransition, "dialogTransition");
        String sessionId = Objects.requireNonNull(expected.getSessionId(), "expected.sessionId");
        inheritDurableIdentity(expected, replacement);
        long tenantId = requirePositive(expected.getTenantId(), "expected.tenantId");
        if (!sameBaseRecoveryTuple(expected, replacement)
                || !resourceIdentityTransitionAllowed(
                expected, replacement, allowNewResourceBinding, dialogTransition)
                || !allRequiredOwnersMatch(expected)) {
            return SessionPersistResult.stale();
        }
        AudioBroadcastSession recoveryBase = alignRecoveryToApi(tenantId, expected);
        if (recoveryBase == null) {
            return SessionPersistResult.stale();
        }
        prepareLifecycle(expected, replacement, ttl);
        replacement.setStateVersion(Math.addExact(expected.getStateVersion(), 1L));
        replacement.setRecoveryVersion(Math.addExact(
                recoveryBase.getRecoveryVersion(), 1L));
        Duration effectiveTtl = lifecycleTtl(replacement);
        if (effectiveTtl.isZero() || effectiveTtl.isNegative()) {
            return SessionPersistResult.stale();
        }
        boolean sessionApplied;
        boolean sessionCasUncertain = false;
        try {
            sessionApplied = store.compareAndSetSession(
                    sessionKey(tenantId, sessionId), expected, replacement, effectiveTtl);
        } catch (RuntimeException uncertainSessionCas) {
            if (Objects.equals(expected, replacement)) {
                throw uncertainSessionCas;
            }
            AudioBroadcastSession observed;
            try {
                observed = toSession(store.getObject(sessionKey(tenantId, sessionId)));
            } catch (RuntimeException readFailure) {
                uncertainSessionCas.addSuppressed(readFailure);
                throw uncertainSessionCas;
            }
            if (!Objects.equals(replacement, observed)) {
                throw uncertainSessionCas;
            }
            sessionCasUncertain = failOnSessionCasUncertainty;
            sessionApplied = true;
        }
        if (!sessionApplied) {
            return SessionPersistResult.stale();
        }

        RecoverySyncResult recoverySync = syncRecoveryAfterSessionCas(
                tenantId, recoveryBase, replacement);
        if (recoverySync == null) {
            log.warn("audio broadcast recovery journal could not be proven after session CAS; tenantId={}, sessionId={}",
                    tenantId, sessionId);
            return SessionPersistResult.appliedUnproven();
        }
        AudioBroadcastSession authoritative = recoverySync.snapshot();

        Duration authoritativeTtl = lifecycleTtl(authoritative);
        boolean ownersRenewed = renewOwner(channelKey(authoritative), sessionId, authoritativeTtl)
                && renewOwner(deviceKey(tenantId, authoritative.getDeviceIdentification()),
                sessionId, authoritativeTtl)
                && renewOwner(playKey(tenantId, authoritative.getPlayCallId()),
                sessionId, authoritativeTtl);
        if (requiresNotifyIndex(authoritative)) {
            ownersRenewed = ownersRenewed && renewOwner(notifyKey(tenantId,
                    authoritative.getDeviceIdentification(), authoritative.getBroadcastSn()),
                    sessionId, authoritativeTtl);
        } else if (requiresNotifyIndex(expected)) {
            ownersRenewed = ownersRenewed && revokeOwnerOrConfirmAbsent(notifyKey(tenantId,
                    expected.getDeviceIdentification(), expected.getBroadcastSn()), sessionId);
        }
        if (hasBoundInviteResources(authoritative)) {
            ownersRenewed = ownersRenewed
                    && renewOwner(callKey(tenantId, authoritative.getInviteCallId()),
                    sessionId, authoritativeTtl)
                    && renewOwner(senderKey(tenantId,
                    authoritative.getMediaIdentification(), authoritative.getSsrc()),
                    sessionId, authoritativeTtl);
        }
        if (ownersRenewed) {
            return SessionPersistResult.applied(authoritative,
                    !sessionCasUncertain
                            && (!failOnSessionCasUncertainty || !recoverySync.writeUncertain())
                            && Objects.equals(replacement, authoritative));
        }
        cleanupAppliedSessionWhenOwnerLost(tenantId, authoritative);
        return new SessionPersistResult(true, false, authoritative, false);
    }

    private void compensateFailedCreation(long tenantId,
                                          AudioBroadcastSession creating,
                                          AudioBroadcastSession waiting,
                                          String token,
                                          RuntimeException creationFailure) {
        String sessionId = waiting.getSessionId();
        compensate(() -> store.compareAndDelete(tokenKey(tenantId, sessionId), token), creationFailure);
        compensate(() -> store.compareAndDeleteSession(
                sessionKey(tenantId, sessionId), waiting), creationFailure);
        compensate(() -> store.compareAndDelete(playKey(tenantId,
                waiting.getPlayCallId()), sessionId), creationFailure);
        compensate(() -> store.compareAndDelete(notifyKey(tenantId,
                waiting.getDeviceIdentification(), waiting.getBroadcastSn()),
                sessionId), creationFailure);
        compensate(() -> store.compareAndDelete(channelKey(waiting), sessionId), creationFailure);
        compensate(() -> store.compareAndDelete(deviceKey(tenantId,
                waiting.getDeviceIdentification()), sessionId), creationFailure);
        compensate(() -> {
            if (!store.completeRecovery(recoveryKey(tenantId), dueKey(tenantId),
                    sessionId, creating)) {
                store.completeRecovery(recoveryKey(tenantId), dueKey(tenantId),
                        sessionId, waiting);
            }
        }, creationFailure);
    }

    private AudioBroadcastSession normalizeCreationCandidate(AudioBroadcastSession candidate,
                                                              long tenantId,
                                                              long now) {
        AudioBroadcastSession normalized = copySession(
                Objects.requireNonNull(candidate, "session"));
        if (normalized.getTenantId() == null) {
            normalized.setTenantId(tenantId);
        }
        if (!Objects.equals(tenantId, normalized.getTenantId())) {
            throw new IllegalArgumentException("session.tenantId must match tenant context");
        }
        requirePositive(normalized.getBroadcastSn(), "session.broadcastSn");
        requireBoundedText(normalized.getSessionId(), "session.sessionId", 128);
        requireBoundedText(normalized.getDeviceIdentification(),
                "session.deviceIdentification", 128);
        requireBoundedText(normalized.getChannelIdentification(),
                "session.channelIdentification", 128);
        requireBoundedText(normalized.getMediaIdentification(),
                "session.mediaIdentification", 256);
        requireBoundedText(normalized.getApp(), "session.app", 32);
        requireBoundedText(normalized.getStream(), "session.stream", 256);
        requireBoundedText(normalized.getPlayCallId(), "session.playCallId", 256);
        if (!"talk".equals(normalized.getApp())) {
            throw new IllegalArgumentException("session.app must be talk");
        }
        if (normalized.getStatus() == null) {
            normalized.setStatus(AudioBroadcastCatchStatusEnum.Ready);
        }
        if (normalized.getStatus() != AudioBroadcastCatchStatusEnum.Ready
                && normalized.getStatus() != AudioBroadcastCatchStatusEnum.WaiteInvite) {
            throw new IllegalArgumentException("new audio session status must be Ready/WaiteInvite");
        }
        if (normalized.isPublishReady() || normalized.isDeviceReady()
                || normalized.isRtpStarted() || StrUtil.isNotBlank(normalized.getPublishAttemptId())
                || StrUtil.isNotBlank(normalized.getStartAttemptId()) || StrUtil.isNotBlank(normalized.getConnectedAt())
                || StrUtil.isNotBlank(normalized.getErrorCode()) || StrUtil.isNotBlank(normalized.getErrorMsg())
                || normalized.isCleanupSenderAlreadyStopped()
                || normalized.getSipTransactionInfo() != null
                || hasAnyInviteResource(normalized)) {
            throw new IllegalArgumentException("new audio session contains lifecycle state");
        }
        long expectedWaitDeadline = Math.addExact(now, BUSINESS_WAIT_TIMEOUT.toMillis());
        if (normalized.getWaitDeadlineEpochMillis() > 0L
                && (normalized.getWaitDeadlineEpochMillis() <= now
                || normalized.getWaitDeadlineEpochMillis() > expectedWaitDeadline)) {
            throw new IllegalArgumentException(
                    "session.waitDeadlineEpochMillis must represent the 10-second wait window");
        }
        normalized.setWaitDeadlineEpochMillis(
                normalized.getWaitDeadlineEpochMillis() > 0L
                        ? normalized.getWaitDeadlineEpochMillis() : expectedWaitDeadline);
        normalized.setUpdatedAtEpochMillis(now);
        normalized.setNextActionEpochMillis(normalized.getWaitDeadlineEpochMillis());
        normalized.setStateVersion(1L);
        normalized.setRecoveryVersion(1L);
        normalized.setLifecycleStage(AudioBroadcastSession.STAGE_CREATING);
        return normalized;
    }

    private void prepareLifecycle(AudioBroadcastSession expected,
                                  AudioBroadcastSession session,
                                  Duration requestedTtl) {
        long now = currentTimeMillis.getAsLong();
        if (isTerminal(session)) {
            session.setLifecycleStage(AudioBroadcastSession.STAGE_TERMINAL);
        } else if (session.getStatus() == AudioBroadcastCatchStatusEnum.Ok) {
            session.setLifecycleStage(AudioBroadcastSession.STAGE_ACTIVE);
        } else if (session.getStatus() == AudioBroadcastCatchStatusEnum.Starting) {
            session.setLifecycleStage(AudioBroadcastSession.STAGE_STARTING);
        } else {
            session.setLifecycleStage(AudioBroadcastSession.STAGE_WAITING);
        }
        if (!AudioBroadcastSession.STAGE_TERMINAL.equals(session.getLifecycleStage())) {
            session.setCleanupSenderAlreadyStopped(false);
        }
        session.setUpdatedAtEpochMillis(now);
        if (AudioBroadcastSession.STAGE_WAITING.equals(session.getLifecycleStage())) {
            session.setNextActionEpochMillis(session.getWaitDeadlineEpochMillis());
        } else if (AudioBroadcastSession.STAGE_TERMINAL.equals(session.getLifecycleStage())) {
            long terminalDue = AudioBroadcastSession.STAGE_TERMINAL.equals(
                    expected.getLifecycleStage()) && expected.getNextActionEpochMillis() > 0L
                    ? expected.getNextActionEpochMillis()
                    : Math.addExact(now, TERMINAL_TTL.toMillis());
            session.setNextActionEpochMillis(terminalDue);
        } else {
            session.setNextActionEpochMillis(
                    Math.addExact(now, lifecycleTtl(session).toMillis()));
        }
    }

    private Duration lifecycleTtl(AudioBroadcastSession session) {
        return switch (session.getLifecycleStage()) {
            case AudioBroadcastSession.STAGE_CREATING -> WAITING_TTL;
            case AudioBroadcastSession.STAGE_WAITING -> {
                yield WAITING_TTL;
            }
            case AudioBroadcastSession.STAGE_STARTING -> STARTING_TTL;
            case AudioBroadcastSession.STAGE_ACTIVE -> ACTIVE_TTL;
            case AudioBroadcastSession.STAGE_TERMINAL -> {
                long remaining = session.getNextActionEpochMillis()
                        - currentTimeMillis.getAsLong();
                yield remaining <= 0L ? Duration.ZERO : Duration.ofMillis(remaining);
            }
            default -> throw new IllegalStateException("audio lifecycle stage is invalid");
        };
    }

    private long nextActionEpochMillis(AudioBroadcastSession session) {
        if (session.getNextActionEpochMillis() <= 0L) {
            throw new IllegalStateException("audio next action is invalid");
        }
        return session.getNextActionEpochMillis();
    }

    private AudioBroadcastSession alignRecoveryToApi(long tenantId,
                                                     AudioBroadcastSession api) {
        AudioBroadcastSession recovery = store.getRecovery(
                recoveryKey(tenantId), api.getSessionId());
        if (recovery == null || !recoveryTransitionCompatible(recovery, api)) {
            return null;
        }
        validateRecoverySnapshot(recovery, tenantId, api.getSessionId());
        if (recovery.getStateVersion() == api.getStateVersion()
                && recovery.getRecoveryVersion() >= api.getRecoveryVersion()
                && sameBusinessState(api, recovery)) {
            return recovery;
        }
        if (api.getStateVersion() != Math.addExact(recovery.getStateVersion(), 1L)
                || api.getRecoveryVersion()
                != Math.addExact(recovery.getRecoveryVersion(), 1L)) {
            return null;
        }
        boolean caughtUp = confirmAfterUncertain(
                () -> store.compareAndSetRecovery(recoveryKey(tenantId), dueKey(tenantId),
                        api.getSessionId(), recovery, api,
                        api.getNextActionEpochMillis()),
                () -> sameSnapshotAndDue(tenantId, api,
                        api.getNextActionEpochMillis()));
        return caughtUp ? api : null;
    }

    private RecoverySyncResult syncRecoveryAfterSessionCas(
            long tenantId,
            AudioBroadcastSession recoveryBase,
            AudioBroadcastSession replacement) {
        RuntimeException initialFailure = null;
        boolean writeUncertain = false;
        try {
            store.compareAndSetRecovery(recoveryKey(tenantId), dueKey(tenantId),
                    replacement.getSessionId(), recoveryBase, replacement,
                    nextActionEpochMillis(replacement));
        } catch (RuntimeException uncertain) {
            initialFailure = uncertain;
            writeUncertain = true;
        }

        for (int retry = 0; retry < 8; retry++) {
            AudioBroadcastSession api = toSession(store.getObject(
                    sessionKey(tenantId, replacement.getSessionId())));
            if (api == null || !sameRecoveryTuple(replacement, api)
                    || api.getStateVersion() < replacement.getStateVersion()) {
                if (initialFailure != null) throw initialFailure;
                return null;
            }
            AudioBroadcastSession recovery = store.getRecovery(
                    recoveryKey(tenantId), api.getSessionId());
            if (recovery != null) {
                validateRecoverySnapshot(recovery, tenantId, api.getSessionId());
            }
            if (Objects.equals(api, recovery)) {
                Long due = store.getDueScore(dueKey(tenantId), api.getSessionId());
                if (!Objects.equals(api.getNextActionEpochMillis(), due)
                        && !store.scheduleDue(dueKey(tenantId), api.getSessionId(),
                        api.getNextActionEpochMillis())) {
                    if (initialFailure != null) throw initialFailure;
                    return null;
                }
                AudioBroadcastSession confirmedApi = toSession(store.getObject(
                        sessionKey(tenantId, api.getSessionId())));
                if (Objects.equals(api, confirmedApi)) {
                    return new RecoverySyncResult(api, writeUncertain);
                }
                continue;
            }
            if (recovery == null || !recoveryTransitionCompatible(recovery, api)) {
                if (initialFailure != null) throw initialFailure;
                return null;
            }
            if (recovery.getStateVersion() == api.getStateVersion()
                    && recovery.getRecoveryVersion() >= api.getRecoveryVersion()
                    && sameBusinessState(api, recovery)) {
                Long due = store.getDueScore(dueKey(tenantId), api.getSessionId());
                if (!Objects.equals(recovery.getNextActionEpochMillis(), due)
                        && !store.scheduleDue(dueKey(tenantId), api.getSessionId(),
                        recovery.getNextActionEpochMillis())) {
                    if (initialFailure != null) throw initialFailure;
                    return null;
                }
                return new RecoverySyncResult(recovery, writeUncertain);
            }
            if (api.getStateVersion()
                    != Math.addExact(recovery.getStateVersion(), 1L)
                    || api.getRecoveryVersion()
                    != Math.addExact(recovery.getRecoveryVersion(), 1L)) {
                if (initialFailure != null) throw initialFailure;
                return null;
            }
            try {
                store.compareAndSetRecovery(recoveryKey(tenantId), dueKey(tenantId),
                        api.getSessionId(), recovery, api,
                        api.getNextActionEpochMillis());
            } catch (RuntimeException catchUpFailure) {
                writeUncertain = true;
                if (initialFailure != null) {
                    initialFailure.addSuppressed(catchUpFailure);
                    throw initialFailure;
                }
                initialFailure = catchUpFailure;
            }
        }
        if (initialFailure != null) throw initialFailure;
        return null;
    }

    private boolean recoveryTransitionCompatible(AudioBroadcastSession recovery,
                                                 AudioBroadcastSession api) {
        if (!sameBaseRecoveryTuple(recovery, api)) return false;
        if (sameResourceIdentity(recovery, api)) return true;
        if (sameFixedResourceIdentity(recovery, api)
                && validDialogCheckpointState(recovery)
                && validDialogCheckpointState(api)) return true;
        return !hasAnyInviteResource(recovery)
                && hasBoundInviteResources(api)
                && allPersistentOwnersMatch(api);
    }

    private static boolean sameBusinessState(AudioBroadcastSession left,
                                             AudioBroadcastSession right) {
        if (left == null || right == null) return false;
        AudioBroadcastSession normalizedLeft = copySession(left);
        AudioBroadcastSession normalizedRight = copySession(right);
        normalizedLeft.setUpdatedAtEpochMillis(0L);
        normalizedRight.setUpdatedAtEpochMillis(0L);
        normalizedLeft.setNextActionEpochMillis(0L);
        normalizedRight.setNextActionEpochMillis(0L);
        normalizedLeft.setRecoveryVersion(0L);
        normalizedRight.setRecoveryVersion(0L);
        return Objects.equals(normalizedLeft, normalizedRight);
    }

    private boolean sameSnapshotAndDue(long tenantId,
                                       AudioBroadcastSession expected,
                                       long expectedDueAt) {
        AudioBroadcastSession observed = store.getRecovery(
                recoveryKey(tenantId), expected.getSessionId());
        Long score = store.getDueScore(dueKey(tenantId), expected.getSessionId());
        return Objects.equals(expected, observed) && Objects.equals(expectedDueAt, score);
    }

    private boolean allRequiredOwnersMatch(AudioBroadcastSession session) {
        long tenantId = requirePositive(session.getTenantId(), "session.tenantId");
        String sessionId = session.getSessionId();
        return ownerMatches(channelKey(session), sessionId)
                && ownerMatches(deviceKey(tenantId, session.getDeviceIdentification()), sessionId)
                && ownerMatches(playKey(tenantId, session.getPlayCallId()), sessionId)
                && (!requiresNotifyIndex(session)
                || ownerMatches(notifyKey(tenantId, session.getDeviceIdentification(),
                session.getBroadcastSn()), sessionId))
                && (!hasBoundInviteResources(session)
                || (ownerMatches(callKey(tenantId, session.getInviteCallId()), sessionId)
                && ownerMatches(senderKey(tenantId, session.getMediaIdentification(),
                session.getSsrc()), sessionId)))
                && allPersistentOwnersMatch(session);
    }

    private boolean allPersistentOwnersMatch(AudioBroadcastSession session) {
        long tenantId = requirePositive(session.getTenantId(), "session.tenantId");
        String recoveryKey = recoveryKey(tenantId);
        String sessionId = requireText(session.getSessionId(), "session.sessionId");
        if (!Objects.equals(sessionId, store.getPersistentOwner(recoveryKey,
                persistentDeviceField(session.getDeviceIdentification())))
                || !Objects.equals(sessionId, store.getPersistentOwner(recoveryKey,
                persistentChannelField(session.getDeviceIdentification(),
                        session.getChannelIdentification())))
                || !Objects.equals(sessionId, store.getPersistentOwner(recoveryKey,
                persistentPlayField(session.getPlayCallId())))
                || !Objects.equals(sessionId, store.getPersistentOwner(recoveryKey,
                persistentNotifyField(session.getDeviceIdentification(),
                        session.getBroadcastSn())))) {
            return false;
        }
        return !hasBoundInviteResources(session)
                || (Objects.equals(sessionId, store.getPersistentOwner(recoveryKey,
                persistentCallField(session.getInviteCallId())))
                && Objects.equals(sessionId, store.getPersistentOwner(recoveryKey,
                persistentSenderField(session.getMediaIdentification(), session.getSsrc()))));
    }

    private CleanupRead readPersistentCleanup(long tenantId,
                                              String sessionId,
                                              String inviteCallId) {
        String recoveryKey = recoveryKey(tenantId);
        String persistentCallOwner = store.getPersistentOwner(
                recoveryKey, persistentCallField(inviteCallId));
        if (persistentCallOwner == null) {
            return CleanupRead.absent();
        }
        if (!Objects.equals(sessionId, persistentCallOwner)) {
            return CleanupRead.conflict();
        }
        AudioBroadcastSession snapshot = store.getRecovery(recoveryKey, sessionId);
        if (snapshot == null) {
            return CleanupRead.unavailable();
        }
        validateRecoverySnapshot(snapshot, tenantId, sessionId);
        if (!Objects.equals(inviteCallId, snapshot.getInviteCallId())
                || !hasBoundInviteResources(snapshot)) {
            return CleanupRead.conflict();
        }
        if (!validCleanupCheckpointOrder(snapshot)
                || !allPersistentOwnersMatch(snapshot)) {
            return CleanupRead.conflict();
        }
        Long due = store.getDueScore(dueKey(tenantId), sessionId);
        if (!Objects.equals(snapshot.getNextActionEpochMillis(), due)) {
            return CleanupRead.unavailable();
        }
        return CleanupRead.found(snapshot);
    }

    private void bestEffortProjectCleanup(AudioBroadcastSession expected,
                                          AudioBroadcastSession replacement) {
        Duration ttl = lifecycleTtl(replacement);
        if (ttl.isZero() || ttl.isNegative()) return;
        long tenantId = requirePositive(replacement.getTenantId(), "replacement.tenantId");
        String key = sessionKey(tenantId, replacement.getSessionId());
        try {
            AudioBroadcastSession projected = toSession(store.getObject(key));
            if (Objects.equals(replacement, projected) || projected == null
                    || !Objects.equals(expected, projected)) {
                return;
            }
            store.compareAndSetSession(key, expected, replacement, ttl);
        } catch (RuntimeException unavailable) {
            log.warn("audio cleanup projection synchronization unavailable; errorType={}",
                    unavailable.getClass().getName());
        }
    }

    private static boolean validCleanupCheckpointOrder(AudioBroadcastSession session) {
        return (!session.isPortReleasePrepared() || session.isStopCompleted())
                && (!session.isSsrcReleasePrepared() || session.isPortReleasePrepared());
    }

    private static boolean cleanupCheckpointApplied(
            AudioBroadcastSession session,
            ResourceCleanupCheckpoint checkpoint) {
        return switch (checkpoint) {
            case STOP_COMPLETED -> session.isStopCompleted();
            case PORT_RELEASE_PREPARED -> session.isPortReleasePrepared();
            case SSRC_RELEASE_PREPARED -> session.isSsrcReleasePrepared();
            case RELEASED -> resourceCleanupComplete(session);
        };
    }

    private static boolean cleanupCheckpointPrerequisitesMet(
            AudioBroadcastSession session,
            ResourceCleanupCheckpoint checkpoint) {
        return switch (checkpoint) {
            case STOP_COMPLETED -> true;
            case PORT_RELEASE_PREPARED -> session.isStopCompleted();
            case SSRC_RELEASE_PREPARED -> session.isStopCompleted()
                    && session.isPortReleasePrepared();
            case RELEASED -> session.isStopCompleted()
                    && session.isPortReleasePrepared()
                    && session.isSsrcReleasePrepared();
        };
    }

    private static void applyCleanupCheckpoint(
            AudioBroadcastSession session,
            ResourceCleanupCheckpoint checkpoint) {
        switch (checkpoint) {
            case STOP_COMPLETED -> session.setStopCompleted(true);
            case PORT_RELEASE_PREPARED -> session.setPortReleasePrepared(true);
            case SSRC_RELEASE_PREPARED -> session.setSsrcReleasePrepared(true);
            case RELEASED -> session.setResourceStage(
                    AudioBroadcastSession.RESOURCE_STAGE_RELEASED);
        }
    }

    private boolean ownerMatches(String key, String sessionId) {
        return Objects.equals(sessionId, store.getString(key));
    }

    private boolean renewOwner(String key, String sessionId, Duration ttl) {
        try {
            if (store.compareAndExpire(key, sessionId, ttl)) {
                return true;
            }
        } catch (RuntimeException uncertain) {
            log.warn("audio owner TTL renewal response unavailable; errorType={}",
                    uncertain.getClass().getName());
        }
        final String observed;
        try {
            observed = store.getString(key);
        } catch (RuntimeException unavailable) {
            log.warn("audio owner read unavailable after TTL renewal; errorType={}",
                    unavailable.getClass().getName());
            return false;
        }
        if (!Objects.equals(sessionId, observed)) {
            return false;
        }
        try {
            return store.compareAndExpire(key, sessionId, ttl);
        } catch (RuntimeException retryFailure) {
            log.warn("audio owner TTL renewal retry failed; errorType={}",
                    retryFailure.getClass().getName());
            return false;
        }
    }

    private boolean revokeOwnerOrConfirmAbsent(String key, String sessionId) {
        try {
            if (store.compareAndDelete(key, sessionId)) {
                return true;
            }
            String observed = store.getString(key);
            if (!Objects.equals(sessionId, observed)) {
                return true;
            }
            return store.compareAndDelete(key, sessionId);
        } catch (RuntimeException unavailable) {
            log.warn("audio owner revoke could not be proven; errorType={}",
                    unavailable.getClass().getName());
            return false;
        }
    }

    private void cleanupAppliedSessionWhenOwnerLost(long tenantId,
                                                    AudioBroadcastSession replacement) {
        try {
            if (!allRequiredOwnersMatch(replacement)) {
                store.compareAndDeleteSession(sessionKey(tenantId,
                        replacement.getSessionId()), replacement);
            }
        } catch (RuntimeException ownerUnknown) {
            log.warn("audio owner unknown after applied session CAS; preserving journal; errorType={}",
                    ownerUnknown.getClass().getName());
        }
    }

    private void cleanupVolatileOwners(long tenantId, AudioBroadcastSession session) {
        String sessionId = session.getSessionId();
        tryCleanup(() -> store.compareAndDeleteSession(
                sessionKey(tenantId, sessionId), session));
        tryCleanup(() -> store.compareAndDelete(channelKey(session), sessionId));
        tryCleanup(() -> store.compareAndDelete(
                deviceKey(tenantId, session.getDeviceIdentification()), sessionId));
        tryCleanup(() -> store.compareAndDelete(
                playKey(tenantId, session.getPlayCallId()), sessionId));
        tryCleanup(() -> store.compareAndDelete(notifyKey(tenantId,
                session.getDeviceIdentification(), session.getBroadcastSn()), sessionId));
        if (hasBoundInviteResources(session)) {
            tryCleanup(() -> store.compareAndDelete(
                    callKey(tenantId, session.getInviteCallId()), sessionId));
            tryCleanup(() -> store.compareAndDelete(senderKey(tenantId,
                    session.getMediaIdentification(), session.getSsrc()), sessionId));
        }
        tryCleanup(() -> store.delete(tokenKey(tenantId, sessionId)));
    }

    private void tryCleanup(Runnable cleanup) {
        try {
            cleanup.run();
        } catch (RuntimeException failure) {
            log.warn("audio recovery volatile cleanup failed; errorType={}",
                    failure.getClass().getName());
        }
    }

    private static boolean requiresNotifyIndex(AudioBroadcastSession session) {
        return session != null
                && AudioBroadcastSession.STAGE_WAITING.equals(session.getLifecycleStage())
                && !session.isDeviceReady() && !isTerminal(session)
                && session.getBroadcastSn() != null && session.getBroadcastSn() > 0L;
    }

    private static boolean hasAnyInviteResource(AudioBroadcastSession session) {
        return session != null && (StrUtil.isNotBlank(session.getInviteCallId())
                || StrUtil.isNotBlank(session.getRemoteFromTag()) || StrUtil.isNotBlank(session.getLocalToTag())
                || StrUtil.isNotBlank(session.getRemoteContactUri()) || StrUtil.isNotBlank(session.getRemoteFromUri())
                || StrUtil.isNotBlank(session.getLocalToUri()) || StrUtil.isNotBlank(session.getLocalContactUri())
                || session.getOriginalInviteCseq() != 0L
                || session.getRemoteDialogCseq() != 0L
                || session.getLocalDialogCseq() != 0L
                || session.getLocalByeCseq() != 0L
                || StrUtil.isNotBlank(session.getLocalByeBranch())
                || session.isLocalByePrepared() || session.isLocalByeDispatched()
                || StrUtil.isNotBlank(session.getRemoteSipHost()) || session.getRemoteSipPort() != 0
                || StrUtil.isNotBlank(session.getRemoteSipTransport())
                || StrUtil.isNotBlank(session.getLocalSipId()) || StrUtil.isNotBlank(session.getLocalSipHost())
                || StrUtil.isNotBlank(session.getLocalRtpHost()) || StrUtil.isNotBlank(session.getOfferSdpSha256())
                || session.getLocalSipPort() != 0 || StrUtil.isNotBlank(session.getLocalSipDomain())
                || StrUtil.isNotBlank(session.getLocalSipTransport()) || StrUtil.isNotBlank(session.getSsrc())
                || StrUtil.isNotBlank(session.getPeerSsrc()) || session.getLocalRtpPort() != 0
                || StrUtil.isNotBlank(session.getRemoteRtpHost()) || session.getRemoteRtpPort() != 0
                || session.getPayloadType() != 0 || session.isTcp() || session.isTcpActive()
                || session.isOnlyAudio() || StrUtil.isNotBlank(session.getResourceStage())
                || session.isStopCompleted() || session.isPortReleasePrepared()
                || session.isSsrcReleasePrepared());
    }

    private static boolean hasBoundInviteResources(AudioBroadcastSession session) {
        return session != null
                && StrUtil.isNotBlank(session.getInviteCallId())
                && StrUtil.isNotBlank(session.getRemoteFromTag())
                && StrUtil.isNotBlank(session.getLocalToTag())
                && StrUtil.isNotBlank(session.getRemoteContactUri())
                && StrUtil.isNotBlank(session.getRemoteFromUri())
                && StrUtil.isNotBlank(session.getLocalToUri())
                && StrUtil.isNotBlank(session.getLocalContactUri())
                && session.getOriginalInviteCseq() > 0L
                && session.getRemoteDialogCseq() > 0L
                && session.getLocalDialogCseq() > 0L
                && StrUtil.isNotBlank(session.getRemoteSipHost())
                && session.getRemoteSipPort() > 0
                && StrUtil.isNotBlank(session.getRemoteSipTransport())
                && StrUtil.isNotBlank(session.getLocalSipId())
                && StrUtil.isNotBlank(session.getLocalSipHost())
                && StrUtil.isNotBlank(session.getLocalRtpHost())
                && isSha256Hex(session.getOfferSdpSha256())
                && session.getLocalSipPort() > 0
                && StrUtil.isNotBlank(session.getLocalSipDomain())
                && StrUtil.isNotBlank(session.getLocalSipTransport())
                && StrUtil.isNotBlank(session.getSsrc())
                && session.getLocalRtpPort() > 0
                && StrUtil.isNotBlank(session.getRemoteRtpHost())
                && session.getRemoteRtpPort() > 0
                && session.getPayloadType() > 0
                && session.isOnlyAudio()
                && StrUtil.isNotBlank(session.getResourceStage());
    }

    private static boolean resourceCleanupComplete(AudioBroadcastSession session) {
        return hasBoundInviteResources(session)
                && AudioBroadcastSession.RESOURCE_STAGE_RELEASED.equals(
                session.getResourceStage())
                && session.isStopCompleted()
                && session.isPortReleasePrepared()
                && session.isSsrcReleasePrepared();
    }

    private static boolean sameRecoveryTuple(AudioBroadcastSession left,
                                             AudioBroadcastSession right) {
        return sameBaseRecoveryTuple(left, right) && sameResourceIdentity(left, right);
    }

    private static boolean sameBaseRecoveryTuple(AudioBroadcastSession left,
                                                 AudioBroadcastSession right) {
        return left != null && right != null
                && Objects.equals(left.getSessionId(), right.getSessionId())
                && Objects.equals(left.getTenantId(), right.getTenantId())
                && Objects.equals(left.getBroadcastSn(), right.getBroadcastSn())
                && left.getWaitDeadlineEpochMillis() == right.getWaitDeadlineEpochMillis()
                && Objects.equals(left.getDeviceIdentification(), right.getDeviceIdentification())
                && Objects.equals(left.getChannelIdentification(), right.getChannelIdentification())
                && Objects.equals(left.getMediaIdentification(), right.getMediaIdentification())
                && Objects.equals(left.getApp(), right.getApp())
                && Objects.equals(left.getStream(), right.getStream())
                && left.isFromPlatform() == right.isFromPlatform()
                && Objects.equals(left.getCreatedAt(), right.getCreatedAt())
                && Objects.equals(left.getPlayCallId(), right.getPlayCallId())
                && left.isBroadcastPushAfterAck() == right.isBroadcastPushAfterAck()
                && left.isTalkUsePs() == right.isTalkUsePs();
    }

    private static boolean resourceIdentityTransitionAllowed(
            AudioBroadcastSession expected, AudioBroadcastSession replacement,
            boolean allowNewResourceBinding, DialogTransition dialogTransition) {
        if (sameResourceIdentity(expected, replacement)) return true;
        if (allowNewResourceBinding && dialogTransition == DialogTransition.NONE
                && !hasAnyInviteResource(expected) && hasBoundInviteResources(replacement)) {
            return true;
        }
        if (!sameFixedResourceIdentity(expected, replacement)) return false;
        return switch (dialogTransition) {
            case NONE -> false;
            case REMOTE_BYE -> replacement.getRemoteDialogCseq()
                    == expected.getRemoteDialogCseq() + 1L
                    && replacement.getLocalDialogCseq() == expected.getLocalDialogCseq()
                    && sameLocalByeCheckpoint(expected, replacement);
            case PREPARE_LOCAL_BYE -> replacement.getRemoteDialogCseq()
                    == expected.getRemoteDialogCseq()
                    && !expected.isLocalByePrepared() && expected.getLocalByeCseq() == 0L
                    && !StrUtil.isNotBlank(expected.getLocalByeBranch())
                    && !expected.isLocalByeDispatched()
                    && replacement.isLocalByePrepared()
                    && !replacement.isLocalByeDispatched()
                    && replacement.getLocalDialogCseq() == expected.getLocalDialogCseq() + 1L
                    && replacement.getLocalByeCseq() == replacement.getLocalDialogCseq()
                    && StrUtil.isNotBlank(replacement.getLocalByeBranch());
            case DISPATCH_LOCAL_BYE -> expected.isLocalByePrepared()
                    && replacement.isLocalByePrepared()
                    && !expected.isLocalByeDispatched() && replacement.isLocalByeDispatched()
                    && expected.getRemoteDialogCseq() == replacement.getRemoteDialogCseq()
                    && expected.getLocalDialogCseq() == replacement.getLocalDialogCseq()
                    && expected.getLocalByeCseq() == replacement.getLocalByeCseq()
                    && Objects.equals(expected.getLocalByeBranch(), replacement.getLocalByeBranch());
        };
    }

    private static boolean sameResourceIdentity(AudioBroadcastSession left,
                                                AudioBroadcastSession right) {
        if (left == null || right == null) return false;
        boolean leftBound = hasBoundInviteResources(left);
        boolean rightBound = hasBoundInviteResources(right);
        if (!leftBound || !rightBound) {
            return !hasAnyInviteResource(left) && !hasAnyInviteResource(right);
        }
        return sameFixedResourceIdentity(left, right)
                && left.getRemoteDialogCseq() == right.getRemoteDialogCseq()
                && left.getLocalDialogCseq() == right.getLocalDialogCseq()
                && sameLocalByeCheckpoint(left, right);
    }

    private static boolean sameFixedResourceIdentity(AudioBroadcastSession left,
                                                     AudioBroadcastSession right) {
        if (left == null || right == null || !hasBoundInviteResources(left)
                || !hasBoundInviteResources(right)) return false;
        return Objects.equals(left.getInviteCallId(), right.getInviteCallId())
                && Objects.equals(left.getRemoteFromTag(), right.getRemoteFromTag())
                && Objects.equals(left.getLocalToTag(), right.getLocalToTag())
                && Objects.equals(left.getRemoteContactUri(), right.getRemoteContactUri())
                && Objects.equals(left.getRemoteFromUri(), right.getRemoteFromUri())
                && Objects.equals(left.getLocalToUri(), right.getLocalToUri())
                && Objects.equals(left.getLocalContactUri(), right.getLocalContactUri())
                && left.getOriginalInviteCseq() == right.getOriginalInviteCseq()
                && Objects.equals(left.getRemoteSipHost(), right.getRemoteSipHost())
                && left.getRemoteSipPort() == right.getRemoteSipPort()
                && Objects.equals(left.getRemoteSipTransport(), right.getRemoteSipTransport())
                && Objects.equals(left.getLocalSipId(), right.getLocalSipId())
                && Objects.equals(left.getLocalSipHost(), right.getLocalSipHost())
                && Objects.equals(left.getLocalRtpHost(), right.getLocalRtpHost())
                && Objects.equals(left.getOfferSdpSha256(), right.getOfferSdpSha256())
                && left.getLocalSipPort() == right.getLocalSipPort()
                && Objects.equals(left.getLocalSipDomain(), right.getLocalSipDomain())
                && Objects.equals(left.getLocalSipTransport(), right.getLocalSipTransport())
                && Objects.equals(left.getSsrc(), right.getSsrc())
                && Objects.equals(left.getPeerSsrc(), right.getPeerSsrc())
                && left.getLocalRtpPort() == right.getLocalRtpPort()
                && Objects.equals(left.getRemoteRtpHost(), right.getRemoteRtpHost())
                && left.getRemoteRtpPort() == right.getRemoteRtpPort()
                && left.getPayloadType() == right.getPayloadType()
                && left.isTcp() == right.isTcp()
                && left.isTcpActive() == right.isTcpActive()
                && left.isOnlyAudio() == right.isOnlyAudio();
    }

    private static boolean sameLocalByeCheckpoint(AudioBroadcastSession left,
                                                  AudioBroadcastSession right) {
        return left.getLocalByeCseq() == right.getLocalByeCseq()
                && Objects.equals(left.getLocalByeBranch(), right.getLocalByeBranch())
                && left.isLocalByePrepared() == right.isLocalByePrepared()
                && left.isLocalByeDispatched() == right.isLocalByeDispatched();
    }

    private static void inheritDurableIdentity(AudioBroadcastSession expected,
                                               AudioBroadcastSession replacement) {
        if (replacement.getTenantId() == null) replacement.setTenantId(expected.getTenantId());
        if (replacement.getCreatedOrgId() == null) {
            replacement.setCreatedOrgId(expected.getCreatedOrgId());
        }
        if (replacement.getBroadcastSn() == null) {
            replacement.setBroadcastSn(expected.getBroadcastSn());
        }
        if (replacement.getWaitDeadlineEpochMillis() <= 0L) {
            replacement.setWaitDeadlineEpochMillis(expected.getWaitDeadlineEpochMillis());
        }
        if (!StrUtil.isNotBlank(replacement.getPlayCallId())) {
            replacement.setPlayCallId(expected.getPlayCallId());
        }
        replacement.setBroadcastPushAfterAck(expected.isBroadcastPushAfterAck());
        replacement.setTalkUsePs(expected.isTalkUsePs());
    }

    private static void validateRecoverySnapshot(AudioBroadcastSession snapshot,
                                                 long tenantId,
                                                 String sessionId) {
        if (!Objects.equals(tenantId, snapshot.getTenantId())
                || !Objects.equals(sessionId, snapshot.getSessionId())) {
            throw new IllegalStateException("audio recovery owner tuple is corrupt");
        }
        requirePositive(snapshot.getBroadcastSn(), "recovery.broadcastSn");
        requireBoundedText(snapshot.getDeviceIdentification(),
                "recovery.deviceIdentification", 128);
        requireBoundedText(snapshot.getChannelIdentification(),
                "recovery.channelIdentification", 128);
        requireBoundedText(snapshot.getMediaIdentification(),
                "recovery.mediaIdentification", 256);
        requireBoundedText(snapshot.getApp(), "recovery.app", 32);
        requireBoundedText(snapshot.getStream(), "recovery.stream", 256);
        requireBoundedText(snapshot.getPlayCallId(), "recovery.playCallId", 256);
        validateResourceSnapshot(snapshot);
        if (snapshot.getWaitDeadlineEpochMillis() <= 0L
                || snapshot.getUpdatedAtEpochMillis() < 0L
                || snapshot.getNextActionEpochMillis() <= 0L
                || snapshot.getStateVersion() <= 0L
                || snapshot.getRecoveryVersion() <= 0L
                || snapshot.getStatus() == null
                || !List.of(AudioBroadcastSession.STAGE_CREATING,
                AudioBroadcastSession.STAGE_WAITING,
                AudioBroadcastSession.STAGE_STARTING,
                AudioBroadcastSession.STAGE_ACTIVE,
                AudioBroadcastSession.STAGE_TERMINAL)
                .contains(snapshot.getLifecycleStage())) {
            throw new IllegalStateException("audio recovery lifecycle is corrupt");
        }
        if (snapshot.isCleanupSenderAlreadyStopped()
                && (!AudioBroadcastSession.STAGE_TERMINAL.equals(
                snapshot.getLifecycleStage())
                || (snapshot.getStatus() != AudioBroadcastCatchStatusEnum.Ended
                && snapshot.getStatus() != AudioBroadcastCatchStatusEnum.Failed)
                || (!AudioBroadcastSession.RESOURCE_STAGE_STOPPING.equals(
                snapshot.getResourceStage())
                && !AudioBroadcastSession.RESOURCE_STAGE_RELEASED.equals(
                snapshot.getResourceStage())))) {
            throw new IllegalStateException(
                    "audio recovery cleanup sender hint precedes terminal stopping");
        }
    }

    private static void validateResourceSnapshot(AudioBroadcastSession snapshot) {
        if (!hasAnyInviteResource(snapshot)) return;
        if (!hasBoundInviteResources(snapshot)) {
            throw new IllegalStateException("audio recovery resource snapshot is partial");
        }
        requireVisibleAscii(snapshot.getInviteCallId(), "recovery.inviteCallId", 256);
        requireVisibleAscii(snapshot.getRemoteFromTag(), "recovery.remoteFromTag", 128);
        requireVisibleAscii(snapshot.getLocalToTag(), "recovery.localToTag", 128);
        requireCanonicalDialogUri(snapshot.getRemoteContactUri(), "recovery.remoteContactUri");
        requireCanonicalDialogUri(snapshot.getRemoteFromUri(), "recovery.remoteFromUri");
        requireCanonicalDialogUri(snapshot.getLocalToUri(), "recovery.localToUri");
        requireCanonicalDialogUri(snapshot.getLocalContactUri(), "recovery.localContactUri");
        requireSipCseq(snapshot.getOriginalInviteCseq(), "recovery.originalInviteCseq");
        requireSipCseq(snapshot.getRemoteDialogCseq(), "recovery.remoteDialogCseq");
        requireSipCseq(snapshot.getLocalDialogCseq(), "recovery.localDialogCseq");
        if (snapshot.getRemoteDialogCseq() < snapshot.getOriginalInviteCseq()) {
            throw new IllegalStateException("audio remote dialog CSeq regressed");
        }
        String remoteSipHost = requireCanonicalSafeIpLiteral(
                snapshot.getRemoteSipHost(), "recovery.remoteSipHost");
        requirePort(snapshot.getRemoteSipPort(), "recovery.remoteSipPort", false);
        requireUdp(snapshot.getRemoteSipTransport(), "recovery.remoteSipTransport");
        requireAsciiDigits(snapshot.getLocalSipId(), "recovery.localSipId", 128);
        requireCanonicalSafeIpLiteral(snapshot.getLocalSipHost(), "recovery.localSipHost");
        requireCanonicalSafeIpLiteral(snapshot.getLocalRtpHost(), "recovery.localRtpHost");
        requireSha256Hex(snapshot.getOfferSdpSha256(), "recovery.offerSdpSha256");
        requirePort(snapshot.getLocalSipPort(), "recovery.localSipPort", false);
        requireAsciiDigits(snapshot.getLocalSipDomain(), "recovery.localSipDomain", 128);
        requireUdp(snapshot.getLocalSipTransport(), "recovery.localSipTransport");
        validateDialogUriRoleConsistency(parseCanonicalDialogUri(
                snapshot.getRemoteContactUri(), "recovery.remoteContactUri"), parseCanonicalDialogUri(
                snapshot.getRemoteFromUri(), "recovery.remoteFromUri"), parseCanonicalDialogUri(
                snapshot.getLocalToUri(), "recovery.localToUri"), parseCanonicalDialogUri(
                snapshot.getLocalContactUri(), "recovery.localContactUri"),
                snapshot.getDeviceIdentification(), snapshot.getLocalSipId(),
                snapshot.getRemoteSipHost(), snapshot.getRemoteSipPort(),
                snapshot.getRemoteSipTransport(), snapshot.getLocalSipHost(),
                snapshot.getLocalSipPort(), snapshot.getLocalSipTransport());
        requireRealtimeSsrc(snapshot.getSsrc(), "recovery.ssrc");
        if (StrUtil.isNotBlank(snapshot.getPeerSsrc())) {
            requireRealtimeSsrc(snapshot.getPeerSsrc(), "recovery.peerSsrc");
        }
        requirePort(snapshot.getLocalRtpPort(), "recovery.localRtpPort", true);
        String remoteRtpHost = requireCanonicalSafeIpLiteral(
                snapshot.getRemoteRtpHost(), "recovery.remoteRtpHost");
        if (!remoteSipHost.equals(remoteRtpHost)) {
            throw new IllegalStateException("audio recovery RTP target differs from SIP peer");
        }
        requirePort(snapshot.getRemoteRtpPort(), "recovery.remoteRtpPort", false);
        ZlmHookMediaIdentityValidator.MediaIdentity mediaIdentity =
                ZlmHookMediaIdentityValidator.require(snapshot.getMediaIdentification());
        if (!Objects.equals(mediaIdentity.tenantId(), snapshot.getTenantId())) {
            throw new IllegalStateException("audio recovery media tenant is corrupt");
        }
        if (snapshot.getPayloadType() != 8 || snapshot.isTcp()
                || snapshot.isTcpActive() || !snapshot.isOnlyAudio()) {
            throw new IllegalStateException("audio recovery media contract is unsupported");
        }
        if (!List.of(AudioBroadcastSession.RESOURCE_STAGE_BOUND,
                AudioBroadcastSession.RESOURCE_STAGE_STARTING,
                AudioBroadcastSession.RESOURCE_STAGE_ACTIVE,
                AudioBroadcastSession.RESOURCE_STAGE_STOPPING,
                AudioBroadcastSession.RESOURCE_STAGE_RELEASED)
                .contains(snapshot.getResourceStage())) {
            throw new IllegalStateException("audio recovery resource stage is corrupt");
        }
        if (AudioBroadcastSession.RESOURCE_STAGE_RELEASED.equals(snapshot.getResourceStage())
                && !resourceCleanupComplete(snapshot)) {
            throw new IllegalStateException("audio released resource checkpoints are incomplete");
        }
        if (!AudioBroadcastSession.RESOURCE_STAGE_STOPPING.equals(snapshot.getResourceStage())
                && !AudioBroadcastSession.RESOURCE_STAGE_RELEASED.equals(
                snapshot.getResourceStage())
                && (snapshot.isStopCompleted() || snapshot.isPortReleasePrepared()
                || snapshot.isSsrcReleasePrepared())) {
            throw new IllegalStateException("audio cleanup checkpoint precedes stopping stage");
        }
        if (!validDialogCheckpointState(snapshot)) {
            throw new IllegalStateException("audio local BYE checkpoint is corrupt");
        }
    }

    private static boolean validDialogCheckpointState(AudioBroadcastSession snapshot) {
        if (!snapshot.isLocalByePrepared()) {
            return snapshot.getLocalByeCseq() == 0L
                    && !StrUtil.isNotBlank(snapshot.getLocalByeBranch())
                    && !snapshot.isLocalByeDispatched();
        }
        if (snapshot.getLocalByeCseq() <= 0L
                || snapshot.getLocalByeCseq() != snapshot.getLocalDialogCseq()
                || !isByeBranch(snapshot.getLocalByeBranch())) return false;
        return (snapshot.getStatus() == AudioBroadcastCatchStatusEnum.Ended
                || snapshot.getStatus() == AudioBroadcastCatchStatusEnum.Failed)
                && AudioBroadcastSession.STAGE_TERMINAL.equals(snapshot.getLifecycleStage())
                && (AudioBroadcastSession.RESOURCE_STAGE_STOPPING.equals(snapshot.getResourceStage())
                || AudioBroadcastSession.RESOURCE_STAGE_RELEASED.equals(snapshot.getResourceStage()));
    }

    private static void requireSipCseq(long value, String name) {
        if (value <= 0L || value > 4_294_967_295L) {
            throw new IllegalArgumentException(name + " must be an unsigned positive 32-bit value");
        }
    }

    private static void requirePort(int value, String name, boolean requireEven) {
        if (value <= 0 || value > 65_535 || (requireEven && (value & 1) != 0)) {
            throw new IllegalArgumentException(name + " must be a valid"
                    + (requireEven ? " even" : "") + " port");
        }
    }

    private static String requireUdp(String value, String name) {
        String transport = requireBoundedText(value, name, 8).toLowerCase(java.util.Locale.ROOT);
        if (!"udp".equals(transport)) {
            throw new IllegalArgumentException(name + " must be udp in the initial talk slice");
        }
        return transport;
    }

    private static String requireRealtimeSsrc(String value, String name) {
        String ssrc = requireBoundedText(value, name, 10);
        if (ssrc.length() != 10 || ssrc.charAt(0) != '0') {
            throw new IllegalArgumentException(name + " must be a 10-digit real-time SSRC");
        }
        for (int index = 0; index < ssrc.length(); index++) {
            char character = ssrc.charAt(index);
            if (character < '0' || character > '9') {
                throw new IllegalArgumentException(name + " must contain decimal digits only");
            }
        }
        return ssrc;
    }

    private static boolean isSha256Hex(String value) {
        if (value == null || value.length() != 64) return false;
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            if (!((character >= '0' && character <= '9')
                    || (character >= 'a' && character <= 'f'))) return false;
        }
        return true;
    }

    private static String requireSha256Hex(String value, String name) {
        if (!isSha256Hex(value)) {
            throw new IllegalArgumentException(name + " must be a lowercase SHA-256 hex digest");
        }
        return value;
    }

    private static void validateRecoveryTask(RecoveryTask task) {
        Objects.requireNonNull(task, "task");
        requirePositive(task.tenantId(), "task.tenantId");
        Objects.requireNonNull(task.session(), "task.session");
        validateRecoverySnapshot(task.session(), task.tenantId(),
                task.session().getSessionId());
        if (task.nextActionEpochMillis() <= 0L) {
            throw new IllegalArgumentException("task.nextActionEpochMillis must be positive");
        }
        if (task.nextActionEpochMillis()
                != task.session().getNextActionEpochMillis()) {
            throw new IllegalArgumentException(
                    "task next action must match the recovery snapshot");
        }
    }

    private static void requireRecoveryLimit(int limit) {
        if (limit <= 0 || limit > MAX_RECOVERY_BATCH) {
            throw new IllegalArgumentException("limit must be between 1 and 64");
        }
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

    private static String requireText(String value, String name) {
        return requireBoundedText(value, name, 512);
    }

    private static String requireBoundedText(String value, String name, int maxLength) {
        if (!StrUtil.isNotBlank(value) || value.length() > maxLength) {
            throw new IllegalArgumentException(name + " must be between 1 and "
                    + maxLength + " characters");
        }
        return value;
    }

    private static void requireAppliedOrConfirmed(BooleanSupplier operation,
                                                  BooleanSupplier confirmation,
                                                  String name) {
        if (!confirmAfterUncertain(operation, confirmation)) {
            throw new IllegalStateException(name + " could not be confirmed");
        }
    }

    private static boolean confirmAfterUncertain(BooleanSupplier operation,
                                                 BooleanSupplier confirmation) {
        try {
            if (operation.getAsBoolean()) {
                return true;
            }
        } catch (RuntimeException uncertain) {
            try {
                if (confirmation.getAsBoolean()) {
                    return true;
                }
            } catch (RuntimeException confirmationFailure) {
                uncertain.addSuppressed(confirmationFailure);
            }
            throw uncertain;
        }
        return confirmation.getAsBoolean();
    }

    private static void compensate(Runnable action, RuntimeException creationFailure) {
        try {
            action.run();
        } catch (RuntimeException compensationFailure) {
            creationFailure.addSuppressed(compensationFailure);
        }
    }

    private static AudioBroadcastSession toSession(Object rawValue) {
        if (rawValue == null) {
            return null;
        }
        if (rawValue instanceof AudioBroadcastSession session) {
            return session;
        }
        return BeanPlusUtil.toBeanIgnoreError(rawValue, AudioBroadcastSession.class);
    }

    private static String channelKey(AudioBroadcastSession session) {
        long tenantId = session.getTenantId() == null
                ? currentTenant() : requirePositive(session.getTenantId(), "session.tenantId");
        return AudioBroadcastSessionCacheKeyBuilder
                .buildChannel(tenantId, session.getDeviceIdentification(),
                        session.getChannelIdentification()).getKey();
    }

    private static String sessionKey(String sessionId) {
        return sessionKey(currentTenant(), sessionId);
    }

    private static String sessionKey(long tenantId, String sessionId) {
        return AudioBroadcastSessionCacheKeyBuilder.buildSession(tenantId, sessionId).getKey();
    }

    private static String tokenKey(String sessionId) {
        return tokenKey(currentTenant(), sessionId);
    }

    private static String tokenKey(long tenantId, String sessionId) {
        return AudioBroadcastSessionCacheKeyBuilder
                .buildPublishToken(tenantId, sessionId).getKey();
    }

    private static String deviceKey(long tenantId, String deviceIdentification) {
        return AudioBroadcastSessionCacheKeyBuilder
                .buildDevice(tenantId, deviceIdentification).getKey();
    }

    private static String playKey(long tenantId, String playCallId) {
        return AudioBroadcastSessionCacheKeyBuilder.buildPlay(tenantId, playCallId).getKey();
    }

    private static String notifyKey(long tenantId, String deviceIdentification, long broadcastSn) {
        return AudioBroadcastSessionCacheKeyBuilder
                .buildNotify(tenantId, deviceIdentification, broadcastSn).getKey();
    }

    private static String tenantRegistryKey() {
        return AudioBroadcastSessionCacheKeyBuilder.buildTenantRegistry().getKey();
    }

    private static String recoveryKey(long tenantId) {
        return AudioBroadcastSessionCacheKeyBuilder.buildRecovery(tenantId).getKey();
    }

    private static String dueKey(long tenantId) {
        return AudioBroadcastSessionCacheKeyBuilder.buildDue(tenantId).getKey();
    }

    private static String callKey(long tenantId, String inviteCallId) {
        return AudioBroadcastSessionCacheKeyBuilder.buildCall(tenantId, inviteCallId).getKey();
    }

    private static String senderKey(long tenantId, String mediaIdentification, String ssrc) {
        return AudioBroadcastSessionCacheKeyBuilder
                .buildSender(tenantId, mediaIdentification, ssrc).getKey();
    }

    static String persistentSessionField(String sessionId) {
        return "S:" + persistentComponent(sessionId, "sessionId");
    }

    static String persistentDeviceField(String deviceIdentification) {
        return "D:" + persistentComponent(deviceIdentification, "deviceIdentification");
    }

    static String persistentChannelField(String deviceIdentification,
                                                 String channelIdentification) {
        return "C:" + persistentComponent(deviceIdentification, "deviceIdentification")
                + ":" + persistentComponent(channelIdentification, "channelIdentification");
    }

    static String persistentPlayField(String playCallId) {
        return "P:" + persistentComponent(playCallId, "playCallId");
    }

    static String persistentNotifyField(String deviceIdentification, Long broadcastSn) {
        requirePositive(broadcastSn, "broadcastSn");
        return "N:" + persistentComponent(deviceIdentification, "deviceIdentification")
                + ":" + broadcastSn;
    }

    static String persistentCallField(String inviteCallId) {
        return "CALL:" + persistentComponent(inviteCallId, "inviteCallId");
    }

    static String persistentSenderField(String mediaIdentification, String ssrc) {
        return "SENDER:" + persistentComponent(mediaIdentification, "mediaIdentification")
                + ":" + persistentComponent(ssrc, "ssrc");
    }

    private static String persistentComponent(String value, String name) {
        String text = requireText(value, name);
        return text.length() + ":" + text;
    }

    static String persistentSessionIdFromField(String field) {
        if (field == null || !field.startsWith("S:")) return null;
        int lengthSeparator = field.indexOf(':', 2);
        if (lengthSeparator <= 2) return null;
        String lengthText = field.substring(2, lengthSeparator);
        if (!isAsciiPositiveDecimal(lengthText)) return null;
        try {
            int length = Integer.parseInt(lengthText);
            String sessionId = field.substring(lengthSeparator + 1);
            return sessionId.length() == length && StrUtil.isNotBlank(sessionId) ? sessionId : null;
        } catch (NumberFormatException invalidLength) {
            return null;
        }
    }

    private static boolean isAsciiPositiveDecimal(String value) {
        if (!StrUtil.isNotBlank(value) || value.charAt(0) == '0') return false;
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            if (character < '0' || character > '9') return false;
        }
        return true;
    }

    static List<String> persistentOwnerCompletionArguments(
            AudioBroadcastSession session) {
        String sessionId = requireText(session.getSessionId(), "session.sessionId");
        List<String> arguments = new ArrayList<>(12);
        arguments.add(persistentDeviceField(session.getDeviceIdentification()));
        arguments.add(sessionId);
        arguments.add(persistentChannelField(session.getDeviceIdentification(),
                session.getChannelIdentification()));
        arguments.add(sessionId);
        arguments.add(persistentPlayField(session.getPlayCallId()));
        arguments.add(sessionId);
        arguments.add(persistentNotifyField(session.getDeviceIdentification(),
                session.getBroadcastSn()));
        arguments.add(sessionId);
        if (hasBoundInviteResources(session)) {
            arguments.add(persistentCallField(session.getInviteCallId()));
            arguments.add(sessionId);
            arguments.add(persistentSenderField(session.getMediaIdentification(),
                    session.getSsrc()));
            arguments.add(sessionId);
        }
        return arguments;
    }

    private static long currentTenant() {
        Long tenantId = ContextUtil.getTenantId();
        if (tenantId == null || tenantId <= 0L) {
            throw new IllegalStateException(
                    "positive tenant context is required for audio broadcast");
        }
        return tenantId;
    }

    private static boolean matchesTalkTuple(AudioBroadcastSession session,
                                            String sessionId,
                                            String mediaIdentification,
                                            String app,
                                            String stream) {
        return session != null && !isTerminal(session)
                && !StrUtil.isNotBlank(session.getErrorCode()) && !StrUtil.isNotBlank(session.getErrorMsg())
                && Objects.equals(sessionId, session.getSessionId())
                && Objects.equals(mediaIdentification, session.getMediaIdentification())
                && Objects.equals(app, session.getApp())
                && Objects.equals(stream, session.getStream())
                && Objects.equals("talk", session.getApp());
    }

    private static ResourceBinding validateResourceBinding(ResourceBinding binding) {
        // Invoke the canonical constructor again so callers cannot smuggle a deserialized record
        // that bypassed a future constructor invariant.
        return new ResourceBinding(binding.inviteCallId(), binding.remoteFromTag(),
                binding.localToTag(), binding.originalInviteCseq(), binding.remoteDialogCseq(),
                binding.localDialogCseq(), binding.remoteContactUri(), binding.remoteFromUri(),
                binding.localToUri(), binding.localContactUri(), binding.remoteSipHost(), binding.remoteSipPort(),
                binding.remoteSipTransport(), binding.localSipId(), binding.localSipHost(),
                binding.localRtpHost(), binding.offerSdpSha256(), binding.localSipPort(), binding.localSipDomain(), binding.localSipTransport(),
                binding.mediaIdentification(), binding.ssrc(), binding.peerSsrc(),
                binding.localRtpPort(), binding.remoteRtpHost(), binding.remoteRtpPort(),
                binding.payloadType(), binding.tcp(), binding.tcpActive(), binding.onlyAudio(),
                binding.broadcastPushAfterAck(), binding.talkUsePs());
    }

    private static void applyResourceBinding(AudioBroadcastSession target,
                                             ResourceBinding binding) {
        target.setInviteCallId(binding.inviteCallId());
        target.setRemoteFromTag(binding.remoteFromTag());
        target.setLocalToTag(binding.localToTag());
        target.setRemoteContactUri(binding.remoteContactUri());
        target.setRemoteFromUri(binding.remoteFromUri());
        target.setLocalToUri(binding.localToUri());
        target.setLocalContactUri(binding.localContactUri());
        target.setOriginalInviteCseq(binding.originalInviteCseq());
        target.setRemoteDialogCseq(binding.remoteDialogCseq());
        target.setLocalDialogCseq(binding.localDialogCseq());
        target.setRemoteSipHost(binding.remoteSipHost());
        target.setRemoteSipPort(binding.remoteSipPort());
        target.setRemoteSipTransport(binding.remoteSipTransport());
        target.setLocalSipId(binding.localSipId());
        target.setLocalSipHost(binding.localSipHost());
        target.setLocalRtpHost(binding.localRtpHost());
        target.setOfferSdpSha256(binding.offerSdpSha256());
        target.setLocalSipPort(binding.localSipPort());
        target.setLocalSipDomain(binding.localSipDomain());
        target.setLocalSipTransport(binding.localSipTransport());
        target.setSsrc(binding.ssrc());
        target.setPeerSsrc(binding.peerSsrc());
        target.setLocalRtpPort(binding.localRtpPort());
        target.setRemoteRtpHost(binding.remoteRtpHost());
        target.setRemoteRtpPort(binding.remoteRtpPort());
        target.setPayloadType(binding.payloadType());
        target.setTcp(binding.tcp());
        target.setTcpActive(binding.tcpActive());
        target.setOnlyAudio(binding.onlyAudio());
        target.setResourceStage(AudioBroadcastSession.RESOURCE_STAGE_BOUND);
        target.setCleanupSenderAlreadyStopped(false);
        target.setStopCompleted(false);
        target.setPortReleasePrepared(false);
        target.setSsrcReleasePrepared(false);
    }

    private static boolean matchesResourceBinding(AudioBroadcastSession session,
                                                  ResourceBinding binding) {
        if (!hasBoundInviteResources(session)) return false;
        AudioBroadcastSession expected = copySession(session);
        applyResourceBinding(expected, binding);
        return sameResourceIdentity(session, expected)
                && Objects.equals(session.getMediaIdentification(),
                binding.mediaIdentification())
                && session.isBroadcastPushAfterAck() == binding.broadcastPushAfterAck()
                && session.isTalkUsePs() == binding.talkUsePs();
    }

    private static boolean matchesBoundDialog(AudioBroadcastSession session,
                                              String inviteCallId) {
        return session != null && hasBoundInviteResources(session)
                && !isTerminal(session)
                && Objects.equals(inviteCallId, session.getInviteCallId());
    }

    private static boolean matchesBoundDialogIncludingTerminal(
            AudioBroadcastSession session, String inviteCallId) {
        return session != null && hasBoundInviteResources(session)
                && Objects.equals(inviteCallId, session.getInviteCallId());
    }

    private static AckBinding validateAckBinding(AckBinding binding) {
        return new AckBinding(binding.inviteCallId(), binding.remoteFromTag(),
                binding.localToTag(), binding.inviteCseq(), binding.remoteSipHost(),
                binding.remoteSipPort(), binding.remoteSipTransport());
    }

    private static boolean matchesAckBinding(AudioBroadcastSession session,
                                             AckBinding binding) {
        return matchesBoundDialog(session, binding.inviteCallId())
                && Objects.equals(binding.remoteFromTag(), session.getRemoteFromTag())
                && Objects.equals(binding.localToTag(), session.getLocalToTag())
                && binding.inviteCseq() == session.getOriginalInviteCseq()
                && Objects.equals(binding.remoteSipHost(), session.getRemoteSipHost())
                && binding.remoteSipPort() == session.getRemoteSipPort()
                && Objects.equals(binding.remoteSipTransport(),
                session.getRemoteSipTransport());
    }

    private static boolean matchesRemoteByeFacts(AudioBroadcastSession session,
                                                 RemoteByeBinding binding) {
        return hasBoundInviteResources(session)
                && Objects.equals(session.getInviteCallId(), binding.inviteCallId())
                && Objects.equals(session.getRemoteFromUri(), binding.remoteFromUri())
                && Objects.equals(session.getRemoteFromTag(), binding.remoteFromTag())
                && Objects.equals(session.getLocalToUri(), binding.localToUri())
                && Objects.equals(session.getLocalToTag(), binding.localToTag())
                && Objects.equals(session.getLocalContactUri(), binding.requestUri())
                && Objects.equals(session.getRemoteContactUri(), binding.remoteContactUri())
                && Objects.equals(session.getRemoteSipHost(), binding.remoteSipHost())
                && session.getRemoteSipPort() == binding.remoteSipPort()
                && Objects.equals(session.getRemoteSipTransport(), binding.remoteSipTransport());
    }

    private static String requireByeBranch(String value, String name) {
        if (!isByeBranch(value)) {
            throw new IllegalArgumentException(name + " must be a bounded z9hG4bK branch");
        }
        return value;
    }

    private static boolean isByeBranch(String value) {
        if (!StrUtil.isNotBlank(value) || value.length() > 128 || !value.startsWith("z9hG4bK")) return false;
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            if (character < 0x21 || character > 0x7e) return false;
        }
        return true;
    }

    private static String requireVisibleAscii(String value, String name, int maxLength) {
        String text = requireBoundedText(value, name, maxLength);
        for (int index = 0; index < text.length(); index++) {
            char character = text.charAt(index);
            if (character < 0x21 || character > 0x7e) {
                throw new IllegalArgumentException(name + " must contain visible ASCII only");
            }
        }
        return text;
    }

    private static String requireCanonicalDialogUri(String value, String name) {
        String canonical = parseCanonicalDialogUri(value, name).value();
        if (!canonical.equals(DirectSipUriNormalizer.normalize(canonical))) {
            throw new IllegalArgumentException(name + " must be a canonical direct SIP URI");
        }
        return canonical;
    }

    private static CanonicalDialogUri parseCanonicalDialogUri(String value, String name) {
        String uri = requireVisibleAscii(value, name, 512);
        if (!uri.startsWith("sip:") || uri.indexOf('?') >= 0) {
            throw new IllegalArgumentException(name + " must be a canonical direct SIP URI");
        }
        int at = uri.indexOf('@');
        if (at <= 4 || at != uri.lastIndexOf('@')) {
            throw new IllegalArgumentException(name + " must have one SIP user separator");
        }
        requireVisibleAscii(uri.substring(4, at), name + ".user", 128);
        String authority = uri.substring(at + 1);
        boolean explicitTransport = authority.endsWith(";transport=udp");
        if (explicitTransport) {
            authority = authority.substring(0, authority.length() - ";transport=udp".length());
        } else if (authority.indexOf(';') >= 0) {
            throw new IllegalArgumentException(name + " must use UDP transport only");
        }
        String host;
        String port = null;
        boolean explicitPort;
        if (authority.startsWith("[")) {
            int close = authority.indexOf(']');
            if (close <= 1 || close != authority.lastIndexOf(']')) {
                throw new IllegalArgumentException(name + " has an invalid IPv6 authority");
            }
            host = authority.substring(1, close);
            String suffix = authority.substring(close + 1);
            if (!suffix.isEmpty()) {
                if (!suffix.startsWith(":")) {
                    throw new IllegalArgumentException(name + " has an invalid IPv6 port");
                }
                port = suffix.substring(1);
            }
            explicitPort = port != null;
            requireCanonicalSafeIpLiteral(host, name + ".host");
            if (host.indexOf(':') < 0) {
                throw new IllegalArgumentException(name + " has noncanonical IPv6 brackets");
            }
        } else {
            int colon = authority.lastIndexOf(':');
            host = colon < 0 ? authority : authority.substring(0, colon);
            port = colon < 0 ? null : authority.substring(colon + 1);
            explicitPort = port != null;
            if (host.indexOf(':') >= 0) {
                throw new IllegalArgumentException(name + " must bracket IPv6");
            }
            if (InetAddresses.isInetAddress(host)) {
                requireCanonicalSafeIpLiteral(host, name + ".host");
            } else if (!host.matches("[a-z0-9](?:[a-z0-9.-]{0,253}[a-z0-9])?")) {
                throw new IllegalArgumentException(name + " has an invalid SIP domain");
            }
        }
        if (port != null) {
            try {
                int parsedPort = Integer.parseInt(port);
                if (!port.equals(Integer.toString(parsedPort))) {
                    throw new IllegalArgumentException(name + " has a noncanonical SIP port");
                }
                requirePort(parsedPort, name + ".port", false);
            } catch (NumberFormatException malformedPort) {
                throw new IllegalArgumentException(name + " has an invalid SIP port", malformedPort);
            }
        }
        return new CanonicalDialogUri(uri, uri.substring(4, at), host,
                port == null ? 5060 : Integer.parseInt(port), "udp", explicitPort,
                explicitTransport);
    }

    private record CanonicalDialogUri(String value, String user, String host, int port,
                                      String transport, boolean explicitPort,
                                      boolean explicitTransport) {
    }

    private static void validateDialogUriRoleConsistency(CanonicalDialogUri remoteContact,
                                                          CanonicalDialogUri remoteFrom,
                                                          CanonicalDialogUri localTo,
                                                          CanonicalDialogUri localContact,
                                                          String deviceIdentification,
                                                          String localSipId,
                                                          String remoteSipHost,
                                                          int remoteSipPort,
                                                          String remoteSipTransport,
                                                          String localSipHost,
                                                          int localSipPort,
                                                          String localSipTransport) {
        if (!Objects.equals(remoteContact.user(), remoteFrom.user())
                || deviceIdentification != null
                && !Objects.equals(deviceIdentification, remoteContact.user())
                || !Objects.equals(remoteContact.host(), remoteSipHost)
                || remoteContact.port() != remoteSipPort
                || !Objects.equals(remoteContact.transport(), remoteSipTransport)
                || !Objects.equals(localContact.user(), localTo.user())
                || !Objects.equals(localContact.user(), localSipId)
                || !Objects.equals(localContact.host(), localSipHost)
                || localContact.port() != localSipPort
                || !Objects.equals(localContact.transport(), localSipTransport)) {
            throw new IllegalArgumentException("dialog URI role tuple is inconsistent");
        }
    }

    private static String requireAsciiDigits(String value, String name, int maxLength) {
        String text = requireBoundedText(value, name, maxLength);
        for (int index = 0; index < text.length(); index++) {
            char character = text.charAt(index);
            if (character < '0' || character > '9') {
                throw new IllegalArgumentException(name + " must contain ASCII digits only");
            }
        }
        return text;
    }

    private static String requireCanonicalSafeIpLiteral(String value, String name) {
        String literal = requireBoundedText(value, name, 255);
        if (literal.indexOf('%') >= 0 || !InetAddresses.isInetAddress(literal)
                || InetAddresses.isMappedIPv4Address(literal)) {
            throw new IllegalArgumentException(name + " must be a strict IP literal");
        }
        InetAddress address = InetAddresses.forString(literal);
        byte[] bytes = address.getAddress();
        if (address.isAnyLocalAddress() || address.isLoopbackAddress()
                || address.isLinkLocalAddress() || address.isMulticastAddress()
                || isIpv4CompatibleAddress(bytes)) {
            throw new IllegalArgumentException(name + " must be a safe unicast IP literal");
        }
        if (bytes.length == 4) {
            int first = Byte.toUnsignedInt(bytes[0]);
            int second = Byte.toUnsignedInt(bytes[1]);
            if (first == 0 || first == 127 || (first == 169 && second == 254)
                    || first >= 224) {
                throw new IllegalArgumentException(name + " must be a safe unicast IP literal");
            }
        }
        String canonical = InetAddresses.toAddrString(address);
        if (!canonical.equals(literal)) {
            throw new IllegalArgumentException(name + " must use canonical IP spelling");
        }
        return canonical;
    }

    private static boolean isIpv4CompatibleAddress(byte[] bytes) {
        if (bytes.length != 16) return false;
        for (int index = 0; index < 12; index++) {
            if (bytes[index] != 0) return false;
        }
        return true;
    }

    private static String publishTokenVerifier(String publishToken) {
        if (!StrUtil.isNotBlank(publishToken) || publishToken.length() > MAX_PUBLISH_TOKEN_LENGTH) {
            throw new IllegalArgumentException("publishToken must be between 1 and 256 characters");
        }
        try {
            return encodeLowerHex(MessageDigest.getInstance(SHA_256)
                    .digest(publishToken.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException unavailable) {
            throw new IllegalStateException("SHA-256 is unavailable", unavailable);
        }
    }

    private static boolean verifierMatches(String expected, String presented) {
        return expected != null && presented != null
                && MessageDigest.isEqual(expected.getBytes(StandardCharsets.US_ASCII),
                presented.getBytes(StandardCharsets.US_ASCII));
    }

    private static String encodeLowerHex(byte[] bytes) {
        char[] encoded = new char[bytes.length * 2];
        for (int index = 0; index < bytes.length; index++) {
            int value = bytes[index] & 0xff;
            encoded[index * 2] = LOWER_HEX[value >>> 4];
            encoded[index * 2 + 1] = LOWER_HEX[value & 0x0f];
        }
        return new String(encoded);
    }

    private static String requireAttemptId(String attemptId) {
        if (!StrUtil.isNotBlank(attemptId) || attemptId.length() > 128 || attemptId.indexOf('|') >= 0) {
            throw new IllegalStateException("publish attempt id is invalid");
        }
        return attemptId;
    }

    interface Store {
        boolean putIfAbsent(String key, String value, Duration ttl);

        boolean putObjectIfAbsent(String key, AudioBroadcastSession value, Duration ttl);

        void put(String key, Object value, Duration ttl);

        Object getObject(String key);

        String getString(String key);

        boolean compareAndDelete(String key, String expectedValue);

        boolean compareAndExpire(String key, String expectedValue, Duration ttl);

        boolean compareAndSet(String key, String expectedValue, String replacementValue);

        boolean compareAndSetSession(String key, AudioBroadcastSession expectedValue,
                                     AudioBroadcastSession replacementValue, Duration ttl);

        boolean compareAndDeleteSession(String key, AudioBroadcastSession expectedValue);

        void delete(String key);

        boolean expire(String key, Duration ttl);

        default long incrementPersistent(String key) {
            throw new UnsupportedOperationException("persistent increment is not implemented");
        }

        boolean registerTenant(String registryKey, long tenantId, long registeredAtEpochMillis);

        boolean isTenantRegistered(String registryKey, long tenantId);

        List<Long> listTenantIds(String registryKey, int limit);

        PersistentCreationStatus beginRecovery(String recoveryKey, String dueKey, String sessionId,
                                                AudioBroadcastSession snapshot,
                                                long nextActionEpochMillis);

        String getPersistentOwner(String recoveryKey, String ownerField);

        ResourceOwnerClaimStatus claimResourceOwners(String recoveryKey,
                                                      AudioBroadcastSession expected,
                                                      String inviteCallId,
                                                      String mediaIdentification,
                                                      String ssrc);

        boolean releaseResourceOwners(String recoveryKey,
                                      AudioBroadcastSession expected,
                                      String inviteCallId,
                                      String mediaIdentification,
                                      String ssrc);

        AudioBroadcastSession getRecovery(String recoveryKey, String sessionId);

        Long getDueScore(String dueKey, String sessionId);

        boolean compareAndSetRecovery(String recoveryKey, String dueKey, String sessionId,
                                      AudioBroadcastSession expected,
                                      AudioBroadcastSession replacement,
                                      long nextActionEpochMillis);

        boolean compareAndSetRecoverySnapshot(String recoveryKey, String sessionId,
                                              AudioBroadcastSession expected,
                                              AudioBroadcastSession replacement);

        List<StoreDueReference> listDue(String dueKey, long nowEpochMillis, int limit);

        List<String> listRecoverySessionIds(String recoveryKey, int limit);

        boolean scheduleDue(String dueKey, String sessionId, long nextActionEpochMillis);

        boolean removeDueIfScore(String dueKey, String sessionId,
                                 long expectedNextActionEpochMillis);

        boolean removeDueIfRawScore(String dueKey, String sessionId,
                                    double expectedScore);

        boolean replaceDueIfScore(String dueKey, String sessionId,
                                  long expectedNextActionEpochMillis,
                                  long replacementNextActionEpochMillis);

        boolean rescheduleRecovery(String recoveryKey, String dueKey, String sessionId,
                                   AudioBroadcastSession expected,
                                   AudioBroadcastSession replacement);

        boolean completeRecovery(String recoveryKey, String dueKey, String sessionId,
                                 AudioBroadcastSession expected);
    }

    public enum CreationStatus {
        CREATED,
        DEVICE_BUSY,
        CHANNEL_BUSY,
        INDEX_BUSY,
        SESSION_CONFLICT
    }

    enum PersistentCreationStatus {
        CREATED,
        SESSION_CONFLICT,
        DEVICE_BUSY,
        CHANNEL_BUSY,
        INDEX_BUSY
    }

    enum ResourceOwnerClaimStatus {
        CLAIMED,
        CONFLICT,
        STALE
    }

    private enum CleanupReadStatus {
        FOUND,
        ABSENT,
        CONFLICT,
        UNAVAILABLE
    }

    private record CleanupRead(CleanupReadStatus status,
                               AudioBroadcastSession session) {
        private static CleanupRead found(AudioBroadcastSession session) {
            return new CleanupRead(CleanupReadStatus.FOUND, copySession(session));
        }

        private static CleanupRead absent() {
            return new CleanupRead(CleanupReadStatus.ABSENT, null);
        }

        private static CleanupRead conflict() {
            return new CleanupRead(CleanupReadStatus.CONFLICT, null);
        }

        private static CleanupRead unavailable() {
            return new CleanupRead(CleanupReadStatus.UNAVAILABLE, null);
        }

        @Override
        public AudioBroadcastSession session() {
            return session == null ? null : copySession(session);
        }
    }

    public enum EndWaitingOutcome {
        ENDED,
        ALREADY_TERMINAL,
        RESOURCE_PRESENT,
        NOT_FOUND
    }

    public enum UserStopTerminalStatus {
        TERMINALIZED,
        ALREADY_TERMINAL,
        NOT_FOUND,
        UNKNOWN
    }

    public enum CleanupSignalTerminalStatus {
        TERMINALIZED,
        ALREADY_TERMINAL,
        NOT_FOUND,
        UNKNOWN
    }

    public record CleanupSignalTerminalResult(CleanupSignalTerminalStatus status,
                                              AudioBroadcastSession session) {
        public CleanupSignalTerminalResult {
            Objects.requireNonNull(status, "status");
            session = session == null ? null : copySession(session);
        }

        @Override
        public AudioBroadcastSession session() {
            return session == null ? null : copySession(session);
        }

        public static CleanupSignalTerminalResult terminalized(AudioBroadcastSession session) {
            return new CleanupSignalTerminalResult(
                    CleanupSignalTerminalStatus.TERMINALIZED, session);
        }

        public static CleanupSignalTerminalResult alreadyTerminal(AudioBroadcastSession session) {
            return new CleanupSignalTerminalResult(
                    CleanupSignalTerminalStatus.ALREADY_TERMINAL, session);
        }

        public static CleanupSignalTerminalResult notFound() {
            return new CleanupSignalTerminalResult(
                    CleanupSignalTerminalStatus.NOT_FOUND, null);
        }

        public static CleanupSignalTerminalResult unknown() {
            return new CleanupSignalTerminalResult(
                    CleanupSignalTerminalStatus.UNKNOWN, null);
        }
    }

    public record UserStopTerminalResult(UserStopTerminalStatus status,
                                         AudioBroadcastSession session) {
        public UserStopTerminalResult {
            Objects.requireNonNull(status, "status");
            session = session == null ? null : copySession(session);
        }

        @Override
        public AudioBroadcastSession session() {
            return session == null ? null : copySession(session);
        }

        public static UserStopTerminalResult terminalized(AudioBroadcastSession session) {
            return new UserStopTerminalResult(UserStopTerminalStatus.TERMINALIZED, session);
        }

        public static UserStopTerminalResult alreadyTerminal(AudioBroadcastSession session) {
            return new UserStopTerminalResult(UserStopTerminalStatus.ALREADY_TERMINAL, session);
        }

        public static UserStopTerminalResult notFound() {
            return new UserStopTerminalResult(UserStopTerminalStatus.NOT_FOUND, null);
        }

        public static UserStopTerminalResult unknown() {
            return new UserStopTerminalResult(UserStopTerminalStatus.UNKNOWN, null);
        }
    }

    public enum ProjectionRestoreOutcome {
        RESTORED,
        ALREADY_PRESENT,
        STALE,
        OWNER_CONFLICT,
        UNKNOWN
    }

    public enum DueWaitingOutcome {
        FAILED,
        STALE,
        API_MISSING,
        NOT_ELIGIBLE
    }

    public enum RecoveryOwnerStatus {
        CURRENT,
        PENDING,
        STALE,
        CONFLICT,
        UNKNOWN
    }

    public enum RecoveryActionStatus {
        APPLIED,
        PENDING,
        STALE,
        CONFLICT,
        UNKNOWN
    }

    public enum ResourceCleanupCheckpoint {
        STOP_COMPLETED,
        PORT_RELEASE_PREPARED,
        SSRC_RELEASE_PREPARED,
        RELEASED
    }

    public enum DurableCleanupCheckpointOutcome {
        APPLIED,
        ALREADY_APPLIED,
        STALE,
        NOT_FOUND,
        UNKNOWN
    }

    public enum CleanupSessionLookupStatus {
        FOUND,
        ABSENT,
        CONFLICT,
        UNAVAILABLE
    }

    public record CleanupSessionLookup(CleanupSessionLookupStatus status,
                                       AudioBroadcastSession session) {
        public CleanupSessionLookup {
            Objects.requireNonNull(status, "status");
            session = session == null ? null : copySession(session);
        }

        @Override
        public AudioBroadcastSession session() {
            return session == null ? null : copySession(session);
        }

        private static CleanupSessionLookup found(AudioBroadcastSession session) {
            return new CleanupSessionLookup(CleanupSessionLookupStatus.FOUND, session);
        }

        private static CleanupSessionLookup absent() {
            return new CleanupSessionLookup(CleanupSessionLookupStatus.ABSENT, null);
        }

        private static CleanupSessionLookup conflict() {
            return new CleanupSessionLookup(CleanupSessionLookupStatus.CONFLICT, null);
        }

        private static CleanupSessionLookup unavailable() {
            return new CleanupSessionLookup(CleanupSessionLookupStatus.UNAVAILABLE, null);
        }
    }

    public enum RemoteByeClaimOutcome { ACCEPTED, RETRANSMISSION, CONFLICT, NOT_FOUND, UNKNOWN }

    public enum LocalByePreparationStatus {
        PREPARED, ALREADY_PREPARED, CONFLICT, NOT_FOUND, UNKNOWN
    }

    public enum LocalByeDispatchOutcome {
        DISPATCHED, ALREADY_DISPATCHED, CONFLICT, NOT_FOUND, UNKNOWN
    }

    public record CreationResult(AudioBroadcastSession session, CreationStatus status) {
        public boolean created() {
            return status == CreationStatus.CREATED && session != null;
        }
    }

    public record RecoveryTask(long tenantId, AudioBroadcastSession session,
                               long nextActionEpochMillis) {
        public RecoveryTask {
            session = session == null ? null : copySession(session);
        }

        @Override
        public AudioBroadcastSession session() {
            return session == null ? null : copySession(session);
        }
    }

    public record RecoveryOwnerLookup(RecoveryOwnerStatus status,
                                      AudioBroadcastSession session) {
        public RecoveryOwnerLookup {
            Objects.requireNonNull(status, "status");
            session = session == null ? null : copySession(session);
        }

        @Override
        public AudioBroadcastSession session() {
            return session == null ? null : copySession(session);
        }
    }

    public record RecoveryActionResult(RecoveryActionStatus status,
                                       RecoveryTask task,
                                       AudioBroadcastSession terminalSnapshot,
                                       ImmediateStartClaim immediateStartClaim) {
        public RecoveryActionResult(RecoveryActionStatus status,
                                    RecoveryTask task,
                                    AudioBroadcastSession terminalSnapshot) {
            this(status, task, terminalSnapshot, null);
        }

        public RecoveryActionResult {
            Objects.requireNonNull(status, "status");
            task = task == null ? null : new RecoveryTask(
                    task.tenantId(), task.session(), task.nextActionEpochMillis());
            terminalSnapshot = terminalSnapshot == null
                    ? null : copySession(terminalSnapshot);
            if (status == RecoveryActionStatus.APPLIED
                    && (task == null) == (terminalSnapshot == null)) {
                throw new IllegalArgumentException(
                        "APPLIED recovery result requires exactly one authoritative payload");
            }
            if (terminalSnapshot != null && status != RecoveryActionStatus.APPLIED) {
                throw new IllegalArgumentException(
                        "only APPLIED recovery may expose a terminal snapshot");
            }
            if (immediateStartClaim != null
                    && (status != RecoveryActionStatus.APPLIED || task == null
                    || terminalSnapshot != null
                    || !Objects.equals(task, immediateStartClaim.task()))) {
                throw new IllegalArgumentException(
                        "immediate start claim must own the applied recovery task");
            }
        }

        @Override
        public RecoveryTask task() {
            return task == null ? null : new RecoveryTask(
                    task.tenantId(), task.session(), task.nextActionEpochMillis());
        }

        @Override
        public AudioBroadcastSession terminalSnapshot() {
            return terminalSnapshot == null ? null : copySession(terminalSnapshot);
        }
    }

    /**
     * In-process, single-use authority for the crash-window start claim produced by one due
     * WAITING recovery. Its private constructor prevents callers from manufacturing a future-task
     * bypass; replay is rejected by the atomic consumed bit.
     */
    public static final class ImmediateStartClaim {
        private final RecoveryTask task;
        private final AtomicBoolean consumed = new AtomicBoolean();

        private ImmediateStartClaim(RecoveryTask task) {
            this.task = new RecoveryTask(task.tenantId(), task.session(),
                    task.nextActionEpochMillis());
        }

        public RecoveryTask task() {
            return new RecoveryTask(task.tenantId(), task.session(),
                    task.nextActionEpochMillis());
        }

        private boolean consume() {
            return consumed.compareAndSet(false, true);
        }
    }

    record StoreDueReference(String sessionId, long nextActionEpochMillis) {
    }

    /** Typed proof that the persistent value exists but cannot decode as a recovery snapshot. */
    static final class CorruptRecoverySnapshotException extends IllegalStateException {
        CorruptRecoverySnapshotException(String message) {
            super(message);
        }

        CorruptRecoverySnapshotException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    public record BarrierResult(AudioBroadcastSession session, boolean shouldStartRtp) {
    }

    public enum ResourceBindStatus {
        BOUND,
        RETRANSMISSION,
        CONFLICT,
        NOT_FOUND,
        EXPIRED,
        UNKNOWN
    }

    public record ResourceBindResult(ResourceBindStatus status,
                                     AudioBroadcastSession session) {
        private static ResourceBindResult of(ResourceBindStatus status,
                                             AudioBroadcastSession session) {
            return new ResourceBindResult(Objects.requireNonNull(status, "status"),
                    session == null ? null : copySession(session));
        }

        @Override
        public AudioBroadcastSession session() {
            return session == null ? null : copySession(session);
        }
    }

    public enum DeviceSessionLookupStatus { FOUND, ABSENT, UNAVAILABLE }

    public record DeviceSessionLookup(DeviceSessionLookupStatus status,
                                      AudioBroadcastSession session) {
        static DeviceSessionLookup found(AudioBroadcastSession session) {
            return new DeviceSessionLookup(DeviceSessionLookupStatus.FOUND, copySession(session));
        }
        static DeviceSessionLookup absent() { return new DeviceSessionLookup(DeviceSessionLookupStatus.ABSENT, null); }
        static DeviceSessionLookup unavailable() { return new DeviceSessionLookup(DeviceSessionLookupStatus.UNAVAILABLE, null); }
        @Override public AudioBroadcastSession session() { return session == null ? null : copySession(session); }
    }

    public enum OwnerSessionLookupStatus { FOUND, ABSENT, UNAVAILABLE }

    public enum RtpStartOwnerLookupStatus {
        ELIGIBLE,
        ALREADY_HANDLED,
        CONFLICT,
        UNKNOWN
    }

    public record RtpStartOwnerLookup(RtpStartOwnerLookupStatus status,
                                      AudioBroadcastSession session) {
        public RtpStartOwnerLookup {
            Objects.requireNonNull(status, "status");
            session = session == null ? null : copySession(session);
        }

        private static RtpStartOwnerLookup of(RtpStartOwnerLookupStatus status,
                                              AudioBroadcastSession session) {
            return new RtpStartOwnerLookup(status, session);
        }

        @Override
        public AudioBroadcastSession session() {
            return session == null ? null : copySession(session);
        }
    }

    public record OwnerSessionLookup(OwnerSessionLookupStatus status,
                                     AudioBroadcastSession session) {
        static OwnerSessionLookup found(AudioBroadcastSession session) {
            return new OwnerSessionLookup(OwnerSessionLookupStatus.FOUND, copySession(session));
        }
        static OwnerSessionLookup absent() {
            return new OwnerSessionLookup(OwnerSessionLookupStatus.ABSENT, null);
        }
        static OwnerSessionLookup unavailable() {
            return new OwnerSessionLookup(OwnerSessionLookupStatus.UNAVAILABLE, null);
        }
        @Override public AudioBroadcastSession session() {
            return session == null ? null : copySession(session);
        }
    }

    public record RemoteByeBinding(String inviteCallId, String remoteFromUri,
                                   String remoteFromTag, String localToUri, String localToTag,
                                   String requestUri, String remoteContactUri,
                                   String remoteSipHost, int remoteSipPort,
                                   String remoteSipTransport, long cseq) {
        public RemoteByeBinding {
            inviteCallId = requireVisibleAscii(inviteCallId, "inviteCallId", 256);
            remoteFromUri = requireCanonicalDialogUri(remoteFromUri, "remoteFromUri");
            remoteFromTag = requireVisibleAscii(remoteFromTag, "remoteFromTag", 128);
            localToUri = requireCanonicalDialogUri(localToUri, "localToUri");
            localToTag = requireVisibleAscii(localToTag, "localToTag", 128);
            requestUri = requireCanonicalDialogUri(requestUri, "requestUri");
            remoteContactUri = requireCanonicalDialogUri(remoteContactUri, "remoteContactUri");
            remoteSipHost = requireCanonicalSafeIpLiteral(remoteSipHost, "remoteSipHost");
            requirePort(remoteSipPort, "remoteSipPort", false);
            remoteSipTransport = requireUdp(remoteSipTransport, "remoteSipTransport");
            requireSipCseq(cseq, "cseq");
        }
    }

    public record LocalByePreparation(LocalByePreparationStatus status,
                                      long cseq, String branch) {
        private static LocalByePreparation of(LocalByePreparationStatus status,
                                              long cseq, String branch) {
            return new LocalByePreparation(Objects.requireNonNull(status, "status"), cseq, branch);
        }
    }

    /** Immutable, credential-free scalar snapshot produced by the strict INVITE validator. */
    public record ResourceBinding(
            String inviteCallId,
            String remoteFromTag,
            String localToTag,
            long originalInviteCseq,
            long remoteDialogCseq,
            long localDialogCseq,
            String remoteContactUri,
            String remoteFromUri,
            String localToUri,
            String localContactUri,
            String remoteSipHost,
            int remoteSipPort,
            String remoteSipTransport,
            String localSipId,
            String localSipHost,
            String localRtpHost,
            String offerSdpSha256,
            int localSipPort,
            String localSipDomain,
            String localSipTransport,
            String mediaIdentification,
            String ssrc,
            String peerSsrc,
            int localRtpPort,
            String remoteRtpHost,
            int remoteRtpPort,
            int payloadType,
            boolean tcp,
            boolean tcpActive,
            boolean onlyAudio,
            boolean broadcastPushAfterAck,
            boolean talkUsePs) {

        public ResourceBinding {
            inviteCallId = requireVisibleAscii(inviteCallId, "inviteCallId", 256);
            remoteFromTag = requireVisibleAscii(remoteFromTag, "remoteFromTag", 128);
            localToTag = requireVisibleAscii(localToTag, "localToTag", 128);
            requireSipCseq(originalInviteCseq, "originalInviteCseq");
            requireSipCseq(remoteDialogCseq, "remoteDialogCseq");
            requireSipCseq(localDialogCseq, "localDialogCseq");
            if (remoteDialogCseq != originalInviteCseq) {
                throw new IllegalArgumentException(
                        "remoteDialogCseq must equal the original INVITE CSeq");
            }
            remoteContactUri = requireCanonicalDialogUri(remoteContactUri, "remoteContactUri");
            remoteFromUri = requireCanonicalDialogUri(remoteFromUri, "remoteFromUri");
            localToUri = requireCanonicalDialogUri(localToUri, "localToUri");
            localContactUri = requireCanonicalDialogUri(localContactUri, "localContactUri");
            remoteSipHost = requireCanonicalSafeIpLiteral(remoteSipHost, "remoteSipHost");
            requirePort(remoteSipPort, "remoteSipPort", false);
            remoteSipTransport = requireUdp(remoteSipTransport, "remoteSipTransport");
            localSipId = requireAsciiDigits(localSipId, "localSipId", 128);
            localSipHost = requireCanonicalSafeIpLiteral(localSipHost, "localSipHost");
            localRtpHost = requireCanonicalSafeIpLiteral(localRtpHost, "localRtpHost");
            offerSdpSha256 = requireSha256Hex(offerSdpSha256, "offerSdpSha256");
            requirePort(localSipPort, "localSipPort", false);
            localSipDomain = requireAsciiDigits(localSipDomain, "localSipDomain", 128);
            localSipTransport = requireUdp(localSipTransport, "localSipTransport");
            mediaIdentification = ZlmHookMediaIdentityValidator
                    .require(mediaIdentification).mediaIdentification();
            ssrc = requireRealtimeSsrc(ssrc, "ssrc");
            peerSsrc = StrUtil.isNotBlank(peerSsrc) ? requireRealtimeSsrc(peerSsrc, "peerSsrc") : null;
            requirePort(localRtpPort, "localRtpPort", true);
            remoteRtpHost = requireCanonicalSafeIpLiteral(remoteRtpHost, "remoteRtpHost");
            if (!remoteSipHost.equals(remoteRtpHost)) {
                throw new IllegalArgumentException(
                        "remote SIP peer and RTP target must be the same IP literal");
            }
            requirePort(remoteRtpPort, "remoteRtpPort", false);
            if (payloadType != 8 || tcp || tcpActive || !onlyAudio) {
                throw new IllegalArgumentException(
                        "initial talk resources require UDP PCMA/PT8 onlyAudio");
            }
            validateDialogUriRoleConsistency(parseCanonicalDialogUri(
                    remoteContactUri, "remoteContactUri"), parseCanonicalDialogUri(
                    remoteFromUri, "remoteFromUri"), parseCanonicalDialogUri(
                    localToUri, "localToUri"), parseCanonicalDialogUri(
                    localContactUri, "localContactUri"), null, localSipId,
                    remoteSipHost, remoteSipPort, remoteSipTransport,
                    localSipHost, localSipPort, localSipTransport);
        }

    }

    public record AckBinding(String inviteCallId,
                             String remoteFromTag,
                             String localToTag,
                             long inviteCseq,
                             String remoteSipHost,
                             int remoteSipPort,
                             String remoteSipTransport) {
        public AckBinding {
            inviteCallId = requireVisibleAscii(inviteCallId, "inviteCallId", 256);
            remoteFromTag = requireVisibleAscii(remoteFromTag, "remoteFromTag", 128);
            localToTag = requireVisibleAscii(localToTag, "localToTag", 128);
            requireSipCseq(inviteCseq, "inviteCseq");
            remoteSipHost = requireCanonicalSafeIpLiteral(remoteSipHost, "remoteSipHost");
            requirePort(remoteSipPort, "remoteSipPort", false);
            remoteSipTransport = requireUdp(remoteSipTransport, "remoteSipTransport");
        }
    }

    private record StartClaimResult(AudioBroadcastSession session, boolean shouldStartRtp) {
    }

    private record RecoverySyncResult(AudioBroadcastSession snapshot,
                                      boolean writeUncertain) {
        private RecoverySyncResult {
            snapshot = copySession(Objects.requireNonNull(snapshot, "snapshot"));
        }

        @Override
        public AudioBroadcastSession snapshot() {
            return copySession(snapshot);
        }
    }

    private record SessionPersistResult(boolean sessionApplied,
                                        boolean ownerValid,
                                        AudioBroadcastSession authoritative,
                                        boolean exactReplacement) {
        private static SessionPersistResult applied(AudioBroadcastSession authoritative,
                                                    boolean exactReplacement) {
            return new SessionPersistResult(true, true,
                    authoritative == null ? null : copySession(authoritative),
                    exactReplacement);
        }

        private static SessionPersistResult appliedUnproven() {
            return new SessionPersistResult(true, false, null, false);
        }

        private static SessionPersistResult stale() {
            return new SessionPersistResult(false, false, null, false);
        }

        @Override
        public AudioBroadcastSession authoritative() {
            return authoritative == null ? null : copySession(authoritative);
        }
    }

    public record TalkPublishAuthorization(AudioBroadcastSession session,
                                           boolean authorized,
                                           boolean shouldStartRtp) {
        private static TalkPublishAuthorization denied() {
            return new TalkPublishAuthorization(null, false, false);
        }
    }

    private enum Barrier {
        PUBLISH,
        DEVICE
    }

    private enum DialogTransition {
        NONE, REMOTE_BYE, PREPARE_LOCAL_BYE, DISPATCH_LOCAL_BYE
    }

    private enum PublishTokenStatus {
        AVAILABLE,
        RESERVED,
        COMMITTED,
        GRANTED
    }

    /** Existing owner without a provable projection is an unavailable admission state, never absence. */
    private static final class OwnerResolutionUncertain extends IllegalStateException {
    }

    /** Encoded into the token key; verifier/attempt/deadline are not bearer credentials. */
    private record PublishTokenState(PublishTokenStatus status,
                                     String verifier,
                                     String attemptId,
                                     long deadlineMillis) {
        private static PublishTokenState available(String verifier) {
            return new PublishTokenState(PublishTokenStatus.AVAILABLE, verifier, null, 0L);
        }

        private static PublishTokenState reserved(String verifier, String attemptId, long deadlineMillis) {
            return new PublishTokenState(PublishTokenStatus.RESERVED, verifier, attemptId, deadlineMillis);
        }

        private static PublishTokenState committed(String verifier, String attemptId) {
            return new PublishTokenState(PublishTokenStatus.COMMITTED, verifier, attemptId, 0L);
        }

        private static PublishTokenState granted(String verifier, String attemptId) {
            return new PublishTokenState(PublishTokenStatus.GRANTED, verifier, attemptId, 0L);
        }

        private String encode() {
            return switch (status) {
                case AVAILABLE -> "v1|AVAILABLE|" + verifier;
                case RESERVED -> "v1|RESERVED|" + verifier + "|" + attemptId + "|" + deadlineMillis;
                case COMMITTED -> "v1|COMMITTED|" + verifier + "|" + attemptId;
                case GRANTED -> "v1|GRANTED|" + verifier + "|" + attemptId;
            };
        }

        private static PublishTokenState decode(String encoded) {
            if (!StrUtil.isNotBlank(encoded)) {
                return null;
            }
            String[] parts = encoded.split("\\|", -1);
            try {
                if (parts.length == 3 && "v1".equals(parts[0]) && "AVAILABLE".equals(parts[1])
                        && isVerifier(parts[2])) {
                    return available(parts[2]);
                }
                if (parts.length == 5 && "v1".equals(parts[0]) && "RESERVED".equals(parts[1])
                        && isVerifier(parts[2]) && StrUtil.isNotBlank(parts[3])) {
                    long deadline = Long.parseLong(parts[4]);
                    return deadline > 0L ? reserved(parts[2], parts[3], deadline) : null;
                }
                if (parts.length == 4 && "v1".equals(parts[0]) && "COMMITTED".equals(parts[1])
                        && isVerifier(parts[2]) && StrUtil.isNotBlank(parts[3])) {
                    return committed(parts[2], parts[3]);
                }
                if (parts.length == 4 && "v1".equals(parts[0]) && "GRANTED".equals(parts[1])
                        && isVerifier(parts[2]) && StrUtil.isNotBlank(parts[3])) {
                    return granted(parts[2], parts[3]);
                }
            } catch (NumberFormatException malformedDeadline) {
                return null;
            }
            return null;
        }

        private static boolean isVerifier(String value) {
            if (value == null || value.length() != 64) {
                return false;
            }
            for (int index = 0; index < value.length(); index++) {
                char character = value.charAt(index);
                if (!((character >= '0' && character <= '9')
                        || (character >= 'a' && character <= 'f'))) {
                    return false;
                }
            }
            return true;
        }
    }

    private static final class SessionFenceLostException extends IllegalStateException {
        private SessionFenceLostException(String message) {
            super(message);
        }
    }

    private static final class RedisStore implements Store {
        private final RedisOps redisOps;
        private final RedisTemplate<String, Object> objects;
        private final StringRedisTemplate strings;
        private final Object hashScanLock = new Object();
        private final Map<String, String> hashScanCursors = new ConcurrentHashMap<>();
        private final Map<String, List<Map.Entry<String, String>>> hashScanPending =
                new ConcurrentHashMap<>();

        private RedisStore(RedisOps redisOps) {
            this.redisOps = Objects.requireNonNull(redisOps, "redisOps");
            this.objects = Objects.requireNonNull(redisOps.getRedisTemplate(), "redisTemplate");
            this.strings = Objects.requireNonNull(redisOps.getStringRedisTemplate(), "stringRedisTemplate");
        }

        @Override
        public boolean putIfAbsent(String key, String value, Duration ttl) {
            return Boolean.TRUE.equals(strings.opsForValue().setIfAbsent(key, value, ttl));
        }

        @Override
        public boolean putObjectIfAbsent(String key, AudioBroadcastSession value, Duration ttl) {
            return Boolean.TRUE.equals(objects.opsForValue().setIfAbsent(key, value, ttl));
        }

        @Override
        public void put(String key, Object value, Duration ttl) {
            if (value instanceof String stringValue) {
                strings.opsForValue().set(key, stringValue, ttl);
            } else {
                redisOps.setEx(key, value, ttl);
            }
        }

        @Override
        public Object getObject(String key) {
            CacheResult<Object> result = redisOps.get(key);
            return result == null ? null : result.getRawValue();
        }

        @Override
        public String getString(String key) {
            return strings.opsForValue().get(key);
        }

        @Override
        public boolean compareAndDelete(String key, String expectedValue) {
            RedisSerializer<String> serializer = strings.getStringSerializer();
            return Boolean.TRUE.equals(strings.execute((RedisCallback<Boolean>) connection ->
                    connection.eval(serializer.serialize(COMPARE_AND_DELETE_SCRIPT), ReturnType.BOOLEAN, 1,
                            serializer.serialize(key), serializer.serialize(expectedValue))));
        }

        @Override
        public boolean compareAndExpire(String key, String expectedValue, Duration ttl) {
            RedisSerializer<String> serializer = strings.getStringSerializer();
            return Boolean.TRUE.equals(strings.execute((RedisCallback<Boolean>) connection ->
                    connection.eval(serializer.serialize(COMPARE_AND_EXPIRE_SCRIPT), ReturnType.BOOLEAN, 1,
                            serializer.serialize(key), serializer.serialize(expectedValue),
                            serializer.serialize(String.valueOf(ttl.toMillis())))));
        }

        @Override
        public boolean compareAndSet(String key, String expectedValue, String replacementValue) {
            RedisSerializer<String> serializer = strings.getStringSerializer();
            return Boolean.TRUE.equals(strings.execute((RedisCallback<Boolean>) connection ->
                    connection.eval(serializer.serialize(COMPARE_AND_SET_SCRIPT), ReturnType.BOOLEAN, 1,
                            serializer.serialize(key), serializer.serialize(expectedValue),
                            serializer.serialize(replacementValue))));
        }

        @Override
        @SuppressWarnings("unchecked")
        public boolean compareAndSetSession(String key,
                                            AudioBroadcastSession expectedValue,
                                            AudioBroadcastSession replacementValue,
                                            Duration ttl) {
            RedisSerializer<String> keySerializer = (RedisSerializer<String>) objects.getKeySerializer();
            RedisSerializer<Object> valueSerializer =
                    (RedisSerializer<Object>) objects.getValueSerializer();
            RedisSerializer<String> argumentSerializer = strings.getStringSerializer();
            return Boolean.TRUE.equals(objects.execute((RedisCallback<Boolean>) connection ->
                    connection.eval(argumentSerializer.serialize(COMPARE_AND_SET_SESSION_SCRIPT),
                            ReturnType.BOOLEAN, 1,
                            keySerializer.serialize(key),
                            valueSerializer.serialize(expectedValue),
                            valueSerializer.serialize(replacementValue),
                            argumentSerializer.serialize(String.valueOf(ttl.toMillis())))));
        }

        @Override
        @SuppressWarnings("unchecked")
        public boolean compareAndDeleteSession(String key,
                                               AudioBroadcastSession expectedValue) {
            RedisSerializer<String> keySerializer =
                    (RedisSerializer<String>) objects.getKeySerializer();
            RedisSerializer<Object> valueSerializer =
                    (RedisSerializer<Object>) objects.getValueSerializer();
            RedisSerializer<String> scriptSerializer = strings.getStringSerializer();
            return Boolean.TRUE.equals(objects.execute((RedisCallback<Boolean>) connection ->
                    connection.eval(scriptSerializer.serialize(COMPARE_AND_DELETE_SESSION_SCRIPT),
                            ReturnType.BOOLEAN, 1,
                            keySerializer.serialize(key),
                            valueSerializer.serialize(expectedValue))));
        }

        @Override
        public void delete(String key) {
            redisOps.del(key);
        }

        @Override
        public boolean expire(String key, Duration ttl) {
            return Boolean.TRUE.equals(redisOps.expire(key, ttl));
        }

        @Override
        public long incrementPersistent(String key) {
            RedisSerializer<String> serializer = strings.getStringSerializer();
            Object raw = strings.execute((RedisCallback<Object>) connection ->
                    connection.eval(serializer.serialize(INCREMENT_PERSISTENT_SCRIPT),
                            ReturnType.INTEGER, 1, serializer.serialize(key)));
            if (!(raw instanceof Number number)) {
                throw new IllegalStateException("Redis INCR returned no integer");
            }
            return number.longValue();
        }

        @Override
        public boolean registerTenant(String registryKey, long tenantId,
                                      long registeredAtEpochMillis) {
            return evalBoolean(REGISTER_TENANT_SCRIPT, registryKey,
                    Long.toString(tenantId), Long.toString(registeredAtEpochMillis));
        }

        @Override
        public boolean isTenantRegistered(String registryKey, long tenantId) {
            Object raw = strings.opsForHash().get(registryKey, Long.toString(tenantId));
            return raw != null && asciiNonNegative(String.valueOf(raw));
        }

        @Override
        public List<Long> listTenantIds(String registryKey, int limit) {
            List<Long> selected = new ArrayList<>(limit);
            for (Map.Entry<String, String> entry : scanHashPage(
                    registryKey, limit)) {
                if (!asciiPositive(entry.getKey()) || !asciiNonNegative(entry.getValue())) {
                    continue;
                }
                try {
                    long tenantId = Long.parseLong(entry.getKey());
                    if (tenantId > 0L) selected.add(tenantId);
                } catch (NumberFormatException ignored) {
                    // Corrupt append-only entries remain for operator inspection.
                }
            }
            return selected.stream().distinct().sorted().toList();
        }

        @Override
        public PersistentCreationStatus beginRecovery(String recoveryKey, String dueKey,
                                                       String sessionId,
                                                       AudioBroadcastSession snapshot,
                                                       long nextActionEpochMillis) {
            String encoded = JSON.toJSONString(snapshot);
            long result = evalInteger(BEGIN_RECOVERY_SCRIPT, recoveryKey,
                    persistentSessionField(sessionId), encoded,
                    persistentDeviceField(snapshot.getDeviceIdentification()),
                    persistentChannelField(snapshot.getDeviceIdentification(),
                            snapshot.getChannelIdentification()),
                    persistentPlayField(snapshot.getPlayCallId()),
                    persistentNotifyField(snapshot.getDeviceIdentification(),
                            snapshot.getBroadcastSn()),
                    sessionId);
            PersistentCreationStatus status = switch ((int) result) {
                case 0 -> PersistentCreationStatus.CREATED;
                case 1 -> PersistentCreationStatus.SESSION_CONFLICT;
                case 2 -> PersistentCreationStatus.DEVICE_BUSY;
                case 3 -> PersistentCreationStatus.CHANNEL_BUSY;
                case 4 -> PersistentCreationStatus.INDEX_BUSY;
                default -> throw new IllegalStateException(
                        "Redis audio creation claim returned an invalid status");
            };
            if (status != PersistentCreationStatus.CREATED) return status;
            RuntimeException scheduleFailure = null;
            try {
                if (scheduleDue(dueKey, sessionId, nextActionEpochMillis)) {
                    return PersistentCreationStatus.CREATED;
                }
            } catch (RuntimeException uncertain) {
                scheduleFailure = uncertain;
                try {
                    if (Objects.equals(nextActionEpochMillis, getDueScore(dueKey, sessionId))
                            && Objects.equals(snapshot, getRecovery(recoveryKey, sessionId))) {
                        return PersistentCreationStatus.CREATED;
                    }
                } catch (RuntimeException confirmationFailure) {
                    uncertain.addSuppressed(confirmationFailure);
                }
            }
            boolean compensated = evalBoolean(COMPENSATE_CREATION_RECOVERY_SCRIPT, recoveryKey,
                    persistentSessionField(sessionId), encoded,
                    persistentDeviceField(snapshot.getDeviceIdentification()),
                    persistentChannelField(snapshot.getDeviceIdentification(),
                            snapshot.getChannelIdentification()),
                    persistentPlayField(snapshot.getPlayCallId()),
                    persistentNotifyField(snapshot.getDeviceIdentification(),
                            snapshot.getBroadcastSn()), sessionId);
            if (!compensated) {
                IllegalStateException unproven = new IllegalStateException(
                        "audio persistent creation claim could not be compensated");
                if (scheduleFailure != null) unproven.addSuppressed(scheduleFailure);
                throw unproven;
            }
            if (scheduleFailure != null) throw scheduleFailure;
            throw new IllegalStateException("audio recovery due could not be scheduled");
        }

        @Override
        public String getPersistentOwner(String recoveryKey, String ownerField) {
            Object raw = strings.opsForHash().get(recoveryKey, ownerField);
            return raw == null ? null : String.valueOf(raw);
        }

        @Override
        public ResourceOwnerClaimStatus claimResourceOwners(
                String recoveryKey, AudioBroadcastSession expected,
                String inviteCallId, String mediaIdentification, String ssrc) {
            long result = evalInteger(CLAIM_RESOURCE_OWNERS_SCRIPT, recoveryKey,
                    persistentSessionField(expected.getSessionId()), JSON.toJSONString(expected),
                    persistentCallField(inviteCallId),
                    persistentSenderField(mediaIdentification, ssrc),
                    expected.getSessionId());
            return switch ((int) result) {
                case 0 -> ResourceOwnerClaimStatus.CLAIMED;
                case 1 -> ResourceOwnerClaimStatus.CONFLICT;
                case 2 -> ResourceOwnerClaimStatus.STALE;
                default -> throw new IllegalStateException(
                        "Redis audio resource claim returned an invalid status");
            };
        }

        @Override
        public boolean releaseResourceOwners(String recoveryKey,
                                             AudioBroadcastSession expected,
                                             String inviteCallId,
                                             String mediaIdentification,
                                             String ssrc) {
            return evalBoolean(RELEASE_RESOURCE_OWNERS_SCRIPT, recoveryKey,
                    persistentSessionField(expected.getSessionId()), JSON.toJSONString(expected),
                    persistentCallField(inviteCallId),
                    persistentSenderField(mediaIdentification, ssrc),
                    expected.getSessionId());
        }

        @Override
        public AudioBroadcastSession getRecovery(String recoveryKey, String sessionId) {
            Object raw = strings.opsForHash().get(
                    recoveryKey, persistentSessionField(sessionId));
            if (raw == null) return null;
            try {
                AudioBroadcastSession snapshot = JSON.parseObject(
                        String.valueOf(raw), AudioBroadcastSession.class);
                if (snapshot == null) {
                    throw new CorruptRecoverySnapshotException(
                            "audio recovery JSON is null");
                }
                return snapshot;
            } catch (CorruptRecoverySnapshotException corrupt) {
                throw corrupt;
            } catch (RuntimeException corrupt) {
                throw new CorruptRecoverySnapshotException(
                        "audio recovery JSON is corrupt", corrupt);
            }
        }

        @Override
        public Long getDueScore(String dueKey, String sessionId) {
            Double score = strings.opsForZSet().score(dueKey, sessionId);
            if (score == null || !Double.isFinite(score)
                    || score < 0D || score > Long.MAX_VALUE
                    || score != Math.rint(score)) {
                return null;
            }
            return score.longValue();
        }

        @Override
        public boolean compareAndSetRecovery(String recoveryKey, String dueKey,
                                             String sessionId,
                                             AudioBroadcastSession expected,
                                             AudioBroadcastSession replacement,
                                             long nextActionEpochMillis) {
            boolean replaced = evalBoolean(COMPARE_AND_SET_RECOVERY_SCRIPT,
                    recoveryKey, persistentSessionField(sessionId), JSON.toJSONString(expected),
                    JSON.toJSONString(replacement));
            return replaced && scheduleDue(dueKey, sessionId, nextActionEpochMillis);
        }

        @Override
        public boolean compareAndSetRecoverySnapshot(String recoveryKey, String sessionId,
                                                     AudioBroadcastSession expected,
                                                     AudioBroadcastSession replacement) {
            return evalBoolean(COMPARE_AND_SET_RECOVERY_SCRIPT,
                    recoveryKey, persistentSessionField(sessionId), JSON.toJSONString(expected),
                    JSON.toJSONString(replacement));
        }

        @Override
        public List<StoreDueReference> listDue(String dueKey, long nowEpochMillis, int limit) {
            var tuples = strings.opsForZSet().rangeByScoreWithScores(
                    dueKey, 0D, nowEpochMillis, 0L, limit);
            if (tuples == null || tuples.isEmpty()) return List.of();
            List<StoreDueReference> due = new ArrayList<>(Math.min(limit, tuples.size()));
            for (ZSetOperations.TypedTuple<String> tuple : tuples) {
                String sessionId = tuple.getValue();
                Double score = tuple.getScore();
                if (!StrUtil.isNotBlank(sessionId) || score == null || !Double.isFinite(score)
                        || score <= 0D || score != Math.rint(score)
                        || score > Long.MAX_VALUE) {
                    if (sessionId != null && score != null && Double.isFinite(score)) {
                        removeDueIfRawScore(dueKey, sessionId, score);
                    }
                    continue;
                }
                due.add(new StoreDueReference(sessionId, score.longValue()));
                if (due.size() == limit) break;
            }
            return due;
        }

        @Override
        public List<String> listRecoverySessionIds(String recoveryKey, int limit) {
            return scanRecoveryHashPage(recoveryKey, limit).stream()
                    .map(Map.Entry::getKey)
                    .map(AudioBroadcastManager::persistentSessionIdFromField)
                    .filter(Objects::nonNull)
                    .limit(limit)
                    .toList();
        }

        @Override
        public boolean scheduleDue(String dueKey, String sessionId,
                                   long nextActionEpochMillis) {
            strings.opsForZSet().add(dueKey, sessionId, nextActionEpochMillis);
            strings.persist(dueKey);
            Long observed = getDueScore(dueKey, sessionId);
            return Objects.equals(nextActionEpochMillis, observed);
        }

        @Override
        public boolean removeDueIfScore(String dueKey, String sessionId,
                                        long expectedNextActionEpochMillis) {
            return evalBoolean(REMOVE_DUE_IF_SCORE_SCRIPT, dueKey,
                    sessionId, Long.toString(expectedNextActionEpochMillis));
        }

        @Override
        public boolean removeDueIfRawScore(String dueKey, String sessionId,
                                           double expectedScore) {
            if (!Double.isFinite(expectedScore)) return false;
            return evalBoolean(REMOVE_DUE_IF_SCORE_SCRIPT, dueKey,
                    sessionId, Double.toString(expectedScore));
        }

        @Override
        public boolean replaceDueIfScore(String dueKey, String sessionId,
                                         long expectedNextActionEpochMillis,
                                         long replacementNextActionEpochMillis) {
            return evalBoolean(REPLACE_DUE_IF_SCORE_SCRIPT, dueKey, sessionId,
                    Long.toString(expectedNextActionEpochMillis),
                    Long.toString(replacementNextActionEpochMillis));
        }

        @Override
        public boolean rescheduleRecovery(String recoveryKey, String dueKey,
                                          String sessionId,
                                          AudioBroadcastSession expected,
                                          AudioBroadcastSession replacement) {
            boolean replaced = evalBoolean(RESCHEDULE_RECOVERY_SCRIPT,
                    recoveryKey, persistentSessionField(sessionId), JSON.toJSONString(expected),
                    JSON.toJSONString(replacement));
            return replaced && scheduleDue(dueKey, sessionId,
                    replacement.getNextActionEpochMillis());
        }

        @Override
        public boolean completeRecovery(String recoveryKey, String dueKey,
                                        String sessionId,
                                        AudioBroadcastSession expected) {
            List<String> ownerArguments = persistentOwnerCompletionArguments(expected);
            String[] arguments = new String[2 + ownerArguments.size()];
            arguments[0] = persistentSessionField(sessionId);
            arguments[1] = JSON.toJSONString(expected);
            for (int index = 0; index < ownerArguments.size(); index++) {
                arguments[index + 2] = ownerArguments.get(index);
            }
            boolean removed = evalBoolean(COMPLETE_RECOVERY_SCRIPT,
                    recoveryKey, arguments);
            if (removed) {
                removeDueIfScore(dueKey, sessionId,
                        expected.getNextActionEpochMillis());
            }
            return removed;
        }

        private boolean evalBoolean(String script, String key, String... arguments) {
            Object raw = eval(script, ReturnType.BOOLEAN, new String[]{key}, arguments);
            return raw instanceof Boolean value ? value
                    : raw instanceof Number number && number.longValue() != 0L;
        }

        private long evalInteger(String script, String key, String... arguments) {
            Object raw = eval(script, ReturnType.INTEGER, new String[]{key}, arguments);
            if (!(raw instanceof Number number)) {
                throw new IllegalStateException("Redis Lua did not return an integer");
            }
            return number.longValue();
        }

        private List<?> evalMulti(String script, String key, String... arguments) {
            Object raw = eval(script, ReturnType.MULTI, new String[]{key}, arguments);
            if (!(raw instanceof List<?> values)) {
                throw new IllegalStateException("Redis Lua did not return a list");
            }
            return values;
        }

        private List<Map.Entry<String, String>> scanHashPage(String key, int limit) {
            synchronized (hashScanLock) {
                List<Map.Entry<String, String>> available = hashScanPending
                        .getOrDefault(key, List.of());
                String cursor = hashScanCursors.getOrDefault(key, "0");
                String nextCursor = cursor;
                if (available.isEmpty()) {
                    RawHashScan scan = parseHashScan(evalMulti(
                            HASH_SCAN_SCRIPT, key, cursor, Integer.toString(limit)));
                    available = scan.entries();
                    nextCursor = scan.nextCursor();
                }
                int end = Math.min(available.size(), limit);
                List<Map.Entry<String, String>> selected = List.copyOf(
                        available.subList(0, end));
                List<Map.Entry<String, String>> pending = end == available.size()
                        ? List.of() : List.copyOf(available.subList(end, available.size()));
                if (pending.isEmpty()) {
                    hashScanPending.remove(key);
                } else {
                    hashScanPending.put(key, pending);
                }
                if (pending.isEmpty() && "0".equals(nextCursor)) {
                    hashScanCursors.remove(key);
                } else {
                    hashScanCursors.put(key, nextCursor);
                }
                return selected;
            }
        }

        private List<Map.Entry<String, String>> scanRecoveryHashPage(String key, int limit) {
            synchronized (hashScanLock) {
                String cursorKey = "recovery:" + key;
                List<Map.Entry<String, String>> available = hashScanPending
                        .getOrDefault(cursorKey, List.of());
                String cursor = hashScanCursors.getOrDefault(cursorKey, "0");
                String nextCursor = cursor;
                if (available.isEmpty()) {
                    RawHashScan scan = parseHashScan(evalMulti(
                            RECOVERY_HASH_SCAN_SCRIPT, key, cursor, Integer.toString(limit)));
                    available = scan.entries();
                    nextCursor = scan.nextCursor();
                }
                int end = Math.min(available.size(), limit);
                List<Map.Entry<String, String>> selected = List.copyOf(
                        available.subList(0, end));
                List<Map.Entry<String, String>> pending = end == available.size()
                        ? List.of() : List.copyOf(available.subList(end, available.size()));
                if (pending.isEmpty()) hashScanPending.remove(cursorKey);
                else hashScanPending.put(cursorKey, pending);
                if (pending.isEmpty() && "0".equals(nextCursor)) {
                    hashScanCursors.remove(cursorKey);
                } else {
                    hashScanCursors.put(cursorKey, nextCursor);
                }
                return selected;
            }
        }

        private Object eval(String script, ReturnType returnType,
                            String[] keys, String[] arguments) {
            RedisSerializer<String> serializer = strings.getStringSerializer();
            byte[][] keysAndArgs = new byte[keys.length + arguments.length][];
            int offset = 0;
            for (String key : keys) keysAndArgs[offset++] = serializer.serialize(key);
            for (String argument : arguments) {
                keysAndArgs[offset++] = serializer.serialize(argument);
            }
            return strings.execute((RedisCallback<Object>) connection -> connection.eval(
                    serializer.serialize(script), returnType, keys.length, keysAndArgs));
        }

        private RawHashScan parseHashScan(List<?> raw) {
            if (raw.size() != 2) {
                throw new IllegalStateException("Redis HSCAN returned malformed result");
            }
            String nextCursor = text(raw.get(0));
            if (!asciiNonNegative(nextCursor)) {
                throw new IllegalStateException("Redis HSCAN cursor is corrupt");
            }
            Object payload = raw.get(1);
            if (!(payload instanceof List<?> values)) {
                throw new IllegalStateException("Redis HSCAN payload is corrupt");
            }
            List<Map.Entry<String, String>> entries = new ArrayList<>();
            if (!values.isEmpty() && values.getFirst() instanceof Map.Entry<?, ?>) {
                for (Object rawEntry : values) {
                    Map.Entry<?, ?> entry = (Map.Entry<?, ?>) rawEntry;
                    entries.add(Map.entry(text(entry.getKey()), text(entry.getValue())));
                }
            } else {
                if ((values.size() & 1) != 0) {
                    throw new IllegalStateException("Redis HSCAN field/value payload is odd");
                }
                for (int index = 0; index < values.size(); index += 2) {
                    entries.add(Map.entry(text(values.get(index)), text(values.get(index + 1))));
                }
            }
            return new RawHashScan(nextCursor, entries);
        }

        private static String text(Object value) {
            return value instanceof byte[] bytes
                    ? new String(bytes, StandardCharsets.UTF_8) : String.valueOf(value);
        }

        private static boolean asciiPositive(String value) {
            if (!StrUtil.isNotBlank(value) || value.charAt(0) < '1' || value.charAt(0) > '9') {
                return false;
            }
            for (int index = 1; index < value.length(); index++) {
                char character = value.charAt(index);
                if (character < '0' || character > '9') return false;
            }
            return true;
        }

        private static boolean asciiNonNegative(String value) {
            if (!StrUtil.isNotBlank(value)) return false;
            for (int index = 0; index < value.length(); index++) {
                char character = value.charAt(index);
                if (character < '0' || character > '9') return false;
            }
            return true;
        }

        private record RawHashScan(String nextCursor,
                                   List<Map.Entry<String, String>> entries) {
        }
    }
}
