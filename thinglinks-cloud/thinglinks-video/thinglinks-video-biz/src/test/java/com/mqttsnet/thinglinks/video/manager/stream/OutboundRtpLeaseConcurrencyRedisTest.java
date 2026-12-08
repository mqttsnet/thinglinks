package com.mqttsnet.thinglinks.video.manager.stream;

import com.mqttsnet.basic.cache.redis2.RedisOps;
import com.mqttsnet.basic.cache.repository.CachePlusOps;
import com.mqttsnet.basic.cache.repository.impl.RedisOpsImpl;
import com.mqttsnet.basic.cache.utils.RedisObjectSerializer;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.thinglinks.common.cache.video.ssrc.OutboundSsrcFreeSetCacheKeyBuilder;
import com.mqttsnet.thinglinks.common.cache.video.ssrc.OutboundSsrcLeasePoolCacheKeyBuilder;
import com.mqttsnet.thinglinks.common.cache.video.ssrc.OutboundSsrcSuffixRegistryCacheKeyBuilder;
import com.mqttsnet.thinglinks.common.cache.video.stream.SendRtpPortFreeIndexCacheKeyBuilder;
import com.mqttsnet.thinglinks.common.cache.video.stream.SendRtpPortPoolCacheKeyBuilder;
import com.mqttsnet.thinglinks.video.config.VideoNestedSafeRedisDistributedLock;
import com.mqttsnet.thinglinks.video.dto.gb28181.SendRtpInfo;
import com.mqttsnet.thinglinks.video.entity.media.VideoMediaServer;
import com.mqttsnet.thinglinks.video.manager.ssrc.SsrcPoolManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.serializer.StringRedisSerializer;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Standalone Redis gates for the outbound SSRC/source-port lease registry.
 *
 * <p>Every test uses two independent Lettuce connection factories. The generated tenant/media
 * namespaces are unique and cleanup deletes only those exact keys; this suite must never use
 * {@code FLUSHDB} because the target Redis may be shared with other integration tests.</p>
 */
@EnabledIfSystemProperty(named = "thinglinks.redis.integration", matches = "true")
class OutboundRtpLeaseConcurrencyRedisTest {

    private static final String SUFFIX = "4731";
    private static final String EXACT_PREFIX = "0" + SUFFIX;
    private static final int CONCURRENCY = 20;
    private static final int FULL_SCAN_CONCURRENCY = 12;
    private static final int STALE_INDEX_MEMBERS = 512;

    @Test
    void twoClientsKeepSsrcAndPortClaimsUniqueAfterBothFreeIndexesDisappear() throws Exception {
        try (Fixture fixture = Fixture.standalone()) {
            long tenantId = uniqueTenant();
            String media = uniqueMedia("redis:concurrency");
            VideoMediaServer server = server(media, "34000,34078");
            fixture.track(tenantId, media, SUFFIX);

            withTenant(tenantId, () -> {
                fixture.first.ssrc.ensureOutboundPool(media, SUFFIX);
                fixture.first.ports.ensurePool(server);
                fixture.first.cache.del(OutboundSsrcFreeSetCacheKeyBuilder.builder(
                        tenantId, media, EXACT_PREFIX));
                fixture.first.cache.del(SendRtpPortFreeIndexCacheKeyBuilder.builder(
                        tenantId, media));
                return null;
            });

            List<Allocation> refillAllocations = claimConcurrently(
                    fixture, tenantId, server, media, 0, CONCURRENCY);

            // Force the ultimate full-scan path as well: more than two bounded index-attempt
            // windows of range-excluded candidates remain for every contender, so each claim
            // must revalidate the authority Hash instead of trusting the Set.
            withTenant(tenantId, () -> {
                fixture.first.cache.del(OutboundSsrcFreeSetCacheKeyBuilder.builder(
                        tenantId, media, EXACT_PREFIX));
                fixture.first.cache.del(SendRtpPortFreeIndexCacheKeyBuilder.builder(
                        tenantId, media));
                for (int index = 0; index < STALE_INDEX_MEMBERS; index++) {
                    fixture.first.cache.sAdd(OutboundSsrcFreeSetCacheKeyBuilder.builder(
                                    tenantId, media, EXACT_PREFIX),
                            String.format("09999%05d", index + 1));
                    fixture.first.cache.sAdd(SendRtpPortFreeIndexCacheKeyBuilder.builder(
                                    tenantId, media),
                            35_000 + index * 2);
                }
                return null;
            });
            List<Allocation> fullScanAllocations = claimConcurrently(
                    fixture, tenantId, server, media, 100, FULL_SCAN_CONCURRENCY);

            Set<String> ssrcs = new HashSet<>();
            Set<Integer> ports = new HashSet<>();
            for (Allocation allocation : refillAllocations) {
                assertTrue(ssrcs.add(allocation.ssrc()));
                assertTrue(ports.add(allocation.port()));
            }
            for (Allocation allocation : fullScanAllocations) {
                assertTrue(ssrcs.add(allocation.ssrc()),
                        "full-scan contenders must not reuse an earlier SSRC");
                assertTrue(ports.add(allocation.port()),
                        "full-scan contenders must not reuse an earlier source port");
            }
            assertEquals(CONCURRENCY + FULL_SCAN_CONCURRENCY, ssrcs.size());
            assertEquals(CONCURRENCY + FULL_SCAN_CONCURRENCY, ports.size());
        }
    }

