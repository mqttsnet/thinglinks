package com.mqttsnet.thinglinks.video.manager.device;

import com.mqttsnet.basic.cache.redis2.RedisOps;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.common.cache.video.device.CatalogSyncCacheKeyBuilder;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.redis.connection.ReturnType;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.serializer.RedisSerializer;
import org.springframework.stereotype.Component;

import java.io.Serial;
import java.io.Serializable;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Catalog 全量同步的租户级轮次、设备租约和收尾状态机。
 *
 * <p>所有跨实例串行化均依赖租户+设备 guard。Redis Cluster 相关 Lua 都只使用一个 KEY；
 * DB fencing column 尚未引入，因此生产正确性边界是 guard TTL 大于单次有界 DB 操作，且 watchdog
 * 持续续约。租约一旦续约失败，后续 Manager 托管的副作用会 fail closed。</p>
 */
@Slf4j
@Component
public class CatalogSyncManager {

    public static final String LEASE_SCHEDULER_BEAN = "catalogSyncLeaseScheduler";

    static final Duration GENERATION_TTL = Duration.ofMinutes(5);
    static final Duration GUARD_TTL = Duration.ofSeconds(30);
    static final Duration GUARD_RENEW_INTERVAL = Duration.ofSeconds(10);
    static final Duration GUARD_ACQUIRE_TIMEOUT = Duration.ofSeconds(30);

    private static final String FINISH_COMPLETED = "COMPLETED";
    private static final String FINISH_ELECTED_PREFIX = "ELECTED:";

    private final Store store;
    private final LeaseScheduler scheduler;
    private final Clock clock;
    private final Supplier<String> tokenSupplier;
    private final WaitStrategy waitStrategy;

    @Autowired
    public CatalogSyncManager(RedisOps redisOps,
                              @Qualifier(LEASE_SCHEDULER_BEAN) ScheduledExecutorService scheduler) {
        this(new RedisStore(redisOps), new ExecutorLeaseScheduler(scheduler), Clock.systemUTC(),
                () -> UUID.randomUUID().toString(), CatalogSyncManager::productionPause);
    }

    /** 兼容直接 Redis 委托的轻量构造；生产 Bean 使用带共享 scheduler 的构造器。 */
    CatalogSyncManager(RedisOps redisOps) {
        this(new RedisStore(redisOps), LeaseScheduler.NOOP, Clock.systemUTC(),
                () -> UUID.randomUUID().toString(), Thread::yield);
    }

    CatalogSyncManager(Store store) {
        this(store, LeaseScheduler.NOOP, Clock.systemUTC(),
                () -> UUID.randomUUID().toString(), Thread::yield);
    }

    CatalogSyncManager(Store store, LeaseScheduler scheduler, Clock clock,
                       Supplier<String> tokenSupplier, WaitStrategy waitStrategy) {
        this.store = Objects.requireNonNull(store, "store");
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.tokenSupplier = Objects.requireNonNull(tokenSupplier, "tokenSupplier");
        this.waitStrategy = Objects.requireNonNull(waitStrategy, "waitStrategy");
    }

    /**
     * 在同一设备 guard 内登记一个持久递增的新轮次并执行发送动作。
     * 发送动作失败具有网络歧义，因此新元数据不会回滚。
     */
    public <T> T withNewGeneration(String deviceIdentification, Function<Generation, T> sendAction) {
        Objects.requireNonNull(sendAction, "sendAction");
        TenantDevice scope = captureScope(deviceIdentification);
        return withGuard(scope, lease -> {
            long next = store.incrementPersistent(sequenceKey(scope.tenantId()));
            if (next <= 0L) {
                throw new IllegalStateException("Catalog sequence overflow/corruption for tenant "
                        + scope.tenantId());
            }
            String sn = Long.toString(next);
            String startedAt = Instant.now(clock).toString();
            store.delete(channelsKey(scope, sn));
            store.putMetadata(metadataKey(scope), new Metadata(sn, null, startedAt), GENERATION_TTL);
            lease.ensureOwned();
            return sendAction.apply(new Generation(scope.tenantId(), scope.deviceIdentification(), sn, startedAt));
        });
    }

