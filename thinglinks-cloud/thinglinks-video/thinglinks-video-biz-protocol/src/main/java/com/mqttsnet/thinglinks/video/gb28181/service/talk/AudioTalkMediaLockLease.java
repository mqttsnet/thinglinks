package com.mqttsnet.thinglinks.video.gb28181.service.talk;

import com.mqttsnet.thinglinks.video.media.common.MediaRestConfig;

/** Runtime lease budget for the shared direct-talk start/cleanup lock. */
final class AudioTalkMediaLockLease {

    /**
     * Operational ceiling for a Redis PX lease. Fifteen minutes covers the bounded default start
     * path while preventing a configuration error from creating a near-permanent shared lock.
     */
    private static final long MAX_OPERATIONAL_LEASE_MILLIS = 15L * 60L * 1_000L;
    private static final long RETRY_SLEEP_CAP_MILLIS = 60_000L;
    private static final long SAFETY_MARGIN_MILLIS = 10_000L;
    private static final int CLEANUP_RETRYING_CALLS = 4;
    private static final int MAX_CONFIGURED_RETRIES = 100;

    private AudioTalkMediaLockLease() {
    }

    static long effectiveMillis(MediaRestConfig config,
                                long configuredFloorMillis,
                                int sourceAttempts,
                                long sourceIntervalMillis) {
        if (configuredFloorMillis < 0L || sourceAttempts <= 0 || sourceIntervalMillis < 0L) {
            throw new IllegalArgumentException("non-negative lease budget and positive source attempts are required");
        }
        if (configuredFloorMillis > MAX_OPERATIONAL_LEASE_MILLIS) {
            throw new IllegalArgumentException("configured media lock lease exceeds operational maximum");
        }
        long retryingCall = retryingCallMillis(config);
        long oneShotCall = add(config.getConnectTimeout(), config.getReadTimeout());
        long start = add(
                // live online admission + source polls + exact pre-probe + uncertain post-probe
                multiply(retryingCall, sourceAttempts + 3L),
                oneShotCall,
                multiply(sourceIntervalMillis, Math.max(0L, sourceAttempts - 1L)),
                SAFETY_MARGIN_MILLIS);
        long cleanup = add(multiply(retryingCall, CLEANUP_RETRYING_CALLS),
                SAFETY_MARGIN_MILLIS);
        long effective = Math.max(configuredFloorMillis, Math.max(start, cleanup));
        if (effective > MAX_OPERATIONAL_LEASE_MILLIS) {
            throw new IllegalArgumentException("derived media lock lease exceeds operational maximum");
        }
        return effective;
    }

    static long retryingCallMillis(MediaRestConfig config) {
        if (config == null || config.getConnectTimeout() < 0 || config.getReadTimeout() < 0
                || config.getRetryMaxAttempts() < 0
                || config.getRetryMaxAttempts() > MAX_CONFIGURED_RETRIES
                || config.getRetryInitialInterval() < 0L
                || !Double.isFinite(config.getRetryMultiplier())
                || config.getRetryMultiplier() < 0.0d) {
            throw new IllegalArgumentException("valid media REST budget is required");
        }
        long attempts = config.getRetryMaxAttempts() + 1L;
        long budget = multiply(add(config.getConnectTimeout(), config.getReadTimeout()), attempts);
        long interval = config.getRetryInitialInterval();
        for (int retry = 0; retry < config.getRetryMaxAttempts(); retry++) {
            budget = add(budget, interval);
            interval = Math.min(cappedBackoffProduct(interval, config.getRetryMultiplier()),
                    RETRY_SLEEP_CAP_MILLIS);
        }
        return budget;
    }

    private static long cappedBackoffProduct(long value, double multiplier) {
        double result = value * multiplier;
        return result >= Long.MAX_VALUE ? Long.MAX_VALUE : (long) result;
    }

    private static long add(long... values) {
        long result = 0L;
        for (long value : values) {
            result = Math.addExact(result, value);
        }
        return result;
    }

    private static long multiply(long left, long right) {
        return Math.multiplyExact(left, right);
    }
}
