package com.mqttsnet.thinglinks.common.cache.video;

import com.mqttsnet.basic.model.cache.CacheHashKey;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.basic.model.cache.CacheKeyBuilder;
import com.mqttsnet.thinglinks.common.cache.video.ssrc.OutboundSsrcFreeSetCacheKeyBuilder;
import com.mqttsnet.thinglinks.common.cache.video.ssrc.OutboundSsrcLeasePoolCacheKeyBuilder;
import com.mqttsnet.thinglinks.common.cache.video.ssrc.OutboundSsrcSuffixRegistryCacheKeyBuilder;
import com.mqttsnet.thinglinks.common.cache.video.stream.SendRtpPortFreeIndexCacheKeyBuilder;
import com.mqttsnet.thinglinks.common.cache.video.stream.SendRtpPortPoolCacheKeyBuilder;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class OutboundRtpPoolCacheKeyBuilderTest {

    @Test
    void outboundPoolKeysUseNewPersistentHashAndSetNamespaces() {
        String previousPrefix = CacheKeyBuilder.Key.getPrefix();
        CacheKeyBuilder.Key.setPrefix("lc");
        try {
            CacheHashKey ssrcPool = OutboundSsrcLeasePoolCacheKeyBuilder.builder(
                    41L, "zlm:edge-a", "1234");
            CacheHashKey ssrcField = OutboundSsrcLeasePoolCacheKeyBuilder.builder(
                    41L, "zlm:edge-a", "1234", "0123400001");
            CacheKey ssrcFree = OutboundSsrcFreeSetCacheKeyBuilder.builder(
                    41L, "zlm:edge-a", "01234");
            CacheKey suffixes = OutboundSsrcSuffixRegistryCacheKeyBuilder.builder(
                    41L, "zlm:edge-a");
            CacheHashKey portPool = SendRtpPortPoolCacheKeyBuilder.builder(41L, "zlm:edge-a");
            CacheKey portFree = SendRtpPortFreeIndexCacheKeyBuilder.builder(41L, "zlm:edge-a");

            assertEquals("lc:41:video:def_outbound_ssrc_lease_pool:id:obj:10:zlm:edge-a:1234",
                    ssrcPool.getKey());
            assertEquals("0123400001", ssrcField.getField());
            assertEquals("lc:41:video:def_outbound_ssrc_free_set:id:obj:10:zlm:edge-a:01234",
                    ssrcFree.getKey());
            assertEquals("lc:41:video:def_outbound_ssrc_suffix_registry:id:obj:10:zlm:edge-a",
                    suffixes.getKey());
            assertEquals("lc:41:video:def_send_rtp_port_lease_pool:id:obj:zlm:edge-a",
                    portPool.getKey());
            assertEquals("lc:41:video:def_send_rtp_port_free_set:id:obj:zlm:edge-a",
                    portFree.getKey());
            assertNull(ssrcPool.getExpire());
            assertNull(ssrcFree.getExpire());
            assertNull(suffixes.getExpire());
            assertNull(portPool.getExpire());
            assertNull(portFree.getExpire());
        } finally {
            CacheKeyBuilder.Key.setPrefix(previousPrefix);
        }
    }
}
