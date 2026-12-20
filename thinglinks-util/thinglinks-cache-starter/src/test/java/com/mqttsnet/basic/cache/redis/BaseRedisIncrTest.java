package com.mqttsnet.basic.cache.redis;

import com.mqttsnet.basic.cache.redis2.RedisOps;
import com.mqttsnet.basic.model.cache.CacheKey;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;

import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 自增的过期时间：只在键没有过期时间时设置，后续自增不续期。
 *
 * <p>窗口计数和冷却都靠这一点，续期会让窗口一直往后推，冷却永远不结束。
 *
 * @author mqttsnet
 */
@DisplayName("Redis 自增的过期时间")
class BaseRedisIncrTest {

    @SuppressWarnings("unchecked")
    private final RedisTemplate<String, Object> redisTemplate = mock(RedisTemplate.class);
    private final StringRedisTemplate stringRedisTemplate = mock(StringRedisTemplate.class);
    private RedisOps redisOps;

    @BeforeEach
    void setUp() {
        redisOps = new RedisOps(redisTemplate, stringRedisTemplate, false);
    }

    @Test
    @DisplayName("过期时间交给脚本处理，不再每次自增都重设")
    void shouldNotRenewTtlOnEveryIncrement() {
        when(stringRedisTemplate.execute(any(RedisScript.class), eq(List.of("cooldown")), eq("60000"))).thenReturn(2L);

        assertEquals(2L, redisOps.incr(new CacheKey("cooldown", Duration.ofSeconds(60))));

        verify(redisTemplate, never()).expire(any(), any(Duration.class));
    }

    @Test
    @DisplayName("没有配置过期时间时只自增")
    @SuppressWarnings("unchecked")
    void shouldOnlyIncrementWithoutExpire() {
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(stringRedisTemplate.opsForValue()).thenReturn(valueOps);
        when(valueOps.increment("counter")).thenReturn(1L);

        assertEquals(1L, redisOps.incr(new CacheKey("counter", null)));

        verify(stringRedisTemplate, never()).execute(any(RedisScript.class), any(), any());
    }
}
