package com.mqttsnet.thinglinks.video.manager.record;

import com.alibaba.fastjson2.JSON;
import com.mqttsnet.basic.cache.redis2.RedisOps;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.common.cache.video.record.CascadeRecordQueryCacheKeyBuilder;
import com.mqttsnet.thinglinks.common.cache.video.record.CascadeRecordQueryRegistryCacheKeyBuilder;
import com.mqttsnet.thinglinks.common.utils.SensitiveLogSanitizer;
import com.mqttsnet.thinglinks.video.dto.gb28181.cascade.CascadeRecordQuery;
import com.mqttsnet.thinglinks.video.dto.gb28181.record.RecordInfo;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.data.redis.connection.ReturnType;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.serializer.RedisSerializer;

import java.time.Clock;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Map;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Durable correlation and outbox state machine for a superior RecordInfo query.
 *
 * <p>Device responses are acknowledged before forwarding. Therefore packet payload and delivery
 * state live in Redis and use at-least-once semantics: an unknown SIP send outcome remains
 * SENDING until its deadline, then another instance may reclaim it. Completion is possible only
 * after every contributing delivery is durably SENT.</p>
 */
@Slf4j
@Component
public class CascadeRecordQueryManager {

    static final Duration QUERY_TTL = Duration.ofMinutes(5);
    static final Duration DELIVERY_CLAIM_TTL = Duration.ofSeconds(30);
    static final int MAX_SUM_NUM = 1_000_000;
    static final int MAX_PACKET_ITEMS = 1_000;
    static final int MAX_PACKET_WIRE_BYTES = 512 * 1024;
    static final int MAX_ITEM_WIRE_BYTES = 16 * 1024;
    static final long MAX_GENERATION_WIRE_BYTES = 64L * 1024L * 1024L;
    static final int MAX_ACTIVE_QUERIES_PER_TENANT = 64;
    static final int MAX_ACTIVE_QUERIES_PER_PLATFORM = 16;
    static final int MAX_DELIVERIES_PER_QUERY = 4_096;
    // The tenant registry is append-only and reconciles 16 tenants per 5s round. Probe the full
    // bounded index whenever a tenant is visited so even a tail READY entry needs only one visit.
    private static final int DELIVERY_STATE_PROBE_BUDGET = MAX_DELIVERIES_PER_QUERY;
    private static final Pattern DIGEST = Pattern.compile("[0-9a-f]{64}");

    private final Store store;
    private final Clock clock;
    private final Supplier<String> queryIds;
    private final Supplier<String> claimTokens;

    /**
     * 生产装配入口。
     *
     * <p><b>必须保留 {@code @Autowired}</b>：本类有两个构造方法（另一个是包级的、供单测注入替身），
     * Spring 在多构造方法且无标注时不会自行挑选，会去找无参构造，而无参构造不存在，
     * 启动期直接报 {@code No default constructor found}。</p>
     */
    @Autowired
    public CascadeRecordQueryManager(RedisOps redisOps) {
        this(new RedisStore(redisOps), Clock.systemUTC(),
                () -> UUID.randomUUID().toString(), () -> UUID.randomUUID().toString());
    }

    CascadeRecordQueryManager(Store store, Clock clock,
                              Supplier<String> queryIds, Supplier<String> claimTokens) {
        this.store = Objects.requireNonNull(store, "store");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.queryIds = Objects.requireNonNull(queryIds, "queryIds");
        this.claimTokens = Objects.requireNonNull(claimTokens, "claimTokens");
    }

    /** Allocates a never-reused tenant SN and confirms generation plus active registry durability. */
    public CascadeRecordQuery create(CascadeRecordQuery candidate) {
        long tenantId = currentTenant();
        validateCandidate(candidate, tenantId);
        long now = clock.millis();
        requireAppliedOrConfirmed(
                () -> store.registerTenant(tenantId, now),
                () -> store.isTenantRegistered(tenantId), "tenant registry");

        long sequence = store.incrementPersistent(
                CascadeRecordQueryCacheKeyBuilder.buildSequence(tenantId).getKey());
        if (sequence <= 0L) {
            throw new IllegalStateException("cascade RecordInfo sequence overflow/corruption");
        }
        CascadeRecordQuery query = copy(candidate);
        query.setQueryId(requireToken(queryIds.get(), "queryId"));
        query.setDownstreamSn(Long.toString(sequence));
        query.setCreatedAtEpochMillis(now);
        query.setExpiresAtEpochMillis(Math.addExact(now, QUERY_TTL.toMillis()));
        String key = generationKey(query);

        boolean generationReady = confirmAfterUncertain(
                () -> store.create(key, copy(query)),
                () -> sameOwner(query, store.get(key)));
        if (!generationReady) {
            throw new IllegalStateException("cascade RecordInfo generation already exists");
        }
        boolean registryReady;
        RuntimeException registryFailure = null;
        try {
            registryReady = store.registerActive(tenantId, key, query.getQueryId(),
                    query.getExpiresAtEpochMillis());
        } catch (RuntimeException uncertain) {
            registryFailure = uncertain;
            try {
                registryReady = store.isActive(tenantId, key, query.getQueryId());
            } catch (RuntimeException confirmationUnavailable) {
                uncertain.addSuppressed(confirmationUnavailable);
                throw uncertain;
            }
        }
        if (!registryReady && registryFailure == null) {
            // A false write result can also be an idempotent existing owner; read it explicitly.
            registryReady = store.isActive(tenantId, key, query.getQueryId());
        }
        if (!registryReady) {
            try {
                store.remove(key, query.getQueryId());
            } catch (RuntimeException compensationFailure) {
                if (registryFailure != null) registryFailure.addSuppressed(compensationFailure);
            }
            if (registryFailure != null) throw registryFailure;
        }
        if (!registryReady) {
            throw new IllegalStateException("cascade RecordInfo active registry unavailable");
        }
        // A reconciler may retire an old empty tenant field after the first registration but
        // before this generation reaches the active Hash. Reconfirm after the active checkpoint;
        // the cleanup Lua observes the active Hash atomically and can no longer remove it.
        requireAppliedOrConfirmed(
                () -> store.registerTenant(tenantId, now),
                () -> store.isTenantRegistered(tenantId), "tenant registry after active checkpoint");
        return copy(query);
    }

    public CascadeRecordQuery get(String downstreamDeviceId, String downstreamSn) {
        long tenantId = currentTenant();
        requireText(downstreamDeviceId, "downstreamDeviceId");
        requireCanonicalPositiveLong(downstreamSn, "downstreamSn");
        CascadeRecordQuery query = store.get(generationKey(
                tenantId, downstreamDeviceId, downstreamSn));
        if (query == null) return null;
        validatePersisted(query, tenantId, downstreamDeviceId, downstreamSn);
        if (query.getExpiresAtEpochMillis() <= clock.millis()) return null;
        return validCurrentScope(query, tenantId) ? copy(query) : null;
    }

    /** Atomically freezes SumNum and persists ordered fresh payload as a READY delivery. */
    public StageDecision stagePacket(String downstreamDeviceId, String downstreamSn,
                                     int sumNum, String packetFingerprint,
                                     RecordInfo packet, List<String> itemFingerprints) {
        if (sumNum < 0 || sumNum > MAX_SUM_NUM) {
            throw new IllegalArgumentException("sumNum is outside supported bounds");
        }
        requireDigest(packetFingerprint, "packetFingerprint");
        CascadeRecordQuery query = get(downstreamDeviceId, downstreamSn);
        if (query == null) return new StageDecision(StageStatus.STALE, null, null, 0, 0);
        Objects.requireNonNull(packet, "packet");
        List<RecordInfo.RecordItem> items = packet.getRecordList() == null
                ? List.of() : packet.getRecordList();
        List<String> fingerprints = Objects.requireNonNull(
                itemFingerprints, "itemFingerprints");
        if (items.size() != fingerprints.size()) {
            throw new IllegalArgumentException("item fingerprint cardinality does not match payload");
        }
        if (items.size() > MAX_PACKET_ITEMS) {
            throw new IllegalArgumentException("RecordInfo packet contains too many items");
        }
        if (sumNum == 0 && !items.isEmpty()) {
            throw new IllegalArgumentException("zero SumNum packet must not contain items");
        }
        if (sumNum > 0 && items.isEmpty()) {
            throw new IllegalArgumentException("positive SumNum packet must contain items");
        }
        LinkedHashMap<String, RecordInfo.RecordItem> ordered = new LinkedHashMap<>();
        for (int index = 0; index < fingerprints.size(); index++) {
            String fingerprint = requireDigest(fingerprints.get(index), "itemFingerprint");
            RecordInfo.RecordItem item = copy(items.get(index));
            validateRecordItem(item);
            RecordInfo.RecordItem previous = ordered.putIfAbsent(fingerprint, item);
            if (previous != null && !previous.equals(item)) {
                throw new IllegalArgumentException("duplicate item fingerprint in one packet");
            }
        }
        RecordInfo metadata = copyPacket(packet, List.of(), sumNum, downstreamSn);
        requireUtf8Bytes(metadata.getDeviceIdentification(), 128,
                "RecordInfo DeviceID", true);
        requireUtf8Bytes(metadata.getChannelIdentification(), 128,
                "RecordInfo channel DeviceID", true);
        long wireBytes = JSON.toJSONString(metadata).getBytes(StandardCharsets.UTF_8).length;
        for (RecordInfo.RecordItem item : ordered.values()) {
            int itemBytes = JSON.toJSONString(item).getBytes(StandardCharsets.UTF_8).length;
            if (itemBytes > MAX_ITEM_WIRE_BYTES) {
                throw new IllegalArgumentException("RecordInfo item exceeds durable outbox limit");
            }
            wireBytes += itemBytes;
            if (wireBytes > MAX_PACKET_WIRE_BYTES) {
                throw new IllegalArgumentException("RecordInfo packet exceeds durable outbox limit");
            }
        }
        StoreStageResult result = store.stage(generationKey(query), sumNum,
                packetFingerprint, metadata, ordered);
        return new StageDecision(result.status(), copy(query), result.deliveryId(),
                result.uniqueItemCount(), result.requiredDeliveryCount());
    }

