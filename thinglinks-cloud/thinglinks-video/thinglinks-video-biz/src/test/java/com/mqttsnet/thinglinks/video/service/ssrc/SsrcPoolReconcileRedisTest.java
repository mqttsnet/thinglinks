package com.mqttsnet.thinglinks.video.service.ssrc;

import com.mqttsnet.basic.cache.redis2.CacheResult;
import com.mqttsnet.basic.cache.redis2.RedisOps;
import com.mqttsnet.basic.cache.repository.CachePlusOps;
import com.mqttsnet.basic.cache.repository.impl.RedisOpsImpl;
import com.mqttsnet.basic.cache.utils.RedisObjectSerializer;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.model.cache.CacheHashKey;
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
import com.mqttsnet.thinglinks.video.manager.stream.OutboundRtpLeaseValueCodec;
import com.mqttsnet.thinglinks.video.manager.stream.SendRtpPortManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.serializer.StringRedisSerializer;

import java.util.List;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/** Real-Redis crash-gap gates for persisted {@code RECONCILING_<origin>} markers. */
@EnabledIfSystemProperty(named = "thinglinks.redis.integration", matches = "true")
class SsrcPoolReconcileRedisTest {

    private static final String SUFFIX = "5842";
    private static final long ORPHAN_AGE_MILLIS = 165_001L;

    @Test
    void aSecondClientResumesPersistedSsrcAndPortReconcileMarkers() {
        String host = System.getProperty("thinglinks.redis.host", "127.0.0.1");
        int port = Integer.parseInt(System.getProperty("thinglinks.redis.port", "6379"));
        try (Client first = Client.standalone(host, port);
             Client second = Client.standalone(host, port)) {
            long tenantId = uniqueTenant();
            String media = "redis:reconcile:" + Long.toUnsignedString(System.nanoTime());
            VideoMediaServer server = new VideoMediaServer()
                    .setMediaIdentification(media)
                    .setSendRtpPortRange("34200,34200");
            try {
                withTenant(tenantId, () -> {
                    String callId = "call:reconcile";
                    String resourceLeaseId = "lease:reconcile";
                    String ssrcOwner = OutboundRtpLeaseValueCodec.ssrcOwner(
                            resourceLeaseId, callId);
                    SsrcPoolManager.OutboundLeaseClaim ssrcClaim =
                            first.ssrc.claimOutboundLease(
                                    media, SUFFIX, "0", ssrcOwner);
                    assertNotNull(ssrcClaim);
                    SendRtpInfo session = session(
                            media, ssrcClaim.ssrc(), callId, resourceLeaseId);
                    SendRtpPortManager.PortLeaseClaim portClaim =
                            first.ports.allocateLease(server, session);

                    // Age only this test's exact fields. The normal managers then create the
                    // marker under the production per-resource lock.
                    long staleClaimedAt = System.currentTimeMillis() - ORPHAN_AGE_MILLIS - 5_000L;
                    first.cache.hSet(OutboundSsrcLeasePoolCacheKeyBuilder.builder(
                                    tenantId, media, SUFFIX, ssrcClaim.ssrc()),
                            OutboundRtpLeaseValueCodec.encode(
                                    OutboundRtpLeaseValueCodec.State.CLAIMED,
                                    staleClaimedAt, ssrcClaim.owner()));
                    first.cache.hSet(SendRtpPortPoolCacheKeyBuilder.builder(
                                    tenantId, media, portClaim.port()),
                            OutboundRtpLeaseValueCodec.encode(
                                    OutboundRtpLeaseValueCodec.State.CLAIMED,
                                    staleClaimedAt, portClaim.owner()));

                    SsrcPoolManager.OutboundLeaseCandidate ssrcCandidate = onlySsrcCandidate(
                            first.ssrc.scanOutboundLeaseCandidates(media), ssrcClaim.ssrc());
                    SsrcPoolManager.OutboundReconcileBeginResult markedSsrc =
                            first.ssrc.beginOutboundReconcile(ssrcCandidate);
                    assertEquals(SsrcPoolManager.ReconcileBeginStatus.MARKED,
                            markedSsrc.status());

                    SendRtpPortManager.PortLeaseCandidate portCandidate = onlyPortCandidate(
                            first.ports.scanLeaseCandidates(media), portClaim.port());
                    SendRtpPortManager.PortReconcileBeginResult markedPort =
                            first.ports.beginReconcile(portCandidate);
                    assertEquals(SendRtpPortManager.ReconcileBeginStatus.MARKED,
                            markedPort.status());

                    // Simulate the first worker dying after MARKED. The second independent
                    // Lettuce client sees the durable marker and resumes it without its token.
                    SsrcPoolManager.OutboundLeaseCandidate persistedSsrc = onlySsrcCandidate(
                            second.ssrc.scanOutboundLeaseCandidates(media), ssrcClaim.ssrc());
                    assertEquals(OutboundRtpLeaseValueCodec.State.RECONCILING,
                            persistedSsrc.state());
                    assertEquals(OutboundRtpLeaseValueCodec.State.CLAIMED,
                            persistedSsrc.reconcileOrigin());
                    SsrcPoolManager.OutboundReconcileBeginResult resumedSsrc =
                            second.ssrc.beginOutboundReconcile(persistedSsrc);
                    assertEquals(SsrcPoolManager.ReconcileBeginStatus.RESUMED,
                            resumedSsrc.status());
                    assertEquals(SsrcPoolManager.ReconcileFinishStatus.RELEASED,
                            second.ssrc.finishOutboundReconcile(
                                    resumedSsrc.token(), true).status());

                    SendRtpPortManager.PortLeaseCandidate persistedPort = onlyPortCandidate(
                            second.ports.scanLeaseCandidates(media), portClaim.port());
                    assertEquals(OutboundRtpLeaseValueCodec.State.RECONCILING,
                            persistedPort.state());
                    assertEquals(OutboundRtpLeaseValueCodec.State.CLAIMED,
                            persistedPort.reconcileOrigin());
                    SendRtpPortManager.PortReconcileBeginResult resumedPort =
                            second.ports.beginReconcile(persistedPort);
                    assertEquals(SendRtpPortManager.ReconcileBeginStatus.RESUMED,
                            resumedPort.status());
                    assertEquals(SendRtpPortManager.ReconcileFinishStatus.RELEASED,
                            second.ports.finishReconcile(
                                    resumedPort.token(), true).status());

                    assertEquals(OutboundRtpLeaseValueCodec.State.FREE,
                            state(first.cache, OutboundSsrcLeasePoolCacheKeyBuilder.builder(
                                    tenantId, media, SUFFIX, ssrcClaim.ssrc())));
                    assertEquals(OutboundRtpLeaseValueCodec.State.FREE,
                            state(first.cache, SendRtpPortPoolCacheKeyBuilder.builder(
                                    tenantId, media, portClaim.port())));
                    return null;
                });
            } finally {
                cleanup(first.cache, tenantId, media);
                ContextUtil.remove();
            }
        }
    }

