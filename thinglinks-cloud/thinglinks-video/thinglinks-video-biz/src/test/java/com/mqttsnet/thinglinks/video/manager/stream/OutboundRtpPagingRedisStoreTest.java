package com.mqttsnet.thinglinks.video.manager.stream;

import com.mqttsnet.basic.cache.redis2.RedisOps;
import com.mqttsnet.basic.cache.repository.CachePlusOps;
import com.mqttsnet.basic.cache.utils.RedisObjectSerializer;
import com.mqttsnet.thinglinks.common.cache.video.stream.SendRtpInfoCacheKeyBuilder;
import com.mqttsnet.thinglinks.video.dto.gb28181.SendRtpInfo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.serializer.StringRedisSerializer;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

@EnabledIfSystemProperty(named = "thinglinks.redis.integration", matches = "true")
@ExtendWith(MockitoExtension.class)
class OutboundRtpPagingRedisStoreTest {

    private static final int PAGE_SIZE = 2;

    @Test
    void realRedisPagesOutboundSessionsWithoutLossAndIsolatesCorruption() {
        String host = System.getProperty("thinglinks.redis.host", "127.0.0.1");
        int port = Integer.parseInt(System.getProperty("thinglinks.redis.port", "6379"));
        LettuceConnectionFactory factory = new LettuceConnectionFactory(host, port);
        factory.afterPropertiesSet();
        RedisOps redisOps = redisOps(factory);
        RedisTemplate<String, Object> objects = redisOps.getRedisTemplate();
        CachePlusOps cachePlusOps = mock(CachePlusOps.class);
        var sessions = new SendRtpInfoManager.RedisStore(cachePlusOps, redisOps);
        long tenantId = 8_800_000_000L + Math.floorMod(System.nanoTime(), 1_000_000L);
        String sessionKey = SendRtpInfoCacheKeyBuilder.builder(tenantId).getKey();
        Set<String> expectedSessionCalls = Set.of(
                "session-0", "session-1", "session-2", "session-3", "session-4");
        try {
            for (int index = 0; index < 5; index++) {
                SendRtpInfo session = session(index, "session-" + index);
                objects.opsForHash().put(sessionKey,
                        SendRtpInfoCacheKeyBuilder.tupleField(
                                session.getMediaIdentification(), session.getSsrc()), session);
            }
            objects.opsForHash().put(sessionKey,
                    SendRtpInfoCacheKeyBuilder.tupleField("wrong-media", "0999999998"),
                    session(98, "wrong-session-payload"));
            objects.opsForHash().put(sessionKey,
                    SendRtpInfoCacheKeyBuilder.tupleField("bad-media", "0999999999"),
                    List.of("not-a-session"));

            assertEquals(expectedSessionCalls, collectSessionCalls(sessions, tenantId));
            assertEquals(expectedSessionCalls, collectSessionCalls(sessions, tenantId),
                    "a completed HSCAN cycle must be safely revisitable from cursor zero");
            assertEquals(7L, objects.opsForHash().size(sessionKey));
        } finally {
            objects.delete(sessionKey);
            factory.destroy();
        }
    }

    private static Set<String> collectSessionCalls(
            SendRtpInfoManager.RedisStore store, long tenantId) {
        Set<String> calls = new LinkedHashSet<>();
        for (int attempt = 0; attempt < 64 && calls.size() < 5; attempt++) {
            List<SendRtpInfo> page = store.scanPage(tenantId, PAGE_SIZE);
            assertTrue(page.size() <= PAGE_SIZE);
            page.forEach(session -> calls.add(session.getCallId()));
        }
        return calls;
    }

    private static SendRtpInfo session(int index, String callId) {
        SendRtpInfo session = new SendRtpInfo();
        session.setMediaIdentification("media-" + index);
        session.setSsrc(String.format("0%09d", index + 1));
        session.setCallId(callId);
        return session;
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
}