    public ClaimDecision claimPacket(String downstreamDeviceId, String downstreamSn,
                                     String deliveryId) {
        CascadeRecordQuery query = get(downstreamDeviceId, downstreamSn);
        if (query == null) return new ClaimDecision(ClaimStatus.STALE, null);
        String packetId = requireDigest(deliveryId, "deliveryId");
        String token = requireToken(claimTokens.get(), "claim token");
        long now = clock.millis();
        long deadline = Math.min(query.getExpiresAtEpochMillis(),
                Math.addExact(now, DELIVERY_CLAIM_TTL.toMillis()));
        if (deadline <= now) return new ClaimDecision(ClaimStatus.STALE, null);
        StoreClaimResult result = store.claim(
                generationKey(query), packetId, token, deadline, now);
        if (result.status() != ClaimStatus.CLAIMED) {
            return new ClaimDecision(result.status(), null);
        }
        return new ClaimDecision(ClaimStatus.CLAIMED,
                new DeliveryClaim(copy(query), packetId, token, deadline,
                        copyPacket(result.payload(), result.payload().getRecordList(),
                                result.payload().getSumNum(), query.getDownstreamSn())));
    }

    public boolean releasePreSend(DeliveryClaim claim) {
        validateClaim(claim);
        return store.releasePreSend(generationKey(claim.query()), claim.deliveryId(), claim.token());
    }

    /** Explicit checkpoint documenting that transmit may have reached the peer; state stays SENDING. */
    public boolean markOutcomeUnknown(DeliveryClaim claim) {
        validateClaim(claim);
        return store.markOutcomeUnknown(
                generationKey(claim.query()), claim.deliveryId(), claim.token());
    }

    /** Owner-CAS SENT checkpoint; applied-then-timeout is recovered by exact delivery reread. */
    public DispatchDecision markDispatched(DeliveryClaim claim) {
        validateClaim(claim);
        StoreDispatchResult result;
        try {
            result = store.markDispatched(
                    generationKey(claim.query()), claim.deliveryId(), claim.token());
        } catch (RuntimeException uncertain) {
            DeliverySnapshot snapshot = store.delivery(
                    generationKey(claim.query()), claim.deliveryId());
            if (snapshot != null && snapshot.state() == DeliveryState.SENT
                    && Objects.equals(snapshot.token(), claim.token())) {
                result = new StoreDispatchResult(snapshot.finished()
                        ? DispatchStatus.FINISHED : DispatchStatus.SENT,
                        snapshot.finished());
            } else {
                throw uncertain;
            }
        }
        DispatchDecision decision = new DispatchDecision(result.status(), result.finished());
        if (decision.finished()) {
            try {
                store.removeActive(claim.query().getTenantId(), generationKey(claim.query()),
                        claim.query().getQueryId());
            } catch (RuntimeException cleanupFailure) {
                log.warn("RecordInfo完成后active registry清理待reconcile: downstreamDevice={}, sn={}",
                        claim.query().getDownstreamDeviceId(), claim.query().getDownstreamSn());
            }
        }
        return decision;
    }

    /** Returns bounded READY or expired-SENDING deliveries for the current tenant only. */
    public List<DueDelivery> listDue(int limit) {
        if (limit <= 0 || limit > 256) throw new IllegalArgumentException("invalid due limit");
        long tenantId = currentTenant();
        Long orgId = ContextUtil.getCurrentCompanyId();
        return validatedDue(tenantId, limit, orgId);
    }

    /** Trusted reconciler entry: tenant registry supplies the tenant; each result carries its org. */
    public List<DueDelivery> listDueForTenant(long tenantId, int limit) {
        if (tenantId <= 0L || limit <= 0 || limit > 256) {
            throw new IllegalArgumentException("invalid tenant/due limit");
        }
        return validatedDue(tenantId, limit, null);
    }

    private List<DueDelivery> validatedDue(long tenantId, int limit, Long requiredOrgId) {
        List<DueDelivery> result = new ArrayList<>();
        for (StoreDueDelivery due : store.listDue(tenantId, clock.millis(), limit)) {
            try {
                CascadeRecordQuery query = Objects.requireNonNull(due.query(), "due query");
                if (!Objects.equals(generationKey(query), due.generationKey())) {
                    throw new IllegalStateException("due generation key disagrees with mapping");
                }
                validatePersisted(query, tenantId,
                        query.getDownstreamDeviceId(), query.getDownstreamSn());
                requireDigest(due.deliveryId(), "deliveryId");
                result.add(new DueDelivery(copy(query), due.deliveryId()));
            } catch (RuntimeException corrupt) {
                log.warn("跳过损坏的RecordInfo due entry: tenantId={}", tenantId);
            }
        }
        return List.copyOf(result);
    }

    /** Repairs missing/expired/finished active refs without deleting retained terminal generations. */
    public int pruneExpiredActiveQueries(int limit) {
        if (limit <= 0 || limit > 256) throw new IllegalArgumentException("invalid prune limit");
        return store.pruneActive(currentTenant(), clock.millis(), limit);
    }

    /** Returns one bounded cursor page without allocating or sorting the whole tenant registry. */
    public TenantPage listTenantRegistrations(int limit) {
        if (limit <= 0 || limit > 256) {
            throw new IllegalArgumentException("invalid tenant page limit");
        }
        TenantPage page = Objects.requireNonNull(
                store.listTenantRegistrations(limit), "tenant page");
        List<TenantRegistration> valid = new ArrayList<>(Math.min(limit, page.tenants().size()));
        for (TenantRegistration tenant : page.tenants()) {
            if (tenant == null || tenant.tenantId() <= 0L
                    || tenant.registeredAtEpochMillis() <= 0L) {
                continue;
            }
            valid.add(tenant);
            if (valid.size() == limit) break;
        }
        return new TenantPage(List.copyOf(valid), Math.max(0L, page.registrySize()));
    }

    /** Exact registration-token CAS cleanup; a tenant with any active generation is retained. */
    public boolean retireTenantIfInactive(TenantRegistration registration) {
        TenantRegistration expected = Objects.requireNonNull(registration, "registration");
        if (expected.tenantId() <= 0L || expected.registeredAtEpochMillis() <= 0L) {
            throw new IllegalArgumentException("invalid tenant registration");
        }
        return store.retireTenantIfInactive(
                expected.tenantId(), expected.registeredAtEpochMillis());
    }

    public boolean remove(CascadeRecordQuery owner) {
        validateOwner(owner);
        boolean removed = store.remove(generationKey(owner), owner.getQueryId());
        if (removed) {
            store.removeActive(owner.getTenantId(), generationKey(owner), owner.getQueryId());
        }
        return removed;
    }

    private void validateCandidate(CascadeRecordQuery query, long tenantId) {
        Objects.requireNonNull(query, "query");
        Long companyId = ContextUtil.getCurrentCompanyId();
        if (query.getTenantId() != tenantId) {
            throw new IllegalArgumentException("cascade RecordInfo tenant mismatch");
        }
        if (query.getQueryId() != null || query.getDownstreamSn() != null
                || query.getCreatedAtEpochMillis() != 0L || query.getExpiresAtEpochMillis() != 0L) {
            throw new IllegalArgumentException("candidate must not contain generated identity");
        }
        requirePositive(query.getUpstreamPlatformId(), "upstreamPlatformId");
        requirePositive(query.getRelationId(), "relationId");
        requirePositive(query.getRelationDeviceChannelId(), "relationDeviceChannelId");
        requireCanonicalPositiveLong(query.getUpstreamSn(), "upstreamSn");
        requireText(query.getUpstreamPlatformGbId(), "upstreamPlatformGbId");
        requireText(query.getInitialRegisteredPeerIp(), "initialRegisteredPeerIp");
        requireText(query.getExposedChannelId(), "exposedChannelId");
        requireText(query.getDownstreamDeviceId(), "downstreamDeviceId");
        requireText(query.getDownstreamChannelId(), "downstreamChannelId");
        requireText(query.getLocalSipId(), "localSipId");
        requireText(query.getLocalSipHost(), "localSipHost");
        requirePort(query.getLocalSipPort(), "localSipPort");
        requireText(query.getLocalSipDomain(), "localSipDomain");
        requireTransport(query.getLocalSipTransport(), "localSipTransport");
        if (!Set.of("2016", "2022").contains(query.getUpstreamGbVersion())) {
            throw new IllegalArgumentException("upstreamGbVersion must be 2016 or 2022");
        }
        requireText(query.getUpstreamServerIp(), "upstreamServerIp");
        requirePort(query.getUpstreamServerPort(), "upstreamServerPort");
        requireTransport(query.getUpstreamTransport(), "upstreamTransport");
        validateMappingTextLimits(query);
    }