    @Test
    void staleSetMembersAndLateSameCallCleanupNeverOverwriteANewerLease() {
        try (Fixture fixture = Fixture.standalone()) {
            long tenantId = uniqueTenant();
            String media = uniqueMedia("redis:authority");
            VideoMediaServer server = server(media, "34100,34106");
            fixture.track(tenantId, media, SUFFIX);
            String callId = "same-call:" + Long.toUnsignedString(System.nanoTime());
            String oldLeaseId = "lease:old:" + callId;
            String replacementLeaseId = "lease:new:" + callId;
            String otherLeaseId = "lease:other:" + callId;

            withTenant(tenantId, () -> {
                String oldOwner = OutboundRtpLeaseValueCodec.ssrcOwner(oldLeaseId, callId);
                SsrcPoolManager.OutboundLeaseClaim oldSsrc = fixture.first.ssrc.claimOutboundLease(
                        media, SUFFIX, "0", oldOwner);
                assertNotNull(oldSsrc);
                SendRtpInfo oldSession = session(media, oldSsrc.ssrc(), callId, oldLeaseId);
                SendRtpPortManager.PortLeaseClaim oldPort =
                        fixture.first.ports.allocateLease(server, oldSession);

                // Simulate stale acceleration data. Hash ownership remains authoritative.
                fixture.first.cache.sAdd(OutboundSsrcFreeSetCacheKeyBuilder.builder(
                        tenantId, media, EXACT_PREFIX), oldSsrc.ssrc());
                fixture.first.cache.sAdd(SendRtpPortFreeIndexCacheKeyBuilder.builder(
                        tenantId, media), oldPort.port());

                String otherOwner = OutboundRtpLeaseValueCodec.ssrcOwner(otherLeaseId, callId);
                SsrcPoolManager.OutboundLeaseClaim otherSsrc = fixture.second.ssrc.claimOutboundLease(
                        media, SUFFIX, "0", otherOwner);
                assertNotNull(otherSsrc);
                SendRtpInfo otherSession = session(
                        media, otherSsrc.ssrc(), callId, otherLeaseId);
                SendRtpPortManager.PortLeaseClaim otherPort =
                        fixture.second.ports.allocateLease(server, otherSession);

                assertNotEquals(oldSsrc.ssrc(), otherSsrc.ssrc());
                assertNotEquals(oldPort.port(), otherPort.port());
                assertNotNull(fixture.second.ssrc.snapshotOutboundLease(
                        media, oldSsrc.ssrc(), oldOwner));
                assertNotNull(fixture.second.ports.snapshotLease(
                        media, oldPort.port(), oldSession));

                // Release the old lease, then force the exact fields to be reused by the same
                // Call-ID under a different resourceLeaseId.
                assertTrue(fixture.first.ports.release(media, oldPort.port(), oldSession));
                assertTrue(fixture.first.ports.commitRelease(media, oldPort.port(), oldSession));
                assertTrue(fixture.first.ssrc.releaseOutbound(
                        media, oldSsrc.ssrc(), oldOwner));
                assertTrue(fixture.first.ssrc.commitOutboundRelease(
                        media, oldSsrc.ssrc(), oldOwner));

                fixture.first.cache.del(OutboundSsrcFreeSetCacheKeyBuilder.builder(
                        tenantId, media, EXACT_PREFIX));
                fixture.first.cache.sAdd(OutboundSsrcFreeSetCacheKeyBuilder.builder(
                        tenantId, media, EXACT_PREFIX), oldSsrc.ssrc());
                String replacementOwner = OutboundRtpLeaseValueCodec.ssrcOwner(
                        replacementLeaseId, callId);
                SsrcPoolManager.OutboundLeaseClaim replacementSsrc =
                        fixture.second.ssrc.claimOutboundLease(
                                media, SUFFIX, "0", replacementOwner);
                assertNotNull(replacementSsrc);
                assertEquals(oldSsrc.ssrc(), replacementSsrc.ssrc());

                fixture.first.cache.del(SendRtpPortFreeIndexCacheKeyBuilder.builder(
                        tenantId, media));
                fixture.first.cache.sAdd(SendRtpPortFreeIndexCacheKeyBuilder.builder(
                        tenantId, media), oldPort.port());
                SendRtpInfo replacementSession = session(
                        media, replacementSsrc.ssrc(), callId, replacementLeaseId);
                SendRtpPortManager.PortLeaseClaim replacementPort =
                        fixture.second.ports.allocateLease(server, replacementSession);
                assertEquals(oldPort.port(), replacementPort.port());

                assertFalse(fixture.first.ports.release(media, oldPort.port(), oldSession));
                assertFalse(fixture.first.ports.commitRelease(media, oldPort.port(), oldSession));
                assertFalse(fixture.first.ssrc.releaseOutbound(
                        media, oldSsrc.ssrc(), oldOwner));
                assertFalse(fixture.first.ssrc.commitOutboundRelease(
                        media, oldSsrc.ssrc(), oldOwner));
                assertNotNull(fixture.first.ssrc.snapshotOutboundLease(
                        media, replacementSsrc.ssrc(), replacementOwner));
                assertNotNull(fixture.first.ports.snapshotLease(
                        media, replacementPort.port(), replacementSession));
                return null;
            });
        }
    }

