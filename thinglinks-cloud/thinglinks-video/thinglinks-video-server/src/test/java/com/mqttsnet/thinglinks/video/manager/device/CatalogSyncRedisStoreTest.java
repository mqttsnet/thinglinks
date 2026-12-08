package com.mqttsnet.thinglinks.video.manager.device;

import com.mqttsnet.basic.cache.redis2.RedisOps;
import com.mqttsnet.basic.cache.utils.RedisObjectSerializer;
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
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.serializer.RedisSerializer;
import org.springframework.data.redis.serializer.StringRedisSerializer;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CatalogSyncRedisStoreTest {

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void metadataUsesStableStringWireAndOneKeyCasPreservesOriginalPttl() {
        RedisFixture fixture = new RedisFixture();
        CatalogSyncManager.RedisStore store = fixture.store();
        String key = "catalog:metadata";
        Duration ttl = Duration.ofMinutes(5);
        CatalogSyncManager.Metadata metadata = new CatalogSyncManager.Metadata(
                "17", null, "2026-08-29T10:00:00+08:00|safe");

        store.putMetadata(key, metadata, ttl);
        var wire = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(fixture.values).set(org.mockito.ArgumentMatchers.eq(key), wire.capture(),
                org.mockito.ArgumentMatchers.eq(ttl));
        assertTrue(wire.getValue().matches("v1\\|[A-Za-z0-9_-]+\\|\\|[A-Za-z0-9_-]+"));

        when(fixture.values.get(key)).thenReturn(wire.getValue());
        assertEquals(metadata, store.getMetadata(key));
        when(fixture.values.get("legacy-key")).thenReturn("legacy-object-bytes");
        assertNull(store.getMetadata("legacy-key"));

        when(fixture.connection.eval(any(byte[].class), any(ReturnType.class), anyInt(), any(byte[][].class)))
                .thenAnswer(invocation -> {
                    assertEquals(ReturnType.INTEGER, invocation.getArgument(1));
                    assertEquals(1, invocation.<Integer>getArgument(2));
                    Object[] arguments = invocation.getArguments();
                    String script = utf8(arguments[0]);
                    assertTrue(script.contains("pttl"));
                    assertTrue(script.contains("ttl <= 0"));
                    assertTrue(script.contains("redis.call('set', KEYS[1], ARGV[3])"));
                    assertTrue(script.contains("redis.call('pexpire', KEYS[1], ttl)"));
                    assertEquals(key, utf8(arguments[3]));
                    assertEquals("MTc", utf8(arguments[4]));
                    assertEquals("3", utf8(arguments[5]));
                    assertTrue(utf8(arguments[6]).startsWith("v1|MTc|3|"));
                    return 1L;
                });
        fixture.delegateStringCallbacks();

        assertEquals(CatalogSyncManager.SumNumFreeze.FIRST, store.freezeSumNum(key, "17", 3));
        verify(fixture.connection).eval(any(byte[].class),
                org.mockito.ArgumentMatchers.eq(ReturnType.INTEGER),
                org.mockito.ArgumentMatchers.eq(1), any(byte[][].class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void persistentSequenceRepairsLegacyTtlBeforeIncrement() {
        RedisFixture fixture = new RedisFixture();
        CatalogSyncManager.RedisStore store = fixture.store();
        String sequenceKey = "catalog:sequence";
        String guardKey = "catalog:guard";
        Duration ttl = Duration.ofSeconds(30);
        when(fixture.values.increment(sequenceKey)).thenReturn(41L);
        when(fixture.values.setIfAbsent(guardKey, "token-a", ttl)).thenReturn(true);
        List<String> scripts = new ArrayList<>();
        when(fixture.connection.eval(any(byte[].class), any(ReturnType.class), anyInt(), any(byte[][].class)))
                .thenAnswer(invocation -> {
                    assertEquals(ReturnType.BOOLEAN, invocation.getArgument(1));
                    assertEquals(1, invocation.<Integer>getArgument(2));
                    Object[] arguments = invocation.getArguments();
                    String script = utf8(arguments[0]);
                    scripts.add(script);
                    assertEquals(guardKey, utf8(arguments[3]));
                    assertEquals("token-a", utf8(arguments[4]));
                    assertTrue(script.contains("redis.call('get', KEYS[1]) == ARGV[1]"));
                    if (script.contains("pexpire")) {
                        assertEquals("30000", utf8(arguments[5]));
                    }
                    return true;
                });
        fixture.delegateStringCallbacks();

        assertEquals(41L, store.incrementPersistent(sequenceKey));
        assertTrue(store.tryAcquireGuard(guardKey, "token-a", ttl));
        assertTrue(store.compareAndRenew(guardKey, "token-a", ttl));
        assertTrue(store.compareAndRelease(guardKey, "token-a"));

        var persistentIncrement = inOrder(fixture.strings, fixture.values);
        persistentIncrement.verify(fixture.strings).persist(sequenceKey);
        persistentIncrement.verify(fixture.values).increment(sequenceKey);
        verify(fixture.values).setIfAbsent(guardKey, "token-a", ttl);
        assertEquals(2, scripts.size());
        assertTrue(scripts.get(0).contains("pexpire"));
        assertTrue(scripts.get(1).contains("del"));
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void batchHashLuaUsesExactlyOneKeyProductionSerializersAndReturnsHlen() {
        RedisFixture fixture = new RedisFixture();
        RedisSerializer<String> keySerializer = new StringRedisSerializer();
        RedisSerializer<String> hashKeySerializer = new StringRedisSerializer();
        RedisSerializer<Object> hashValueSerializer = mock(RedisSerializer.class);
        when(fixture.template.getKeySerializer()).thenReturn((RedisSerializer) keySerializer);
        when(fixture.template.getHashKeySerializer()).thenReturn((RedisSerializer) hashKeySerializer);
        doReturn(hashValueSerializer).when(fixture.template).getHashValueSerializer();
        when(hashValueSerializer.serialize(any())).thenAnswer(invocation -> {
            Object value = invocation.getArgument(0);
            return value.toString().getBytes(StandardCharsets.UTF_8);
        });
        when(fixture.connection.eval(any(byte[].class), any(ReturnType.class), anyInt(), any(byte[][].class)))
                .thenAnswer(invocation -> {
                    assertEquals(ReturnType.INTEGER, invocation.getArgument(1));
                    assertEquals(1, invocation.<Integer>getArgument(2));
                    Object[] arguments = invocation.getArguments();
                    assertTrue(utf8(arguments[0]).contains("for index = 1, #ARGV - 1, 2"));
                    assertEquals("catalog:channels", utf8(arguments[3]));
                    assertEquals("channel-a", utf8(arguments[4]));
                    assertEquals("value-a", utf8(arguments[5]));
                    assertEquals("channel-b", utf8(arguments[6]));
                    assertEquals("value-b", utf8(arguments[7]));
                    assertEquals("300000", utf8(arguments[8]));
                    return 2L;
                });
        when(fixture.template.execute(any(RedisCallback.class))).thenAnswer(invocation ->
                ((RedisCallback<Long>) invocation.getArgument(0)).doInRedis(fixture.connection));
        Map<String, String> batch = new LinkedHashMap<>();
        batch.put("channel-a", "value-a");
        batch.put("channel-b", "value-b");

        assertEquals(2L, fixture.store().hashPutBatchAndRefreshAndCount(
                "catalog:channels", batch, Duration.ofMinutes(5)));
    }

    @Test
    @EnabledIfSystemProperty(named = "thinglinks.redis.integration", matches = "true")
    void twoRealRedisClientsRunConcurrentSequenceCasAndTokenOwnershipCommands() {
        String host = System.getProperty("thinglinks.redis.host", "127.0.0.1");
        int port = Integer.parseInt(System.getProperty("thinglinks.redis.port", "6379"));
        LettuceConnectionFactory firstFactory = new LettuceConnectionFactory(host, port);
        LettuceConnectionFactory secondFactory = new LettuceConnectionFactory(host, port);
        firstFactory.afterPropertiesSet();
        secondFactory.afterPropertiesSet();
        CatalogSyncManager.RedisStore first = realStore(firstFactory);
        CatalogSyncManager.RedisStore second = realStore(secondFactory);
        StringRedisTemplate inspector = new StringRedisTemplate(firstFactory);
        inspector.afterPropertiesSet();
        String suffix = Long.toUnsignedString(System.nanoTime());
        String sequence = "catalog:test:sequence:" + suffix;
        String guard = "catalog:test:guard:" + suffix;
        String metadata = "catalog:test:metadata:" + suffix;
        try {
            inspector.opsForValue().set(sequence, "40", Duration.ofMinutes(1));
            List<Long> sequenceValues = IntStream.range(0, 32).parallel()
                    .mapToObj(index -> (index % 2 == 0 ? first : second).incrementPersistent(sequence))
                    .toList();
            assertEquals(32, Set.copyOf(sequenceValues).size());
            assertEquals(41L, sequenceValues.stream().mapToLong(Long::longValue).min().orElseThrow());
            assertEquals(72L, sequenceValues.stream().mapToLong(Long::longValue).max().orElseThrow());
            assertEquals(-1L, inspector.getExpire(sequence));

            List<Boolean> guardWinners = IntStream.range(0, 32).parallel()
                    .mapToObj(index -> (index % 2 == 0 ? first : second).tryAcquireGuard(
                            guard, "contender-" + index, Duration.ofSeconds(30)))
                    .toList();
            assertEquals(1L, guardWinners.stream().filter(Boolean::booleanValue).count());
            first.delete(guard);

            assertTrue(first.tryAcquireGuard(guard, "owner", Duration.ofSeconds(30)));
            assertFalse(second.tryAcquireGuard(guard, "other", Duration.ofSeconds(30)));
            assertFalse(second.compareAndRenew(guard, "other", Duration.ofSeconds(30)));
            assertTrue(first.compareAndRenew(guard, "owner", Duration.ofSeconds(30)));
            assertFalse(second.compareAndRelease(guard, "other"));
            assertTrue(first.compareAndRelease(guard, "owner"));

            first.putMetadata(metadata,
                    new CatalogSyncManager.Metadata("2", null, "started"), Duration.ofSeconds(60));
            List<CatalogSyncManager.SumNumFreeze> freezes = IntStream.range(0, 32).parallel()
                    .mapToObj(index -> (index % 2 == 0 ? first : second)
                            .freezeSumNum(metadata, "2", 7))
                    .toList();
            assertEquals(1L, freezes.stream()
                    .filter(freeze -> freeze == CatalogSyncManager.SumNumFreeze.FIRST).count());
            assertEquals(31L, freezes.stream()
                    .filter(freeze -> freeze == CatalogSyncManager.SumNumFreeze.SAME).count());
            assertEquals(CatalogSyncManager.SumNumFreeze.CONFLICT,
                    second.freezeSumNum(metadata, "2", 8));
            assertEquals(7, first.getMetadata(metadata).getSumNum());
            long remainingMetadataTtl = inspector.getExpire(metadata);
            assertTrue(remainingMetadataTtl > 0L && remainingMetadataTtl <= 60L);
        } finally {
            first.delete(sequence);
            first.delete(guard);
            first.delete(metadata);
            firstFactory.destroy();
            secondFactory.destroy();
        }
    }

    private static CatalogSyncManager.RedisStore realStore(LettuceConnectionFactory factory) {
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
        return new CatalogSyncManager.RedisStore(new RedisOps(objects, strings, false));
    }

    private static String utf8(Object value) {
        return new String((byte[]) value, StandardCharsets.UTF_8);
    }

    private static final class RedisFixture {
        private final RedisOps redisOps = mock(RedisOps.class);
        private final StringRedisTemplate strings = mock(StringRedisTemplate.class);
        private final RedisTemplate<String, Object> template = mock(RedisTemplate.class);
        private final ValueOperations<String, String> values = mock(ValueOperations.class);
        private final RedisConnection connection = mock(RedisConnection.class);

        private RedisFixture() {
            when(redisOps.getStringRedisTemplate()).thenReturn(strings);
            when(redisOps.getRedisTemplate()).thenReturn(template);
            lenient().when(strings.opsForValue()).thenReturn(values);
            lenient().when(strings.getStringSerializer()).thenReturn(new StringRedisSerializer());
        }

        private CatalogSyncManager.RedisStore store() {
            return new CatalogSyncManager.RedisStore(redisOps);
        }

        @SuppressWarnings("unchecked")
        private void delegateStringCallbacks() {
            when(strings.execute(any(RedisCallback.class))).thenAnswer(invocation ->
                    ((RedisCallback<Object>) invocation.getArgument(0)).doInRedis(connection));
        }
    }
}