    private void validatePersisted(CascadeRecordQuery query, long tenantId,
                                   String downstreamDeviceId, String downstreamSn) {
        if (query.getTenantId() != tenantId
                || !Objects.equals(downstreamDeviceId, query.getDownstreamDeviceId())
                || !Objects.equals(downstreamSn, query.getDownstreamSn())) {
            throw new IllegalStateException("cascade RecordInfo mapping tuple is corrupt");
        }
        try {
            requireToken(query.getQueryId(), "queryId");
            requireCanonicalPositiveLong(query.getDownstreamSn(), "downstreamSn");
            requireCanonicalPositiveLong(query.getUpstreamSn(), "upstreamSn");
            requirePositive(query.getUpstreamPlatformId(), "upstreamPlatformId");
            requirePositive(query.getRelationId(), "relationId");
            requirePositive(query.getRelationDeviceChannelId(), "relationDeviceChannelId");
            requireText(query.getUpstreamPlatformGbId(), "upstreamPlatformGbId");
            requireText(query.getInitialRegisteredPeerIp(), "initialRegisteredPeerIp");
            requireText(query.getExposedChannelId(), "exposedChannelId");
            requireText(query.getDownstreamDeviceId(), "downstreamDeviceId");
            requireText(query.getDownstreamChannelId(), "downstreamChannelId");
            requireText(query.getLocalSipId(), "localSipId");
            requireText(query.getLocalSipHost(), "localSipHost");
            requirePort(query.getLocalSipPort(), "localSipPort");
            requireText(query.getLocalSipDomain(), "localSipDomain");
            requireTransport(query.getLocalSipTransport(), "localSipTransport");
            if (!Set.of("2016", "2022").contains(query.getUpstreamGbVersion())) {
                throw new IllegalArgumentException("invalid upstreamGbVersion");
            }
            requireText(query.getUpstreamServerIp(), "upstreamServerIp");
            requirePort(query.getUpstreamServerPort(), "upstreamServerPort");
            requireTransport(query.getUpstreamTransport(), "upstreamTransport");
            validateMappingTextLimits(query);
            if (query.getCreatedAtEpochMillis() <= 0L
                    || query.getExpiresAtEpochMillis() <= query.getCreatedAtEpochMillis()) {
                throw new IllegalArgumentException("invalid mapping lifecycle");
            }
        } catch (IllegalArgumentException corrupt) {
            throw new IllegalStateException("cascade RecordInfo mapping payload is corrupt", corrupt);
        }
    }

    private void validateClaim(DeliveryClaim claim) {
        Objects.requireNonNull(claim, "claim");
        validateOwner(claim.query());
        requireDigest(claim.deliveryId(), "deliveryId");
        requireText(claim.token(), "claim token");
        if (claim.deadlineEpochMillis() <= 0L || claim.payload() == null) {
            throw new IllegalArgumentException("delivery claim is incomplete");
        }
    }

    private void validateOwner(CascadeRecordQuery owner) {
        Objects.requireNonNull(owner, "owner");
        if (!validCurrentScope(owner, currentTenant())) {
            throw new IllegalArgumentException("cascade RecordInfo owner scope mismatch");
        }
        requireText(owner.getQueryId(), "queryId");
        requireCanonicalPositiveLong(owner.getDownstreamSn(), "downstreamSn");
    }

    private boolean validCurrentScope(CascadeRecordQuery query, long tenantId) {
        return query != null && query.getTenantId() == tenantId;
    }

    private static void requireAppliedOrConfirmed(CheckedBoolean action,
                                                   CheckedBoolean confirmation,
                                                   String stage) {
        if (!confirmAfterUncertain(action, confirmation)) {
            throw new IllegalStateException("cascade RecordInfo " + stage + " unavailable");
        }
    }

    private static boolean confirmAfterUncertain(CheckedBoolean action,
                                                  CheckedBoolean confirmation) {
        try {
            if (action.get()) return true;
        } catch (RuntimeException uncertain) {
            if (confirmation.get()) return true;
            throw uncertain;
        }
        return confirmation.get();
    }

    private static long currentTenant() {
        Long tenantId = ContextUtil.getTenantId();
        if (tenantId == null || tenantId <= 0L) {
            throw new IllegalStateException("cascade RecordInfo requires tenant context");
        }
        return tenantId;
    }

    private static String generationKey(CascadeRecordQuery query) {
        return generationKey(query.getTenantId(), query.getDownstreamDeviceId(),
                query.getDownstreamSn());
    }

    private static String generationKey(long tenantId, String deviceId, String sn) {
        return CascadeRecordQueryCacheKeyBuilder
                .buildGeneration(tenantId, deviceId, sn).getKey();
    }

    private static CascadeRecordQuery copy(CascadeRecordQuery source) {
        if (source == null) return null;
        return CascadeRecordQuery.builder()
                .queryId(source.getQueryId()).tenantId(source.getTenantId())
                .createdOrgId(source.getCreatedOrgId()).downstreamSn(source.getDownstreamSn())
                .upstreamPlatformId(source.getUpstreamPlatformId())
                .upstreamPlatformGbId(source.getUpstreamPlatformGbId())
                .initialRegisteredPeerIp(source.getInitialRegisteredPeerIp())
                .upstreamSn(source.getUpstreamSn()).exposedChannelId(source.getExposedChannelId())
                .downstreamDeviceId(source.getDownstreamDeviceId())
                .downstreamChannelId(source.getDownstreamChannelId())
                .relationId(source.getRelationId())
                .relationDeviceChannelId(source.getRelationDeviceChannelId())
                .localSipId(source.getLocalSipId()).localSipHost(source.getLocalSipHost())
                .localSipPort(source.getLocalSipPort()).localSipDomain(source.getLocalSipDomain())
                .localSipTransport(source.getLocalSipTransport())
                .upstreamGbVersion(source.getUpstreamGbVersion())
                .upstreamServerIp(source.getUpstreamServerIp())
                .upstreamServerPort(source.getUpstreamServerPort())
                .upstreamTransport(source.getUpstreamTransport())
                .createdAtEpochMillis(source.getCreatedAtEpochMillis())
                .expiresAtEpochMillis(source.getExpiresAtEpochMillis()).build();
    }

    private static boolean sameOwner(CascadeRecordQuery expected, CascadeRecordQuery actual) {
        return expected != null && actual != null
                && expected.getTenantId() == actual.getTenantId()
                && Objects.equals(expected.getQueryId(), actual.getQueryId())
                && Objects.equals(expected.getDownstreamSn(), actual.getDownstreamSn())
                && Objects.equals(expected.getDownstreamDeviceId(), actual.getDownstreamDeviceId())
                && Objects.equals(expected.getDownstreamChannelId(), actual.getDownstreamChannelId())
                && Objects.equals(expected.getUpstreamPlatformId(), actual.getUpstreamPlatformId())
                && Objects.equals(expected.getUpstreamPlatformGbId(), actual.getUpstreamPlatformGbId())
                && Objects.equals(expected.getInitialRegisteredPeerIp(), actual.getInitialRegisteredPeerIp())
                && Objects.equals(expected.getUpstreamSn(), actual.getUpstreamSn())
                && Objects.equals(expected.getExposedChannelId(), actual.getExposedChannelId())
                && Objects.equals(expected.getRelationId(), actual.getRelationId())
                && Objects.equals(expected.getRelationDeviceChannelId(), actual.getRelationDeviceChannelId())
                && Objects.equals(expected.getLocalSipId(), actual.getLocalSipId())
                && Objects.equals(expected.getLocalSipHost(), actual.getLocalSipHost())
                && expected.getLocalSipPort() == actual.getLocalSipPort()
                && Objects.equals(expected.getLocalSipDomain(), actual.getLocalSipDomain())
                && Objects.equals(expected.getLocalSipTransport(), actual.getLocalSipTransport())
                && Objects.equals(expected.getUpstreamGbVersion(), actual.getUpstreamGbVersion())
                && Objects.equals(expected.getUpstreamServerIp(), actual.getUpstreamServerIp())
                && expected.getUpstreamServerPort() == actual.getUpstreamServerPort()
                && Objects.equals(expected.getUpstreamTransport(), actual.getUpstreamTransport())
                && expected.getExpiresAtEpochMillis() == actual.getExpiresAtEpochMillis();
    }