    /**
     * 在同一设备 guard 内接受当前轮次响应，冻结 SumNum，并把 DB-before-Hash 与收尾操作交给受限 scope。
     */
    public <T> ResponseDecision<T> withAcceptedResponse(
            String deviceIdentification, String sn, int sumNum,
            Function<AcceptedGeneration, T> responseAction) {
        Objects.requireNonNull(responseAction, "responseAction");
        if (!isCanonicalPositiveDecimal(sn) || sumNum < 0) {
            return new ResponseDecision<>(ResponseStatus.INVALID, null, null);
        }
        TenantDevice scope = captureScope(deviceIdentification);
        return withGuard(scope, lease -> acceptUnderGuard(scope, lease, sn, sumNum, responseAction));
    }

    /** 供增量 Catalog 路径复用相同设备级串行边界。 */
    public <T> T withDeviceGuard(String deviceIdentification, Supplier<T> action) {
        Objects.requireNonNull(action, "action");
        TenantDevice scope = captureScope(deviceIdentification);
        return withGuard(scope, lease -> action.get());
    }

    private <T> ResponseDecision<T> acceptUnderGuard(
            TenantDevice scope, GuardLease lease, String sn, int sumNum,
            Function<AcceptedGeneration, T> responseAction) {
        String markerKey = finishKey(scope, sn);
        String finishState = store.getString(markerKey);
        if (FINISH_COMPLETED.equals(finishState)) {
            cleanupCompletedHash(scope, sn);
            return new ResponseDecision<>(ResponseStatus.COMPLETED, null, null);
        }
        if (finishState != null) {
            return new ResponseDecision<>(ResponseStatus.FINALIZATION_FAILED, null, null);
        }

        Metadata metadata = store.getMetadata(metadataKey(scope));
        if (metadata == null || !sn.equals(metadata.getCurrentSn())) {
            log.warn("Catalog response touched a missing, expired, or stale generation, tenantId={}, device={}, "
                            + "responseSn={}, currentSn={}",
                    scope.tenantId(), scope.deviceIdentification(), sn,
                    metadata == null ? null : metadata.getCurrentSn());
            return new ResponseDecision<>(ResponseStatus.STALE, null, SumNumFreeze.STALE);
        }
        SumNumFreeze freeze = store.freezeSumNum(metadataKey(scope), sn, sumNum);
        if (freeze == SumNumFreeze.STALE) {
            log.warn("Catalog SumNum CAS lost its metadata lifecycle, tenantId={}, device={}, sn={}",
                    scope.tenantId(), scope.deviceIdentification(), sn);
            return new ResponseDecision<>(ResponseStatus.STALE, null, freeze);
        }
        if (freeze == SumNumFreeze.CONFLICT) {
            return new ResponseDecision<>(ResponseStatus.CONFLICT, null, freeze);
        }

        AcceptedGeneration accepted = new AcceptedGeneration(
                scope, lease, sn, sumNum, metadata.getStartedAt());
        try {
            T value = responseAction.apply(accepted);
            lease.ensureOwned();
            return new ResponseDecision<>(ResponseStatus.ACCEPTED, value, freeze);
        } finally {
            accepted.deactivate();
        }
    }

    private <T> T withGuard(TenantDevice scope, Function<GuardLease, T> action) {
        try (GuardLease lease = acquireGuard(scope)) {
            lease.ensureOwned();
            T result = action.apply(lease);
            lease.ensureOwned();
            return result;
        }
    }

    private GuardLease acquireGuard(TenantDevice scope) {
        String rawKey = guardKey(scope);
        String token = requireText(tokenSupplier.get(), "guard token");
        long deadline = safeDeadline(clock.millis(), GUARD_ACQUIRE_TIMEOUT.toMillis());
        do {
            if (Thread.currentThread().isInterrupted()) {
                throw new GuardUnavailableException("Interrupted while acquiring Catalog guard " + rawKey);
            }
            if (store.tryAcquireGuard(rawKey, token, GUARD_TTL)) {
                return new GuardLease(rawKey, token);
            }
            waitStrategy.pause();
        } while (clock.millis() <= deadline);
        throw new GuardUnavailableException("Timed out acquiring Catalog guard " + rawKey);
    }

    private static long safeDeadline(long now, long timeoutMillis) {
        try {
            return Math.addExact(now, timeoutMillis);
        } catch (ArithmeticException overflow) {
            return Long.MAX_VALUE;
        }
    }

