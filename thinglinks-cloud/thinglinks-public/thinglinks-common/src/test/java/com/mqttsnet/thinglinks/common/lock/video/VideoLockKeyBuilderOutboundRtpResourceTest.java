package com.mqttsnet.thinglinks.common.lock.video;

import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.basic.model.cache.CacheKeyBuilder;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class VideoLockKeyBuilderOutboundRtpResourceTest {

    @Test
    void outboundResourceLocksHaveExactLengthPrefixedKeysAndFourMinuteLease() {
        String previousPrefix = CacheKeyBuilder.Key.getPrefix();
        CacheKeyBuilder.Key.setPrefix("lc");
        try {
            CacheKey ssrcMaintenance = VideoLockKeyBuilder.forOutboundSsrcPoolMaintenance(
                    51L, "zlm:edge-a");
            CacheKey ssrcLease = VideoLockKeyBuilder.forOutboundSsrcLease(
                    51L, "zlm:edge-a", "0123400001");
            CacheKey portMaintenance = VideoLockKeyBuilder.forSendRtpPortPool(
                    51L, "zlm:edge-a");
            CacheKey portLease = VideoLockKeyBuilder.forSendRtpPortLease(
                    51L, "zlm:edge-a", 32000);

            assertEquals("lc:video:lock:outboundSsrcPool:maintenance:51:10:zlm:edge-a",
                    ssrcMaintenance.getKey());
            assertEquals("lc:video:lock:outboundSsrcPool:lease:51:10:zlm:edge-a10:0123400001",
                    ssrcLease.getKey());
            assertEquals("lc:video:lock:sendRtpPortPool:maintenance:51:10:zlm:edge-a",
                    portMaintenance.getKey());
            assertEquals("lc:video:lock:sendRtpPortPool:lease:51:10:zlm:edge-a5:32000",
                    portLease.getKey());
            assertEquals(Duration.ofSeconds(240), ssrcMaintenance.getExpire());
            assertEquals(Duration.ofSeconds(240), ssrcLease.getExpire());
            assertEquals(Duration.ofSeconds(240), portMaintenance.getExpire());
            assertEquals(Duration.ofSeconds(240), portLease.getExpire());
        } finally {
            CacheKeyBuilder.Key.setPrefix(previousPrefix);
        }
    }

    @Test
    void outboundLeaseLocksAreIsolatedByTenantMediaAndResource() {
        CacheKey ssrc = VideoLockKeyBuilder.forOutboundSsrcLease(
                51L, "zlm:edge-a", "0123400001");
        assertNotEquals(ssrc.getKey(), VideoLockKeyBuilder.forOutboundSsrcLease(
                52L, "zlm:edge-a", "0123400001").getKey());
        assertNotEquals(ssrc.getKey(), VideoLockKeyBuilder.forOutboundSsrcLease(
                51L, "zlm:edge-b", "0123400001").getKey());
        assertNotEquals(ssrc.getKey(), VideoLockKeyBuilder.forOutboundSsrcLease(
                51L, "zlm:edge-a", "0123400002").getKey());
        assertNotEquals(ssrc.getKey(), VideoLockKeyBuilder.forOutboundSsrcPoolMaintenance(
                51L, "zlm:edge-a").getKey());

        CacheKey port = VideoLockKeyBuilder.forSendRtpPortLease(51L, "zlm:edge-a", 32000);
        assertNotEquals(port.getKey(), VideoLockKeyBuilder.forSendRtpPortLease(
                51L, "zlm:edge-a", 32002).getKey());
        assertNotEquals(port.getKey(), VideoLockKeyBuilder.forSendRtpPortPool(
                51L, "zlm:edge-a").getKey());
    }

    @Test
    void outboundResourceLocksRejectMalformedIdentityBeforeKeyConstruction() {
        assertThrows(IllegalArgumentException.class,
                () -> VideoLockKeyBuilder.forOutboundSsrcPoolMaintenance(0L, "media"));
        assertThrows(IllegalArgumentException.class,
                () -> VideoLockKeyBuilder.forOutboundSsrcLease(51L, " ", "0123400001"));
        assertThrows(IllegalArgumentException.class,
                () -> VideoLockKeyBuilder.forOutboundSsrcLease(51L, "media", "０12340000"));
        assertThrows(IllegalArgumentException.class,
                () -> VideoLockKeyBuilder.forOutboundSsrcLease(51L, "media", "2123400001"));
        assertThrows(IllegalArgumentException.class,
                () -> VideoLockKeyBuilder.forSendRtpPortLease(51L, "media", 31999));
        assertThrows(IllegalArgumentException.class,
                () -> VideoLockKeyBuilder.forSendRtpPortLease(51L, "media", 0));
    }
}