    private static RecordInfo copyPacket(RecordInfo source, List<RecordInfo.RecordItem> items,
                                         int sumNum, String downstreamSn) {
        Objects.requireNonNull(source, "packet");
        return RecordInfo.builder()
                .deviceIdentification(source.getDeviceIdentification())
                .channelIdentification(source.getChannelIdentification())
                .sn(downstreamSn).sumNum(sumNum)
                .recordList(items.stream().map(CascadeRecordQueryManager::copy).toList())
                .build();
    }

    private static RecordInfo.RecordItem copy(RecordInfo.RecordItem source) {
        Objects.requireNonNull(source, "record item");
        return RecordInfo.RecordItem.builder()
                .deviceIdentification(source.getDeviceIdentification()).name(source.getName())
                .filePath(source.getFilePath()).address(source.getAddress())
                .startTime(source.getStartTime()).endTime(source.getEndTime())
                .secrecy(source.getSecrecy()).type(source.getType())
                .recorderId(source.getRecorderId()).fileSize(source.getFileSize()).build();
    }

    private static void validateRecordItem(RecordInfo.RecordItem item) {
        requireUtf8Bytes(item.getDeviceIdentification(), 128, "record item DeviceID", true);
        requireUtf8Bytes(item.getName(), 512, "record item Name", false);
        requireUtf8Bytes(item.getFilePath(), 4096, "record item FilePath", false);
        requireUtf8Bytes(item.getAddress(), 4096, "record item Address", false);
        requireUtf8Bytes(item.getStartTime(), 32, "record item StartTime", true);
        requireUtf8Bytes(item.getEndTime(), 32, "record item EndTime", true);
        requireUtf8Bytes(item.getType(), 16, "record item Type", false);
        requireUtf8Bytes(item.getRecorderId(), 128, "record item RecorderID", false);
    }

    private static void validateMappingTextLimits(CascadeRecordQuery query) {
        requireUtf8Bytes(query.getUpstreamPlatformGbId(), 128, "upstreamPlatformGbId", true);
        requireUtf8Bytes(query.getInitialRegisteredPeerIp(), 64, "initialRegisteredPeerIp", true);
        requireUtf8Bytes(query.getExposedChannelId(), 128, "exposedChannelId", true);
        requireUtf8Bytes(query.getDownstreamDeviceId(), 128, "downstreamDeviceId", true);
        requireUtf8Bytes(query.getDownstreamChannelId(), 128, "downstreamChannelId", true);
        requireUtf8Bytes(query.getLocalSipId(), 128, "localSipId", true);
        requireUtf8Bytes(query.getLocalSipHost(), 255, "localSipHost", true);
        requireUtf8Bytes(query.getLocalSipDomain(), 128, "localSipDomain", true);
        requireUtf8Bytes(query.getUpstreamServerIp(), 255, "upstreamServerIp", true);
    }

    private static void requireUtf8Bytes(String value, int maxBytes,
                                         String name, boolean required) {
        if (value == null || value.isBlank()) {
            if (required) throw new IllegalArgumentException(name + " is blank");
            return;
        }
        if (value.getBytes(StandardCharsets.UTF_8).length > maxBytes) {
            throw new IllegalArgumentException(name + " exceeds UTF-8 byte limit");
        }
    }

    private static String requireDigest(String value, String name) {
        if (value == null || !DIGEST.matcher(value).matches()) {
            throw new IllegalArgumentException(name + " must be lowercase SHA-256 hex");
        }
        return value;
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException(name + " is blank");
        return value;
    }

    private static String requireToken(String value, String name) {
        String token = requireText(value, name);
        if (token.length() > 128 || token.indexOf('|') >= 0) {
            throw new IllegalArgumentException(name + " contains unsupported characters");
        }
        return token;
    }

    private static void requireCanonicalPositiveLong(String value, String name) {
        if (value == null || value.isEmpty() || value.length() > 19
                || value.charAt(0) < '1' || value.charAt(0) > '9') {
            throw new IllegalArgumentException(name + " must be canonical positive long");
        }
        for (int index = 1; index < value.length(); index++) {
            char character = value.charAt(index);
            if (character < '0' || character > '9') {
                throw new IllegalArgumentException(name + " must be canonical positive long");
            }
        }
        try {
            if (Long.parseLong(value) <= 0L) throw new NumberFormatException();
        } catch (NumberFormatException invalid) {
            throw new IllegalArgumentException(name + " must be canonical positive long", invalid);
        }
    }

    private static void requirePositive(Long value, String name) {
        if (value == null || value <= 0L) throw new IllegalArgumentException(name + " must be positive");
    }

    private static void requirePort(int value, String name) {
        if (value <= 0 || value > 65535) throw new IllegalArgumentException(name + " is invalid");
    }

    private static void requireTransport(String value, String name) {
        String transport = requireText(value, name).toLowerCase(java.util.Locale.ROOT);
        if (!transport.equals("udp") && !transport.equals("tcp")) {
            throw new IllegalArgumentException(name + " must be UDP or TCP");
        }
    }

    public record StageDecision(StageStatus status, CascadeRecordQuery query, String deliveryId,
                                int uniqueItemCount, int requiredDeliveryCount) { }
    public enum StageStatus { READY, DUPLICATE_PACKET, DUPLICATE_ITEMS, SUM_NUM_CONFLICT,
        ITEM_COUNT_CONFLICT, CAPACITY_EXCEEDED, DELIVERY_LIMIT_EXCEEDED, COMPLETED, STALE }

    public record ClaimDecision(ClaimStatus status, DeliveryClaim claim) { }
    public enum ClaimStatus { CLAIMED, BUSY, SENT, STALE }

    public record DeliveryClaim(CascadeRecordQuery query, String deliveryId, String token,
                                long deadlineEpochMillis, RecordInfo payload) { }
    public record DispatchDecision(DispatchStatus status, boolean finished) { }
    public enum DispatchStatus { SENT, FINISHED, OWNER_MISMATCH, STALE }
    public record DueDelivery(CascadeRecordQuery query, String deliveryId) { }
    public record TenantRegistration(long tenantId, long registeredAtEpochMillis) { }
    public record TenantPage(List<TenantRegistration> tenants, long registrySize) {
        public TenantPage {
            tenants = tenants == null ? List.of() : List.copyOf(tenants);
        }
    }

    /** Deterministic durable payload corruption; callers should owner-CAS cancel the generation. */
    public static final class CorruptDeliveryException extends IllegalStateException {
        public CorruptDeliveryException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    interface Store {
        boolean registerTenant(long tenantId, long registeredAtEpochMillis);
        boolean isTenantRegistered(long tenantId);
        TenantPage listTenantRegistrations(int limit);
        boolean retireTenantIfInactive(long tenantId, long registeredAtEpochMillis);
        long incrementPersistent(String key);
        boolean create(String key, CascadeRecordQuery query);
        CascadeRecordQuery get(String key);
        boolean registerActive(long tenantId, String key, String queryId, long expiresAtEpochMillis);
        boolean isActive(long tenantId, String key, String queryId);
        boolean removeActive(long tenantId, String key, String queryId);
        StoreStageResult stage(String key, int sumNum, String packetFingerprint,
                               RecordInfo metadata,
                               LinkedHashMap<String, RecordInfo.RecordItem> orderedItems);
        StoreClaimResult claim(String key, String deliveryId, String token,
                               long deadlineEpochMillis, long now);
        boolean releasePreSend(String key, String deliveryId, String token);
        boolean markOutcomeUnknown(String key, String deliveryId, String token);
        StoreDispatchResult markDispatched(String key, String deliveryId, String token);
        DeliverySnapshot delivery(String key, String deliveryId);
        List<StoreDueDelivery> listDue(long tenantId, long now, int limit);
        int pruneActive(long tenantId, long now, int limit);
        boolean remove(String key, String queryId);
    }

    record StoreStageResult(StageStatus status, String deliveryId,
                            int uniqueItemCount, int requiredDeliveryCount) { }
    record StoreClaimResult(ClaimStatus status, RecordInfo payload) { }
    record StoreDispatchResult(DispatchStatus status, boolean finished) { }
    record DeliverySnapshot(DeliveryState state, String token, boolean finished) { }
    enum DeliveryState { READY, SENDING, SENT }
    record StoreDueDelivery(CascadeRecordQuery query, String deliveryId,
                            String generationKey) { }

    @FunctionalInterface
    private interface CheckedBoolean { boolean get(); }

    /** Single-generation Lua state machine; every mutation keeps the original absolute expiry. */
    static final class RedisStore implements Store {
        private static final String MAPPING = "__mapping__";
        private static final String QUERY_ID = "__query_id__";
        private static final String EXPIRES_AT = "__expires_at__";
        private static final String SUM_NUM = "__sum_num__";
        private static final String UNIQUE_COUNT = "__unique_count__";
        private static final String REQUIRED_COUNT = "__required_count__";
        private static final String SENT_COUNT = "__sent_count__";
        private static final String STORED_BYTES = "__stored_bytes__";
        private static final String DELIVERY_IDS = "__delivery_ids__";
        private static final String FINISHED = "__finished__";
        private static final String SEEN_PREFIX = "seen:";
        private static final String ITEM_PREFIX = "item:";
        private static final String DELIVERY_PREFIX = "delivery:";
        private static final String STATE_SUFFIX = ":state";
        private static final String META_SUFFIX = ":meta";
        private static final String ITEMS_SUFFIX = ":items";