    private static void productionPause() {
        try {
            Thread.sleep(25L);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new GuardUnavailableException("Interrupted while waiting for Catalog guard", interrupted);
        }
    }

    /** 兼容旧调用；新生产调用使用 withNewGeneration。 */
    @Deprecated
    public void beginGeneration(String deviceIdentification, String currentSn, Integer sumNum, String startedAt) {
        TenantDevice scope = captureScope(deviceIdentification);
        requireText(currentSn, "currentSn");
        requireText(startedAt, "startedAt");
        store.delete(channelsKey(scope, currentSn));
        store.putMetadata(metadataKey(scope), new Metadata(currentSn, sumNum, startedAt), GENERATION_TTL);
    }

    public Metadata getMetadata(String deviceIdentification) {
        return store.getMetadata(metadataKey(captureScope(deviceIdentification)));
    }

    public boolean isCurrentGeneration(String deviceIdentification, String sn) {
        Metadata metadata = getMetadata(deviceIdentification);
        return metadata != null && Objects.equals(metadata.getCurrentSn(), sn);
    }

    /** 兼容单 field 写入；Hash 内仍只存通道 field。 */
    public long recordChannelAndCount(String deviceIdentification, String sn,
                                      String channelIdentification, Object channelValue) {
        TenantDevice scope = captureScope(deviceIdentification);
        return store.hashPutBatchAndRefreshAndCount(channelsKey(scope, sn),
                Map.of(requireText(channelIdentification, "channelIdentification"),
                        Objects.requireNonNull(channelValue, "channelValue")), GENERATION_TTL);
    }

    public Set<String> listChannelFields(String deviceIdentification, String sn) {
        return store.hashFields(channelsKey(captureScope(deviceIdentification), sn));
    }

    public boolean tryElectFinisher(String deviceIdentification, String sn) {
        TenantDevice scope = captureScope(deviceIdentification);
        return store.putIfAbsent(finishKey(scope, sn), FINISH_ELECTED_PREFIX + "legacy", GENERATION_TTL);
    }

    public void clearChannels(String deviceIdentification, String sn) {
        store.delete(channelsKey(captureScope(deviceIdentification), sn));
    }

    private void cleanupCompletedHash(TenantDevice scope, String sn) {
        try {
            store.delete(channelsKey(scope, sn));
        } catch (RuntimeException cleanupFailure) {
            log.warn("Catalog completed Hash cleanup will retry on a delayed response, tenantId={}, device={}, sn={}",
                    scope.tenantId(), scope.deviceIdentification(), sn, cleanupFailure);
        }
    }

    private static TenantDevice captureScope(String deviceIdentification) {
        Long tenantId = Objects.requireNonNull(ContextUtil.getTenantId(), "tenantId");
        return new TenantDevice(tenantId, requireText(deviceIdentification, "deviceIdentification"));
    }

    private static boolean isCanonicalPositiveDecimal(String value) {
        if (value == null || value.isBlank() || value.charAt(0) == '0') {
            return false;
        }
        try {
            return Long.parseLong(value) > 0L;
        } catch (NumberFormatException invalid) {
            return false;
        }
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }

    private static String sequenceKey(long tenantId) {
        return CatalogSyncCacheKeyBuilder.buildSequence(tenantId).getKey();
    }

    private static String guardKey(TenantDevice scope) {
        return CatalogSyncCacheKeyBuilder.buildGuard(scope.tenantId(), scope.deviceIdentification()).getKey();
    }

    private static String metadataKey(TenantDevice scope) {
        return CatalogSyncCacheKeyBuilder.buildMetadata(scope.tenantId(), scope.deviceIdentification()).getKey();
    }

    private static String channelsKey(TenantDevice scope, String sn) {
        return CatalogSyncCacheKeyBuilder.buildChannels(
                scope.tenantId(), scope.deviceIdentification(), sn).getKey();
    }

    private static String finishKey(TenantDevice scope, String sn) {
        return CatalogSyncCacheKeyBuilder.buildFinishMarker(
                scope.tenantId(), scope.deviceIdentification(), sn).getKey();
    }

    public record Generation(long tenantId, String deviceIdentification, String sn, String startedAt) {
    }

    public record ResponseDecision<T>(ResponseStatus status, T value, SumNumFreeze freeze) {
    }

