package com.mqttsnet.thinglinks.video.manager.hook;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONWriter;
import com.alibaba.fastjson2.JSONObject;
import com.mqttsnet.basic.cache.lock.DistributedLock;
import com.mqttsnet.basic.cache.redis2.CacheResult;
import com.mqttsnet.basic.cache.repository.CachePlusOps;
import com.mqttsnet.basic.model.cache.CacheHashKey;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.thinglinks.common.cache.video.media.MediaServerHookCredentialCacheKeyBuilder;
import com.mqttsnet.thinglinks.common.lock.video.VideoLockKeyBuilder;
import com.mqttsnet.thinglinks.video.cache.ZlmHookCredentialCacheVO;
import com.mqttsnet.thinglinks.video.enumeration.hook.ZlmHookCredentialStatus;
import com.mqttsnet.thinglinks.video.service.support.ZlmHookTokenService;
import com.mqttsnet.thinglinks.video.service.support.ZlmHookMediaIdentityValidator;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.connection.ReturnType;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Global, persistent per-ZLM Hook credential registry.
 *
 * <p>Values contain only a SHA-256 verifier of the derived HMAC token and owner metadata;
 * neither the replayable Hook token nor the raw ZLM secret is persisted. Redis failures
 * intentionally propagate to the caller.</p>
 */
@Slf4j
@Component
public class ZlmHookCredentialManager {

    private static final int OWNER_CAS_ATTEMPTS = 5;
    private static final int MAX_SERIALIZED_LENGTH = 4096;
    private static final Set<String> SERIALIZED_FIELDS = Set.of(
            "mediaIdentification", "tenantId", "createdOrgId",
            "hookTokenVerifier", "status", "updatedAt");

    private final Store store;
    private final ZlmHookTokenService tokenService;
    private final Clock clock;

    @Autowired
    public ZlmHookCredentialManager(CachePlusOps cachePlusOps,
                                    DistributedLock distributedLock,
                                    ZlmHookTokenService tokenService) {
        this(new RedisStore(cachePlusOps, distributedLock), tokenService, System::currentTimeMillis);
    }

