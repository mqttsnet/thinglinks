package com.mqttsnet.thinglinks.video.manager.device;

import com.mqttsnet.basic.cache.redis2.RedisOps;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.cache.utils.RedisObjectSerializer;
import com.mqttsnet.basic.model.cache.CacheKeyBuilder;
import com.mqttsnet.thinglinks.common.cache.video.device.CatalogSyncCacheKeyBuilder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.ReturnType;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.serializer.RedisSerializer;
import org.springframework.data.redis.serializer.StringRedisSerializer;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CatalogSyncManagerTest {

    private static final long TENANT_ID = 42L;
    private static final String DEVICE = "device-2";
    private static final String SN = "catalog-sn-1";

    @AfterEach
    void clearTenantContext() {
        ContextUtil.remove();
    }

    @Test
    void metadataHashAndFinishKeyShapesMatchTheirRedisSerializersExactly() {
        String previousPrefix = CacheKeyBuilder.Key.getPrefix();
        CacheKeyBuilder.Key.setPrefix("lc");
        try {
            withTenant(() -> {
                assertEquals("lc:42:video:def_catalog_sync_metadata:id:obj:device-2", metadataKey());
                assertEquals("lc:42:video:def_catalog_sync_channels:id:obj:device-2:catalog-sn-1", channelsKey());
                assertEquals("lc:42:video:def_catalog_sync_finish:id:string:device-2:catalog-sn-1", finishKey());
                assertNull(CatalogSyncCacheKeyBuilder.buildSequence(TENANT_ID).getExpire());
                return true;
            });
        } finally {
            CacheKeyBuilder.Key.setPrefix(previousPrefix);
        }
    }

    @Test
    void beginGenerationStoresOnlyMetadataAndTreatsAbsentHashAsEmpty() {
        InMemoryCatalogStore store = new InMemoryCatalogStore();
        CatalogSyncManager manager = new CatalogSyncManager(store);

        withTenant(() -> {
            manager.beginGeneration(DEVICE, SN, null, "2026-08-29T10:00:00+08:00");
            return true;
        });

        CatalogSyncManager.Metadata metadata = withTenant(() -> manager.getMetadata(DEVICE));
        assertEquals(SN, metadata.getCurrentSn());
        assertNull(metadata.getSumNum());
        assertEquals("2026-08-29T10:00:00+08:00", metadata.getStartedAt());
        assertTrue(withTenant(() -> manager.isCurrentGeneration(DEVICE, SN)));
        assertFalse(withTenant(() -> manager.isCurrentGeneration(DEVICE, "old-sn")));
        assertEquals(0L, withTenant(() -> store.hashLength(channelsKey())));
        assertEquals(Duration.ofMinutes(5), withTenant(() -> store.ttl(metadataKey())));
    }

    @Test
    void duplicateChannelDoesNotIncreaseRawHashLengthAndHashContainsNoMetadataFields() {
        InMemoryCatalogStore store = new InMemoryCatalogStore();
        CatalogSyncManager manager = new CatalogSyncManager(store);
        withTenant(() -> {
            manager.beginGeneration(DEVICE, SN, 2, "started");
            return true;
        });

        assertEquals(1L, withTenant(() -> manager.recordChannelAndCount(DEVICE, SN, "channel-a", "value-1")));
        store.advance(Duration.ofMinutes(4));
        assertEquals(1L, withTenant(() -> manager.recordChannelAndCount(DEVICE, SN, "channel-a", "value-2")));
        assertEquals(Duration.ofMinutes(5), withTenant(() -> store.ttl(channelsKey())));
        assertEquals(2L, withTenant(() -> manager.recordChannelAndCount(DEVICE, SN, "channel-b", "value-3")));

        assertEquals(Set.of("channel-a", "channel-b"),
                withTenant(() -> manager.listChannelFields(DEVICE, SN)));
        assertEquals(Duration.ofMinutes(5), withTenant(() -> store.ttl(channelsKey())));
    }

    @Test
    void failedAtomicChannelWriteLeavesNeitherHashNorTtlAndSuccessReturnsCount() {
        InMemoryCatalogStore store = new InMemoryCatalogStore();
        CatalogSyncManager manager = new CatalogSyncManager(store);
        store.failNextAtomicHashWrite();

        assertThrows(IllegalStateException.class,
                () -> withTenant(() -> manager.recordChannelAndCount(DEVICE, SN, "channel-a", "value")));
        assertEquals(0L, withTenant(() -> store.hashLength(channelsKey())));
        assertNull(withTenant(() -> store.ttl(channelsKey())));

        assertEquals(1L,
                withTenant(() -> manager.recordChannelAndCount(DEVICE, SN, "channel-a", "value")));
        assertEquals(Duration.ofMinutes(5), withTenant(() -> store.ttl(channelsKey())));
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void realRedisDelegationUsesOneKeyLuaProductionSerializersPexpireAndIntegerResult() {
        RedisOps redisOps = mock(RedisOps.class);
        RedisTemplate<String, Object> template = mock(RedisTemplate.class);
        StringRedisTemplate strings = mock(StringRedisTemplate.class);
        RedisConnection connection = mock(RedisConnection.class);
        RedisSerializer<String> keySerializer = mock(RedisSerializer.class);
        RedisSerializer<String> hashKeySerializer = mock(RedisSerializer.class);
        RedisSerializer<Object> hashValueSerializer = mock(RedisSerializer.class);
        byte[] keyBytes = "serialized-key".getBytes(StandardCharsets.UTF_8);
        byte[] fieldBytes = "serialized-field".getBytes(StandardCharsets.UTF_8);
        byte[] valueBytes = "serialized-value".getBytes(StandardCharsets.UTF_8);

        when(redisOps.getRedisTemplate()).thenReturn(template);
        when(redisOps.getStringRedisTemplate()).thenReturn(strings);
        when(template.getKeySerializer()).thenReturn((RedisSerializer) keySerializer);
        when(template.getHashKeySerializer()).thenReturn((RedisSerializer) hashKeySerializer);
        doReturn(hashValueSerializer).when(template).getHashValueSerializer();
        withTenant(() -> {
            when(keySerializer.serialize(channelsKey())).thenReturn(keyBytes);
            return true;
        });
        when(hashKeySerializer.serialize("channel-a")).thenReturn(fieldBytes);
        when(hashValueSerializer.serialize("value")).thenReturn(valueBytes);
        when(connection.eval(any(byte[].class), any(ReturnType.class), anyInt(), any(byte[][].class)))
                .thenAnswer(invocation -> {
                    assertEquals(ReturnType.INTEGER, invocation.getArgument(1));
                    assertEquals(1, invocation.<Integer>getArgument(2));
                    Object[] arguments = invocation.getArguments();
                    assertEquals(7, arguments.length);
                    assertTrue(new String((byte[]) arguments[0], StandardCharsets.UTF_8).contains("pexpire"));
                    assertEquals("serialized-key", new String((byte[]) arguments[3], StandardCharsets.UTF_8));
                    assertEquals("serialized-field", new String((byte[]) arguments[4], StandardCharsets.UTF_8));
                    assertEquals("serialized-value", new String((byte[]) arguments[5], StandardCharsets.UTF_8));
                    assertEquals("300000", new String((byte[]) arguments[6], StandardCharsets.UTF_8));
                    return 7L;
                });
        when(template.execute(any(RedisCallback.class))).thenAnswer(invocation ->
                ((RedisCallback<Long>) invocation.getArgument(0)).doInRedis(connection));

        CatalogSyncManager manager = new CatalogSyncManager(redisOps);
        assertEquals(7L,
                withTenant(() -> manager.recordChannelAndCount(DEVICE, SN, "channel-a", "value")));

        verify(keySerializer).serialize(withTenant(CatalogSyncManagerTest::channelsKey));
        verify(hashKeySerializer).serialize("channel-a");
        verify(hashValueSerializer).serialize("value");
        verify(connection).eval(any(byte[].class), eq(ReturnType.INTEGER), eq(1), any(byte[][].class));
    }

    @Test
    void concurrentFinishElectionHasOneWinnerAndMarkerSurvivesChannelClear() throws Exception {
        InMemoryCatalogStore store = new InMemoryCatalogStore();
        CatalogSyncManager manager = new CatalogSyncManager(store);
        withTenant(() -> {
            manager.beginGeneration(DEVICE, SN, 1, "started");
            manager.recordChannelAndCount(DEVICE, SN, "channel-a", "value");
            return true;
        });

        List<Boolean> results = runConcurrently(IntStream.range(0, 32)
                .mapToObj(index -> (CheckedBooleanSupplier) () -> withTenant(
                        () -> manager.tryElectFinisher(DEVICE, SN)))
                .toList());

        assertEquals(1L, results.stream().filter(Boolean::booleanValue).count());
        assertEquals(Duration.ofMinutes(5), withTenant(() -> store.ttl(finishKey())));

        withTenant(() -> {
            manager.clearChannels(DEVICE, SN);
            return true;
        });
        assertEquals(0L, withTenant(() -> store.hashLength(channelsKey())));
        assertTrue(withTenant(() -> store.exists(finishKey())));
        assertTrue(withTenant(() -> store.exists(metadataKey())));
        assertFalse(withTenant(() -> manager.tryElectFinisher(DEVICE, SN)));
    }

    @Test
    @EnabledIfSystemProperty(named = "thinglinks.redis.integration", matches = "true")
    void realRedisKeepsHashChannelOnlyAndElectsOneFinisher() throws Exception {
        String host = System.getProperty("thinglinks.redis.host", "127.0.0.1");
        int port = Integer.parseInt(System.getProperty("thinglinks.redis.port", "6379"));
        LettuceConnectionFactory factory = new LettuceConnectionFactory(host, port);
        factory.afterPropertiesSet();
        StringRedisTemplate strings = new StringRedisTemplate(factory);
        strings.afterPropertiesSet();
        RedisTemplate<String, Object> objects = objectTemplate(factory);
        RedisOps redisOps = new RedisOps(objects, strings, false);
        CatalogSyncManager manager = new CatalogSyncManager(redisOps);

        try {
            withTenant(() -> {
                manager.beginGeneration(DEVICE, SN, 2, "real-started");
                return true;
            });
            assertFalse(objects.hasKey(withTenant(CatalogSyncManagerTest::channelsKey)));
            assertEquals(1L, withTenant(() -> manager.recordChannelAndCount(DEVICE, SN, "channel-a", "v1")));
            assertEquals(1L, withTenant(() -> manager.recordChannelAndCount(DEVICE, SN, "channel-a", "v2")));
            assertEquals(2L, withTenant(() -> manager.recordChannelAndCount(DEVICE, SN, "channel-b", "v3")));
            assertEquals(Set.of("channel-a", "channel-b"),
                    withTenant(() -> manager.listChannelFields(DEVICE, SN)));

            List<Boolean> results = runConcurrently(IntStream.range(0, 32)
                    .mapToObj(index -> (CheckedBooleanSupplier) () -> withTenant(
                            () -> manager.tryElectFinisher(DEVICE, SN)))
                    .toList());
            assertEquals(1L, results.stream().filter(Boolean::booleanValue).count());
            long markerTtl = strings.getExpire(withTenant(CatalogSyncManagerTest::finishKey));
            assertTrue(markerTtl > 0 && markerTtl <= 300);

            withTenant(() -> {
                manager.clearChannels(DEVICE, SN);
                return true;
            });
            assertTrue(strings.hasKey(withTenant(CatalogSyncManagerTest::finishKey)));
        } finally {
            objects.delete(withTenant(CatalogSyncManagerTest::metadataKey));
            objects.delete(withTenant(CatalogSyncManagerTest::channelsKey));
            strings.delete(withTenant(CatalogSyncManagerTest::finishKey));
            factory.destroy();
        }
    }

    private static RedisTemplate<String, Object> objectTemplate(LettuceConnectionFactory factory) {
        RedisTemplate<String, Object> template = new RedisTemplate<>();
        RedisObjectSerializer objects = new RedisObjectSerializer();
        template.setConnectionFactory(factory);
        template.setKeySerializer(new StringRedisSerializer());
        template.setHashKeySerializer(new StringRedisSerializer());
        template.setValueSerializer(objects);
        template.setHashValueSerializer(objects);
        template.afterPropertiesSet();
        return template;
    }

    private static String metadataKey() {
        return CatalogSyncCacheKeyBuilder.buildMetadata(DEVICE).getKey();
    }

    private static String channelsKey() {
        return CatalogSyncCacheKeyBuilder.buildChannels(DEVICE, SN).getKey();
    }

    private static String finishKey() {
        return CatalogSyncCacheKeyBuilder.buildFinishMarker(DEVICE, SN).getKey();
    }

    private static <T> T withTenant(CheckedSupplier<T> supplier) {
        ContextUtil.setTenantId(TENANT_ID);
        try {
            return supplier.get();
        } finally {
            ContextUtil.remove();
        }
    }

    private static List<Boolean> runConcurrently(List<CheckedBooleanSupplier> calls) throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(calls.size());
        CountDownLatch ready = new CountDownLatch(calls.size());
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Boolean>> futures = new ArrayList<>();
            for (CheckedBooleanSupplier call : calls) {
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    start.await();
                    return call.getAsBoolean();
                }));
            }
            ready.await();
            start.countDown();
            List<Boolean> results = new ArrayList<>();
            for (Future<Boolean> future : futures) {
                results.add(future.get());
            }
            return results;
        } finally {
            executor.shutdownNow();
        }
    }

    @FunctionalInterface
    private interface CheckedSupplier<T> {
        T get();
    }

    @FunctionalInterface
    private interface CheckedBooleanSupplier {
        boolean getAsBoolean() throws Exception;
    }

    private static final class InMemoryCatalogStore implements CatalogSyncManager.Store {
        private final AtomicLong nowMillis = new AtomicLong();
        private final Map<String, Entry> scalars = new ConcurrentHashMap<>();
        private final Map<String, Map<Object, Object>> hashes = new ConcurrentHashMap<>();
        private final Map<String, Long> hashExpiries = new ConcurrentHashMap<>();
        private volatile boolean failNextAtomicHashWrite;

        @Override
        public synchronized long incrementPersistent(String key) {
            throw new UnsupportedOperationException("not used by compatibility tests");
        }

        @Override
        public synchronized void putMetadata(
                String key, CatalogSyncManager.Metadata metadata, Duration ttl) {
            scalars.put(key, new Entry(metadata, nowMillis.get() + ttl.toMillis()));
        }

        @Override
        public synchronized CatalogSyncManager.Metadata getMetadata(String key) {
            pruneScalar(key);
            Entry entry = scalars.get(key);
            return entry == null ? null : (CatalogSyncManager.Metadata) entry.value;
        }

        @Override
        public CatalogSyncManager.SumNumFreeze freezeSumNum(String key, String expectedSn, int sumNum) {
            throw new UnsupportedOperationException("not used by compatibility tests");
        }

        @Override
        public synchronized boolean tryAcquireGuard(String key, String token, Duration ttl) {
            return putIfAbsent(key, token, ttl);
        }

        @Override
        public synchronized boolean compareAndRenew(String key, String token, Duration ttl) {
            pruneScalar(key);
            Entry entry = scalars.get(key);
            if (entry == null || !token.equals(entry.value)) {
                return false;
            }
            scalars.put(key, new Entry(token, nowMillis.get() + ttl.toMillis()));
            return true;
        }

        @Override
        public synchronized boolean compareAndRelease(String key, String token) {
            pruneScalar(key);
            Entry entry = scalars.get(key);
            if (entry == null || !token.equals(entry.value)) {
                return false;
            }
            scalars.remove(key);
            return true;
        }

        @Override
        public synchronized long hashPutBatchAndRefreshAndCount(
                String key, Map<String, ?> values, Duration ttl) {
            pruneHash(key);
            if (failNextAtomicHashWrite) {
                failNextAtomicHashWrite = false;
                throw new IllegalStateException("deterministic atomic hash write failure");
            }
            hashes.computeIfAbsent(key, ignored -> new LinkedHashMap<>()).putAll(values);
            hashExpiries.put(key, nowMillis.get() + ttl.toMillis());
            return hashes.get(key).size();
        }

        public synchronized long hashLength(String key) {
            pruneHash(key);
            return hashes.getOrDefault(key, Map.of()).size();
        }

        @Override
        public synchronized Set<String> hashFields(String key) {
            pruneHash(key);
            Set<String> fields = new LinkedHashSet<>();
            hashes.getOrDefault(key, Map.of()).keySet().forEach(field -> fields.add(String.valueOf(field)));
            return fields;
        }

        @Override
        public synchronized boolean putIfAbsent(String key, String value, Duration ttl) {
            pruneScalar(key);
            if (scalars.containsKey(key)) {
                return false;
            }
            scalars.put(key, new Entry(value, nowMillis.get() + ttl.toMillis()));
            return true;
        }

        @Override
        public synchronized String getString(String key) {
            pruneScalar(key);
            Entry entry = scalars.get(key);
            return entry == null ? null : String.valueOf(entry.value);
        }

        @Override
        public synchronized void putString(String key, String value, Duration ttl) {
            scalars.put(key, new Entry(value, nowMillis.get() + ttl.toMillis()));
        }

        @Override
        public synchronized void delete(String key) {
            scalars.remove(key);
            hashes.remove(key);
            hashExpiries.remove(key);
        }

        synchronized Duration ttl(String key) {
            pruneScalar(key);
            pruneHash(key);
            Entry scalar = scalars.get(key);
            Long hashExpiry = hashExpiries.get(key);
            long expiry = scalar != null ? scalar.expiresAtMillis : hashExpiry == null ? -1 : hashExpiry;
            return expiry < 0 ? null : Duration.ofMillis(expiry - nowMillis.get());
        }

        synchronized boolean exists(String key) {
            pruneScalar(key);
            pruneHash(key);
            return scalars.containsKey(key) || hashes.containsKey(key);
        }

        void advance(Duration duration) {
            nowMillis.addAndGet(duration.toMillis());
        }

        void failNextAtomicHashWrite() {
            failNextAtomicHashWrite = true;
        }

        private void pruneScalar(String key) {
            Entry entry = scalars.get(key);
            if (entry != null && entry.expiresAtMillis <= nowMillis.get()) {
                scalars.remove(key);
            }
        }

        private void pruneHash(String key) {
            Long expiry = hashExpiries.get(key);
            if (expiry != null && expiry <= nowMillis.get()) {
                hashes.remove(key);
                hashExpiries.remove(key);
            }
        }

        private record Entry(Object value, long expiresAtMillis) {
        }
    }
}
