package com.mqttsnet.thinglinks.video.gb28181.service.talk;

import com.mqttsnet.thinglinks.video.media.common.MediaRestConfig;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AudioTalkMediaLockLeaseTest {

    @Test
    void defaultLeaseCoversLiveAdmissionAllProbesOneShotAndCleanup() {
        assertEquals(561_400L,
                AudioTalkMediaLockLease.effectiveMillis(new MediaRestConfig(), 120_000L, 5, 100L));
    }

    @Test
    void configuredFloorWinsWhenItIsLongerThanDerivedBudget() {
        assertEquals(900_000L,
                AudioTalkMediaLockLease.effectiveMillis(new MediaRestConfig(), 900_000L, 5, 100L));
    }

    @Test
    void rejectsNonFiniteOrOperationallyUnboundedRetryConfiguration() {
        MediaRestConfig nan = new MediaRestConfig();
        nan.setRetryMultiplier(Double.NaN);
        assertThrows(IllegalArgumentException.class,
                () -> AudioTalkMediaLockLease.effectiveMillis(nan, 120_000L, 5, 100L));

        MediaRestConfig excessive = new MediaRestConfig();
        excessive.setRetryMaxAttempts(Integer.MAX_VALUE);
        assertThrows(IllegalArgumentException.class,
                () -> AudioTalkMediaLockLease.effectiveMillis(excessive, 120_000L, 5, 100L));
    }

    @Test
    void rejectsNegativeLeaseInputs() {
        MediaRestConfig config = new MediaRestConfig();
        assertThrows(IllegalArgumentException.class,
                () -> AudioTalkMediaLockLease.effectiveMillis(config, -1L, 5, 100L));
        assertThrows(IllegalArgumentException.class,
                () -> AudioTalkMediaLockLease.effectiveMillis(config, 120_000L, -1, 100L));
        assertThrows(IllegalArgumentException.class,
                () -> AudioTalkMediaLockLease.effectiveMillis(config, 120_000L, 5, -1L));
    }

    @Test
    void rejectsArithmeticOverflowInsteadOfReturningUnsafeRedisLease() {
        MediaRestConfig huge = new MediaRestConfig();
        huge.setConnectTimeout(Integer.MAX_VALUE);
        huge.setReadTimeout(Integer.MAX_VALUE);
        huge.setRetryMaxAttempts(100);
        huge.setRetryInitialInterval(Long.MAX_VALUE);
        huge.setRetryMultiplier(Double.MAX_VALUE);

        assertThrows(ArithmeticException.class,
                () -> AudioTalkMediaLockLease.effectiveMillis(huge, 120_000L, 5, 100L));
    }

    @Test
    void acceptsHighestOperationalLeaseAndRejectsFirstMillisecondAboveIt() {
        MediaRestConfig config = new MediaRestConfig();
        assertEquals(900_000L,
                AudioTalkMediaLockLease.effectiveMillis(config, 900_000L, 5, 100L));
        assertThrows(IllegalArgumentException.class,
                () -> AudioTalkMediaLockLease.effectiveMillis(config, 900_001L, 5, 100L));
    }

    @Test
    void derivedLeaseStillExcludesCompetitorAfterOldOneHundredTwentySecondBoundary() {
        long lease = AudioTalkMediaLockLease.effectiveMillis(
                new MediaRestConfig(), 120_000L, 5, 100L);
        VirtualLeaseLock lock = new VirtualLeaseLock();
        assertTrue(lock.tryAcquire(lease));
        lock.advance(120_001L);
        assertFalse(lock.tryAcquire(120_000L));
        lock.advance(lease - 120_001L);
        assertTrue(lock.tryAcquire(120_000L));
    }

    private static final class VirtualLeaseLock {
        private long now;
        private long expiresAt;

        boolean tryAcquire(long leaseMillis) {
            if (now < expiresAt) return false;
            expiresAt = now + leaseMillis;
            return true;
        }

        void advance(long millis) {
            now += millis;
        }
    }
}