    public record FinalizationDecision<T>(FinalizationStatus status, T value, boolean cleanupSucceeded) {
    }

    public enum ResponseStatus {
        INVALID, STALE, CONFLICT, ACCEPTED, COMPLETED, FINALIZATION_FAILED
    }

    public enum SumNumFreeze {
        FIRST, SAME, CONFLICT, STALE
    }

    public enum FinalizationStatus {
        NOT_READY, COMPLETED_NOW, ALREADY_COMPLETED, FINALIZATION_FAILED, STALE
    }

    /** 仅在 withAcceptedResponse callback 生命周期内有效。 */
    public final class AcceptedGeneration {
        private final TenantDevice scope;
        private final GuardLease lease;
        private final String sn;
        private final int sumNum;
        private final String startedAt;
        private final AtomicBoolean active = new AtomicBoolean(true);

        private AcceptedGeneration(TenantDevice scope, GuardLease lease, String sn,
                                   int sumNum, String startedAt) {
            this.scope = scope;
            this.lease = lease;
            this.sn = sn;
            this.sumNum = sumNum;
            this.startedAt = startedAt;
        }

        public String sn() {
            return sn;
        }

        public int sumNum() {
            return sumNum;
        }

        public long tenantId() {
            return scope.tenantId();
        }

        public String deviceIdentification() {
            return scope.deviceIdentification();
        }

        public String startedAt() {
            return startedAt;
        }

        /**
         * 先校验并复制通道，再执行 DB callback；callback 成功且租约仍属于当前 token 后才批量 HSET。
         */
        public long persistBatch(Map<String, ?> channels, Runnable dbAction) {
            ensureActiveAndOwned();
            Map<String, Object> values = validatedBatch(
                    Objects.requireNonNull(channels, "channels"));
            if (values.isEmpty()) {
                throw new IllegalArgumentException("Catalog batch must contain at least one valid channel");
            }
            if (sumNum == 0) {
                throw new IllegalArgumentException("zero SumNum cannot persist channel items");
            }
            ensureFrozenGeneration();
            Objects.requireNonNull(dbAction, "dbAction").run();
            lease.ensureOwned();
            ensureFrozenGeneration();
            return store.hashPutBatchAndRefreshAndCount(
                    channelsKey(scope, sn), values, GENERATION_TTL);
        }

        /** exists/current/HLEN/election/recheck/DB callback/COMPLETED/cleanup 均在同一 guard 内。 */
        public <T> FinalizationDecision<T> finalizeIfReady(Function<Set<String>, T> dbFinalization) {
            ensureActiveAndOwned();
            String markerKey = finishKey(scope, sn);
            String marker = store.getString(markerKey);
            if (FINISH_COMPLETED.equals(marker)) {
                boolean cleanup = tryCleanupHash(scope, sn);
                return new FinalizationDecision<>(FinalizationStatus.ALREADY_COMPLETED, null, cleanup);
            }
            if (marker != null) {
                return new FinalizationDecision<>(FinalizationStatus.FINALIZATION_FAILED, null, false);
            }

            Metadata beforeElection = store.getMetadata(metadataKey(scope));
            if (!matchesFrozenGeneration(beforeElection)) {
                return new FinalizationDecision<>(FinalizationStatus.STALE, null, false);
            }
            long hashLength = store.hashLength(channelsKey(scope, sn));
            if (sumNum > 0 && hashLength < sumNum) {
                return new FinalizationDecision<>(FinalizationStatus.NOT_READY, null, false);
            }
            Set<String> alive = sumNum == 0
                    ? Set.of()
                    : Set.copyOf(store.hashFields(channelsKey(scope, sn)));
            if (sumNum > 0 && alive.size() < sumNum) {
                return new FinalizationDecision<>(FinalizationStatus.NOT_READY, null, false);
            }

            String elected = FINISH_ELECTED_PREFIX + lease.token;
            if (!store.putIfAbsent(markerKey, elected, GENERATION_TTL)) {
                String winnerState = store.getString(markerKey);
                return new FinalizationDecision<>(
                        FINISH_COMPLETED.equals(winnerState)
                                ? FinalizationStatus.ALREADY_COMPLETED
                                : FinalizationStatus.FINALIZATION_FAILED,
                        null, false);
            }

            lease.ensureOwned();
            Metadata afterElection = store.getMetadata(metadataKey(scope));
            if (!matchesFrozenGeneration(afterElection)) {
                return new FinalizationDecision<>(FinalizationStatus.STALE, null, false);
            }

            T result = Objects.requireNonNull(dbFinalization, "dbFinalization").apply(alive);
            lease.ensureOwned();
            if (!matchesFrozenGeneration(store.getMetadata(metadataKey(scope)))) {
                throw new StaleGenerationException(
                        "Catalog metadata expired or changed during finalization for sn " + sn);
            }
            store.putString(markerKey, FINISH_COMPLETED, GENERATION_TTL);
            boolean cleanup = tryCleanupHash(scope, sn);
            return new FinalizationDecision<>(FinalizationStatus.COMPLETED_NOW, result, cleanup);
        }