        private static final String CREATE_SCRIPT = """
                if redis.call('exists', KEYS[1]) == 1 then return 0 end
                redis.call('hset', KEYS[1],
                    '__mapping__', ARGV[1],
                    '__query_id__', ARGV[2],
                    '__expires_at__', ARGV[3],
                    '__unique_count__', '0',
                    '__required_count__', '0',
                    '__sent_count__', '0',
                    '__stored_bytes__', '0',
                    '__delivery_ids__', '')
                redis.call('pexpireat', KEYS[1], ARGV[3])
                return 1
                """;
        private static final String STAGE_SCRIPT = """
                if redis.call('hexists', KEYS[1], '__mapping__') == 0 then return {7,0,0} end
                local unique = tonumber(redis.call('hget', KEYS[1], '__unique_count__') or '0')
                local required = tonumber(redis.call('hget', KEYS[1], '__required_count__') or '0')
                if redis.call('hget', KEYS[1], '__finished__') == '1' then return {6,unique,required} end
                local frozen = redis.call('hget', KEYS[1], '__sum_num__')
                if frozen and frozen ~= ARGV[2] then return {4,unique,required} end
                if redis.call('hexists', KEYS[1], 'seen:' .. ARGV[1]) == 1 then
                    return {2,unique,required}
                end
                local fresh = {}
                local fresh_values = {}
                local index = 8
                while index <= #ARGV do
                    local item_field = 'item:' .. ARGV[index]
                    if redis.call('hexists', KEYS[1], item_field) == 0 then
                        table.insert(fresh, ARGV[index])
                        table.insert(fresh_values, ARGV[index + 1])
                    end
                    index = index + 3
                end
                if unique + #fresh > tonumber(ARGV[2]) then return {5,unique,required} end
                local creates_delivery = #fresh > 0 or tonumber(ARGV[2]) == 0
                if creates_delivery and required >= tonumber(ARGV[7]) then
                    return {9,unique,required}
                end
                local added = string.len(ARGV[1]) + 16
                if creates_delivery then
                    added = added + string.len(ARGV[3]) + 192
                    index = 8
                    while index <= #ARGV do
                        local item_field = 'item:' .. ARGV[index]
                        if redis.call('hexists', KEYS[1], item_field) == 0 then
                            added = added + (2 * string.len(ARGV[index]))
                                + tonumber(ARGV[index + 2]) + 16
                        end
                        index = index + 3
                    end
                end
                local stored = tonumber(redis.call('hget', KEYS[1], '__stored_bytes__') or '0')
                if stored + added > tonumber(ARGV[6]) then return {8,unique,required} end
                if not frozen then redis.call('hset', KEYS[1], '__sum_num__', ARGV[2]) end
                redis.call('hset', KEYS[1],
                    'seen:' .. ARGV[1], '1',
                    '__stored_bytes__', tostring(stored + added))
                for item_index = 1, #fresh do
                    redis.call('hset', KEYS[1], 'item:' .. fresh[item_index], fresh_values[item_index])
                end
                if #fresh == 0 and tonumber(ARGV[2]) > 0 then return {3,unique,required} end
                unique = unique + #fresh
                required = required + 1
                local base = 'delivery:' .. ARGV[1]
                local delivery_ids = redis.call('hget', KEYS[1], '__delivery_ids__') or ''
                redis.call('hset', KEYS[1],
                    '__unique_count__', tostring(unique),
                    '__required_count__', tostring(required),
                    '__delivery_ids__', delivery_ids .. ARGV[1],
                    base .. ':state', 'READY',
                    base .. ':meta', ARGV[3],
                    base .. ':items', table.concat(fresh, ','))
                return {1,unique,required}
                """;
        private static final String CLAIM_SCRIPT = """
                if redis.call('hexists', KEYS[1], '__mapping__') == 0 then return 4 end
                local field = 'delivery:' .. ARGV[1] .. ':state'
                local state = redis.call('hget', KEYS[1], field)
                if not state then return 4 end
                if string.sub(state, 1, 5) == 'SENT|' then return 3 end
                if string.sub(state, 1, 8) == 'SENDING|' then
                    local last = string.match(state, '|(%d+)$')
                    if not last then return 4 end
                    if tonumber(last) > tonumber(ARGV[4]) then return 2 end
                elseif state ~= 'READY' then
                    return 4
                end
                redis.call('hset', KEYS[1], field,
                    'SENDING|' .. ARGV[2] .. '|' .. ARGV[3])
                return 1
                """;
        private static final String RELEASE_SCRIPT = """
                local field = 'delivery:' .. ARGV[1] .. ':state'
                local state = redis.call('hget', KEYS[1], field)
                local prefix = 'SENDING|' .. ARGV[2] .. '|'
                if state and string.sub(state, 1, string.len(prefix)) == prefix then
                    redis.call('hset', KEYS[1], field, 'READY')
                    return 1
                end
                return 0
                """;
        private static final String UNKNOWN_SCRIPT = """
                local state = redis.call('hget', KEYS[1], 'delivery:' .. ARGV[1] .. ':state')
                local prefix = 'SENDING|' .. ARGV[2] .. '|'
                if state and string.sub(state, 1, string.len(prefix)) == prefix then return 1 end
                return 0
                """;
        private static final String MARK_SENT_SCRIPT = """
                if redis.call('hexists', KEYS[1], '__mapping__') == 0 then return {4,0} end
                local field = 'delivery:' .. ARGV[1] .. ':state'
                local state = redis.call('hget', KEYS[1], field)
                if state == 'SENT|' .. ARGV[2] then
                    local finished = redis.call('hget', KEYS[1], '__finished__') == '1' and 1 or 0
                    return {finished == 1 and 1 or 2, finished}
                end
                local prefix = 'SENDING|' .. ARGV[2] .. '|'
                if not state or string.sub(state, 1, string.len(prefix)) ~= prefix then return {3,0} end
                redis.call('hset', KEYS[1], field, 'SENT|' .. ARGV[2])
                local sent = redis.call('hincrby', KEYS[1], '__sent_count__', 1)
                local unique = tonumber(redis.call('hget', KEYS[1], '__unique_count__') or '-1')
                local required = tonumber(redis.call('hget', KEYS[1], '__required_count__') or '-2')
                local sum = tonumber(redis.call('hget', KEYS[1], '__sum_num__') or '-3')
                if unique == sum and sent == required then
                    redis.call('hset', KEYS[1], '__finished__', '1')
                    return {1,1}
                end
                return {2,0}
                """;
        private static final String REMOVE_GENERATION_SCRIPT = """
                if redis.call('hget', KEYS[1], '__query_id__') == ARGV[1] then
                    return redis.call('del', KEYS[1])
                end
                return 0
                """;
        private static final String REMOVE_ACTIVE_SCRIPT = """
                local current = redis.call('hget', KEYS[1], ARGV[1])
                local prefix = ARGV[2] .. '|'
                if not current then redis.call('persist', KEYS[1]); return 1 end
                if string.sub(current, 1, string.len(prefix)) == prefix then
                    redis.call('hdel', KEYS[1], ARGV[1])
                    redis.call('hdel', KEYS[1], '__active_count__')
                    local legacy = redis.call('hkeys', KEYS[1])
                    for _, field in ipairs(legacy) do
                        if string.sub(field, 1, 19) == '__platform_count__:' then
                            redis.call('hdel', KEYS[1], field)
                        end
                    end
                    redis.call('persist', KEYS[1])
                    return 1
                end
                redis.call('persist', KEYS[1])
                return 0
                """;
        private static final String REMOVE_CORRUPT_ACTIVE_SCRIPT = """
                if redis.call('hget', KEYS[1], ARGV[1]) == ARGV[2] then
                    redis.call('hdel', KEYS[1], ARGV[1])
                    redis.call('persist', KEYS[1])
                    return 1
                end
                redis.call('persist', KEYS[1])
                return 0
                """;
        private static final String REGISTER_TENANT_SCRIPT = """
                local current = redis.call('hget', KEYS[1], ARGV[1])
                if not current or not string.match(current, '^[1-9][0-9]*$') then
                    redis.call('hset', KEYS[1], ARGV[1], ARGV[2])
                end
                redis.call('persist', KEYS[1])
                return redis.call('hexists', KEYS[1], ARGV[1])
                """;
        private static final String RETIRE_INACTIVE_TENANT_SCRIPT = """
                if redis.call('hget', KEYS[1], ARGV[1]) ~= ARGV[2] then return 0 end
                local fields = redis.call('hkeys', KEYS[2])
                for _, field in ipairs(fields) do
                    if string.sub(field, 1, 2) ~= '__' then return 0 end
                end
                redis.call('del', KEYS[2])
                return redis.call('hdel', KEYS[1], ARGV[1])
                """;
        private static final String REGISTER_ACTIVE_SCRIPT = """
                local current = redis.call('hget', KEYS[1], ARGV[1])
                if current then
                    redis.call('persist', KEYS[1])
                    return current == ARGV[2] and 1 or 0
                end
                local tenant_count = 0
                local platform_count = 0
                local entries = redis.call('hgetall', KEYS[1])
                for index = 1, #entries, 2 do
                    local field = entries[index]
                    local value = entries[index + 1]
                    if string.sub(field, 1, 2) ~= '__' then
                        tenant_count = tenant_count + 1
                        local platform = string.match(value, '|([1-9][0-9]*)$')
                        if platform == ARGV[3] then platform_count = platform_count + 1 end
                    end
                end
                if tenant_count >= tonumber(ARGV[4])
                    or platform_count >= tonumber(ARGV[5]) then
                    redis.call('persist', KEYS[1]); return 0
                end
                redis.call('hset', KEYS[1], ARGV[1], ARGV[2])
                redis.call('hdel', KEYS[1], '__active_count__')
                for index = 1, #entries, 2 do
                    local field = entries[index]
                    if string.sub(field, 1, 19) == '__platform_count__:' then
                        redis.call('hdel', KEYS[1], field)
                    end
                end
                redis.call('persist', KEYS[1])
                return 1
                """;
        private static final String INCREMENT_PERSISTENT_SCRIPT = """
                local value = redis.call('incr', KEYS[1])
                redis.call('persist', KEYS[1])
                return value
                """;
        private static final String HASH_SCAN_SCRIPT = """
                return redis.call('hscan', KEYS[1], ARGV[1],
                    'match', ARGV[2], 'count', ARGV[3])
                """;

