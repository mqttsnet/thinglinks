package com.mqttsnet.thinglinks.common.cache.video;

import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.model.cache.CacheHashKey;
import com.mqttsnet.basic.model.cache.CacheKeyBuilder;
import com.mqttsnet.thinglinks.common.cache.video.stream.LivenessFailureCacheKeyBuilder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class LivenessFailureCacheKeyBuilderTest {

    private static final Duration TTL = Duration.ofMinutes(5);
    private Map<String, String> originalContext;
    private String originalPrefix;

    @BeforeEach
    void isolateContext() {
        originalContext = new HashMap<>(ContextUtil.getLocalMap());
        originalPrefix = CacheKeyBuilder.Key.getPrefix();
        ContextUtil.remove();
        CacheKeyBuilder.Key.setPrefix("lc");
    }

    @AfterEach
    void restoreContext() {
        ContextUtil.remove();
        ContextUtil.setLocalMap(originalContext);
        CacheKeyBuilder.Key.setPrefix(originalPrefix);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(longs = {0L, -1L})
    void bothFactoriesRejectMissingOrInvalidTenant(Long tenantId) {
        if (tenantId != null) {
            ContextUtil.setTenantId(tenantId);
        }

        assertThrows(IllegalStateException.class,
                () -> LivenessFailureCacheKeyBuilder.builder(11L, TTL));
        assertThrows(IllegalStateException.class,
                () -> LivenessFailureCacheKeyBuilder.builder(11L, "camera-1", TTL));
    }

    @Test
    void validTenantKeepsTheExistingHashKeyFieldAndExpiration() {
        ContextUtil.setTenantId(11L);

        CacheHashKey hash = LivenessFailureCacheKeyBuilder.builder(11L, TTL);
        CacheHashKey field = LivenessFailureCacheKeyBuilder.builder(11L, "camera-1", TTL);

        assertEquals("lc:11:video:def_liveness_failure:obj:11", hash.getKey());
        assertEquals(hash.getKey(), field.getKey());
        assertEquals("camera-1", field.getField());
        assertEquals(TTL, hash.getExpire());
        assertEquals(TTL, field.getExpire());
    }

    @Test
    void theSameDeviceHasDifferentKeysInDifferentTenants() {
        ContextUtil.setTenantId(11L);
        CacheHashKey first = LivenessFailureCacheKeyBuilder.builder(11L, "camera-1", TTL);
        ContextUtil.setTenantId(12L);
        CacheHashKey second = LivenessFailureCacheKeyBuilder.builder(12L, "camera-1", TTL);

        assertNotEquals(first.getKey(), second.getKey());
        assertEquals(first.getField(), second.getField());
        assertEquals("lc:12:video:def_liveness_failure:obj:12", second.getKey());
    }
}
