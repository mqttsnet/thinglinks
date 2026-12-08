package com.mqttsnet.thinglinks.common.lock.video;

import com.mqttsnet.basic.model.cache.CacheKey;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

class VideoLockKeyBuilderAudioCleanupTest {

    @Test
    void cleanupLockIsSeparateFromBarrierAndCarriesBoundedLeaseMetadata() {
        CacheKey cleanup = VideoLockKeyBuilder.forAudioBroadcastCleanup(41L, "session-1");
        CacheKey barrier = VideoLockKeyBuilder.forAudioBroadcastSession(41L, "session-1");

        assertNotEquals(barrier.getKey(), cleanup.getKey());
        assertEquals(Duration.ofSeconds(120), cleanup.getExpire());
    }
}