    @Test
    void colonMediaTenantAndSuffixNamespacesRemainIndependent() {
        try (Fixture fixture = Fixture.standalone()) {
            long firstTenant = uniqueTenant();
            long secondTenant = firstTenant + 1L;
            String media = uniqueMedia("zlm:edge:colon");
            String secondSuffix = "4732";
            fixture.track(firstTenant, media, SUFFIX);
            fixture.track(firstTenant, media, secondSuffix);
            fixture.track(secondTenant, media, SUFFIX);

            SsrcPoolManager.OutboundLeaseClaim first = withTenant(firstTenant,
                    () -> fixture.first.ssrc.claimOutboundLease(media, SUFFIX, "0",
                            OutboundRtpLeaseValueCodec.ssrcOwner("lease:first", "call:first")));
            SsrcPoolManager.OutboundLeaseClaim otherSuffix = withTenant(firstTenant,
                    () -> fixture.second.ssrc.claimOutboundLease(media, secondSuffix, "0",
                            OutboundRtpLeaseValueCodec.ssrcOwner(
                                    "lease:other-suffix", "call:other-suffix")));
            SsrcPoolManager.OutboundLeaseClaim otherTenant = withTenant(secondTenant,
                    () -> fixture.second.ssrc.claimOutboundLease(media, SUFFIX, "0",
                            OutboundRtpLeaseValueCodec.ssrcOwner(
                                    "lease:other-tenant", "call:other-tenant")));

            assertNotNull(first);
            assertNotNull(otherSuffix);
            assertNotNull(otherTenant);
            assertTrue(first.ssrc().startsWith("0" + SUFFIX));
            assertTrue(otherSuffix.ssrc().startsWith("0" + secondSuffix));
            assertTrue(otherTenant.ssrc().startsWith("0" + SUFFIX));
            assertNotNull(withTenant(firstTenant, () ->
                    fixture.second.ssrc.snapshotOutboundLease(
                            media, first.ssrc(), first.owner())));
            assertNotNull(withTenant(secondTenant, () ->
                    fixture.first.ssrc.snapshotOutboundLease(
                            media, otherTenant.ssrc(), otherTenant.owner())));
            VideoMediaServer isolatedPortServer = server(media, "34300,34300");
            SendRtpPortManager.PortLeaseClaim firstTenantPort = withTenant(firstTenant,
                    () -> fixture.first.ports.allocateLease(isolatedPortServer,
                            session(media, first.ssrc(), "call:first", "lease:first")));
            SendRtpPortManager.PortLeaseClaim secondTenantPort = withTenant(secondTenant,
                    () -> fixture.second.ports.allocateLease(isolatedPortServer,
                            session(media, otherTenant.ssrc(),
                                    "call:other-tenant", "lease:other-tenant")));
            assertEquals(firstTenantPort.port(), secondTenantPort.port(),
                    "the same source port is independently leaseable in different tenants");
            Set<String> authorityKeys = Set.of(
                    OutboundSsrcLeasePoolCacheKeyBuilder.builder(
                            firstTenant, media, SUFFIX).getKey(),
                    OutboundSsrcLeasePoolCacheKeyBuilder.builder(
                            firstTenant, media, secondSuffix).getKey(),
                    OutboundSsrcLeasePoolCacheKeyBuilder.builder(
                            secondTenant, media, SUFFIX).getKey());
            assertEquals(3, authorityKeys.size());
        }
    }