        private final StringRedisTemplate strings;
        /** Best-effort fair scan state; CAS delivery claims absorb duplicates after restart. */
        private final Map<String, HashScanPosition> scanPositions = new ConcurrentHashMap<>();
        private final Map<String, Object> scanLocks = new ConcurrentHashMap<>();
        private final Map<String, Integer> deliveryOffsets = new ConcurrentHashMap<>();

        RedisStore(RedisOps redisOps) {
            RedisOps value = Objects.requireNonNull(redisOps, "redisOps");
            this.strings = Objects.requireNonNull(
                    value.getStringRedisTemplate(), "stringRedisTemplate");
        }

        @Override
        public boolean registerTenant(long tenantId, long registeredAtEpochMillis) {
            return Boolean.TRUE.equals(evalBoolean(REGISTER_TENANT_SCRIPT,
                    tenantRegistryKey(), Long.toString(tenantId),
                    Long.toString(registeredAtEpochMillis)));
        }

        @Override
        public boolean isTenantRegistered(long tenantId) {
            Object raw = strings.opsForHash().get(tenantRegistryKey(), Long.toString(tenantId));
            return raw != null && asciiPositive(String.valueOf(raw));
        }

        @Override
        public TenantPage listTenantRegistrations(int limit) {
            HashScanPage page = scanHashPage(
                    tenantRegistryKey(), "tenants", "*", limit);
            List<TenantRegistration> tenants = new ArrayList<>(page.entries().size());
            for (Map.Entry<String, String> entry : page.entries()) {
                String value = entry.getKey();
                if (!asciiPositive(value) || !asciiPositive(entry.getValue())) continue;
                try {
                    long tenant = Long.parseLong(value);
                    long registeredAt = Long.parseLong(entry.getValue());
                    if (tenant > 0L && registeredAt > 0L) {
                        tenants.add(new TenantRegistration(tenant, registeredAt));
                    }
                } catch (NumberFormatException ignored) {
                    // Corrupt global registry fields stay for operator inspection.
                }
            }
            Long size = strings.opsForHash().size(tenantRegistryKey());
            return new TenantPage(tenants, size == null ? 0L : size);
        }

        @Override
        public boolean retireTenantIfInactive(long tenantId, long registeredAtEpochMillis) {
            return Boolean.TRUE.equals(evalBoolean(RETIRE_INACTIVE_TENANT_SCRIPT,
                    new String[]{tenantRegistryKey(), activeKey(tenantId)},
                    Long.toString(tenantId), Long.toString(registeredAtEpochMillis)));
        }

        @Override
        public long incrementPersistent(String key) {
            Long value = evalInteger(INCREMENT_PERSISTENT_SCRIPT, key);
            if (value == null) throw new IllegalStateException("Redis INCR returned null");
            return value;
        }

        @Override
        public boolean create(String key, CascadeRecordQuery query) {
            Long result = evalInteger(CREATE_SCRIPT, key,
                    JSON.toJSONString(query), query.getQueryId(),
                    Long.toString(query.getExpiresAtEpochMillis()));
            return result != null && result == 1L;
        }

        @Override
        public CascadeRecordQuery get(String key) {
            Object raw = strings.opsForHash().get(key, MAPPING);
            if (raw == null) return null;
            try {
                CascadeRecordQuery query = JSON.parseObject(
                        String.valueOf(raw), CascadeRecordQuery.class);
                Object queryId = strings.opsForHash().get(key, QUERY_ID);
                Object expiresAt = strings.opsForHash().get(key, EXPIRES_AT);
                if (query == null || queryId == null || expiresAt == null
                        || !Objects.equals(query.getQueryId(), String.valueOf(queryId))
                        || query.getExpiresAtEpochMillis()
                        != Long.parseLong(String.valueOf(expiresAt))) {
                    throw new IllegalStateException("mapping fence fields disagree");
                }
                return query;
            } catch (RuntimeException corrupt) {
                throw new IllegalStateException("cascade RecordInfo mapping is corrupt", corrupt);
            }
        }

        @Override
        public boolean registerActive(long tenantId, String key, String queryId,
                                      long expiresAtEpochMillis) {
            CascadeRecordQuery query = get(key);
            String value = activeValue(queryId, query, expiresAtEpochMillis);
            return Boolean.TRUE.equals(evalBoolean(
                    REGISTER_ACTIVE_SCRIPT, activeKey(tenantId), key, value,
                    Long.toString(query.getUpstreamPlatformId()),
                    Integer.toString(MAX_ACTIVE_QUERIES_PER_TENANT),
                    Integer.toString(MAX_ACTIVE_QUERIES_PER_PLATFORM)));
        }

        @Override
        public boolean isActive(long tenantId, String key, String queryId) {
            Object raw = strings.opsForHash().get(activeKey(tenantId), key);
            return raw != null && String.valueOf(raw).startsWith(queryId + "|");
        }

        @Override
        public boolean removeActive(long tenantId, String key, String queryId) {
            return Boolean.TRUE.equals(evalBoolean(REMOVE_ACTIVE_SCRIPT,
                    activeKey(tenantId), key, queryId));
        }

        @Override
        public StoreStageResult stage(String key, int sumNum, String packetFingerprint,
                                      RecordInfo metadata,
                                      LinkedHashMap<String, RecordInfo.RecordItem> orderedItems) {
            List<String> args = new ArrayList<>(7 + orderedItems.size() * 3);
            args.add(packetFingerprint);
            args.add(Integer.toString(sumNum));
            args.add(JSON.toJSONString(metadata));
            args.add(Long.toString(getRequiredExpiry(key)));
            args.add(Integer.toString(orderedItems.size()));
            args.add(Long.toString(MAX_GENERATION_WIRE_BYTES));
            args.add(Integer.toString(MAX_DELIVERIES_PER_QUERY));
            orderedItems.forEach((fingerprint, item) -> {
                args.add(fingerprint);
                String json = JSON.toJSONString(item);
                args.add(json);
                args.add(Integer.toString(json.getBytes(StandardCharsets.UTF_8).length));
            });
            List<?> raw = evalMulti(STAGE_SCRIPT, key, args.toArray(String[]::new));
            long code = multiLong(raw, 0);
            return new StoreStageResult(stageStatus(code),
                    code == 1L ? packetFingerprint : null,
                    Math.toIntExact(multiLong(raw, 1)),
                    Math.toIntExact(multiLong(raw, 2)));
        }

        @Override
        public StoreClaimResult claim(String key, String deliveryId, String token,
                                      long deadlineEpochMillis, long now) {
            Long code = evalInteger(CLAIM_SCRIPT, key, deliveryId, token,
                    Long.toString(deadlineEpochMillis), Long.toString(now));
            ClaimStatus status = claimStatus(code == null ? -1L : code);
            if (status != ClaimStatus.CLAIMED) return new StoreClaimResult(status, null);
            try {
                return new StoreClaimResult(status, loadPayload(key, deliveryId));
            } catch (RuntimeException corruptPayload) {
                evalBoolean(RELEASE_SCRIPT, key, deliveryId, token);
                throw new CorruptDeliveryException(
                        "RecordInfo durable delivery payload is corrupt", corruptPayload);
            }
        }

        @Override
        public boolean releasePreSend(String key, String deliveryId, String token) {
            return Boolean.TRUE.equals(evalBoolean(RELEASE_SCRIPT, key, deliveryId, token));
        }

        @Override
        public boolean markOutcomeUnknown(String key, String deliveryId, String token) {
            return Boolean.TRUE.equals(evalBoolean(UNKNOWN_SCRIPT, key, deliveryId, token));
        }