        private boolean matchesFrozenGeneration(Metadata metadata) {
            return metadata != null
                    && sn.equals(metadata.getCurrentSn())
                    && Objects.equals(sumNum, metadata.getSumNum());
        }

        private void ensureActiveAndOwned() {
            if (!active.get()) {
                throw new IllegalStateException("AcceptedGeneration is no longer active");
            }
            lease.ensureOwned();
        }

        private void ensureFrozenGeneration() {
            if (!matchesFrozenGeneration(store.getMetadata(metadataKey(scope)))) {
                throw new StaleGenerationException(
                        "Catalog metadata expired or changed for accepted sn " + sn);
            }
        }

        private void deactivate() {
            active.set(false);
        }
    }

    private boolean tryCleanupHash(TenantDevice scope, String sn) {
        try {
            store.delete(channelsKey(scope, sn));
            return true;
        } catch (RuntimeException cleanupFailure) {
            log.warn("Catalog completed Hash cleanup failed, tenantId={}, device={}, sn={}",
                    scope.tenantId(), scope.deviceIdentification(), sn, cleanupFailure);
            return false;
        }
    }

    private static Map<String, Object> validatedBatch(Map<String, ?> values) {
        Map<String, Object> copy = new LinkedHashMap<>();
        values.forEach((channel, value) -> {
            Object requiredValue = Objects.requireNonNull(value, "channelValue");
            if (!(requiredValue instanceof Serializable)) {
                throw new IllegalArgumentException("channelValue must be Serializable");
            }
            copy.put(requireText(channel, "channelIdentification"), requiredValue);
        });
        return copy;
    }

    private final class GuardLease implements AutoCloseable {
        private final String rawKey;
        private final String token;
        private final AtomicBoolean valid = new AtomicBoolean(true);
        private final AtomicBoolean closed = new AtomicBoolean();
        private final Cancellable renewal;

        private GuardLease(String rawKey, String token) {
            this.rawKey = rawKey;
            this.token = token;
            try {
                this.renewal = Objects.requireNonNull(scheduler.scheduleAtFixedRate(
                                this::renewFromWatchdog, GUARD_RENEW_INTERVAL, GUARD_RENEW_INTERVAL),
                        "lease renewal task");
            } catch (RuntimeException schedulingFailure) {
                try {
                    if (!store.compareAndRelease(rawKey, token)) {
                        schedulingFailure.addSuppressed(new GuardLostException(
                                "Catalog guard compensation release rejected for raw key " + rawKey));
                    }
                } catch (RuntimeException releaseFailure) {
                    schedulingFailure.addSuppressed(releaseFailure);
                }
                throw schedulingFailure;
            }
        }

        private void renewFromWatchdog() {
            if (!closed.get() && valid.get()) {
                renewOrInvalidate();
            }
        }

        private void ensureOwned() {
            if (!valid.get() || closed.get() || !renewOrInvalidate()) {
                throw new GuardLostException("Catalog guard lease is no longer owned: " + rawKey);
            }
        }

        private boolean renewOrInvalidate() {
            try {
                boolean renewed = store.compareAndRenew(rawKey, token, GUARD_TTL);
                if (!renewed) {
                    valid.set(false);
                }
                return renewed;
            } catch (RuntimeException renewalFailure) {
                valid.set(false);
                log.warn("Catalog guard renewal failed closed for raw key {}", rawKey, renewalFailure);
                return false;
            }
        }

