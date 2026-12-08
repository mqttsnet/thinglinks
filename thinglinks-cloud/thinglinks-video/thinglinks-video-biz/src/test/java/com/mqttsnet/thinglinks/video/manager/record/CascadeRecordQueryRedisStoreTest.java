package com.mqttsnet.thinglinks.video.manager.record;

import com.mqttsnet.basic.cache.redis2.RedisOps;
import com.mqttsnet.basic.cache.utils.RedisObjectSerializer;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.common.cache.video.record.CascadeRecordQueryCacheKeyBuilder;
import com.mqttsnet.thinglinks.common.cache.video.record.CascadeRecordQueryRegistryCacheKeyBuilder;
import com.mqttsnet.thinglinks.video.dto.gb28181.cascade.CascadeRecordQuery;
import com.mqttsnet.thinglinks.video.dto.gb28181.record.RecordInfo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.serializer.StringRedisSerializer;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CascadeRecordQueryRedisStoreTest {

    @Test
    @EnabledIfSystemProperty(named = "thinglinks.redis.integration", matches = "true")
    void twoClientsEnforceSingleReadySingleClaimFixedExpiryAndDurablePayload() {
        String host = System.getProperty("thinglinks.redis.host", "127.0.0.1");
        int port = Integer.parseInt(System.getProperty("thinglinks.redis.port", "6379"));
        LettuceConnectionFactory firstFactory = new LettuceConnectionFactory(host, port);
        LettuceConnectionFactory secondFactory = new LettuceConnectionFactory(host, port);
        firstFactory.afterPropertiesSet();
        secondFactory.afterPropertiesSet();
        RedisOps firstOps = redisOps(firstFactory);
        RedisOps secondOps = redisOps(secondFactory);
        StringRedisTemplate inspector = firstOps.getStringRedisTemplate();
        long tenantId = 98_901L;
        long orgId = 98_901_001L;
        AtomicInteger tokens = new AtomicInteger();
        CascadeRecordQueryManager first = new CascadeRecordQueryManager(
                new CascadeRecordQueryManager.RedisStore(firstOps), Clock.systemUTC(),
                () -> "query-real", () -> "first-" + tokens.incrementAndGet());
        CascadeRecordQueryManager second = new CascadeRecordQueryManager(
                new CascadeRecordQueryManager.RedisStore(secondOps), Clock.systemUTC(),
                () -> "query-unused", () -> "second-" + tokens.incrementAndGet());
        ContextUtil.setTenantId(tenantId);
        ContextUtil.setCurrentCompanyId(orgId);
        String sequenceKey = CascadeRecordQueryCacheKeyBuilder.buildSequence(tenantId).getKey();
        String tenantRegistryKey = CascadeRecordQueryRegistryCacheKeyBuilder
                .tenantRegistry().getKey();
        String activeRegistryKey = CascadeRecordQueryRegistryCacheKeyBuilder
                .activeRegistry(tenantId).getKey();
        inspector.opsForValue().set(sequenceKey, "0", java.time.Duration.ofSeconds(30));
        inspector.opsForHash().put(tenantRegistryKey, Long.toString(tenantId), "bad");
        inspector.expire(tenantRegistryKey, java.time.Duration.ofSeconds(30));
        inspector.opsForHash().put(activeRegistryKey, "__seed__", "bad");
        inspector.expire(activeRegistryKey, java.time.Duration.ofSeconds(30));
        CascadeRecordQuery query = first.create(candidate(tenantId, orgId));
        String generationKey = CascadeRecordQueryCacheKeyBuilder.buildGeneration(
                tenantId, query.getDownstreamDeviceId(), query.getDownstreamSn()).getKey();
        String packet = fp("packet");
        String item = fp("item");
        try {
            String absoluteExpiry = (String) inspector.opsForHash().get(
                    generationKey, "__expires_at__");
            assertEquals(-1L, inspector.getExpire(sequenceKey, TimeUnit.MILLISECONDS));
            assertEquals(-1L, inspector.getExpire(tenantRegistryKey, TimeUnit.MILLISECONDS));
            assertEquals(-1L, inspector.getExpire(activeRegistryKey, TimeUnit.MILLISECONDS));
            assertTrue(first.listTenantRegistrations(16).tenants().stream()
                    .anyMatch(registration -> registration.tenantId() == tenantId));
            var stages = IntStream.range(0, 32).parallel().mapToObj(index -> {
                install(tenantId, orgId);
                try {
                    CascadeRecordQueryManager selected = (index & 1) == 0 ? first : second;
                    return selected.stagePacket("device-real", query.getDownstreamSn(), 1,
                            packet, packet(item("ORIGINAL")), List.of(item));
                } finally {
                    ContextUtil.remove();
                }
            }).toList();
            assertEquals(1L, stages.stream()
                    .filter(stage -> stage.status() == CascadeRecordQueryManager.StageStatus.READY)
                    .count());
            assertEquals(31L, stages.stream()
                    .filter(stage -> stage.status()
                            == CascadeRecordQueryManager.StageStatus.DUPLICATE_PACKET)
                    .count());
            assertEquals(absoluteExpiry,
                    inspector.opsForHash().get(generationKey, "__expires_at__"));

            ContextUtil.remove();
            List<CascadeRecordQueryManager.DueDelivery> due = second.listDueForTenant(tenantId, 10);
            assertEquals(1, due.size());
            var claims = IntStream.range(0, 32).parallel().mapToObj(index -> {
                install(tenantId, orgId);
                try {
                    CascadeRecordQueryManager selected = (index & 1) == 0 ? first : second;
                    return selected.claimPacket("device-real", query.getDownstreamSn(), packet);
                } finally {
                    ContextUtil.remove();
                }
            }).toList();
            List<CascadeRecordQueryManager.ClaimDecision> winners = claims.stream()
                    .filter(claim -> claim.status() == CascadeRecordQueryManager.ClaimStatus.CLAIMED)
                    .toList();
            assertEquals(1, winners.size());
            assertEquals("ORIGINAL", winners.getFirst().claim().payload()
                    .getRecordList().getFirst().getName());
            install(tenantId, orgId);
            assertEquals(CascadeRecordQueryManager.DispatchStatus.FINISHED,
                    first.markDispatched(winners.getFirst().claim()).status());
            assertNotNull(first.get("device-real", query.getDownstreamSn()));
            assertFalse(first.listDue(10).stream().findAny().isPresent());
        } finally {
            inspector.delete(generationKey);
            inspector.delete(sequenceKey);
            inspector.delete(activeRegistryKey);
            inspector.opsForHash().delete(
                    tenantRegistryKey,
                    Long.toString(tenantId));
            ContextUtil.remove();
            firstFactory.destroy();
            secondFactory.destroy();
        }
    }

    @Test
    @EnabledIfSystemProperty(named = "thinglinks.redis.integration", matches = "true")
    void scanIsFairLazyAndCorruptionIsolatedWhileQuotasAndCapacityAreAtomic()
            throws Exception {
        String host = System.getProperty("thinglinks.redis.host", "127.0.0.1");
        int port = Integer.parseInt(System.getProperty("thinglinks.redis.port", "6379"));
        LettuceConnectionFactory firstFactory = new LettuceConnectionFactory(host, port);
        LettuceConnectionFactory secondFactory = new LettuceConnectionFactory(host, port);
        firstFactory.afterPropertiesSet();
        secondFactory.afterPropertiesSet();
        RedisOps firstOps = redisOps(firstFactory);
        RedisOps secondOps = redisOps(secondFactory);
        StringRedisTemplate inspector = firstOps.getStringRedisTemplate();
        long tenantId = 98_902L;
        long orgId = 98_902_001L;
        AtomicInteger ids = new AtomicInteger();
        CascadeRecordQueryManager first = new CascadeRecordQueryManager(
                new CascadeRecordQueryManager.RedisStore(firstOps), Clock.systemUTC(),
                () -> "scan-query-" + ids.incrementAndGet(),
                () -> "scan-first-" + ids.incrementAndGet());
        CascadeRecordQueryManager second = new CascadeRecordQueryManager(
                new CascadeRecordQueryManager.RedisStore(secondOps), Clock.systemUTC(),
                () -> "scan-query-" + ids.incrementAndGet(),
                () -> "scan-second-" + ids.incrementAndGet());
        List<CascadeRecordQuery> queries = new ArrayList<>();
        Set<String> generationKeys = new LinkedHashSet<>();
        String activeKey = CascadeRecordQueryRegistryCacheKeyBuilder
                .activeRegistry(tenantId).getKey();
        String sequenceKey = CascadeRecordQueryCacheKeyBuilder.buildSequence(tenantId).getKey();
        try {
            for (int index = 0; index < 40; index++) {
                install(tenantId, orgId);
                CascadeRecordQuery candidate = candidate(tenantId, orgId);
                candidate.setUpstreamSn(Integer.toString(20_000 + index));
                long platformId = 100L + index / 16;
                candidate.setUpstreamPlatformId(platformId);
                candidate.setUpstreamPlatformGbId("platform-" + platformId);
                CascadeRecordQueryManager owner = (index & 1) == 0 ? first : second;
                CascadeRecordQuery query = owner.create(candidate);
                queries.add(query);
                String key = CascadeRecordQueryCacheKeyBuilder.buildGeneration(
                        tenantId, query.getDownstreamDeviceId(), query.getDownstreamSn()).getKey();
                generationKeys.add(key);
                String packetId = fp("scan-packet-" + index);
                String itemId = fp("scan-item-" + index);
                owner.stagePacket("device-real", query.getDownstreamSn(), 1,
                        packetId, packet(item("item-" + index)), List.of(itemId));
                if (index == 3) {
                    inspector.opsForHash().put(key, "item:" + itemId, "{");
                }
            }

            String corruptKey = CascadeRecordQueryCacheKeyBuilder.buildGeneration(
                    tenantId, "device-real", "999999").getKey();
            generationKeys.add(corruptKey);
            inspector.opsForHash().put(corruptKey, "__mapping__", "{");
            inspector.opsForHash().put(corruptKey, "__query_id__", "bad-query");
            inspector.opsForHash().put(corruptKey, "__expires_at__",
                    Long.toString(System.currentTimeMillis() + 60_000L));
            inspector.opsForHash().put(activeKey, corruptKey,
                    "bad-query|" + orgId + "|" + (System.currentTimeMillis() + 60_000L)
                            + "|999");

            ContextUtil.remove();
            Set<String> seen = new LinkedHashSet<>();
            for (int round = 0; round < 16 && seen.size() < 40; round++) {
                first.listDueForTenant(tenantId, 8).forEach(
                        due -> seen.add(due.query().getDownstreamSn()));
            }
            assertEquals(40, seen.size(),
                    "bounded HSCAN must rotate past busy/corrupt heads without loading payload");

            install(tenantId, orgId);
            for (int round = 0; round < 16
                    && inspector.opsForHash().hasKey(activeKey, corruptKey); round++) {
                first.pruneExpiredActiveQueries(8);
            }
            assertFalse(inspector.opsForHash().hasKey(activeKey, corruptKey));
            CascadeRecordQuery platformOverflow = candidate(tenantId, orgId);
            platformOverflow.setUpstreamSn("29999");
            platformOverflow.setUpstreamPlatformId(100L);
            platformOverflow.setUpstreamPlatformGbId("platform-100");
            assertThrows(IllegalStateException.class, () -> second.create(platformOverflow));
            String rejectedPlatformKey = CascadeRecordQueryCacheKeyBuilder.buildGeneration(
                    tenantId, "device-real", "41").getKey();
            generationKeys.add(rejectedPlatformKey);
            assertFalse(Boolean.TRUE.equals(inspector.hasKey(rejectedPlatformKey)),
                    "platform quota rejection must not orphan a generation");

            for (int index = 40; index < 64; index++) {
                CascadeRecordQuery candidate = candidate(tenantId, orgId);
                candidate.setUpstreamSn(Integer.toString(30_000 + index));
                long platformId = 100L + index / 16;
                candidate.setUpstreamPlatformId(platformId);
                candidate.setUpstreamPlatformGbId("platform-" + platformId);
                CascadeRecordQuery query = ((index & 1) == 0 ? first : second).create(candidate);
                queries.add(query);
                generationKeys.add(CascadeRecordQueryCacheKeyBuilder.buildGeneration(
                        tenantId, query.getDownstreamDeviceId(), query.getDownstreamSn()).getKey());
            }
            CascadeRecordQuery tenantOverflow = candidate(tenantId, orgId);
            tenantOverflow.setUpstreamSn("39999");
            tenantOverflow.setUpstreamPlatformId(999L);
            tenantOverflow.setUpstreamPlatformGbId("platform-999");
            assertThrows(IllegalStateException.class, () -> first.create(tenantOverflow));

            String corruptedActiveOwner = CascadeRecordQueryCacheKeyBuilder.buildGeneration(
                    tenantId, queries.getFirst().getDownstreamDeviceId(),
                    queries.getFirst().getDownstreamSn()).getKey();
            inspector.opsForHash().put(activeKey, corruptedActiveOwner, "corrupt");
            for (int round = 0; round < 16
                    && inspector.opsForHash().hasKey(activeKey, corruptedActiveOwner); round++) {
                first.pruneExpiredActiveQueries(8);
            }
            assertFalse(inspector.opsForHash().hasKey(activeKey, corruptedActiveOwner));
            CascadeRecordQuery recoveredQuota = candidate(tenantId, orgId);
            recoveredQuota.setUpstreamSn("40000");
            recoveredQuota.setUpstreamPlatformId(999L);
            recoveredQuota.setUpstreamPlatformGbId("platform-999");
            CascadeRecordQuery recovered = second.create(recoveredQuota);
            queries.add(recovered);
            generationKeys.add(CascadeRecordQueryCacheKeyBuilder.buildGeneration(
                    tenantId, recovered.getDownstreamDeviceId(), recovered.getDownstreamSn()).getKey());

            CascadeRecordQuery capacityOwner = queries.get(40);
            String capacityKey = CascadeRecordQueryCacheKeyBuilder.buildGeneration(
                    tenantId, capacityOwner.getDownstreamDeviceId(),
                    capacityOwner.getDownstreamSn()).getKey();
            inspector.opsForHash().put(capacityKey, "__stored_bytes__",
                    Long.toString(CascadeRecordQueryManager.MAX_GENERATION_WIRE_BYTES - 1));
            String capacityPacket = fp("capacity-packet");
            assertEquals(CascadeRecordQueryManager.StageStatus.CAPACITY_EXCEEDED,
                    first.stagePacket("device-real", capacityOwner.getDownstreamSn(), 1,
                            capacityPacket, packet(item("capacity")),
                            List.of(fp("capacity-item"))).status());
            assertNull(inspector.opsForHash().get(capacityKey, "seen:" + capacityPacket));

            String expiringKey = CascadeRecordQueryCacheKeyBuilder.buildGeneration(
                    tenantId, queries.get(1).getDownstreamDeviceId(),
                    queries.get(1).getDownstreamSn()).getKey();
            inspector.expire(expiringKey, java.time.Duration.ofMillis(1));
            Thread.sleep(10L);
            ContextUtil.remove();
            first.listDueForTenant(tenantId, 8);
            assertFalse(Boolean.TRUE.equals(inspector.hasKey(expiringKey)),
                    "due scan must never resurrect an expired generation with cursor fields");
        } finally {
            if (!generationKeys.isEmpty()) inspector.delete(generationKeys);
            inspector.delete(sequenceKey);
            inspector.delete(activeKey);
            inspector.opsForHash().delete(
                    CascadeRecordQueryRegistryCacheKeyBuilder.tenantRegistry().getKey(),
                    Long.toString(tenantId));
            ContextUtil.remove();
            firstFactory.destroy();
            secondFactory.destroy();
        }
    }

    @Test
    @EnabledIfSystemProperty(named = "thinglinks.redis.integration", matches = "true")
    void denseGenerationIndexFindsReadyAfterRestartAndBusyHeadCannotStarveTail() {
        String host = System.getProperty("thinglinks.redis.host", "127.0.0.1");
        int port = Integer.parseInt(System.getProperty("thinglinks.redis.port", "6379"));
        LettuceConnectionFactory firstFactory = new LettuceConnectionFactory(host, port);
        LettuceConnectionFactory secondFactory = new LettuceConnectionFactory(host, port);
        firstFactory.afterPropertiesSet();
        secondFactory.afterPropertiesSet();
        RedisOps firstOps = redisOps(firstFactory);
        RedisOps secondOps = redisOps(secondFactory);
        StringRedisTemplate inspector = firstOps.getStringRedisTemplate();
        long tenantId = 98_904L;
        long orgId = 98_904_001L;
        AtomicInteger ids = new AtomicInteger();
        CascadeRecordQueryManager first = new CascadeRecordQueryManager(
                new CascadeRecordQueryManager.RedisStore(firstOps), Clock.systemUTC(),
                () -> "dense-query-" + ids.incrementAndGet(),
                () -> "dense-first-" + ids.incrementAndGet());
        CascadeRecordQueryManager restarted = new CascadeRecordQueryManager(
                new CascadeRecordQueryManager.RedisStore(secondOps), Clock.systemUTC(),
                () -> "dense-restart-" + ids.incrementAndGet(),
                () -> "dense-second-" + ids.incrementAndGet());
        Set<String> generationKeys = new LinkedHashSet<>();
        try {
            install(tenantId, orgId);
            CascadeRecordQuery dense = first.create(candidate(tenantId, orgId));
            String denseKey = generationKey(dense);
            generationKeys.add(denseKey);
            List<RecordInfo.RecordItem> denseItems = IntStream.range(0, 1_000)
                    .mapToObj(index -> item("dense-" + index)).toList();
            List<String> denseFingerprints = IntStream.range(0, 1_000)
                    .mapToObj(index -> fp("dense-item-" + index)).toList();
            String densePacket = fp("dense-packet");
            first.stagePacket("device-real", dense.getDownstreamSn(), 1_000,
                    densePacket,
                    packet(denseItems.toArray(RecordInfo.RecordItem[]::new)),
                    denseFingerprints);

            ContextUtil.remove();
            List<CascadeRecordQueryManager.DueDelivery> afterRestart =
                    restarted.listDueForTenant(tenantId, 1);
            assertEquals(1, afterRestart.size(),
                    "dense item fields must not delay direct delivery-index discovery");
            assertEquals(densePacket, afterRestart.getFirst().deliveryId());
            install(tenantId, orgId);
            var denseClaim = restarted.claimPacket(
                    "device-real", dense.getDownstreamSn(), densePacket).claim();
            restarted.markDispatched(denseClaim);

            CascadeRecordQuery fair = first.create(candidate(tenantId, orgId));
            generationKeys.add(generationKey(fair));
            List<String> fairPackets = new ArrayList<>();
            for (int index = 0; index < 3; index++) {
                String packetId = fp("fair-packet-" + index);
                fairPackets.add(packetId);
                first.stagePacket("device-real", fair.getDownstreamSn(), 3, packetId,
                        packet(item("fair-" + index)), List.of(fp("fair-item-" + index)));
            }
            var busy = first.claimPacket(
                    "device-real", fair.getDownstreamSn(), fairPackets.getFirst()).claim();
            first.markOutcomeUnknown(busy);
            ContextUtil.remove();
            Set<String> readyTail = new LinkedHashSet<>();
            for (int round = 0; round < 4; round++) {
                restarted.listDueForTenant(tenantId, 10).stream()
                        .filter(due -> due.query().getDownstreamSn().equals(fair.getDownstreamSn()))
                        .forEach(due -> readyTail.add(due.deliveryId()));
            }
            assertFalse(readyTail.contains(fairPackets.getFirst()));
            assertTrue(readyTail.containsAll(fairPackets.subList(1, 3)));

            install(tenantId, orgId);
            assertTrue(first.remove(fair));
            CascadeRecordQuery corrupt = first.create(candidate(tenantId, orgId));
            String corruptKey = generationKey(corrupt);
            generationKeys.add(corruptKey);
            inspector.opsForHash().put(corruptKey, "__required_count__", "1");
            inspector.opsForHash().put(corruptKey, "__delivery_ids__", "x");
            ContextUtil.remove();
            for (int round = 0; round < 4; round++) {
                assertTrue(restarted.listDueForTenant(tenantId, 10).stream()
                        .noneMatch(due -> due.query().getDownstreamSn()
                                .equals(corrupt.getDownstreamSn())));
            }

            install(tenantId, orgId);
            assertTrue(first.remove(corrupt));
            CascadeRecordQuery capped = first.create(candidate(tenantId, orgId));
            String cappedKey = generationKey(capped);
            generationKeys.add(cappedKey);
            StringBuilder index = new StringBuilder(
                    CascadeRecordQueryManager.MAX_DELIVERIES_PER_QUERY * 64);
            Map<String, String> states = new HashMap<>();
            String tailReady = null;
            for (int itemIndex = 0;
                 itemIndex < CascadeRecordQueryManager.MAX_DELIVERIES_PER_QUERY;
                 itemIndex++) {
                String deliveryId = fp("indexed-delivery-" + itemIndex);
                index.append(deliveryId);
                states.put("delivery:" + deliveryId + ":state",
                        itemIndex == CascadeRecordQueryManager.MAX_DELIVERIES_PER_QUERY - 1
                                ? "READY" : "SENT|complete");
                tailReady = deliveryId;
            }
            inspector.opsForHash().put(cappedKey, "__required_count__",
                    Integer.toString(CascadeRecordQueryManager.MAX_DELIVERIES_PER_QUERY));
            inspector.opsForHash().put(cappedKey, "__delivery_ids__", index.toString());
            inspector.opsForHash().putAll(cappedKey, states);
            CascadeRecordQueryManager coldRestart = new CascadeRecordQueryManager(
                    new CascadeRecordQueryManager.RedisStore(secondOps), Clock.systemUTC(),
                    () -> "cold-unused", () -> "cold-claim");
            ContextUtil.remove();
            List<CascadeRecordQueryManager.DueDelivery> tailDue =
                    coldRestart.listDueForTenant(tenantId, 1);
            assertEquals(1, tailDue.size());
            assertEquals(tailReady, tailDue.getFirst().deliveryId(),
                    "one tenant visit must probe the full bounded delivery index");
            install(tenantId, orgId);
            String rejected = fp("over-delivery-limit");
            assertEquals(CascadeRecordQueryManager.StageStatus.DELIVERY_LIMIT_EXCEEDED,
                    first.stagePacket("device-real", capped.getDownstreamSn(), 1, rejected,
                            packet(item("limit")), List.of(fp("limit-item"))).status());
            assertNull(inspector.opsForHash().get(cappedKey, "seen:" + rejected));
            assertTrue(first.remove(capped));
            assertEquals(CascadeRecordQueryManager.StageStatus.STALE,
                    first.stagePacket("device-real", capped.getDownstreamSn(), 1, rejected,
                            packet(item("late")), List.of(fp("late-item"))).status());
            ContextUtil.remove();
            assertTrue(coldRestart.listDueForTenant(tenantId, 10).stream()
                    .noneMatch(due -> due.query().getDownstreamSn()
                            .equals(capped.getDownstreamSn())));
        } finally {
            if (!generationKeys.isEmpty()) inspector.delete(generationKeys);
            inspector.delete(CascadeRecordQueryCacheKeyBuilder.buildSequence(tenantId).getKey());
            inspector.delete(CascadeRecordQueryRegistryCacheKeyBuilder
                    .activeRegistry(tenantId).getKey());
            inspector.opsForHash().delete(
                    CascadeRecordQueryRegistryCacheKeyBuilder.tenantRegistry().getKey(),
                    Long.toString(tenantId));
            ContextUtil.remove();
            firstFactory.destroy();
            secondFactory.destroy();
        }
    }

    private static String generationKey(CascadeRecordQuery query) {
        return CascadeRecordQueryCacheKeyBuilder.buildGeneration(
                query.getTenantId(), query.getDownstreamDeviceId(),
                query.getDownstreamSn()).getKey();
    }

    private static RedisOps redisOps(LettuceConnectionFactory factory) {
        StringRedisTemplate strings = new StringRedisTemplate(factory);
        strings.afterPropertiesSet();
        RedisTemplate<String, Object> objects = new RedisTemplate<>();
        RedisObjectSerializer serializer = new RedisObjectSerializer();
        objects.setConnectionFactory(factory);
        objects.setKeySerializer(new StringRedisSerializer());
        objects.setHashKeySerializer(new StringRedisSerializer());
        objects.setValueSerializer(serializer);
        objects.setHashValueSerializer(serializer);
        objects.afterPropertiesSet();
        return new RedisOps(objects, strings, false);
    }

    private static CascadeRecordQuery candidate(long tenantId, long orgId) {
        return CascadeRecordQuery.builder()
                .tenantId(tenantId).createdOrgId(orgId)
                .upstreamPlatformId(7L).upstreamPlatformGbId("platform-real")
                .initialRegisteredPeerIp("198.51.100.27").upstreamSn("101")
                .exposedChannelId("exposed-real")
                .downstreamDeviceId("device-real").downstreamChannelId("channel-real")
                .relationId(71L).relationDeviceChannelId(81L)
                .localSipId("34020000002000000001").localSipHost("198.51.100.8")
                .localSipPort(5070).localSipDomain("3402000000").localSipTransport("TCP")
                .upstreamGbVersion("2022").upstreamServerIp("198.51.100.27")
                .upstreamServerPort(5090).upstreamTransport("TCP").build();
    }

    private static RecordInfo packet(RecordInfo.RecordItem... items) {
        return RecordInfo.builder().deviceIdentification("device-real")
                .channelIdentification("channel-real").sn("ignored").sumNum(items.length)
                .recordList(List.of(items)).build();
    }

    private static RecordInfo.RecordItem item(String name) {
        return RecordInfo.RecordItem.builder().deviceIdentification("channel-real")
                .name(name).startTime("2026-08-30T00:00:00")
                .endTime("2026-08-30T00:01:00").secrecy(0).type("time").build();
    }

    private static void install(long tenantId, long orgId) {
        ContextUtil.setTenantId(tenantId);
        ContextUtil.setCurrentCompanyId(orgId);
    }

    private static String fp(String value) {
        try {
            return java.util.HexFormat.of().formatHex(
                    java.security.MessageDigest.getInstance("SHA-256")
                            .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }
}