        @Override
        public StoreDispatchResult markDispatched(String key, String deliveryId, String token) {
            List<?> raw = evalMulti(MARK_SENT_SCRIPT, key, deliveryId, token);
            long code = multiLong(raw, 0);
            boolean finished = multiLong(raw, 1) == 1L;
            if (finished) clearScanPosition(key, "delivery");
            return new StoreDispatchResult(dispatchStatus(code), finished);
        }

        @Override
        public DeliverySnapshot delivery(String key, String deliveryId) {
            Object rawState = strings.opsForHash().get(key, stateField(deliveryId));
            if (rawState == null) return null;
            String state = String.valueOf(rawState);
            boolean finished = "1".equals(strings.opsForHash().get(key, FINISHED));
            if (state.equals("READY")) return new DeliverySnapshot(DeliveryState.READY, null, finished);
            if (state.startsWith("SENDING|")) {
                String[] fields = state.split("\\|", -1);
                if (fields.length != 3) throw new IllegalStateException("delivery state is corrupt");
                return new DeliverySnapshot(DeliveryState.SENDING, fields[1], finished);
            }
            if (state.startsWith("SENT|")) {
                return new DeliverySnapshot(DeliveryState.SENT, state.substring(5), finished);
            }
            throw new IllegalStateException("delivery state is corrupt");
        }

        @Override
        public List<StoreDueDelivery> listDue(long tenantId, long now, int limit) {
            List<StoreDueDelivery> due = new ArrayList<>();
            HashScanPage activePage = scanHashPage(activeKey(tenantId), "due", "*",
                    Math.min(limit, MAX_ACTIVE_QUERIES_PER_TENANT));
            List<Map.Entry<String, String>> activeEntries = activePage.entries().stream()
                    .filter(entry -> !entry.getKey().startsWith("__")).toList();
            for (int activeIndex = 0; activeIndex < activeEntries.size(); activeIndex++) {
                Map.Entry<String, String> activeEntry = activeEntries.get(activeIndex);
                String key = activeEntry.getKey();
                try {
                    ActiveValue reference = parseActive(activeEntry.getValue());
                    CascadeRecordQuery query = get(key);
                    if (reference == null || query == null || query.getTenantId() != tenantId
                            || !Objects.equals(reference.queryId(), query.getQueryId())
                            || reference.expiresAtEpochMillis() != query.getExpiresAtEpochMillis()
                            || reference.platformId() != query.getUpstreamPlatformId()
                            || query.getExpiresAtEpochMillis() <= now
                            || "1".equals(strings.opsForHash().get(key, FINISHED))) {
                        clearScanPosition(key, "delivery");
                        continue;
                    }
                    int activeRemaining = activeEntries.size() - activeIndex;
                    int dueBudget = Math.max(1, (limit - due.size()) / activeRemaining);
                    due.addAll(listDueDeliveries(key, query, now, dueBudget));
                } catch (RuntimeException corruptEntry) {
                    log.warn("跳过损坏的RecordInfo active generation: tenantId={}, key={}",
                            tenantId, key);
                }
            }
            return due;
        }

        private List<StoreDueDelivery> listDueDeliveries(
                String key, CascadeRecordQuery query, long now, int dueBudget) {
            Object idsRaw = strings.opsForHash().get(key, DELIVERY_IDS);
            Object requiredRaw = strings.opsForHash().get(key, REQUIRED_COUNT);
            if (idsRaw == null || requiredRaw == null) {
                throw new IllegalStateException("delivery index metadata is missing");
            }
            String ids = String.valueOf(idsRaw);
            if ((ids.length() & 63) != 0) {
                throw new IllegalStateException("delivery index length is corrupt");
            }
            int count = ids.length() / 64;
            if (count > MAX_DELIVERIES_PER_QUERY
                    || !asciiNonNegative(String.valueOf(requiredRaw))
                    || Long.parseLong(String.valueOf(requiredRaw)) != count) {
                throw new IllegalStateException("delivery index count is corrupt");
            }
            if (count == 0) return List.of();

            String scope = key + "|delivery";
            Object lock = scanLocks.computeIfAbsent(scope, ignored -> new Object());
            synchronized (lock) {
                int start = Math.floorMod(deliveryOffsets.getOrDefault(scope, 0), count);
                int probes = Math.min(count, DELIVERY_STATE_PROBE_BUDGET);
                List<String> deliveryIds = new ArrayList<>(probes);
                List<Object> stateFields = new ArrayList<>(probes);
                for (int offset = 0; offset < probes; offset++) {
                    int index = (start + offset) % count;
                    String deliveryId = ids.substring(index * 64, (index + 1) * 64);
                    requireDigest(deliveryId, "delivery index id");
                    deliveryIds.add(deliveryId);
                    stateFields.add(stateField(deliveryId));
                }
                deliveryOffsets.put(scope, (start + probes) % count);
                List<Object> states = strings.opsForHash().multiGet(key, stateFields);
                if (states == null || states.size() != deliveryIds.size()) {
                    throw new IllegalStateException("delivery state batch is incomplete");
                }
                List<StoreDueDelivery> result = new ArrayList<>(dueBudget);
                for (int index = 0; index < deliveryIds.size() && result.size() < dueBudget;
                     index++) {
                    Object raw = states.get(index);
                    String state = raw == null ? "" : String.valueOf(raw);
                    if (state.equals("READY") || sendingExpired(state, now)) {
                        result.add(new StoreDueDelivery(query, deliveryIds.get(index), key));
                    }
                }
                return result;
            }
        }

        @Override
        public int pruneActive(long tenantId, long now, int limit) {
            int removed = 0;
            HashScanPage page = scanHashPage(activeKey(tenantId), "prune", "*", limit);
            for (Map.Entry<String, String> entry : page.entries()) {
                String key = entry.getKey();
                if (key.startsWith("__")) continue;
                try {
                    ActiveValue value = parseActive(entry.getValue());
                    CascadeRecordQuery query = null;
                    if (value != null) {
                        try {
                            query = get(key);
                        } catch (RuntimeException corruptGeneration) {
                            boolean deleted = removeCorruptActive(
                                    tenantId, key, entry.getValue());
                            if (deleted) {
                                clearScanPosition(key, "delivery");
                                if (++removed == limit) break;
                            }
                            log.warn("摘除损坏的RecordInfo generation active引用: tenantId={}, key={}",
                                    tenantId, key);
                            continue;
                        }
                    }
                    boolean terminal = query != null
                            && "1".equals(strings.opsForHash().get(key, FINISHED));
                    if (value == null || value.expiresAtEpochMillis() <= now
                            || query == null || terminal) {
                        boolean deleted = value == null
                                ? removeCorruptActive(tenantId, key, entry.getValue())
                                : removeActive(tenantId, key, value.queryId());
                        if (deleted) {
                            clearScanPosition(key, "delivery");
                            if (++removed == limit) break;
                        }
                    }
                } catch (RuntimeException corruptEntry) {
                    log.warn("隔离损坏的RecordInfo active entry: tenantId={}, key={}, error={}",
                            tenantId, key,
                            SensitiveLogSanitizer.sanitize(corruptEntry.getMessage()));
                }
            }
            return removed;
        }

        @Override
        public boolean remove(String key, String queryId) {
            boolean removed = Boolean.TRUE.equals(
                    evalBoolean(REMOVE_GENERATION_SCRIPT, key, queryId));
            if (removed) clearScanPosition(key, "delivery");
            return removed;
        }

        private RecordInfo loadPayload(String key, String deliveryId) {
            Object metaRaw = strings.opsForHash().get(key, metaField(deliveryId));
            Object itemsRaw = strings.opsForHash().get(key, itemsField(deliveryId));
            if (metaRaw == null || itemsRaw == null) {
                throw new IllegalStateException("delivery payload is incomplete");
            }
            RecordInfo metadata = JSON.parseObject(String.valueOf(metaRaw), RecordInfo.class);
            List<RecordInfo.RecordItem> items = new ArrayList<>();
            String joined = String.valueOf(itemsRaw);
            if (!joined.isEmpty()) {
                for (String fingerprint : joined.split(",", -1)) {
                    Object itemRaw = strings.opsForHash().get(key, ITEM_PREFIX + fingerprint);
                    if (itemRaw == null) throw new IllegalStateException("delivery item is missing");
                    items.add(JSON.parseObject(String.valueOf(itemRaw), RecordInfo.RecordItem.class));
                }
            }
            metadata.setRecordList(List.copyOf(items));
            return metadata;
        }

        private long getRequiredExpiry(String key) {
            Object raw = strings.opsForHash().get(key, EXPIRES_AT);
            if (raw == null) throw new IllegalStateException("generation expiry is missing");
            try {
                return Long.parseLong(String.valueOf(raw));
            } catch (NumberFormatException corrupt) {
                throw new IllegalStateException("generation expiry is corrupt", corrupt);
            }
        }

        private String activeValue(String queryId, CascadeRecordQuery query, long expiresAt) {
            if (query == null) {
                throw new IllegalStateException("active query mapping is missing");
            }
            return queryId + "|" + query.getCreatedOrgId() + "|" + expiresAt
                    + "|" + query.getUpstreamPlatformId();
        }