        @Override
        public void close() {
            if (!closed.compareAndSet(false, true)) {
                return;
            }
            renewal.cancel();
            boolean wasValid = valid.get();
            if (!store.compareAndRelease(rawKey, token) || !wasValid) {
                valid.set(false);
                throw new GuardLostException("Catalog guard release rejected for raw key " + rawKey);
            }
        }
    }

    interface Store {
        long incrementPersistent(String key);
        void putMetadata(String key, Metadata metadata, Duration ttl);
        Metadata getMetadata(String key);
        SumNumFreeze freezeSumNum(String key, String expectedSn, int sumNum);
        boolean tryAcquireGuard(String key, String token, Duration ttl);
        boolean compareAndRenew(String key, String token, Duration ttl);
        boolean compareAndRelease(String key, String token);
        long hashPutBatchAndRefreshAndCount(String key, Map<String, ?> values, Duration ttl);
        long hashLength(String key);
        Set<String> hashFields(String key);
        boolean putIfAbsent(String key, String value, Duration ttl);
        String getString(String key);
        void putString(String key, String value, Duration ttl);
        void delete(String key);
    }

    interface LeaseScheduler {
        LeaseScheduler NOOP = (task, initialDelay, period) -> () -> { };
        Cancellable scheduleAtFixedRate(Runnable task, Duration initialDelay, Duration period);
    }

    @FunctionalInterface
    interface Cancellable {
        void cancel();
    }

    @FunctionalInterface
    interface WaitStrategy {
        void pause();
    }

    private static final class ExecutorLeaseScheduler implements LeaseScheduler {
        private final ScheduledExecutorService executor;

        private ExecutorLeaseScheduler(ScheduledExecutorService executor) {
            this.executor = Objects.requireNonNull(executor, "executor");
        }

        @Override
        public Cancellable scheduleAtFixedRate(Runnable task, Duration initialDelay, Duration period) {
            var future = executor.scheduleAtFixedRate(task,
                    initialDelay.toMillis(), period.toMillis(), TimeUnit.MILLISECONDS);
            return () -> future.cancel(false);
        }
    }

    static final class RedisStore implements Store {
        private static final String COMPARE_AND_DELETE_SCRIPT = """
                if redis.call('get', KEYS[1]) == ARGV[1] then
                    return redis.call('del', KEYS[1])
                end
                return 0
                """;
        private static final String COMPARE_AND_RENEW_SCRIPT = """
                if redis.call('get', KEYS[1]) == ARGV[1] then
                    return redis.call('pexpire', KEYS[1], ARGV[2])
                end
                return 0
                """;
        private static final String FREEZE_SUM_NUM_SCRIPT = """
                local raw = redis.call('get', KEYS[1])
                if not raw then return -2 end
                local first = string.find(raw, '|', 1, true)
                local second = first and string.find(raw, '|', first + 1, true)
                local third = second and string.find(raw, '|', second + 1, true)
                if not first or not second or not third or string.sub(raw, 1, first - 1) ~= 'v1' then return -2 end
                local currentSn = string.sub(raw, first + 1, second - 1)
                if currentSn ~= ARGV[1] then return -2 end
                local frozen = string.sub(raw, second + 1, third - 1)
                if frozen == '' then
                    local ttl = redis.call('pttl', KEYS[1])
                    if ttl <= 0 then return -2 end
                    redis.call('set', KEYS[1], ARGV[3])
                    redis.call('pexpire', KEYS[1], ttl)
                    return 1
                end
                if frozen == ARGV[2] then return 0 end
                return -1
                """;
        private static final String HASH_PUT_BATCH_REFRESH_AND_COUNT_SCRIPT = """
                for index = 1, #ARGV - 1, 2 do
                    redis.call('hset', KEYS[1], ARGV[index], ARGV[index + 1])
                end
                redis.call('pexpire', KEYS[1], ARGV[#ARGV])
                return redis.call('hlen', KEYS[1])
                """;
        private static final Base64.Encoder WIRE_ENCODER = Base64.getUrlEncoder().withoutPadding();
        private static final Base64.Decoder WIRE_DECODER = Base64.getUrlDecoder();

        private final RedisOps redisOps;
        private final StringRedisTemplate strings;
        private final RedisTemplate<String, Object> template;

        RedisStore(RedisOps redisOps) {
            this.redisOps = Objects.requireNonNull(redisOps, "redisOps");
            this.strings = Objects.requireNonNull(redisOps.getStringRedisTemplate(), "stringRedisTemplate");
            this.template = Objects.requireNonNull(redisOps.getRedisTemplate(), "redisTemplate");
        }

