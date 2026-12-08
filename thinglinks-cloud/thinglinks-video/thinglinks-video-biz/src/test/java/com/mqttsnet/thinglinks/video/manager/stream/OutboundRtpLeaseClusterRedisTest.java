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
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.data.redis.connection.RedisClusterConfiguration;
import org.springframework.data.redis.connection.RedisPassword;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.serializer.StringRedisSerializer;

import java.util.ArrayList;
import java.util.Arrays;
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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Redis Cluster gate. It is intentionally skipped unless an explicit comma-separated node list
 * is supplied through {@code thinglinks.redis.cluster.nodes}; a standalone success must never be
 * reported as Cluster evidence.
 */
@EnabledIfSystemProperty(named = "thinglinks.redis.integration", matches = "true")
class OutboundRtpLeaseClusterRedisTest {

    private static final String SUFFIX = "6953";
    private static final String EXACT_PREFIX = "0" + SUFFIX;
    private static final int CONCURRENCY = 12;

    @Test
    void twoClusterClientsKeepHashAuthorityClaimsUniqueWithoutCrossSlotCommands()
            throws Exception {
        String rawNodes = System.getProperty("thinglinks.redis.cluster.nodes");
        Assumptions.assumeTrue(rawNodes != null && !rawNodes.isBlank(),
                "set -Dthinglinks.redis.cluster.nodes=host1:port1,host2:port2 to run Cluster gate");
        List<String> nodes = Arrays.stream(rawNodes.split(","))
                .map(String::trim)
                .filter(node -> !node.isEmpty())
                .toList();
        Assumptions.assumeTrue(!nodes.isEmpty(),
                "thinglinks.redis.cluster.nodes contains no usable node");

        try (Fixture fixture = Fixture.cluster(nodes)) {
            long tenantId = uniqueTenant();
            String media = "redis:cluster:" + Long.toUnsignedString(System.nanoTime());
            VideoMediaServer server = new VideoMediaServer()
                    .setMediaIdentification(media)
                    .setSendRtpPortRange("34400,34446");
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

            ExecutorService executor = Executors.newFixedThreadPool(CONCURRENCY);
            CountDownLatch start = new CountDownLatch(1);
            try {
                List<Future<Allocation>> futures = new ArrayList<>();
                for (int index = 0; index < CONCURRENCY; index++) {
                    int ordinal = index;
                    Client client = (index & 1) == 0 ? fixture.first : fixture.second;
                    futures.add(executor.submit(claimAfter(
                            start, client, tenantId, server, media, ordinal)));
                }
                start.countDown();

                Set<String> ssrcs = new HashSet<>();
                Set<Integer> ports = new HashSet<>();
                for (Future<Allocation> future : futures) {
                    Allocation allocation = future.get();
                    assertTrue(ssrcs.add(allocation.ssrc()));
                    assertTrue(ports.add(allocation.port()));
                }
                assertEquals(CONCURRENCY, ssrcs.size());
                assertEquals(CONCURRENCY, ports.size());
            } finally {
                executor.shutdownNow();
            }

            // A stale Set member can be routed to a different Cluster node than the Hash. It is
            // still only an acceleration candidate and must be revalidated under the Hash lock.
            withTenant(tenantId, () -> {
                String firstOwner = OutboundRtpLeaseValueCodec.ssrcOwner(
                        "lease:cluster:authority:a", "call:cluster:authority:a");
                SsrcPoolManager.OutboundLeaseClaim firstClaim =
                        fixture.first.ssrc.claimOutboundLease(
                                media, SUFFIX, "0", firstOwner);
                assertNotNull(firstClaim);
                fixture.first.cache.sAdd(OutboundSsrcFreeSetCacheKeyBuilder.builder(
                        tenantId, media, EXACT_PREFIX), firstClaim.ssrc());
                String secondOwner = OutboundRtpLeaseValueCodec.ssrcOwner(
                        "lease:cluster:authority:b", "call:cluster:authority:b");
                SsrcPoolManager.OutboundLeaseClaim secondClaim =
                        fixture.second.ssrc.claimOutboundLease(
                                media, SUFFIX, "0", secondOwner);
                assertNotNull(secondClaim);
                assertTrue(!firstClaim.ssrc().equals(secondClaim.ssrc()));
                assertNotNull(fixture.second.ssrc.snapshotOutboundLease(
                        media, firstClaim.ssrc(), firstOwner));
                return null;
            });
        }
    }

    private static Callable<Allocation> claimAfter(
            CountDownLatch start, Client client, long tenantId,
            VideoMediaServer server, String media, int ordinal) {
        return () -> {
            start.await();
            return withTenant(tenantId, () -> {
                String leaseId = "lease:cluster:" + ordinal;
                String callId = "call:cluster:" + ordinal;
                SsrcPoolManager.OutboundLeaseClaim ssrc = client.ssrc.claimOutboundLease(
                        media, SUFFIX, "0",
                        OutboundRtpLeaseValueCodec.ssrcOwner(leaseId, callId));
                assertNotNull(ssrc);
                SendRtpInfo session = new SendRtpInfo();
                session.setMediaIdentification(media);
                session.setSsrc(ssrc.ssrc());
                session.setCallId(callId);
                session.setResourceLeaseId(leaseId);
                SendRtpPortManager.PortLeaseClaim port =
                        client.ports.allocateLease(server, session);
                return new Allocation(ssrc.ssrc(), port.port());
            });
        };
    }

    private static long uniqueTenant() {
        return 8_923_000_000L + Math.floorMod(System.nanoTime(), 500_000L);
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

    private record Namespace(long tenantId, String media, String suffix) {
    }

    private static final class Fixture implements AutoCloseable {
        private final Client first;
        private final Client second;
        private final List<Namespace> namespaces = new ArrayList<>();

        private Fixture(Client first, Client second) {
            this.first = first;
            this.second = second;
        }

        private static Fixture cluster(List<String> nodes) {
            return new Fixture(Client.cluster(nodes), Client.cluster(nodes));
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

        private static Client cluster(List<String> nodes) {
            RedisClusterConfiguration configuration = new RedisClusterConfiguration(nodes);
            configuration.setMaxRedirects(Integer.parseInt(System.getProperty(
                    "thinglinks.redis.cluster.max-redirects", "5")));
            String username = System.getProperty("thinglinks.redis.cluster.username");
            if (username != null && !username.isBlank()) {
                configuration.setUsername(username);
            }
            String password = System.getProperty("thinglinks.redis.cluster.password");
            if (password != null && !password.isBlank()) {
                configuration.setPassword(RedisPassword.of(password));
            }
            LettuceConnectionFactory factory = new LettuceConnectionFactory(configuration);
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