        private ActiveValue parseActive(String raw) {
            String[] fields = raw == null ? new String[0] : raw.split("\\|", -1);
            if (fields.length != 4) return null;
            try {
                return new ActiveValue(fields[0], Long.parseLong(fields[1]),
                        Long.parseLong(fields[2]), Long.parseLong(fields[3]));
            } catch (NumberFormatException corrupt) {
                return null;
            }
        }

        private HashScanPage scanHashPage(String key, String purpose,
                                          String pattern, int budget) {
            String scope = key + "|" + purpose;
            Object lock = scanLocks.computeIfAbsent(scope, ignored -> new Object());
            synchronized (lock) {
                HashScanPosition position = scanPositions.getOrDefault(
                        scope, new HashScanPosition("0", List.of()));
                List<Map.Entry<String, String>> available = position.pending();
                String nextCursor = position.nextCursor();
                if (available.isEmpty()) {
                    RawScan scan = parseScan(evalMulti(HASH_SCAN_SCRIPT, key,
                            position.nextCursor(), pattern, Integer.toString(budget)));
                    available = scan.entries();
                    nextCursor = scan.nextCursor();
                }
                int end = Math.min(available.size(), budget);
                List<Map.Entry<String, String>> selected = List.copyOf(available.subList(0, end));
                List<Map.Entry<String, String>> pending = end == available.size()
                        ? List.of() : List.copyOf(available.subList(end, available.size()));
                if (pending.isEmpty() && "0".equals(nextCursor)) {
                    scanPositions.remove(scope);
                    scanLocks.remove(scope, lock);
                } else {
                    scanPositions.put(scope, new HashScanPosition(nextCursor, pending));
                }
                return new HashScanPage(selected);
            }
        }

        private void clearScanPosition(String key, String purpose) {
            String scope = key + "|" + purpose;
            scanPositions.remove(scope);
            deliveryOffsets.remove(scope);
            scanLocks.remove(scope);
        }

        private boolean removeCorruptActive(long tenantId, String field, String expectedValue) {
            return Boolean.TRUE.equals(evalBoolean(REMOVE_CORRUPT_ACTIVE_SCRIPT,
                    activeKey(tenantId), field, expectedValue));
        }

        private RawScan parseScan(Object raw) {
            if (!(raw instanceof List<?> outer) || outer.size() != 2) {
                throw new IllegalStateException("Redis HSCAN returned malformed result");
            }
            String next = text(outer.get(0));
            if (!asciiNonNegative(next)) {
                throw new IllegalStateException("Redis HSCAN cursor is corrupt");
            }
            List<Map.Entry<String, String>> entries = new ArrayList<>();
            Object payload = outer.get(1);
            if (payload instanceof List<?> values) {
                if (!values.isEmpty() && values.getFirst() instanceof Map.Entry<?, ?>) {
                    for (Object value : values) {
                        Map.Entry<?, ?> entry = (Map.Entry<?, ?>) value;
                        entries.add(Map.entry(text(entry.getKey()), text(entry.getValue())));
                    }
                } else {
                    if ((values.size() & 1) != 0) {
                        throw new IllegalStateException("Redis HSCAN field/value result is odd");
                    }
                    for (int index = 0; index < values.size(); index += 2) {
                        entries.add(Map.entry(text(values.get(index)), text(values.get(index + 1))));
                    }
                }
            } else {
                throw new IllegalStateException("Redis HSCAN payload is malformed");
            }
            return new RawScan(next, entries);
        }

        private String text(Object value) {
            return value instanceof byte[] bytes
                    ? new String(bytes, StandardCharsets.UTF_8) : String.valueOf(value);
        }

        private boolean sendingExpired(String state, long now) {
            if (!state.startsWith("SENDING|")) return false;
            String[] fields = state.split("\\|", -1);
            if (fields.length != 3) return false;
            try {
                return Long.parseLong(fields[2]) <= now;
            } catch (NumberFormatException corrupt) {
                return false;
            }
        }

        private String tenantRegistryKey() {
            return CascadeRecordQueryRegistryCacheKeyBuilder.tenantRegistry().getKey();
        }

        private String activeKey(long tenantId) {
            return CascadeRecordQueryRegistryCacheKeyBuilder.activeRegistry(tenantId).getKey();
        }

        private String stateField(String deliveryId) { return DELIVERY_PREFIX + deliveryId + STATE_SUFFIX; }
        private String metaField(String deliveryId) { return DELIVERY_PREFIX + deliveryId + META_SUFFIX; }
        private String itemsField(String deliveryId) { return DELIVERY_PREFIX + deliveryId + ITEMS_SUFFIX; }

        private Long evalInteger(String script, String key, String... arguments) {
            Object raw = eval(script, ReturnType.INTEGER, key, arguments);
            return raw instanceof Number number ? number.longValue() : null;
        }

        private Boolean evalBoolean(String script, String key, String... arguments) {
            Object raw = eval(script, ReturnType.BOOLEAN, key, arguments);
            return raw instanceof Boolean value ? value : raw instanceof Number number
                    ? number.longValue() != 0L : null;
        }

        private Boolean evalBoolean(String script, String[] keys, String... arguments) {
            Object raw = eval(script, ReturnType.BOOLEAN, keys, arguments);
            return raw instanceof Boolean value ? value : raw instanceof Number number
                    ? number.longValue() != 0L : null;
        }

        @SuppressWarnings("unchecked")
        private List<?> evalMulti(String script, String key, String... arguments) {
            Object raw = eval(script, ReturnType.MULTI, key, arguments);
            if (!(raw instanceof List<?> values)) {
                throw new IllegalStateException("Redis Lua did not return a list");
            }
            return values;
        }

        private Object eval(String script, ReturnType type, String key, String[] arguments) {
            return eval(script, type, new String[]{key}, arguments);
        }

        private Object eval(String script, ReturnType type, String[] keys, String[] arguments) {
            RedisSerializer<String> serializer = strings.getStringSerializer();
            byte[][] keysAndArgs = new byte[arguments.length + keys.length][];
            int offset = 0;
            for (String key : keys) {
                keysAndArgs[offset++] = serializer.serialize(key);
            }
            for (int index = 0; index < arguments.length; index++) {
                keysAndArgs[offset + index] = serializer.serialize(arguments[index]);
            }
            return strings.execute((RedisCallback<Object>) connection -> connection.eval(
                    serializer.serialize(script), type, keys.length, keysAndArgs));
        }

        private long multiLong(List<?> values, int index) {
            if (values == null || values.size() <= index) {
                throw new IllegalStateException("Redis Lua result is incomplete");
            }
            Object value = values.get(index);
            if (value instanceof Number number) return number.longValue();
            String text = value instanceof byte[] bytes
                    ? new String(bytes, StandardCharsets.UTF_8) : String.valueOf(value);
            return Long.parseLong(text);
        }

        private StageStatus stageStatus(long code) {
            return switch ((int) code) {
                case 1 -> StageStatus.READY;
                case 2 -> StageStatus.DUPLICATE_PACKET;
                case 3 -> StageStatus.DUPLICATE_ITEMS;
                case 4 -> StageStatus.SUM_NUM_CONFLICT;
                case 5 -> StageStatus.ITEM_COUNT_CONFLICT;
                case 6 -> StageStatus.COMPLETED;
                case 7 -> StageStatus.STALE;
                case 8 -> StageStatus.CAPACITY_EXCEEDED;
                case 9 -> StageStatus.DELIVERY_LIMIT_EXCEEDED;
                default -> throw new IllegalStateException("unknown stage result " + code);
            };
        }

        private ClaimStatus claimStatus(long code) {
            return switch ((int) code) {
                case 1 -> ClaimStatus.CLAIMED;
                case 2 -> ClaimStatus.BUSY;
                case 3 -> ClaimStatus.SENT;
                case 4 -> ClaimStatus.STALE;
                default -> throw new IllegalStateException("unknown claim result " + code);
            };
        }

        private DispatchStatus dispatchStatus(long code) {
            return switch ((int) code) {
                case 1 -> DispatchStatus.FINISHED;
                case 2 -> DispatchStatus.SENT;
                case 3 -> DispatchStatus.OWNER_MISMATCH;
                case 4 -> DispatchStatus.STALE;
                default -> throw new IllegalStateException("unknown dispatch result " + code);
            };
        }

        private boolean asciiPositive(String value) {
            if (value == null || value.isEmpty() || value.charAt(0) < '1' || value.charAt(0) > '9') {
                return false;
            }
            for (int index = 1; index < value.length(); index++) {
                char c = value.charAt(index);
                if (c < '0' || c > '9') return false;
            }
            return true;
        }

        private boolean asciiNonNegative(String value) {
            if (value == null || value.isEmpty()) return false;
            for (int index = 0; index < value.length(); index++) {
                char c = value.charAt(index);
                if (c < '0' || c > '9') return false;
            }
            return true;
        }

        private record ActiveValue(String queryId, long createdOrgId,
                                   long expiresAtEpochMillis, long platformId) { }
        private record RawScan(String nextCursor, List<Map.Entry<String, String>> entries) { }
        private record HashScanPage(List<Map.Entry<String, String>> entries) { }
        private record HashScanPosition(String nextCursor,
                                        List<Map.Entry<String, String>> pending) { }
    }
}