        @Override
        public long incrementPersistent(String key) {
            // PERSIST first repairs a legacy TTL without a transaction. Once it succeeds, Redis cannot expire the key
            // between this command and INCR; if the key was already absent, INCR creates a new persistent counter.
            // Keeping both commands key-routed also works on Redis Cluster, where generic MULTI/EXEC is not node-pinned.
            strings.persist(key);
            Long result = strings.opsForValue().increment(key);
            if (result == null) {
                throw new IllegalStateException("Redis INCR returned null for " + key);
            }
            return result;
        }

        @Override
        public void putMetadata(String key, Metadata metadata, Duration ttl) {
            strings.opsForValue().set(key, encode(metadata), ttl);
        }

        @Override
        public Metadata getMetadata(String key) {
            String raw = strings.opsForValue().get(key);
            if (raw == null) {
                return null;
            }
            try {
                return decode(raw);
            } catch (IllegalStateException invalidWire) {
                log.warn("Ignoring legacy or invalid Catalog metadata wire at raw key {}", key, invalidWire);
                return null;
            }
        }

        @Override
        public SumNumFreeze freezeSumNum(String key, String expectedSn, int sumNum) {
            Metadata current = getMetadata(key);
            if (current == null || !expectedSn.equals(current.getCurrentSn())) {
                return SumNumFreeze.STALE;
            }
            Metadata frozen = new Metadata(expectedSn, sumNum, current.getStartedAt());
            Long result = evalInteger(strings, FREEZE_SUM_NUM_SCRIPT,
                    key, wire(expectedSn), Integer.toString(sumNum), encode(frozen));
            if (result == null || result == -2L) return SumNumFreeze.STALE;
            if (result == 1L) return SumNumFreeze.FIRST;
            if (result == 0L) return SumNumFreeze.SAME;
            if (result == -1L) return SumNumFreeze.CONFLICT;
            throw new IllegalStateException("Unexpected SumNum CAS result " + result);
        }

        @Override
        public boolean tryAcquireGuard(String key, String token, Duration ttl) {
            return Boolean.TRUE.equals(strings.opsForValue().setIfAbsent(key, token, ttl));
        }

        @Override
        public boolean compareAndRenew(String key, String token, Duration ttl) {
            return Boolean.TRUE.equals(evalBoolean(strings, COMPARE_AND_RENEW_SCRIPT,
                    key, token, Long.toString(ttl.toMillis())));
        }

        @Override
        public boolean compareAndRelease(String key, String token) {
            return Boolean.TRUE.equals(evalBoolean(strings, COMPARE_AND_DELETE_SCRIPT, key, token));
        }

        @Override
        public long hashPutBatchAndRefreshAndCount(String key, Map<String, ?> values, Duration ttl) {
            if (values.isEmpty()) return hashLength(key);
            RedisSerializer<?> keySerializer = template.getKeySerializer();
            RedisSerializer<?> hashKeySerializer = template.getHashKeySerializer();
            RedisSerializer<?> hashValueSerializer = template.getHashValueSerializer();
            byte[][] keysAndArgs = new byte[values.size() * 2 + 2][];
            keysAndArgs[0] = serialize(keySerializer, key, "Redis key");
            int index = 1;
            for (Map.Entry<String, ?> entry : values.entrySet()) {
                keysAndArgs[index++] = serialize(hashKeySerializer, entry.getKey(), "Redis hash field");
                keysAndArgs[index++] = serialize(hashValueSerializer, entry.getValue(), "Redis hash value");
            }
            keysAndArgs[index] = Long.toString(ttl.toMillis()).getBytes(StandardCharsets.UTF_8);
            Long result = template.execute((RedisCallback<Long>) connection -> {
                Object raw = connection.eval(HASH_PUT_BATCH_REFRESH_AND_COUNT_SCRIPT.getBytes(StandardCharsets.UTF_8),
                        ReturnType.INTEGER, 1, keysAndArgs);
                return raw instanceof Number number ? number.longValue() : null;
            });
            if (result == null) throw new IllegalStateException("Redis HSET/HLEN returned null for " + key);
            return result;
        }