    ZlmHookCredentialManager(Store store, ZlmHookTokenService tokenService, Clock clock) {
        this.store = Objects.requireNonNull(store, "store");
        this.tokenService = Objects.requireNonNull(tokenService, "tokenService");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * Creates or rotates one owner-preserving PENDING credential. A different tenant or
     * organization can never take over an existing media field. {@code createdOrgId} may be
     * null when the creating account has no organization; it is then compared as an empty owner. Rotating to a new token
     * immediately invalidates the old verifier and keeps the new token rejected until
     * {@link #activate} succeeds.
     */
    public ZlmHookCredentialCacheVO putPending(String mediaIdentification,
                                               long tenantId,
                                               Long createdOrgId,
                                               String hookToken) {
        String media = requireOwnedMediaIdentification(mediaIdentification, tenantId);
        String token = requireCanonicalToken(hookToken);
        String verifier = tokenService.deriveVerifier(token);
        ZlmHookCredentialCacheVO pending = ZlmHookCredentialCacheVO.builder()
                .mediaIdentification(media)
                .tenantId(tenantId)
                .createdOrgId(createdOrgId)
                .hookTokenVerifier(verifier)
                .status(ZlmHookCredentialStatus.PENDING)
                .updatedAt(requireTimestamp(clock.millis()))
                .build();
        String replacement = serialize(pending);
        for (int attempt = 0; attempt < OWNER_CAS_ATTEMPTS; attempt++) {
            String currentRaw = store.getRaw(media);
            if (currentRaw != null) {
                ZlmHookCredentialCacheVO current = deserialize(media, currentRaw);
                if (!sameIdentityOwner(current, media, tenantId, createdOrgId)) {
                    throw new IllegalStateException("ZLM Hook credential owner mismatch");
                }
            }
            try {
                if (store.compareAndSetRaw(media, currentRaw, replacement)) {
                    return copy(pending);
                }
            } catch (RuntimeException uncertainWrite) {
                if (Objects.equals(replacement, store.getRaw(media))) {
                    return copy(pending);
                }
                throw uncertainWrite;
            }
        }
        throw new IllegalStateException("ZLM Hook credential changed concurrently");
    }

    /** Activates only the exact media/tenant/org/token owner; repeated exact activation is idempotent. */
    public boolean activate(String mediaIdentification,
                            long tenantId,
                            Long createdOrgId,
                            String hookToken) {
        String media = requireOwnedMediaIdentification(mediaIdentification, tenantId);
        String token = requireCanonicalToken(hookToken);
        for (int attempt = 0; attempt < OWNER_CAS_ATTEMPTS; attempt++) {
            String raw = store.getRaw(media);
            if (raw == null) {
                return false;
            }
            ZlmHookCredentialCacheVO current = deserialize(media, raw);
            if (!sameCredentialOwner(current, media, tenantId, createdOrgId, token)) {
                return false;
            }
            if (current.getStatus() == ZlmHookCredentialStatus.ACTIVE) {
                return true;
            }
            ZlmHookCredentialCacheVO active = copy(current);
            active.setStatus(ZlmHookCredentialStatus.ACTIVE);
            active.setUpdatedAt(requireTimestamp(clock.millis()));
            String replacement = serialize(active);
            try {
                if (store.compareAndSetRaw(media, raw, replacement)) {
                    return true;
                }
            } catch (RuntimeException uncertainWrite) {
                if (Objects.equals(replacement, store.getRaw(media))) {
                    return true;
                }
                throw uncertainWrite;
            }
        }
        return false;
    }

    /** Strict direct read. A corrupt stored value is an error, not a cache miss. */
    public ZlmHookCredentialCacheVO get(String mediaIdentification) {
        String media = requireMediaIdentification(mediaIdentification);
        String raw = store.getRaw(media);
        return raw == null ? null : copy(deserialize(media, raw));
    }

    /**
     * Authenticates a Hook before tenant context installation. Only ACTIVE credentials and a
     * canonical constant-time token match return owner metadata.
     */
    public Optional<ZlmHookCredentialCacheVO> authenticateActive(String mediaIdentification,
                                                                 String presentedToken) {
        String media = requireMediaIdentification(mediaIdentification);
        if (!tokenService.isCanonicalToken(presentedToken)) {
            return Optional.empty();
        }
        String raw = store.getRaw(media);
        if (raw == null) {
            return Optional.empty();
        }
        ZlmHookCredentialCacheVO current = deserialize(media, raw);
        if (current.getStatus() != ZlmHookCredentialStatus.ACTIVE
                || !tokenService.matchesVerifier(
                current.getHookTokenVerifier(), presentedToken)) {
            return Optional.empty();
        }
        return Optional.of(copy(current));
    }

    /** Deletes only the exact owner. Missing credentials are already revoked and return true. */
    public boolean revoke(String mediaIdentification,
                          long tenantId,
                          Long createdOrgId,
                          String hookToken) {
        String media = requireOwnedMediaIdentification(mediaIdentification, tenantId);
        String token = requireCanonicalToken(hookToken);
        for (int attempt = 0; attempt < OWNER_CAS_ATTEMPTS; attempt++) {
            String raw = store.getRaw(media);
            if (raw == null) {
                return true;
            }
            ZlmHookCredentialCacheVO current = deserialize(media, raw);
            if (!sameCredentialOwner(current, media, tenantId, createdOrgId, token)) {
                return false;
            }
            try {
                if (store.compareAndDeleteRaw(media, raw)) {
                    return true;
                }
            } catch (RuntimeException uncertainDelete) {
                if (store.getRaw(media) == null) {
                    return true;
                }
                throw uncertainDelete;
            }
        }
        return false;
    }

    /**
     * 属主身份由媒体节点标识、tenantId、组织三者构成。
     *
     * <p>组织必须参与判定。tenantId 早被 mediaIdentification 的 {@code @<tenantId>} 后缀锁死，
     * 同一个 media field 上的合法写入方租户恒等——只比到租户的话，这道校验对同租户的另一个组织
     * 形同虚设，它可以用自己的 token 顶掉别人的凭据，违背 {@link #putPending} 声明的契约。
     *
     * <p>没有组织归属时，写入方与存量数据可能分别是 null 与 0，由 {@link #organizationOwner} 统一视为
     * 同一个空属主，避免据此误判 owner mismatch。所有写入方的组织都取自该节点落库的 created_org_id，
     * 更新流程保留原值，所以正常轮换不会因组织漂移而被拒。
     */
    private static boolean sameIdentityOwner(ZlmHookCredentialCacheVO current,
                                             String mediaIdentification,
                                             long tenantId,
                                             Long createdOrgId) {
        return Objects.equals(mediaIdentification, current.getMediaIdentification())
                && Objects.equals(tenantId, current.getTenantId())
                && Objects.equals(organizationOwner(createdOrgId),
                organizationOwner(current.getCreatedOrgId()));
    }

    /** 没有组织归属（null，或历史数据里的 0 与负数）一律视为同一个空属主。 */
    private static Long organizationOwner(Long createdOrgId) {
        return createdOrgId == null || createdOrgId <= 0L ? null : createdOrgId;
    }

    private boolean sameCredentialOwner(ZlmHookCredentialCacheVO current,
                                        String mediaIdentification,
                                        long tenantId,
                                        Long createdOrgId,
                                        String hookToken) {
        return sameIdentityOwner(current, mediaIdentification, tenantId, createdOrgId)
                && tokenService.matchesVerifier(
                current.getHookTokenVerifier(), hookToken);
    }

    private String requireCanonicalToken(String token) {
        if (!tokenService.isCanonicalToken(token)) {
            throw new IllegalArgumentException(
                    "hookToken must be 64 lowercase hexadecimal characters");
        }
        return token;
    }

    private ZlmHookCredentialCacheVO deserialize(String expectedMedia, String raw) {
        try {
            if (raw == null || raw.isBlank() || raw.length() > MAX_SERIALIZED_LENGTH) {
                throw new IllegalArgumentException("invalid serialized length");
            }
            JSONObject object = JSON.parseObject(raw);
            if (object == null || !SERIALIZED_FIELDS.equals(object.keySet())) {
                throw new IllegalArgumentException("unexpected fields");
            }
            String media = requireJsonString(object.get("mediaIdentification"), "mediaIdentification");
            ZlmHookMediaIdentityValidator.MediaIdentity mediaIdentity =
                    ZlmHookMediaIdentityValidator.require(media);
            if (!Objects.equals(expectedMedia, media)) {
                throw new IllegalArgumentException("field owner mismatch");
            }
            long tenantId = requireJsonPositiveLong(object.get("tenantId"), "tenantId");
            if (tenantId != mediaIdentity.tenantId()) {
                throw new IllegalArgumentException("media tenant owner mismatch");
            }
            Long createdOrgId = readJsonNullableLong(object.get("createdOrgId"), "createdOrgId");
            String verifier = requireJsonString(
                    object.get("hookTokenVerifier"), "hookTokenVerifier");
            if (!tokenService.isCanonicalVerifier(verifier)) {
                throw new IllegalArgumentException("hookTokenVerifier must be canonical");
            }
            String statusValue = requireJsonString(object.get("status"), "status");
            ZlmHookCredentialStatus status = ZlmHookCredentialStatus.valueOf(statusValue);
            long updatedAt = requireJsonPositiveLong(object.get("updatedAt"), "updatedAt");
            return ZlmHookCredentialCacheVO.builder()
                    .mediaIdentification(media)
                    .tenantId(tenantId)
                    .createdOrgId(createdOrgId)
                    .hookTokenVerifier(verifier)
                    .status(status)
                    .updatedAt(updatedAt)
                    .build();
        } catch (RuntimeException invalidValue) {
            throw new IllegalStateException("ZLM Hook credential cache entry is invalid");
        }
    }

    private static String serialize(ZlmHookCredentialCacheVO value) {
        // 必须保留 null 键：createdOrgId 可为空，而 deserialize 要求键集合严格等于
        // SERIALIZED_FIELDS，默认的省略 null 行为会让空组织的凭据读回来变成"字段不符"。
        return JSON.toJSONString(value, JSONWriter.Feature.WriteNulls);
    }

    private static ZlmHookCredentialCacheVO copy(ZlmHookCredentialCacheVO source) {
        return ZlmHookCredentialCacheVO.builder()
                .mediaIdentification(source.getMediaIdentification())
                .tenantId(source.getTenantId())
                .createdOrgId(source.getCreatedOrgId())
                .hookTokenVerifier(source.getHookTokenVerifier())
                .status(source.getStatus())
                .updatedAt(source.getUpdatedAt())
                .build();
    }

    private static String requireMediaIdentification(String mediaIdentification) {
        return ZlmHookMediaIdentityValidator.require(mediaIdentification).mediaIdentification();
    }

    private static String requireOwnedMediaIdentification(String mediaIdentification,
                                                          long tenantId) {
        requirePositive(tenantId, "tenantId");
        ZlmHookMediaIdentityValidator.MediaIdentity identity =
                ZlmHookMediaIdentityValidator.require(mediaIdentification);
        if (identity.tenantId() != tenantId) {
            throw new IllegalArgumentException(
                    "mediaIdentification tenant suffix must match tenantId");
        }
        return identity.mediaIdentification();
    }

    private static void requirePositive(long value, String name) {
        if (value <= 0L) {
            throw new IllegalArgumentException(name + " must be positive");
        }
    }

    private static long requireTimestamp(long value) {
        if (value <= 0L) {
            throw new IllegalStateException("updatedAt must be positive");
        }
        return value;
    }

    private static String requireJsonString(Object value, String name) {
        if (!(value instanceof String text) || text.isBlank()) {
            throw new IllegalArgumentException(name + " must be a non-blank string");
        }
        return text;
    }

    /**
     * createdOrgId 原样读回，不判正负也不判缺省：它是随行的归属元数据，任何取值都合法。
     *
     * <p>历史值可能是 0（早期从空上下文写入）、可能缺省（无组织账号），按正数校验会把
     * 这些完全正常的凭据判成"缓存损坏"，表现为心跳每轮抛 IllegalStateException、
     * hook 配置永远下发不下去。</p>
     */
    private static Long readJsonNullableLong(Object value, String name) {
        if (value == null) {
            return null;
        }
        if (!(value instanceof Byte || value instanceof Short
                || value instanceof Integer || value instanceof Long)) {
            throw new IllegalArgumentException(name + " must be an integer");
        }
        return ((Number) value).longValue();
    }

    private static long requireJsonPositiveLong(Object value, String name) {
        if (!(value instanceof Byte || value instanceof Short
                || value instanceof Integer || value instanceof Long)) {
            throw new IllegalArgumentException(name + " must be an integer");
        }
        long number = ((Number) value).longValue();
        if (number <= 0L) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return number;
    }

    interface Store {
        String getRaw(String mediaIdentification);

        boolean compareAndSetRaw(String mediaIdentification, String expected, String replacement);

        boolean compareAndDeleteRaw(String mediaIdentification, String expected);
    }

    @FunctionalInterface
    interface Clock {
        long millis();
    }

    /**
     * 只用通用 {@link CachePlusOps}，不直连 RedisTemplate、不写 Lua、不依赖 CAS 原语。
     *
     * <p>「读回当前值、比对归属、再写回」这三步的互斥由 {@link DistributedLock} 提供，
     * 锁粒度是单个流媒体节点。凭据的创建、轮换、启用、吊销都是低频运维动作，
     * 不在 Hook 回调热路径上；Hook 校验只读不写，走 {@link #getRaw} 不加锁。</p>
     *
     * <p><b>值的读写必须成对</b>：写入统一走 {@code hSet}、读取统一走 {@code hGet}，
     * 两边都经同一个 JSON 序列化器，因此自洽。不要再引入裸字符串读写，那会造成
     * 「字符串写、对象读」的反序列化异常。</p>
     */
    static final class RedisStore implements Store {

        /** 与 {@code VideoLockKeyBuilder.forHookCredential} 的 expire 对齐 */
        private static final long LOCK_EXPIRE_MILLIS = 30_000L;
        private static final int LOCK_RETRY_TIMES = 60;
        private static final long LOCK_SLEEP_MILLIS = 50L;

        private final CachePlusOps cachePlusOps;
        private final DistributedLock distributedLock;

        RedisStore(CachePlusOps cachePlusOps, DistributedLock distributedLock) {
            this.cachePlusOps = Objects.requireNonNull(cachePlusOps, "cachePlusOps");
            this.distributedLock = Objects.requireNonNull(distributedLock, "distributedLock");
        }

        @Override
        public String getRaw(String mediaIdentification) {
            CacheResult<Object> result =
                    cachePlusOps.hGet(new CacheHashKey(hashKey(), field(mediaIdentification)));
            if (result == null) {
                throw new IllegalStateException(
                        "Redis returned no CacheResult for hook credential: " + mediaIdentification);
            }
            Object rawValue = result.getRawValue();
            return rawValue == null ? null : String.valueOf(rawValue);
        }

        @Override
        public boolean compareAndSetRaw(String mediaIdentification,
                                       String expected,
                                       String replacement) {
            return inLock(mediaIdentification, () -> {
                if (!Objects.equals(expected, getRaw(mediaIdentification))) {
                    return false;
                }
                cachePlusOps.hSet(new CacheHashKey(hashKey(), field(mediaIdentification)), replacement);
                repairAccidentalTtl();
                return true;
            });
        }

        @Override
        public boolean compareAndDeleteRaw(String mediaIdentification, String expected) {
            return inLock(mediaIdentification, () -> {
                if (!Objects.equals(expected, getRaw(mediaIdentification))) {
                    return false;
                }
                cachePlusOps.hDel(new CacheHashKey(hashKey(), field(mediaIdentification)));
                repairAccidentalTtl();
                return true;
            });
        }

        /**
         * 持锁执行读改写。
         *
         * <p>抢不到锁抛异常而不是返回 false：返回 false 会被上层的重试循环理解成
         * 「归属校验没过」，从而放弃本次轮换；抢不到锁是基础设施忙，语义完全不同，
         * 必须让调用方看见。</p>
         */
        private boolean inLock(String mediaIdentification, java.util.function.BooleanSupplier action) {
            String lockKey = VideoLockKeyBuilder.forHookCredential(mediaIdentification).getKey();
            boolean locked = distributedLock.lock(
                    lockKey, LOCK_EXPIRE_MILLIS, LOCK_RETRY_TIMES, LOCK_SLEEP_MILLIS);
            if (!locked) {
                throw new IllegalStateException(
                        "failed to acquire hook credential lock: " + mediaIdentification);
            }
            try {
                return action.getAsBoolean();
            } finally {
                try {
                    distributedLock.releaseLock(lockKey);
                } catch (RuntimeException releaseFailure) {
                    log.warn("释放 Hook 凭据锁失败（已过期或未持有）: mediaIdentification={}, error={}",
                            mediaIdentification, releaseFailure.getMessage());
                }
            }
        }

        /**
         * 每次写入后把这把全局 Hash 的 TTL 抹掉。
         * <p>
         * 凭据是常驻数据，一旦谁误给这把 key 设了过期时间，到点整租户的 Hook 凭据会一起消失，
         * 表现是全部节点的 Hook 回调突然开始 401。因此每次写入后都要显式清除 TTL。
         */
        private void repairAccidentalTtl() {
            cachePlusOps.persist(new CacheKey(hashKey()));
        }


        private static String hashKey() {
            return MediaServerHookCredentialCacheKeyBuilder.builder().getKey();
        }

        private static String field(String mediaIdentification) {
            return String.valueOf(
                    MediaServerHookCredentialCacheKeyBuilder.builder(mediaIdentification).getField());
        }
    }
}
