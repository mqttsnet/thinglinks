package com.mqttsnet.thinglinks.video.manager.ssrc;

import com.mqttsnet.basic.cache.redis2.RedisOps;
import com.mqttsnet.basic.cache.repository.CachePlusOps;
import com.mqttsnet.basic.cache.repository.impl.RedisOpsImpl;
import com.mqttsnet.basic.cache.utils.RedisObjectSerializer;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.common.cache.video.ssrc.SsrcFreeIndexCacheKeyBuilder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.serializer.StringRedisSerializer;

import java.util.LinkedHashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 接收 SSRC 池空闲索引在真实 Redis 下的行为。
 * <p>
 * 单独建这个类而不是加进 {@code SsrcPoolManagerTest}，是因为那边用的是 {@code mock(CachePlusOps.class)}：
 * mock 的 {@code sPop} 恒返回 null，分配会一路走到全量扫描兜底，**快路径一行都跑不到**。
 * 索引的价值全在快路径上，只有对着真 Redis 才证得了。
 */
@ExtendWith(MockitoExtension.class)
class SsrcPoolFreeIndexRedisStoreTest {

    private static final long TENANT = 90_231L;
    private static final String MEDIA = "zlm-free-index@90231";

    @Test
    @EnabledIfSystemProperty(named = "thinglinks.redis.integration", matches = "true")
    void allocateTakesFromTheFreeIndexAndReleaseGivesItBack() {
        String host = System.getProperty("thinglinks.redis.host", "127.0.0.1");
        int port = Integer.parseInt(System.getProperty("thinglinks.redis.port", "6379"));
        LettuceConnectionFactory factory = new LettuceConnectionFactory(host, port);
        factory.afterPropertiesSet();
        CachePlusOps cache = new RedisOpsImpl(redisOps(factory));
        SsrcPoolManager manager = new SsrcPoolManager(cache);

        ContextUtil.setTenantId(TENANT);
        try {
            manager.resetPool(MEDIA);
            manager.initPool(MEDIA, pool());

            // 建池就把空闲索引建好：实时 3 个、历史 2 个
            assertEquals(3L, cache.sCard(SsrcFreeIndexCacheKeyBuilder.builder(MEDIA, "0")));
            assertEquals(2L, cache.sCard(SsrcFreeIndexCacheKeyBuilder.builder(MEDIA, "1")));

            String first = manager.allocate(MEDIA, "0", "device-a:channel-a");
            assertNotNull(first);
            assertTrue(first.startsWith("0"), "按前缀分配必须只从实时那一组里取");
            // 走的是索引：实时组少了一个，历史组一个没动
            assertEquals(2L, cache.sCard(SsrcFreeIndexCacheKeyBuilder.builder(MEDIA, "0")));
            assertEquals(2L, cache.sCard(SsrcFreeIndexCacheKeyBuilder.builder(MEDIA, "1")));
            // 权威状态同步写了 usedBy；这里经 manager 的读接口断言序列化链路一致。
            assertTrue(manager.isInUse(MEDIA, first));
            assertEquals(java.util.Map.of(first, "device-a:channel-a"),
                    manager.getAllAllocations(MEDIA));

            String second = manager.allocate(MEDIA, "0", "device-b:channel-b");
            assertNotEquals(first, second, "SPOP 是原子的，两次分配不可能拿到同一个");

            manager.release(MEDIA, first);
            assertEquals(2L, cache.sCard(SsrcFreeIndexCacheKeyBuilder.builder(MEDIA, "0")),
                    "释放要把 SSRC 还回索引");
            assertFalse(manager.isInUse(MEDIA, first));
        } finally {
            manager.resetPool(MEDIA);
            ContextUtil.remove();
            factory.destroy();
        }
    }

    @Test
    @EnabledIfSystemProperty(named = "thinglinks.redis.integration", matches = "true")
    void aMissingIndexStillAllocatesAndReconcileRebuildsIt() {
        String host = System.getProperty("thinglinks.redis.host", "127.0.0.1");
        int port = Integer.parseInt(System.getProperty("thinglinks.redis.port", "6379"));
        LettuceConnectionFactory factory = new LettuceConnectionFactory(host, port);
        factory.afterPropertiesSet();
        CachePlusOps cache = new RedisOpsImpl(redisOps(factory));
        SsrcPoolManager manager = new SsrcPoolManager(cache);

        ContextUtil.setTenantId(TENANT);
        try {
            manager.resetPool(MEDIA);
            manager.initPool(MEDIA, pool());

            // 模拟存量池：只有 Hash 没有索引。这正是升级前就存在的池的样子，
            // 它必须照常能分配，否则这个改动就要求数据迁移了。
            cache.del(SsrcFreeIndexCacheKeyBuilder.builder(MEDIA, "0"));
            cache.del(SsrcFreeIndexCacheKeyBuilder.builder(MEDIA, "1"));
            assertEquals(0L, cache.sCard(SsrcFreeIndexCacheKeyBuilder.builder(MEDIA, "0")));

            String fallback = manager.allocate(MEDIA, "1", "device-c:channel-c");
            assertNotNull(fallback, "索引缺失时必须退回全量扫描，而不是报池已耗尽");
            assertTrue(fallback.startsWith("1"));

            // 对账重建：已分配的那个不该回到索引里
            int rebuilt = manager.rebuildFreeIndex(MEDIA);
            assertEquals(4, rebuilt);
            assertEquals(3L, cache.sCard(SsrcFreeIndexCacheKeyBuilder.builder(MEDIA, "0")));
            assertEquals(1L, cache.sCard(SsrcFreeIndexCacheKeyBuilder.builder(MEDIA, "1")));
            assertEquals(java.util.Map.of(fallback, "device-c:channel-c"),
                    manager.getAllAllocations(MEDIA));
        } finally {
            manager.resetPool(MEDIA);
            ContextUtil.remove();
            factory.destroy();
        }
    }

    @Test
    @EnabledIfSystemProperty(named = "thinglinks.redis.integration", matches = "true")
    void anExhaustedPrefixReportsExhaustionInsteadOfBorrowingFromTheOtherPrefix() {
        String host = System.getProperty("thinglinks.redis.host", "127.0.0.1");
        int port = Integer.parseInt(System.getProperty("thinglinks.redis.port", "6379"));
        LettuceConnectionFactory factory = new LettuceConnectionFactory(host, port);
        factory.afterPropertiesSet();
        CachePlusOps cache = new RedisOpsImpl(redisOps(factory));
        SsrcPoolManager manager = new SsrcPoolManager(cache);

        ContextUtil.setTenantId(TENANT);
        try {
            manager.resetPool(MEDIA);
            manager.initPool(MEDIA, pool());

            assertNotNull(manager.allocate(MEDIA, "1", "d:1"));
            assertNotNull(manager.allocate(MEDIA, "1", "d:2"));
            // 历史组已空，实时组还有 3 个：不能串过去拿
            assertNull(manager.allocate(MEDIA, "1", "d:3"));
            assertEquals(3, manager.getAvailableCount(MEDIA));
            assertEquals(5, manager.getPoolSize(MEDIA));
        } finally {
            manager.resetPool(MEDIA);
            ContextUtil.remove();
            factory.destroy();
        }
    }

    private static Set<String> pool() {
        Set<String> ssrcSet = new LinkedHashSet<>();
        ssrcSet.add("0902310001");
        ssrcSet.add("0902310002");
        ssrcSet.add("0902310003");
        ssrcSet.add("1902310001");
        ssrcSet.add("1902310002");
        return ssrcSet;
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