        @Override
        public long hashLength(String key) {
            Long result = template.opsForHash().size(key);
            return result == null ? 0L : result;
        }

        @Override
        public Set<String> hashFields(String key) {
            Set<Object> rawFields = template.opsForHash().keys(key);
            Set<String> fields = new LinkedHashSet<>();
            rawFields.forEach(field -> fields.add(String.valueOf(field)));
            return fields;
        }

        @Override
        public boolean putIfAbsent(String key, String value, Duration ttl) {
            return Boolean.TRUE.equals(strings.opsForValue().setIfAbsent(key, value, ttl));
        }

        @Override
        public String getString(String key) {
            return strings.opsForValue().get(key);
        }

        @Override
        public void putString(String key, String value, Duration ttl) {
            strings.opsForValue().set(key, value, ttl);
        }

        @Override
        public void delete(String key) {
            redisOps.del(key);
        }

        private static Boolean evalBoolean(StringRedisTemplate strings, String script, String key,
                                           String... arguments) {
            RedisSerializer<String> serializer = strings.getStringSerializer();
            byte[][] keysAndArgs = serializeStrings(serializer, key, arguments);
            return strings.execute((RedisCallback<Boolean>) connection -> connection.eval(
                    serializer.serialize(script), ReturnType.BOOLEAN, 1, keysAndArgs));
        }

        private static Long evalInteger(StringRedisTemplate strings, String script, String key,
                                        String... arguments) {
            RedisSerializer<String> serializer = strings.getStringSerializer();
            byte[][] keysAndArgs = serializeStrings(serializer, key, arguments);
            return strings.execute((RedisCallback<Long>) connection -> {
                Object raw = connection.eval(serializer.serialize(script), ReturnType.INTEGER, 1, keysAndArgs);
                return raw instanceof Number number ? number.longValue() : null;
            });
        }

        private static byte[][] serializeStrings(RedisSerializer<String> serializer, String key,
                                                 String[] arguments) {
            byte[][] keysAndArgs = new byte[arguments.length + 1][];
            keysAndArgs[0] = serializer.serialize(key);
            for (int index = 0; index < arguments.length; index++) {
                keysAndArgs[index + 1] = serializer.serialize(arguments[index]);
            }
            return keysAndArgs;
        }

        @SuppressWarnings({"rawtypes", "unchecked"})
        private static byte[] serialize(RedisSerializer serializer, Object value, String description) {
            return Objects.requireNonNull(serializer.serialize(value), description + " serialized to null");
        }

        private static String encode(Metadata metadata) {
            return "v1|" + wire(metadata.getCurrentSn()) + "|"
                    + (metadata.getSumNum() == null ? "" : metadata.getSumNum()) + "|"
                    + wire(metadata.getStartedAt());
        }

        private static Metadata decode(String raw) {
            String[] fields = raw.split("\\|", -1);
            if (fields.length != 4 || !"v1".equals(fields[0])) {
                throw new IllegalStateException("Unsupported Catalog metadata wire format");
            }
            try {
                Integer sumNum = fields[2].isEmpty() ? null : Integer.valueOf(fields[2]);
                return new Metadata(unwire(fields[1]), sumNum, unwire(fields[3]));
            } catch (RuntimeException invalid) {
                throw new IllegalStateException("Invalid Catalog metadata wire value", invalid);
            }
        }

        private static String wire(String value) {
            return WIRE_ENCODER.encodeToString(
                    Objects.requireNonNull(value, "wire value").getBytes(StandardCharsets.UTF_8));
        }

        private static String unwire(String value) {
            return new String(WIRE_DECODER.decode(value), StandardCharsets.UTF_8);
        }
    }

    private record TenantDevice(long tenantId, String deviceIdentification) {
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Metadata implements Serializable {
        @Serial
        private static final long serialVersionUID = 1L;
        private String currentSn;
        private Integer sumNum;
        private String startedAt;
    }

    public static class GuardUnavailableException extends IllegalStateException {
        public GuardUnavailableException(String message) { super(message); }
        public GuardUnavailableException(String message, Throwable cause) { super(message, cause); }
    }

    public static class GuardLostException extends IllegalStateException {
        public GuardLostException(String message) { super(message); }
    }

    public static class StaleGenerationException extends IllegalStateException {
        public StaleGenerationException(String message) { super(message); }
    }
}
