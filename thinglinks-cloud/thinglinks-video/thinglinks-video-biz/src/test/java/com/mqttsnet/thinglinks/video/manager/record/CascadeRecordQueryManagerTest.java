package com.mqttsnet.thinglinks.video.manager.record;

import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.model.cache.CacheKeyBuilder;
import com.mqttsnet.thinglinks.common.cache.video.record.CascadeRecordQueryCacheKeyBuilder;
import com.mqttsnet.thinglinks.video.dto.gb28181.cascade.CascadeRecordQuery;
import com.mqttsnet.thinglinks.video.dto.gb28181.record.RecordInfo;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CascadeRecordQueryManagerTest {

    private static final long TENANT_ID = 41L;
    private static final long ORG_ID = 410L;
    private static final long NOW = 1_777_777_777_000L;
    private MutableClock clock;
    private InMemoryStore store;
    private CascadeRecordQueryManager manager;
    private int querySequence;
    private int claimSequence;

    @BeforeEach
    void setUp() {
        ContextUtil.setTenantId(TENANT_ID);
        ContextUtil.setCurrentCompanyId(ORG_ID);
        clock = new MutableClock(NOW);
        store = new InMemoryStore(clock);
        manager = newManager();
    }

    @AfterEach
    void clearContext() {
        ContextUtil.remove();
    }

    @Test
    void generationKeyUsesTenantAndLengthPrefixedDeviceSnTuple() {
        String previous = CacheKeyBuilder.Key.getPrefix();
        CacheKeyBuilder.Key.setPrefix("lc");
        try {
            assertEquals("lc:41:video:def_cascade_record_query:id:string:8:device:a2:12",
                    CascadeRecordQueryCacheKeyBuilder
                            .buildGeneration(41L, "device:a", "12").getKey());
            assertEquals("lc:42:video:def_cascade_record_query:id:string:8:device:a2:12",
                    CascadeRecordQueryCacheKeyBuilder
                            .buildGeneration(42L, "device:a", "12").getKey());
            assertNull(CascadeRecordQueryCacheKeyBuilder.buildSequence(41L).getExpire());
        } finally {
            CacheKeyBuilder.Key.setPrefix(previous);
        }
    }

    @Test
    void preSendFailureReleasesClaimAndSamePacketCanBeDispatchedLater() {
        CascadeRecordQuery query = manager.create(candidate("101"));
        var staged = manager.stagePacket("device-a", query.getDownstreamSn(), 1,
                fp("p1"), packet("downstream", item("A")), List.of(fp("A")));
        var first = manager.claimPacket("device-a", query.getDownstreamSn(), staged.deliveryId());

        assertTrue(manager.releasePreSend(first.claim()));
        var second = manager.claimPacket("device-a", query.getDownstreamSn(), staged.deliveryId());
        assertFalse(first.claim().token().equals(second.claim().token()));
        assertEquals(List.of("A"), itemNames(second.claim().payload()));
        assertEquals(CascadeRecordQueryManager.DispatchStatus.FINISHED,
                manager.markDispatched(second.claim()).status());
        assertEquals(1, store.state(query).uniqueItems.size());
        assertEquals(1, store.state(query).requiredDeliveryCount);
        assertEquals(1, store.state(query).sentDeliveryCount);
    }

    @Test
    void secondInstanceReclaimsReadyPacketAfterCrashBeforeClaimOrSend() {
        CascadeRecordQuery query = manager.create(candidate("102"));
        var staged = manager.stagePacket("device-a", query.getDownstreamSn(), 1,
                fp("p1"), packet("downstream", item("A")), List.of(fp("A")));

        CascadeRecordQueryManager secondInstance = newManager();
        List<CascadeRecordQueryManager.DueDelivery> due = secondInstance.listDue(10);
        assertEquals(1, due.size());
        assertEquals(staged.deliveryId(), due.getFirst().deliveryId());
        var claim = secondInstance.claimPacket(
                "device-a", query.getDownstreamSn(), due.getFirst().deliveryId());
        assertEquals(CascadeRecordQueryManager.ClaimStatus.CLAIMED, claim.status());
        assertEquals(CascadeRecordQueryManager.DispatchStatus.FINISHED,
                secondInstance.markDispatched(claim.claim()).status());
    }

    @Test
    void unknownOutcomeIsNotImmediatelyReclaimedButCanBeReclaimedAfterDeadline() {
        CascadeRecordQuery query = manager.create(candidate("103"));
        var staged = manager.stagePacket("device-a", query.getDownstreamSn(), 1,
                fp("p1"), packet("downstream", item("A")), List.of(fp("A")));
        var first = manager.claimPacket("device-a", query.getDownstreamSn(), staged.deliveryId());
        assertTrue(manager.markOutcomeUnknown(first.claim()));

        assertEquals(CascadeRecordQueryManager.ClaimStatus.BUSY,
                manager.claimPacket("device-a", query.getDownstreamSn(), staged.deliveryId()).status());
        clock.advance(Duration.ofSeconds(31));
        var replacement = manager.claimPacket(
                "device-a", query.getDownstreamSn(), staged.deliveryId());
        assertEquals(CascadeRecordQueryManager.ClaimStatus.CLAIMED, replacement.status());
        assertEquals(CascadeRecordQueryManager.DispatchStatus.OWNER_MISMATCH,
                manager.markDispatched(first.claim()).status());
        assertEquals(CascadeRecordQueryManager.DispatchStatus.FINISHED,
                manager.markDispatched(replacement.claim()).status());
    }

    @Test
    void generationDoesNotFinishWhileAnyContributingPacketIsNotSent() {
        CascadeRecordQuery query = manager.create(candidate("104"));
        var first = manager.stagePacket("device-a", query.getDownstreamSn(), 2,
                fp("p1"), packet("downstream", item("A")), List.of(fp("A")));
        var second = manager.stagePacket("device-a", query.getDownstreamSn(), 2,
                fp("p2"), packet("downstream", item("B")), List.of(fp("B")));
        var secondClaim = manager.claimPacket(
                "device-a", query.getDownstreamSn(), second.deliveryId()).claim();
        assertEquals(CascadeRecordQueryManager.DispatchStatus.SENT,
                manager.markDispatched(secondClaim).status());
        assertFalse(store.state(query).finished);

        var firstClaim = manager.claimPacket(
                "device-a", query.getDownstreamSn(), first.deliveryId()).claim();
        assertEquals(CascadeRecordQueryManager.DispatchStatus.FINISHED,
                manager.markDispatched(firstClaim).status());
        assertTrue(store.state(query).finished);
    }

    @Test
    void zeroResultRequiresItsDeliveryToBeSentBeforeFinish() {
        CascadeRecordQuery query = manager.create(candidate("105"));
        var zero = manager.stagePacket("device-a", query.getDownstreamSn(), 0,
                fp("zero"), packet("downstream"), List.of());
        assertEquals(CascadeRecordQueryManager.StageStatus.READY, zero.status());
        assertFalse(store.state(query).finished);
        var claim = manager.claimPacket("device-a", query.getDownstreamSn(), zero.deliveryId()).claim();
        manager.markOutcomeUnknown(claim);
        assertFalse(store.state(query).finished);
        clock.advance(Duration.ofSeconds(31));
        var retry = manager.claimPacket("device-a", query.getDownstreamSn(), zero.deliveryId()).claim();
        assertEquals(CascadeRecordQueryManager.DispatchStatus.FINISHED,
                manager.markDispatched(retry).status());
        assertEquals(CascadeRecordQueryManager.StageStatus.COMPLETED,
                manager.stagePacket("device-a", query.getDownstreamSn(), 0,
                        fp("zero"), packet("downstream"), List.of()).status());
        assertEquals(1, store.state(query).requiredDeliveryCount);
    }

    @Test
    void overlapForwardsOnlyFreshItemsAndEmptyOverlapCreatesNoDelivery() {
        CascadeRecordQuery query = manager.create(candidate("106"));
        manager.stagePacket("device-a", query.getDownstreamSn(), 3, fp("p1"),
                packet("downstream", item("A"), item("B")), List.of(fp("A"), fp("B")));
        var overlap = manager.stagePacket("device-a", query.getDownstreamSn(), 3, fp("p2"),
                packet("downstream", item("B"), item("C")), List.of(fp("B"), fp("C")));
        assertEquals(CascadeRecordQueryManager.StageStatus.READY, overlap.status());
        var claim = manager.claimPacket(
                "device-a", query.getDownstreamSn(), overlap.deliveryId()).claim();
        assertEquals(List.of("C"), itemNames(claim.payload()));
        assertEquals(1, claim.payload().getRecordList().size());
        assertEquals(3, claim.payload().getSumNum());

        var empty = manager.stagePacket("device-a", query.getDownstreamSn(), 3, fp("p3"),
                packet("downstream", item("A"), item("C")), List.of(fp("A"), fp("C")));
        assertEquals(CascadeRecordQueryManager.StageStatus.DUPLICATE_ITEMS, empty.status());
        assertNull(empty.deliveryId());
        assertEquals(2, store.state(query).requiredDeliveryCount);
    }

    @Test
    void sumNumConflictAndUniqueOverflowAreAtomicNoMutation() {
        CascadeRecordQuery query = manager.create(candidate("107"));
        manager.stagePacket("device-a", query.getDownstreamSn(), 2, fp("p1"),
                packet("downstream", item("A")), List.of(fp("A")));
        State before = store.state(query).snapshot();

        assertEquals(CascadeRecordQueryManager.StageStatus.SUM_NUM_CONFLICT,
                manager.stagePacket("device-a", query.getDownstreamSn(), 3, fp("bad-sum"),
                        packet("downstream", item("B")), List.of(fp("B"))).status());
        assertEquals(CascadeRecordQueryManager.StageStatus.ITEM_COUNT_CONFLICT,
                manager.stagePacket("device-a", query.getDownstreamSn(), 2, fp("overflow"),
                        packet("downstream", item("B"), item("C")),
                        List.of(fp("B"), fp("C"))).status());
        assertEquals(before.sumNum, store.state(query).sumNum);
        assertEquals(before.uniqueItems, store.state(query).uniqueItems);
        assertEquals(before.seenPackets, store.state(query).seenPackets);
        assertEquals(before.requiredDeliveryCount, store.state(query).requiredDeliveryCount);
    }

    @Test
    void stageRejectsFingerprintPayloadMismatchAndDuplicateFingerprintsWithoutMutation() {
        CascadeRecordQuery query = manager.create(candidate("110"));
        RecordInfo two = packet("downstream", item("A"), item("B"));
        assertThrows(IllegalArgumentException.class, () -> manager.stagePacket(
                "device-a", query.getDownstreamSn(), 2, fp("bad-short"), two,
                List.of(fp("A"))));
        assertThrows(IllegalArgumentException.class, () -> manager.stagePacket(
                "device-a", query.getDownstreamSn(), 1, fp("bad-long"),
                packet("downstream", item("A")), List.of(fp("A"), fp("B"))));
        assertThrows(IllegalArgumentException.class, () -> manager.stagePacket(
                "device-a", query.getDownstreamSn(), 2, fp("bad-duplicate"), two,
                List.of(fp("same"), fp("same"))));
        assertTrue(store.state(query).seenPackets.isEmpty());
        assertTrue(store.state(query).uniqueItems.isEmpty());
        assertEquals(0, store.state(query).requiredDeliveryCount);

        RecordInfo.RecordItem identical = item("IDENTICAL");
        var deduplicated = manager.stagePacket("device-a", query.getDownstreamSn(), 2,
                fp("same-item-packet"), packet("downstream", identical, identical),
                List.of(fp("identical"), fp("identical")));
        assertEquals(CascadeRecordQueryManager.StageStatus.READY, deduplicated.status());
        assertEquals(1, manager.claimPacket("device-a", query.getDownstreamSn(),
                deduplicated.deliveryId()).claim().payload().getRecordList().size());
    }

    @Test
    void stagedPayloadIsADurableDeepCopyAndExpiryNeverSlides() {
        CascadeRecordQuery query = manager.create(candidate("111"));
        long fixedExpiry = query.getExpiresAtEpochMillis();
        RecordInfo.RecordItem mutableItem = item("ORIGINAL");
        RecordInfo mutablePacket = packet("downstream", mutableItem);
        var staged = manager.stagePacket("device-a", query.getDownstreamSn(), 1,
                fp("deep-copy"), mutablePacket, List.of(fp("item-original")));
        mutableItem.setName("MUTATED");
        mutablePacket.setChannelIdentification("mutated-channel");
        mutablePacket.setRecordList(List.of(item("REPLACED")));
        clock.advance(Duration.ofMinutes(4));

        var claim = manager.claimPacket(
                "device-a", query.getDownstreamSn(), staged.deliveryId()).claim();
        assertEquals(List.of("ORIGINAL"), itemNames(claim.payload()));
        assertEquals("channel-a", claim.payload().getChannelIdentification());
        manager.releasePreSend(claim);
        manager.stagePacket("device-a", query.getDownstreamSn(), 1,
                fp("deep-copy"), packet("downstream", item("ORIGINAL")),
                List.of(fp("item-original")));
        assertEquals(fixedExpiry,
                manager.get("device-a", query.getDownstreamSn()).getExpiresAtEpochMillis());
    }

    @Test
    void recordItemFieldByteLimitsRejectWithoutStateMutation() {
        CascadeRecordQuery query = manager.create(candidate("1111"));
        RecordInfo.RecordItem longTime = item("time");
        longTime.setStartTime("1".repeat(33));
        assertThrows(IllegalArgumentException.class, () -> manager.stagePacket(
                "device-a", query.getDownstreamSn(), 1, fp("long-time"),
                packet("downstream", longTime), List.of(fp("long-time-item"))));
        RecordInfo.RecordItem longType = item("type");
        longType.setType("t".repeat(17));
        assertThrows(IllegalArgumentException.class, () -> manager.stagePacket(
                "device-a", query.getDownstreamSn(), 1, fp("long-type"),
                packet("downstream", longType), List.of(fp("long-type-item"))));
        assertTrue(store.state(query).seenPackets.isEmpty());
        assertTrue(store.state(query).deliveries.isEmpty());
    }

    @Test
    void listDueIsTenantScopedAndBounded() {
        CascadeRecordQuery first = manager.create(candidate("112"));
        CascadeRecordQuery second = manager.create(candidate("113"));
        manager.stagePacket("device-a", first.getDownstreamSn(), 1,
                fp("tenant-a-1"), packet("downstream", item("A")), List.of(fp("A")));
        manager.stagePacket("device-a", second.getDownstreamSn(), 1,
                fp("tenant-a-2"), packet("downstream", item("B")), List.of(fp("B")));
        assertEquals(1, manager.listDue(1).size());

        ContextUtil.setCurrentCompanyId(411L);
        CascadeRecordQuery secondOrg = candidate("1131");
        secondOrg.setCreatedOrgId(411L);
        CascadeRecordQuery createdSecondOrg = newManager().create(secondOrg);
        newManager().stagePacket("device-a", createdSecondOrg.getDownstreamSn(), 1,
                fp("tenant-a-org2"), packet("downstream", item("C")), List.of(fp("C")));
        ContextUtil.remove();
        ContextUtil.setTenantId(TENANT_ID);
        assertEquals(3, manager.listDueForTenant(TENANT_ID, 10).size(),
                "tenant scan must carry both organization snapshots without ambient org");

        ContextUtil.setTenantId(42L);
        ContextUtil.setCurrentCompanyId(420L);
        CascadeRecordQuery tenantB = candidate("114");
        tenantB.setTenantId(42L);
        tenantB.setCreatedOrgId(420L);
        CascadeRecordQueryManager managerB = newManager();
        CascadeRecordQuery createdB = managerB.create(tenantB);
        managerB.stagePacket("device-a", createdB.getDownstreamSn(), 1,
                fp("tenant-b"), packet("downstream", item("B")), List.of(fp("B2")));
        assertEquals(1, managerB.listDue(10).size());
        assertEquals(42L, managerB.listDue(10).getFirst().query().getTenantId());

        ContextUtil.setTenantId(TENANT_ID);
        ContextUtil.setCurrentCompanyId(ORG_ID);
        assertTrue(manager.listDue(10).stream()
                .allMatch(due -> due.query().getTenantId() == TENANT_ID));
    }

    @Test
    void corruptDueMappingKeyIsIsolatedAndDoesNotBlockLaterValidDelivery() {
        CascadeRecordQuery corrupt = manager.create(candidate("1141"));
        CascadeRecordQuery valid = manager.create(candidate("1142"));
        manager.stagePacket("device-a", corrupt.getDownstreamSn(), 1,
                fp("corrupt-due"), packet("downstream", item("bad")), List.of(fp("bad")));
        manager.stagePacket("device-a", valid.getDownstreamSn(), 1,
                fp("valid-due"), packet("downstream", item("good")), List.of(fp("good")));
        store.state(corrupt).query.setDownstreamDeviceId("corrupt-device");

        List<CascadeRecordQueryManager.DueDelivery> due = manager.listDue(10);
        assertEquals(1, due.size());
        assertEquals(valid.getDownstreamSn(), due.getFirst().query().getDownstreamSn());
    }

    @Test
    void markDispatchedAppliedThenTimeoutIsRecoveredWithoutDoubleIncrement() {
        CascadeRecordQuery query = manager.create(candidate("115"));
        var staged = manager.stagePacket("device-a", query.getDownstreamSn(), 1,
                fp("uncertain-sent"), packet("downstream", item("A")), List.of(fp("A")));
        var claim = manager.claimPacket(
                "device-a", query.getDownstreamSn(), staged.deliveryId()).claim();
        store.markDispatchedFailure = FailureMode.AFTER_APPLY;

        assertEquals(CascadeRecordQueryManager.DispatchStatus.FINISHED,
                manager.markDispatched(claim).status());
        assertEquals(1, store.state(query).sentDeliveryCount);
        assertEquals(CascadeRecordQueryManager.DispatchStatus.FINISHED,
                manager.markDispatched(claim).status());
        assertEquals(1, store.state(query).sentDeliveryCount);
    }

    @Test
    void createConfirmsRegistryAppliedThenTimeoutButNeverReturnsHalfWrittenGeneration() {
        store.registerActiveFailure = FailureMode.AFTER_APPLY;
        CascadeRecordQuery recovered = manager.create(candidate("116"));
        assertTrue(store.isActive(TENANT_ID, store.key(recovered), recovered.getQueryId()));

        store.registerActiveFailure = FailureMode.BEFORE_APPLY;
        assertThrows(IllegalStateException.class, () -> manager.create(candidate("117")));
        assertEquals(1, store.generations.size(),
                "definitely unregistered generation must be owner-CAS compensated");
        assertEquals(1, store.active.size());
    }

    @Test
    void invalidUpstreamVersionFailsClosedInsteadOfFallingBack() {
        CascadeRecordQuery invalid = candidate("118");
        invalid.setUpstreamGbVersion("GB2022");
        assertThrows(IllegalArgumentException.class, () -> manager.create(invalid));
        assertEquals(0L, store.sequence);
        for (String invalidSn : List.of("01", "+1", "١", "１")) {
            assertThrows(IllegalArgumentException.class,
                    () -> manager.get("device-a", invalidSn));
        }
    }

    @Test
    void terminalRetentionAndGenerationIsolation() {
        CascadeRecordQuery firstGeneration = manager.create(candidate("108"));
        var first = manager.stagePacket("device-a", firstGeneration.getDownstreamSn(), 1, fp("p1"),
                packet("downstream", item("A")), List.of(fp("A")));
        manager.markDispatched(manager.claimPacket("device-a", firstGeneration.getDownstreamSn(),
                first.deliveryId()).claim());
        assertEquals(0, store.active.size());
        assertEquals(CascadeRecordQueryManager.StageStatus.COMPLETED,
                manager.stagePacket("device-a", firstGeneration.getDownstreamSn(), 1, fp("late"),
                        packet("downstream", item("B")), List.of(fp("B"))).status());
        assertNotNull(manager.get("device-a", firstGeneration.getDownstreamSn()));

        clock.advance(Duration.ofSeconds(1));
        CascadeRecordQuery secondGeneration = manager.create(candidate("109"));
        assertFalse(firstGeneration.getDownstreamSn().equals(secondGeneration.getDownstreamSn()));
        assertEquals(CascadeRecordQueryManager.StageStatus.READY,
                manager.stagePacket("device-a", secondGeneration.getDownstreamSn(), 1, fp("p1"),
                        packet("downstream", item("A")), List.of(fp("A"))).status());
        assertTrue(store.state(firstGeneration).finished);
        assertFalse(store.state(secondGeneration).finished);

        clock.setMillis(firstGeneration.getExpiresAtEpochMillis() + 1L);
        assertEquals(0, manager.pruneExpiredActiveQueries(10));
        assertNull(manager.get("device-a", firstGeneration.getDownstreamSn()));
        assertEquals(1, store.active.size());
    }

    @Test
    void finishedRegistryCleanupFailureIsRepairedWithoutDeletingTerminalGeneration() {
        CascadeRecordQuery query = manager.create(candidate("119"));
        var staged = manager.stagePacket("device-a", query.getDownstreamSn(), 1,
                fp("finish-cleanup"), packet("downstream", item("A")), List.of(fp("A")));
        store.removeActiveFailure = true;

        assertEquals(CascadeRecordQueryManager.DispatchStatus.FINISHED,
                manager.markDispatched(manager.claimPacket("device-a", query.getDownstreamSn(),
                        staged.deliveryId()).claim()).status());
        assertEquals(1, store.active.size());
        assertEquals(1, manager.pruneExpiredActiveQueries(10));
        assertEquals(0, store.active.size());
        assertNotNull(manager.get("device-a", query.getDownstreamSn()));
    }

    @Test
    void tenantRegistryPagesAreBoundedPreserveCursorOrderAndRetireOnlyExactEmptyOwner() {
        store.registerTenant(41L, 410L);
        store.registerTenant(42L, 420L);
        store.registerTenant(43L, 430L);

        CascadeRecordQueryManager.TenantPage first = manager.listTenantRegistrations(2);
        CascadeRecordQueryManager.TenantPage second = manager.listTenantRegistrations(2);

        assertEquals(List.of(41L, 42L), first.tenants().stream()
                .map(CascadeRecordQueryManager.TenantRegistration::tenantId).toList());
        assertEquals(List.of(43L), second.tenants().stream()
                .map(CascadeRecordQueryManager.TenantRegistration::tenantId).toList());
        assertEquals(3L, first.registrySize());
        assertFalse(manager.retireTenantIfInactive(
                new CascadeRecordQueryManager.TenantRegistration(42L, 419L)));
        assertTrue(manager.retireTenantIfInactive(
                new CascadeRecordQueryManager.TenantRegistration(42L, 420L)));
    }

    @Test
    void successfulCreateReregistersTenantWhenCleanupWinsBeforeActiveCheckpoint() {
        store.removeRegistryDuringActiveRegistration = true;

        CascadeRecordQuery created = manager.create(candidate("120"));

        assertTrue(store.isTenantRegistered(TENANT_ID));
        assertTrue(store.isActive(TENANT_ID, store.key(created), created.getQueryId()));
        assertFalse(manager.retireTenantIfInactive(
                new CascadeRecordQueryManager.TenantRegistration(TENANT_ID, NOW)));
    }

    @Test
    void activeQueryQuotaIsAtomicPerPlatformAndRejectedGenerationIsCompensated() {
        List<CascadeRecordQuery> active = new ArrayList<>();
        for (int index = 0; index < CascadeRecordQueryManager.MAX_ACTIVE_QUERIES_PER_PLATFORM;
             index++) {
            active.add(manager.create(candidate(Integer.toString(2_000 + index))));
        }
        assertThrows(IllegalStateException.class,
                () -> manager.create(candidate("2999")));
        assertEquals(CascadeRecordQueryManager.MAX_ACTIVE_QUERIES_PER_PLATFORM,
                store.active.size());
        assertEquals(CascadeRecordQueryManager.MAX_ACTIVE_QUERIES_PER_PLATFORM,
                store.generations.size(), "quota rejection must owner-CAS remove its generation");

        CascadeRecordQuery first = active.getFirst();
        var staged = manager.stagePacket("device-a", first.getDownstreamSn(), 0,
                fp("quota-finish"), packet("downstream"), List.of());
        manager.markDispatched(manager.claimPacket(
                "device-a", first.getDownstreamSn(), staged.deliveryId()).claim());
        assertNotNull(manager.create(candidate("3000")),
                "terminal owner-CAS removal must release the platform quota");
    }

    @Test
    void activeQueryQuotaIsAtomicAcrossPlatformsAtTenantBoundary() {
        for (int index = 0; index < CascadeRecordQueryManager.MAX_ACTIVE_QUERIES_PER_TENANT;
             index++) {
            CascadeRecordQuery candidate = candidate(Integer.toString(4_000 + index));
            long platformId = 100L + index / CascadeRecordQueryManager.MAX_ACTIVE_QUERIES_PER_PLATFORM;
            candidate.setUpstreamPlatformId(platformId);
            candidate.setUpstreamPlatformGbId("platform-" + platformId);
            manager.create(candidate);
        }
        CascadeRecordQuery overflow = candidate("4999");
        overflow.setUpstreamPlatformId(999L);
        overflow.setUpstreamPlatformGbId("platform-999");
        assertThrows(IllegalStateException.class, () -> manager.create(overflow));
        assertEquals(CascadeRecordQueryManager.MAX_ACTIVE_QUERIES_PER_TENANT,
                store.active.size());
        assertEquals(CascadeRecordQueryManager.MAX_ACTIVE_QUERIES_PER_TENANT,
                store.generations.size());
    }

    @Test
    void deliveryLimitRejectsAtomicallyBeforeSeenOrItemMutation() {
        CascadeRecordQuery query = manager.create(candidate("5001"));
        store.state(query).requiredDeliveryCount =
                CascadeRecordQueryManager.MAX_DELIVERIES_PER_QUERY;
        String packetId = fp("delivery-overflow");

        assertEquals(CascadeRecordQueryManager.StageStatus.DELIVERY_LIMIT_EXCEEDED,
                manager.stagePacket("device-a", query.getDownstreamSn(), 1, packetId,
                        packet("downstream", item("overflow")),
                        List.of(fp("delivery-overflow-item"))).status());
        assertFalse(store.state(query).seenPackets.contains(packetId));
        assertTrue(store.state(query).uniqueItems.isEmpty());
        assertTrue(manager.remove(query));
        assertEquals(CascadeRecordQueryManager.StageStatus.STALE,
                manager.stagePacket("device-a", query.getDownstreamSn(), 1, packetId,
                        packet("downstream", item("late")),
                        List.of(fp("delivery-overflow-late"))).status());
        assertTrue(manager.listDue(10).isEmpty());
    }

    private CascadeRecordQueryManager newManager() {
        Supplier<String> queryIds = () -> "query-" + ++querySequence;
        Supplier<String> tokens = () -> "claim-" + ++claimSequence;
        return new CascadeRecordQueryManager(store, clock, queryIds, tokens);
    }

    private CascadeRecordQuery candidate(String upstreamSn) {
        CascadeRecordQuery query = new CascadeRecordQuery();
        query.setTenantId(TENANT_ID);
        query.setCreatedOrgId(ORG_ID);
        query.setUpstreamPlatformId(7L);
        query.setUpstreamPlatformGbId("platform-a");
        query.setInitialRegisteredPeerIp("198.51.100.27");
        query.setUpstreamSn(upstreamSn);
        query.setExposedChannelId("exposed-a");
        query.setDownstreamDeviceId("device-a");
        query.setDownstreamChannelId("channel-a");
        query.setRelationId(71L);
        query.setRelationDeviceChannelId(81L);
        query.setLocalSipId("34020000002000000001");
        query.setLocalSipHost("198.51.100.8");
        query.setLocalSipPort(5070);
        query.setLocalSipDomain("3402000000");
        query.setLocalSipTransport("TCP");
        query.setUpstreamGbVersion("2022");
        query.setUpstreamServerIp("198.51.100.27");
        query.setUpstreamServerPort(5090);
        query.setUpstreamTransport("TCP");
        return query;
    }

    private RecordInfo packet(String downstreamDeviceId, RecordInfo.RecordItem... items) {
        return RecordInfo.builder()
                .deviceIdentification(downstreamDeviceId)
                .channelIdentification("channel-a")
                .sn("downstream-sn")
                .sumNum(items.length)
                .recordList(List.of(items))
                .build();
    }

    private RecordInfo.RecordItem item(String name) {
        return RecordInfo.RecordItem.builder()
                .deviceIdentification("channel-a")
                .name(name)
                .startTime("2026-08-30T00:00:00")
                .endTime("2026-08-30T00:01:00")
                .secrecy(0)
                .type("time")
                .build();
    }

    private List<String> itemNames(RecordInfo packet) {
        return packet.getRecordList().stream().map(RecordInfo.RecordItem::getName).toList();
    }

    private String fp(String value) {
        try {
            return java.util.HexFormat.of().formatHex(
                    java.security.MessageDigest.getInstance("SHA-256")
                            .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    private final class InMemoryStore implements CascadeRecordQueryManager.Store {
        private final MutableClock clock;
        private long sequence;
        private final Map<String, State> generations = new LinkedHashMap<>();
        private final Map<Long, Long> registeredTenants = new LinkedHashMap<>();
        private final Map<String, String> active = new LinkedHashMap<>();
        private FailureMode registerActiveFailure = FailureMode.NONE;
        private FailureMode markDispatchedFailure = FailureMode.NONE;
        private boolean removeActiveFailure;
        private boolean removeRegistryDuringActiveRegistration;
        private int tenantPageCursor;

        private InMemoryStore(MutableClock clock) {
            this.clock = clock;
        }

        @Override
        public boolean registerTenant(long tenantId, long registeredAtEpochMillis) {
            registeredTenants.putIfAbsent(tenantId, registeredAtEpochMillis);
            return true;
        }

        @Override
        public boolean isTenantRegistered(long tenantId) {
            return registeredTenants.containsKey(tenantId);
        }

        @Override
        public CascadeRecordQueryManager.TenantPage listTenantRegistrations(int limit) {
            List<CascadeRecordQueryManager.TenantRegistration> all = registeredTenants.entrySet()
                    .stream()
                    .map(entry -> new CascadeRecordQueryManager.TenantRegistration(
                            entry.getKey(), entry.getValue()))
                    .toList();
            if (all.isEmpty()) {
                return new CascadeRecordQueryManager.TenantPage(List.of(), 0L);
            }
            int start = Math.min(tenantPageCursor, all.size());
            int end = Math.min(start + limit, all.size());
            List<CascadeRecordQueryManager.TenantRegistration> page = all.subList(start, end);
            tenantPageCursor = end == all.size() ? 0 : end;
            return new CascadeRecordQueryManager.TenantPage(page, all.size());
        }

        @Override
        public boolean retireTenantIfInactive(long tenantId, long registeredAtEpochMillis) {
            if (!java.util.Objects.equals(
                    registeredTenants.get(tenantId), registeredAtEpochMillis)) {
                return false;
            }
            boolean hasActive = active.keySet().stream().map(generations::get)
                    .filter(java.util.Objects::nonNull)
                    .anyMatch(state -> state.query.getTenantId() == tenantId);
            return !hasActive && registeredTenants.remove(tenantId, registeredAtEpochMillis);
        }

        @Override
        public long incrementPersistent(String key) {
            return ++sequence;
        }

        @Override
        public boolean create(String key, CascadeRecordQuery query) {
            return generations.putIfAbsent(key, new State(copy(query))) == null;
        }

        @Override
        public CascadeRecordQuery get(String key) {
            State state = alive(key);
            return state == null ? null : copy(state.query);
        }

        @Override
        public boolean registerActive(long tenantId, String key, String queryId,
                                      long expiresAtEpochMillis) {
            if (removeRegistryDuringActiveRegistration) {
                removeRegistryDuringActiveRegistration = false;
                registeredTenants.remove(tenantId);
            }
            if (registerActiveFailure == FailureMode.BEFORE_APPLY) {
                registerActiveFailure = FailureMode.NONE;
                throw new IllegalStateException("active registry unavailable before write");
            }
            State candidate = generations.get(key);
            if (!active.containsKey(key)) {
                long tenantCount = active.keySet().stream().map(generations::get)
                        .filter(java.util.Objects::nonNull)
                        .filter(state -> state.query.getTenantId() == tenantId).count();
                long platformCount = active.keySet().stream().map(generations::get)
                        .filter(java.util.Objects::nonNull)
                        .filter(state -> candidate != null
                                && state.query.getTenantId() == tenantId
                                && java.util.Objects.equals(state.query.getUpstreamPlatformId(),
                                candidate.query.getUpstreamPlatformId())).count();
                if (tenantCount >= CascadeRecordQueryManager.MAX_ACTIVE_QUERIES_PER_TENANT
                        || platformCount
                        >= CascadeRecordQueryManager.MAX_ACTIVE_QUERIES_PER_PLATFORM) {
                    return false;
                }
            }
            String existing = active.putIfAbsent(key, queryId);
            boolean result = existing == null || existing.equals(queryId);
            if (registerActiveFailure == FailureMode.AFTER_APPLY) {
                registerActiveFailure = FailureMode.NONE;
                throw new IllegalStateException("active registry response lost");
            }
            return result;
        }

        @Override
        public boolean isActive(long tenantId, String key, String queryId) {
            return queryId.equals(active.get(key));
        }

        @Override
        public boolean removeActive(long tenantId, String key, String queryId) {
            if (removeActiveFailure) {
                removeActiveFailure = false;
                throw new IllegalStateException("active registry cleanup unavailable");
            }
            return active.remove(key, queryId) || !active.containsKey(key);
        }

        @Override
        public CascadeRecordQueryManager.StoreStageResult stage(
                String key, int sumNum, String packetFingerprint, RecordInfo metadata,
                LinkedHashMap<String, RecordInfo.RecordItem> orderedItems) {
            State state = alive(key);
            if (state == null) return stageResult(null, CascadeRecordQueryManager.StageStatus.STALE, null);
            if (state.finished) return stageResult(state, CascadeRecordQueryManager.StageStatus.COMPLETED, null);
            if (state.sumNum != null && state.sumNum != sumNum) {
                return stageResult(state, CascadeRecordQueryManager.StageStatus.SUM_NUM_CONFLICT, null);
            }
            if (state.seenPackets.contains(packetFingerprint)) {
                return stageResult(state, CascadeRecordQueryManager.StageStatus.DUPLICATE_PACKET, null);
            }
            LinkedHashMap<String, RecordInfo.RecordItem> fresh = new LinkedHashMap<>();
            orderedItems.forEach((fingerprint, item) -> {
                if (!state.uniqueItems.contains(fingerprint)) fresh.put(fingerprint, item);
            });
            if (state.uniqueItems.size() + fresh.size() > sumNum) {
                return stageResult(state, CascadeRecordQueryManager.StageStatus.ITEM_COUNT_CONFLICT, null);
            }
            if ((!fresh.isEmpty() || sumNum == 0)
                    && state.requiredDeliveryCount
                    >= CascadeRecordQueryManager.MAX_DELIVERIES_PER_QUERY) {
                return stageResult(state,
                        CascadeRecordQueryManager.StageStatus.DELIVERY_LIMIT_EXCEEDED, null);
            }
            state.sumNum = sumNum;
            state.seenPackets.add(packetFingerprint);
            fresh.keySet().forEach(state.uniqueItems::add);
            if (fresh.isEmpty() && sumNum > 0) {
                return stageResult(state, CascadeRecordQueryManager.StageStatus.DUPLICATE_ITEMS, null);
            }
            RecordInfo payload = copyPacket(metadata, new ArrayList<>(fresh.values()), sumNum);
            state.deliveries.put(packetFingerprint, new Delivery(payload));
            state.requiredDeliveryCount++;
            return stageResult(state, CascadeRecordQueryManager.StageStatus.READY, packetFingerprint);
        }

        @Override
        public CascadeRecordQueryManager.StoreClaimResult claim(
                String key, String deliveryId, String token, long deadlineEpochMillis, long now) {
            State state = alive(key);
            if (state == null) return claimResult(CascadeRecordQueryManager.ClaimStatus.STALE, null);
            Delivery delivery = state.deliveries.get(deliveryId);
            if (delivery == null) return claimResult(CascadeRecordQueryManager.ClaimStatus.STALE, null);
            if (delivery.state == DeliveryState.SENT) {
                return claimResult(CascadeRecordQueryManager.ClaimStatus.SENT, null);
            }
            if (delivery.state == DeliveryState.SENDING && delivery.deadline > now) {
                return claimResult(CascadeRecordQueryManager.ClaimStatus.BUSY, null);
            }
            delivery.state = DeliveryState.SENDING;
            delivery.token = token;
            delivery.deadline = deadlineEpochMillis;
            return claimResult(CascadeRecordQueryManager.ClaimStatus.CLAIMED,
                    copyPacket(delivery.payload, delivery.payload.getRecordList(), delivery.payload.getSumNum()));
        }

        @Override
        public boolean releasePreSend(String key, String deliveryId, String token) {
            Delivery delivery = deliveryState(key, deliveryId);
            if (delivery == null || delivery.state != DeliveryState.SENDING
                    || !token.equals(delivery.token)) return false;
            delivery.state = DeliveryState.READY;
            delivery.token = null;
            delivery.deadline = 0L;
            return true;
        }

        @Override
        public boolean markOutcomeUnknown(String key, String deliveryId, String token) {
            Delivery delivery = deliveryState(key, deliveryId);
            return delivery != null && delivery.state == DeliveryState.SENDING
                    && token.equals(delivery.token);
        }

        @Override
        public CascadeRecordQueryManager.StoreDispatchResult markDispatched(
                String key, String deliveryId, String token) {
            State state = alive(key);
            if (state == null) return dispatchResult(CascadeRecordQueryManager.DispatchStatus.STALE, false);
            Delivery delivery = state.deliveries.get(deliveryId);
            if (delivery != null && delivery.state == DeliveryState.SENT
                    && token.equals(delivery.token)) {
                return dispatchResult(state.finished
                        ? CascadeRecordQueryManager.DispatchStatus.FINISHED
                        : CascadeRecordQueryManager.DispatchStatus.SENT, state.finished);
            }
            if (delivery == null || delivery.state != DeliveryState.SENDING
                    || !token.equals(delivery.token)) {
                return dispatchResult(CascadeRecordQueryManager.DispatchStatus.OWNER_MISMATCH,
                        state.finished);
            }
            delivery.state = DeliveryState.SENT;
            state.sentDeliveryCount++;
            state.finished = state.sumNum != null
                    && state.uniqueItems.size() == state.sumNum
                    && state.requiredDeliveryCount == state.sentDeliveryCount;
            CascadeRecordQueryManager.StoreDispatchResult result = dispatchResult(state.finished
                    ? CascadeRecordQueryManager.DispatchStatus.FINISHED
                    : CascadeRecordQueryManager.DispatchStatus.SENT, state.finished);
            if (markDispatchedFailure == FailureMode.AFTER_APPLY) {
                markDispatchedFailure = FailureMode.NONE;
                throw new IllegalStateException("SENT response lost");
            }
            return result;
        }

        @Override
        public CascadeRecordQueryManager.DeliverySnapshot delivery(String key, String deliveryId) {
            State state = alive(key);
            Delivery delivery = state == null ? null : state.deliveries.get(deliveryId);
            if (delivery == null) return null;
            return new CascadeRecordQueryManager.DeliverySnapshot(
                    switch (delivery.state) {
                        case READY -> CascadeRecordQueryManager.DeliveryState.READY;
                        case SENDING -> CascadeRecordQueryManager.DeliveryState.SENDING;
                        case SENT -> CascadeRecordQueryManager.DeliveryState.SENT;
                    }, delivery.token, state.finished);
        }

        @Override
        public List<CascadeRecordQueryManager.StoreDueDelivery> listDue(
                long tenantId, long now, int limit) {
            List<CascadeRecordQueryManager.StoreDueDelivery> due = new ArrayList<>();
            for (String key : new ArrayList<>(active.keySet())) {
                State state = alive(key);
                if (state == null || state.query.getTenantId() != tenantId || state.finished) continue;
                for (Map.Entry<String, Delivery> entry : state.deliveries.entrySet()) {
                    Delivery delivery = entry.getValue();
                    if (delivery.state == DeliveryState.READY
                            || delivery.state == DeliveryState.SENDING && delivery.deadline <= now) {
                        due.add(new CascadeRecordQueryManager.StoreDueDelivery(
                                copy(state.query), entry.getKey(), key));
                        if (due.size() == limit) return due;
                    }
                }
            }
            return due;
        }

        @Override
        public int pruneActive(long tenantId, long now, int limit) {
            int pruned = 0;
            for (String key : new ArrayList<>(active.keySet())) {
                State state = generations.get(key);
                if (state == null || state.query.getTenantId() == tenantId
                        && (state.query.getExpiresAtEpochMillis() <= now || state.finished)) {
                    active.remove(key);
                    if (++pruned == limit) break;
                }
            }
            return pruned;
        }

        @Override
        public boolean remove(String key, String queryId) {
            State state = generations.get(key);
            if (state == null || !queryId.equals(state.query.getQueryId())) return false;
            generations.remove(key);
            active.remove(key);
            return true;
        }

        private State alive(String key) {
            State state = generations.get(key);
            if (state != null && state.query.getExpiresAtEpochMillis() <= clock.millis()) {
                return null;
            }
            return state;
        }

        private Delivery deliveryState(String key, String deliveryId) {
            State state = alive(key);
            return state == null ? null : state.deliveries.get(deliveryId);
        }

        private State state(CascadeRecordQuery query) {
            return generations.get(key(query));
        }

        private String key(CascadeRecordQuery query) {
            return CascadeRecordQueryCacheKeyBuilder.buildGeneration(
                    query.getTenantId(), query.getDownstreamDeviceId(),
                    query.getDownstreamSn()).getKey();
        }

        private CascadeRecordQueryManager.StoreStageResult stageResult(State state,
                CascadeRecordQueryManager.StageStatus status, String deliveryId) {
            return new CascadeRecordQueryManager.StoreStageResult(status, deliveryId,
                    state == null ? 0 : state.uniqueItems.size(),
                    state == null ? 0 : state.requiredDeliveryCount);
        }

        private CascadeRecordQueryManager.StoreClaimResult claimResult(
                CascadeRecordQueryManager.ClaimStatus status, RecordInfo payload) {
            return new CascadeRecordQueryManager.StoreClaimResult(status, payload);
        }

        private CascadeRecordQueryManager.StoreDispatchResult dispatchResult(
                CascadeRecordQueryManager.DispatchStatus status, boolean finished) {
            return new CascadeRecordQueryManager.StoreDispatchResult(status, finished);
        }
    }

    private CascadeRecordQuery copy(CascadeRecordQuery source) {
        if (source == null) return null;
        return CascadeRecordQuery.builder()
                .queryId(source.getQueryId())
                .tenantId(source.getTenantId())
                .createdOrgId(source.getCreatedOrgId())
                .downstreamSn(source.getDownstreamSn())
                .upstreamPlatformId(source.getUpstreamPlatformId())
                .upstreamPlatformGbId(source.getUpstreamPlatformGbId())
                .initialRegisteredPeerIp(source.getInitialRegisteredPeerIp())
                .upstreamSn(source.getUpstreamSn())
                .exposedChannelId(source.getExposedChannelId())
                .downstreamDeviceId(source.getDownstreamDeviceId())
                .downstreamChannelId(source.getDownstreamChannelId())
                .relationId(source.getRelationId())
                .relationDeviceChannelId(source.getRelationDeviceChannelId())
                .localSipId(source.getLocalSipId())
                .localSipHost(source.getLocalSipHost())
                .localSipPort(source.getLocalSipPort())
                .localSipDomain(source.getLocalSipDomain())
                .localSipTransport(source.getLocalSipTransport())
                .upstreamGbVersion(source.getUpstreamGbVersion())
                .upstreamServerIp(source.getUpstreamServerIp())
                .upstreamServerPort(source.getUpstreamServerPort())
                .upstreamTransport(source.getUpstreamTransport())
                .createdAtEpochMillis(source.getCreatedAtEpochMillis())
                .expiresAtEpochMillis(source.getExpiresAtEpochMillis())
                .build();
    }

    private RecordInfo copyPacket(RecordInfo source, List<RecordInfo.RecordItem> items, int sumNum) {
        return RecordInfo.builder()
                .deviceIdentification(source.getDeviceIdentification())
                .channelIdentification(source.getChannelIdentification())
                .sn(source.getSn())
                .sumNum(sumNum)
                .recordList(List.copyOf(items))
                .build();
    }

    private static final class State {
        private final CascadeRecordQuery query;
        private final Set<String> seenPackets = new LinkedHashSet<>();
        private final Set<String> uniqueItems = new LinkedHashSet<>();
        private final Map<String, Delivery> deliveries = new LinkedHashMap<>();
        private Integer sumNum;
        private int requiredDeliveryCount;
        private int sentDeliveryCount;
        private boolean finished;

        private State(CascadeRecordQuery query) {
            this.query = query;
        }

        private State snapshot() {
            State copy = new State(query);
            copy.seenPackets.addAll(seenPackets);
            copy.uniqueItems.addAll(uniqueItems);
            copy.sumNum = sumNum;
            copy.requiredDeliveryCount = requiredDeliveryCount;
            copy.sentDeliveryCount = sentDeliveryCount;
            copy.finished = finished;
            return copy;
        }
    }

    private static final class Delivery {
        private final RecordInfo payload;
        private DeliveryState state = DeliveryState.READY;
        private String token;
        private long deadline;

        private Delivery(RecordInfo payload) {
            this.payload = payload;
        }
    }

    private enum DeliveryState { READY, SENDING, SENT }
    private enum FailureMode { NONE, BEFORE_APPLY, AFTER_APPLY }

    private static final class MutableClock extends Clock {
        private long millis;

        private MutableClock(long millis) {
            this.millis = millis;
        }

        private void advance(Duration duration) {
            millis += duration.toMillis();
        }

        private void setMillis(long millis) {
            this.millis = millis;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return Instant.ofEpochMilli(millis);
        }

        @Override
        public long millis() {
            return millis;
        }
    }
}
