package com.mqttsnet.thinglinks.video.manager.sip;

import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.thinglinks.common.cache.video.sip.MsgSubscribeCacheKeyBuilder;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MessageSubscribeCacheKeyTest {

    @Test
    void explicitTenantDeviceCommandAndSnAllParticipateInRedisKey() {
        CacheKey base = MsgSubscribeCacheKeyBuilder.build(
                42L, "device-a", "DeviceControl", "7");

        assertNotEquals(base.getKey(), MsgSubscribeCacheKeyBuilder.build(
                43L, "device-a", "DeviceControl", "7").getKey());
        assertNotEquals(base.getKey(), MsgSubscribeCacheKeyBuilder.build(
                42L, "device-b", "DeviceControl", "7").getKey());
        assertNotEquals(base.getKey(), MsgSubscribeCacheKeyBuilder.build(
                42L, "device-a", "DeviceStatus", "7").getKey());
        assertNotEquals(base.getKey(), MsgSubscribeCacheKeyBuilder.build(
                42L, "device-a", "DeviceControl", "8").getKey());
        assertTrue(base.getKey().contains("42"));
    }
}
