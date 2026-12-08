package com.mqttsnet.thinglinks.video.manager.sip;

import com.mqttsnet.basic.cache.redis2.CacheResult;
import com.mqttsnet.basic.cache.redis2.RedisOps;
import com.mqttsnet.basic.cache.repository.CachePlusOps;
import com.mqttsnet.basic.cache.repository.impl.RedisOpsImpl;
import com.mqttsnet.basic.cache.utils.RedisObjectSerializer;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.thinglinks.common.cache.video.sip.SipSubscribeCacheKeyBuilder;
import com.mqttsnet.thinglinks.video.dto.gb28181.cache.SipSubscribeCache;
import com.mqttsnet.thinglinks.video.dto.gb28181.cache.SipSubscribeOwnerContext;
import com.mqttsnet.thinglinks.video.manager.sip.SipSubscribeManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.serializer.StringRedisSerializer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/** Standalone Redis gate for explicit SIP transaction owner partitioning. */
@EnabledIfSystemProperty(named = "thinglinks.redis.integration", matches = "true")
class SipSubscribeRedisIntegrationTest {

    @Test
    void twoClientsObserveOnePendingToResultKeyPerTenantWithOrganizationInValue() {
        String host = System.getProperty("thinglinks.redis.host", "127.0.0.1");
        int port = Integer.parseInt(System.getProperty("thinglinks.redis.port", "6379"));
        LettuceConnectionFactory firstFactory = new LettuceConnectionFactory(host, port);
        LettuceConnectionFactory secondFactory = new LettuceConnectionFactory(host, port);
        firstFactory.afterPropertiesSet();
        secondFactory.afterPropertiesSet();
        CachePlusOps firstOps = cache(firstFactory);
        CachePlusOps secondOps = cache(secondFactory);
        StringRedisTemplate inspector = new StringRedisTemplate(firstFactory);
        inspector.afterPropertiesSet();
        SipSubscribeManager first = new SipSubscribeManager(firstOps);
        SipSubscribeManager second = new SipSubscribeManager(secondOps);
        String suffix = String.valueOf(Math.floorMod(System.nanoTime(), 100_000_000L));
        String firstTransaction = "subscribe-a-call" + suffix;
        String secondTransaction = "subscribe-b-call" + suffix;
        SipSubscribeOwnerContext firstOwner = new SipSubscribeOwnerContext(171L, 17101L);
        SipSubscribeOwnerContext secondOwner = new SipSubscribeOwnerContext(172L, 17201L);
        CacheKey firstKey = SipSubscribeCacheKeyBuilder.build(firstOwner.tenantId(), firstTransaction);
        CacheKey secondKey = SipSubscribeCacheKeyBuilder.build(secondOwner.tenantId(), secondTransaction);
        try {
            first.writePending(firstOwner, firstTransaction);
            second.writePending(secondOwner, secondTransaction);
            assertCache(secondOps, firstKey, 171L, 17101L, "PENDING");
            assertCache(firstOps, secondKey, 172L, 17201L, "PENDING");

            first.writeResult(firstOwner, firstTransaction, "response", 200, "OK", "call-a");
            second.writeResult(secondOwner, secondTransaction, "timeout", -1024,
                    "消息超时未回复", null);
            assertCache(secondOps, firstKey, 171L, 17101L, "response");
            assertCache(firstOps, secondKey, 172L, 17201L, "timeout");

            assertNotNull(inspector.opsForValue().get(firstKey.getKey()));
            assertNotNull(inspector.opsForValue().get(secondKey.getKey()));
            assertFalse(firstKey.getKey().equals(secondKey.getKey()));
        } finally {
            inspector.delete(firstKey.getKey());
            inspector.delete(secondKey.getKey());
            firstFactory.destroy();
            secondFactory.destroy();
        }
    }

    private void assertCache(CachePlusOps reader, CacheKey key, long tenantId,
                             long organizationId, String type) {
        CacheResult<SipSubscribeCache> result = reader.get(key);
        SipSubscribeCache cache = result.getValue();
        assertNotNull(cache);
        assertEquals(tenantId, cache.getTenantId());
        assertEquals(organizationId, cache.getCreatedOrgId());
        assertEquals(type, cache.getType());
    }

    private CachePlusOps cache(LettuceConnectionFactory factory) {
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
        return new RedisOpsImpl(new RedisOps(objects, strings, false));
    }
}