    private static Callable<Allocation> claimAfter(
            CountDownLatch start, Client client, long tenantId,
            VideoMediaServer server, String media, int ordinal) {
        return () -> {
            start.await();
            return withTenant(tenantId, () -> {
                String leaseId = "lease:parallel:" + ordinal;
                String callId = "call:parallel:" + ordinal;
                SsrcPoolManager.OutboundLeaseClaim ssrc = client.ssrc.claimOutboundLease(
                        media, SUFFIX, "0",
                        OutboundRtpLeaseValueCodec.ssrcOwner(leaseId, callId));
                assertNotNull(ssrc);
                SendRtpInfo session = session(media, ssrc.ssrc(), callId, leaseId);
                SendRtpPortManager.PortLeaseClaim port = client.ports.allocateLease(server, session);
                return new Allocation(ssrc.ssrc(), port.port());
            });
        };
    }

    private static List<Allocation> claimConcurrently(
            Fixture fixture, long tenantId, VideoMediaServer server, String media,
            int ordinalOffset, int concurrency) throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(concurrency);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Allocation>> futures = new ArrayList<>();
            for (int index = 0; index < concurrency; index++) {
                Client client = (index & 1) == 0 ? fixture.first : fixture.second;
                futures.add(executor.submit(claimAfter(start, client, tenantId, server,
                        media, ordinalOffset + index)));
            }
            start.countDown();
            List<Allocation> allocations = new ArrayList<>();
            for (Future<Allocation> future : futures) {
                allocations.add(future.get());
            }
            return List.copyOf(allocations);
        } finally {
            executor.shutdownNow();
        }
    }

    private static SendRtpInfo session(
            String media, String ssrc, String callId, String resourceLeaseId) {
        SendRtpInfo session = new SendRtpInfo();
        session.setMediaIdentification(media);
        session.setSsrc(ssrc);
        session.setCallId(callId);
        session.setResourceLeaseId(resourceLeaseId);
        return session;
    }

    private static VideoMediaServer server(String media, String range) {
        return new VideoMediaServer()
                .setMediaIdentification(media)
                .setSendRtpPortRange(range);
    }

    private static long uniqueTenant() {
        return 8_921_000_000L + Math.floorMod(System.nanoTime(), 500_000L);
    }

    private static String uniqueMedia(String prefix) {
        return prefix + ":" + Long.toUnsignedString(System.nanoTime());
    }

    private static <T> T withTenant(long tenantId, Supplier<T> action) {
        ContextUtil.setTenantId(tenantId);
        try {
            return action.get();
        } finally {
            ContextUtil.remove();
        }
    }

    private record Allocation(String ssrc, int port) {
    }

    private static final class Fixture implements AutoCloseable {
        private final Client first;
        private final Client second;
        private final List<Namespace> namespaces = new ArrayList<>();

        private Fixture(Client first, Client second) {
            this.first = first;
            this.second = second;
        }

        private static Fixture standalone() {
            String host = System.getProperty("thinglinks.redis.host", "127.0.0.1");
            int port = Integer.parseInt(System.getProperty("thinglinks.redis.port", "6379"));
            return new Fixture(Client.standalone(host, port), Client.standalone(host, port));
        }

        private void track(long tenantId, String media, String suffix) {
            namespaces.add(new Namespace(tenantId, media, suffix));
        }

        @Override
        public void close() {
            for (Namespace namespace : namespaces) {
                delete(first.cache, OutboundSsrcLeasePoolCacheKeyBuilder.builder(
                        namespace.tenantId(), namespace.media(), namespace.suffix()));
                delete(first.cache, OutboundSsrcFreeSetCacheKeyBuilder.builder(
                        namespace.tenantId(), namespace.media(), "0" + namespace.suffix()));
                delete(first.cache, OutboundSsrcFreeSetCacheKeyBuilder.builder(
                        namespace.tenantId(), namespace.media(), "1" + namespace.suffix()));
                delete(first.cache, OutboundSsrcSuffixRegistryCacheKeyBuilder.builder(
                        namespace.tenantId(), namespace.media()));
                delete(first.cache, SendRtpPortPoolCacheKeyBuilder.builder(
                        namespace.tenantId(), namespace.media()));
                delete(first.cache, SendRtpPortFreeIndexCacheKeyBuilder.builder(
                        namespace.tenantId(), namespace.media()));
            }
            first.close();
            second.close();
        }

        private static void delete(CachePlusOps cache, CacheKey key) {
            cache.del(key);
        }
    }

    private record Namespace(long tenantId, String media, String suffix) {
    }

    private static final class Client implements AutoCloseable {
        private final LettuceConnectionFactory factory;
        private final CachePlusOps cache;
        private final SsrcPoolManager ssrc;
        private final SendRtpPortManager ports;

        private Client(LettuceConnectionFactory factory) {
            this.factory = factory;
            RedisOps redisOps = redisOps(factory);
            this.cache = new RedisOpsImpl(redisOps);
            VideoNestedSafeRedisDistributedLock locks =
                    new VideoNestedSafeRedisDistributedLock(redisOps.getRedisTemplate());
            this.ssrc = new SsrcPoolManager(cache, locks);
            this.ports = new SendRtpPortManager(cache, locks);
        }

        private static Client standalone(String host, int port) {
            LettuceConnectionFactory factory = new LettuceConnectionFactory(host, port);
            factory.afterPropertiesSet();
            return new Client(factory);
        }

        @Override
        public void close() {
            factory.destroy();
        }
    }

    private static RedisOps redisOps(LettuceConnectionFactory factory) {
        StringRedisTemplate strings = new StringRedisTemplate(factory);
        strings.afterPropertiesSet();
        RedisTemplate<String, Object> objects = new RedisTemplate<>();
        RedisObjectSerializer serializer = new RedisObjectSerializer();
        objects.setConnectionFactory(factory);
        objects.setKeySerializer(new StringRedisSerializer());
        objects.setHashKeySerializer(new StringRedisSerializer());
        objects.setStringSerializer(new StringRedisSerializer());
        objects.setValueSerializer(serializer);
        objects.setHashValueSerializer(serializer);
        objects.afterPropertiesSet();
        return new RedisOps(objects, strings, false);
    }
}