    private static SsrcPoolManager.OutboundLeaseCandidate onlySsrcCandidate(
            SsrcPoolManager.OutboundLeaseScan scan, String ssrc) {
        List<SsrcPoolManager.OutboundLeaseCandidate> matches = scan.candidates().stream()
                .filter(candidate -> candidate.claim().ssrc().equals(ssrc))
                .toList();
        assertEquals(1, matches.size());
        return matches.getFirst();
    }

    private static SendRtpPortManager.PortLeaseCandidate onlyPortCandidate(
            SendRtpPortManager.PortLeaseScan scan, int port) {
        List<SendRtpPortManager.PortLeaseCandidate> matches = scan.candidates().stream()
                .filter(candidate -> candidate.claim().port() == port)
                .toList();
        assertEquals(1, matches.size());
        return matches.getFirst();
    }

    private static OutboundRtpLeaseValueCodec.State state(
            CachePlusOps cache, CacheHashKey field) {
        CacheResult<Object> result = cache.hGet(field);
        assertNotNull(result);
        assertNotNull(result.getRawValue());
        return OutboundRtpLeaseValueCodec.decode(
                String.valueOf(result.getRawValue()), System.currentTimeMillis()).state();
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

    private static long uniqueTenant() {
        return 8_922_000_000L + Math.floorMod(System.nanoTime(), 500_000L);
    }

    private static <T> T withTenant(long tenantId, Supplier<T> action) {
        ContextUtil.setTenantId(tenantId);
        try {
            return action.get();
        } finally {
            ContextUtil.remove();
        }
    }

    private static void cleanup(CachePlusOps cache, long tenantId, String media) {
        delete(cache, OutboundSsrcLeasePoolCacheKeyBuilder.builder(
                tenantId, media, SUFFIX));
        delete(cache, OutboundSsrcFreeSetCacheKeyBuilder.builder(
                tenantId, media, "0" + SUFFIX));
        delete(cache, OutboundSsrcFreeSetCacheKeyBuilder.builder(
                tenantId, media, "1" + SUFFIX));
        delete(cache, OutboundSsrcSuffixRegistryCacheKeyBuilder.builder(tenantId, media));
        delete(cache, SendRtpPortPoolCacheKeyBuilder.builder(tenantId, media));
        delete(cache, SendRtpPortFreeIndexCacheKeyBuilder.builder(tenantId, media));
    }

    private static void delete(CachePlusOps cache, CacheKey key) {
        cache.del(key);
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
