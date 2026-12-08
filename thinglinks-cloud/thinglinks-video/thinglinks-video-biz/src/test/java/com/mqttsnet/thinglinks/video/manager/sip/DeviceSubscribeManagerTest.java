package com.mqttsnet.thinglinks.video.manager.sip;

import com.mqttsnet.basic.cache.redis2.CacheResult;
import com.mqttsnet.basic.cache.repository.CachePlusOps;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.basic.model.cache.CacheKeyBuilder;
import com.mqttsnet.thinglinks.common.cache.video.subscribe.DeviceSubscribeCacheKeyBuilder;
import com.mqttsnet.thinglinks.video.dto.gb28181.subscribe.DeviceSubscribeDialog;
import com.mqttsnet.thinglinks.video.dto.gb28181.subscribe.DeviceSubscribeEventType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DeviceSubscribeManagerTest {

    private static final long TENANT = 42L;
    private static final String DEVICE = "34020000001110000001";
    private static final String SUBSCRIBED_AT = "2026-08-29T12:00:00Z";
    private static final String EXPIRES_AT = "2026-08-29T13:00:00Z";

    @Test
    void logicalEventsAreStrictAndDoNotEncodeSipHeaderAliases() {
        assertEquals("Catalog", DeviceSubscribeEventType.CATALOG.getLogicalValue());
        assertEquals("Alarm", DeviceSubscribeEventType.ALARM.getLogicalValue());
        assertEquals("MobilePosition", DeviceSubscribeEventType.MOBILE_POSITION.getLogicalValue());
        assertEquals("RecordStatus", DeviceSubscribeEventType.RECORD_STATUS.getLogicalValue());

        assertEquals(DeviceSubscribeEventType.MOBILE_POSITION,
                DeviceSubscribeEventType.fromLogicalValue("MobilePosition"));
        assertThrows(IllegalArgumentException.class,
                () -> DeviceSubscribeEventType.fromLogicalValue("presence"));
        assertThrows(IllegalArgumentException.class,
                () -> DeviceSubscribeEventType.fromLogicalValue("catalog"));
        assertThrows(IllegalArgumentException.class,
                () -> DeviceSubscribeEventType.fromLogicalValue(""));
    }

    @Test
    void keyIsIsolatedByTenantDeviceAndLogicalEvent() {
        String previousPrefix = CacheKeyBuilder.Key.getPrefix();
        CacheKeyBuilder.Key.setPrefix("lc");
        try {
            CacheKey catalog = DeviceSubscribeCacheKeyBuilder.build(
                    TENANT, DEVICE, DeviceSubscribeEventType.CATALOG.getLogicalValue(), Duration.ofHours(2));
            CacheKey anotherTenant = DeviceSubscribeCacheKeyBuilder.build(
                    TENANT + 1, DEVICE, DeviceSubscribeEventType.CATALOG.getLogicalValue(), Duration.ofHours(2));
            CacheKey anotherDevice = DeviceSubscribeCacheKeyBuilder.build(
                    TENANT, "34020000001110000002", DeviceSubscribeEventType.CATALOG.getLogicalValue(),
                    Duration.ofHours(2));
            CacheKey alarm = DeviceSubscribeCacheKeyBuilder.build(
                    TENANT, DEVICE, DeviceSubscribeEventType.ALARM.getLogicalValue(), Duration.ofHours(2));

            assertEquals("lc:42:video:def_device_subscribe_dialog:id:obj:"
                    + DEVICE + ":Catalog", catalog.getKey());
            assertEquals(Duration.ofHours(2), catalog.getExpire());
            assertNull(DeviceSubscribeCacheKeyBuilder.build(
                    TENANT, DEVICE, DeviceSubscribeEventType.CATALOG.getLogicalValue(), null).getExpire());
            assertNotEquals(catalog.getKey(), anotherTenant.getKey());
            assertNotEquals(catalog.getKey(), anotherDevice.getKey());
            assertNotEquals(catalog.getKey(), alarm.getKey());
        } finally {
            CacheKeyBuilder.Key.setPrefix(previousPrefix);
        }
    }

    @Test
    void pendingKeyIsSeparateFromDialogAndUsesAtLeastTwiceExpiresTtl() {
        String previousPrefix = CacheKeyBuilder.Key.getPrefix();
        CacheKeyBuilder.Key.setPrefix("lc");
        try {
            CacheKey dialog = DeviceSubscribeCacheKeyBuilder.build(
                    TENANT, DEVICE, "Catalog", Duration.ofHours(2));
            CacheKey pending = DeviceSubscribeCacheKeyBuilder.buildPending(
                    TENANT, DEVICE, "Catalog", Duration.ofHours(2));

            assertEquals("lc:42:video:def_device_subscribe_dialog:pending:obj:"
                    + DEVICE + ":Catalog", pending.getKey());
            assertNotEquals(dialog.getKey(), pending.getKey());
            assertEquals(Duration.ofHours(2), pending.getExpire());
            assertNull(DeviceSubscribeCacheKeyBuilder.buildPending(
                    TENANT, DEVICE, "Catalog", null).getExpire());
        } finally {
            CacheKeyBuilder.Key.setPrefix(previousPrefix);
        }
    }

    @Test
    void pendingMarkerHasIndependentLifecycleAndRedisFailuresPropagate() {
        RecordingStore store = new RecordingStore();
        DeviceSubscribeManager manager = new DeviceSubscribeManager(store);

        manager.putPending(TENANT, DEVICE, DeviceSubscribeEventType.CATALOG, 3600);
        assertTrue(manager.hasPending(TENANT, DEVICE, DeviceSubscribeEventType.CATALOG));
        assertEquals(Duration.ofSeconds(7200), store.ttl);
        assertTrue(store.key.contains(":pending:obj:"));

        manager.removePending(TENANT, DEVICE, DeviceSubscribeEventType.CATALOG);
        assertEquals(store.key, store.deletedKey);

        RuntimeException outage = new IllegalStateException("redis unavailable");
        DeviceSubscribeManager failing = new DeviceSubscribeManager(new FailingStore(outage));
        assertSame(outage, assertThrows(RuntimeException.class,
                () -> failing.putPending(TENANT, DEVICE, DeviceSubscribeEventType.CATALOG, 3600)));
        assertSame(outage, assertThrows(RuntimeException.class,
                () -> failing.hasPending(TENANT, DEVICE, DeviceSubscribeEventType.CATALOG)));
        assertSame(outage, assertThrows(RuntimeException.class,
                () -> failing.removePending(TENANT, DEVICE, DeviceSubscribeEventType.CATALOG)));
    }

    @Test
    void putUsesTwiceExpiresAsTtlWithoutIntOverflow() {
        RecordingStore store = new RecordingStore();
        DeviceSubscribeManager manager = new DeviceSubscribeManager(store);
        DeviceSubscribeDialog dialog = validDialog(Integer.MAX_VALUE);

        String previousPrefix = CacheKeyBuilder.Key.getPrefix();
        CacheKeyBuilder.Key.setPrefix("lc");
        try {
            manager.put(TENANT, dialog);
        } finally {
            CacheKeyBuilder.Key.setPrefix(previousPrefix);
        }

        assertEquals(Duration.ofSeconds(2L * Integer.MAX_VALUE), store.ttl);
        assertEquals(dialog, store.value);
        assertTrue(store.key.contains(":" + TENANT + ":"));
        assertTrue(store.key.endsWith(DEVICE + ":Catalog"));
    }

    @Test
    void getReturnsEmptyOnlyForARealCacheMiss() {
        RecordingStore store = new RecordingStore();
        DeviceSubscribeManager manager = new DeviceSubscribeManager(store);

        assertEquals(Optional.empty(),
                manager.get(TENANT, DEVICE, DeviceSubscribeEventType.CATALOG));

        store.value = validDialog(3600);
        assertEquals(Optional.of(store.value),
                manager.get(TENANT, DEVICE, DeviceSubscribeEventType.CATALOG));
    }

    @Test
    void getConvertsMapPayloadAndRejectsCorruptOrMismatchedPayloads() {
        RecordingStore store = new RecordingStore();
        DeviceSubscribeManager manager = new DeviceSubscribeManager(store);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("deviceIdentification", DEVICE);
        payload.put("eventType", "Catalog");
        payload.put("callId", "call-id");
        payload.put("fromTag", "from-tag");
        payload.put("toTag", "to-tag");
        payload.put("cseq", 1L);
        payload.put("expires", 3600);
        payload.put("subscribedAt", SUBSCRIBED_AT);
        payload.put("expiresAt", EXPIRES_AT);
        payload.put("failureCount", 0);
        payload.put("interval", 17);
        store.value = payload;

        DeviceSubscribeDialog restored = manager
                .get(TENANT, DEVICE, DeviceSubscribeEventType.CATALOG)
                .orElseThrow();
        assertEquals("call-id", restored.getCallId());
        assertEquals(1L, restored.getCseq());
        assertEquals(17, restored.getInterval());
        assertFalse(renewalUncertain(restored),
                "legacy cache payloads without renewalUncertain must default to false");

        payload.put("eventType", "Alarm");
        assertThrows(IllegalStateException.class,
                () -> manager.get(TENANT, DEVICE, DeviceSubscribeEventType.CATALOG));

        payload.put("eventType", "Catalog");
        payload.put("expiresAt", "not-an-instant");
        assertThrows(IllegalStateException.class,
                () -> manager.get(TENANT, DEVICE, DeviceSubscribeEventType.CATALOG));
    }

    @Test
    void invalidIdentityEventExpiryOrInstantIsRejectedBeforeWriting() {
        RecordingStore store = new RecordingStore();
        DeviceSubscribeManager manager = new DeviceSubscribeManager(store);

        assertThrows(IllegalArgumentException.class,
                () -> manager.put(0, validDialog(3600)));
        assertThrows(IllegalArgumentException.class,
                () -> manager.put(TENANT, validDialog(3600).toBuilder()
                        .deviceIdentification(" ").build()));
        assertThrows(IllegalArgumentException.class,
                () -> manager.put(TENANT, validDialog(3600).toBuilder()
                        .eventType("presence").build()));
        assertThrows(IllegalArgumentException.class,
                () -> manager.put(TENANT, validDialog(0)));
        assertThrows(IllegalArgumentException.class,
                () -> manager.put(TENANT, validDialog(3600).toBuilder()
                        .subscribedAt("2026-08-29 12:00:00").build()));
        assertFalse(store.putCalled);
    }

    @Test
    void expiresAtMustBeStrictlyAfterSubscribedAtForWritesAndCachedReads() {
        RecordingStore store = new RecordingStore();
        DeviceSubscribeManager manager = new DeviceSubscribeManager(store);
        DeviceSubscribeDialog invalid = validDialog(3600).toBuilder()
                .expiresAt(SUBSCRIBED_AT)
                .build();

        assertThrows(IllegalArgumentException.class, () -> manager.put(TENANT, invalid));
        assertFalse(store.putCalled);

        store.value = invalid.toBuilder().expiresAt("2026-08-29T11:59:59Z").build();
        assertThrows(IllegalStateException.class,
                () -> manager.get(TENANT, DEVICE, DeviceSubscribeEventType.CATALOG));
    }

    @Test
    void mobilePositionIntervalAllowsLegacyNullButRejectsNonPositiveValues() {
        RecordingStore store = new RecordingStore();
        DeviceSubscribeManager manager = new DeviceSubscribeManager(store);
        DeviceSubscribeDialog legacy = validDialog(3600).toBuilder()
                .eventType(DeviceSubscribeEventType.MOBILE_POSITION.getLogicalValue())
                .interval(null)
                .build();

        manager.put(TENANT, legacy);
        assertSame(legacy, store.value);

        assertThrows(IllegalArgumentException.class,
                () -> manager.put(TENANT, legacy.toBuilder().interval(0).build()));
        assertThrows(IllegalArgumentException.class,
                () -> manager.put(TENANT, legacy.toBuilder().interval(-1).build()));
    }

    @Test
    void redisReadWriteAndDeleteFailuresPropagateFailClosed() {
        RuntimeException outage = new IllegalStateException("redis unavailable");
        FailingStore store = new FailingStore(outage);
        DeviceSubscribeManager manager = new DeviceSubscribeManager(store);

        RuntimeException read = assertThrows(RuntimeException.class,
                () -> manager.get(TENANT, DEVICE, DeviceSubscribeEventType.CATALOG));
        RuntimeException write = assertThrows(RuntimeException.class,
                () -> manager.put(TENANT, validDialog(3600)));
        RuntimeException delete = assertThrows(RuntimeException.class,
                () -> manager.remove(TENANT, DEVICE, DeviceSubscribeEventType.CATALOG));

        assertEquals(outage, read);
        assertEquals(outage, write);
        assertEquals(outage, delete);
    }

    @Test
    void cachePlusAdapterUsesDynamicTtlAndDoesNotMaskNativeFailures() {
        CachePlusOps cache = mock(CachePlusOps.class);
        DeviceSubscribeManager manager = new DeviceSubscribeManager(cache);
        DeviceSubscribeDialog dialog = validDialog(3600);

        manager.put(TENANT, dialog);
        verify(cache).set(any(CacheKey.class), eq(dialog));

        RuntimeException outage = new IllegalStateException("native redis outage");
        when(cache.get(anyString())).thenThrow(outage);
        assertSame(outage, assertThrows(RuntimeException.class,
                () -> manager.get(TENANT, DEVICE, DeviceSubscribeEventType.CATALOG)));

        doThrow(outage).when(cache).set(any(CacheKey.class), any());
        assertSame(outage, assertThrows(RuntimeException.class,
                () -> manager.put(TENANT, dialog)));

        doThrow(outage).when(cache).del(anyString());
        assertSame(outage, assertThrows(RuntimeException.class,
                () -> manager.remove(TENANT, DEVICE, DeviceSubscribeEventType.CATALOG)));
    }

    @Test
    void cachePlusAdapterDistinguishesRealMissNullWrapperAndHit() {
        CachePlusOps cache = mock(CachePlusOps.class);
        DeviceSubscribeManager manager = new DeviceSubscribeManager(cache);
        DeviceSubscribeDialog dialog = validDialog(3600);

        when(cache.get(anyString()))
                .thenReturn(new CacheResult<>("cache-key", null))
                .thenReturn(null)
                .thenReturn(new CacheResult<>("cache-key", dialog));

        assertEquals(Optional.empty(),
                manager.get(TENANT, DEVICE, DeviceSubscribeEventType.CATALOG));
        assertThrows(IllegalStateException.class,
                () -> manager.get(TENANT, DEVICE, DeviceSubscribeEventType.CATALOG));
        assertEquals(Optional.of(dialog),
                manager.get(TENANT, DEVICE, DeviceSubscribeEventType.CATALOG));
    }

    @Test
    void removeUsesTheSameTenantDeviceEventKey() {
        RecordingStore store = new RecordingStore();
        DeviceSubscribeManager manager = new DeviceSubscribeManager(store);
        manager.put(TENANT, validDialog(3600));
        String putKey = store.key;

        manager.remove(TENANT, DEVICE, DeviceSubscribeEventType.CATALOG);

        assertEquals(putKey, store.deletedKey);
    }

    private static DeviceSubscribeDialog validDialog(int expires) {
        return DeviceSubscribeDialog.builder()
                .deviceIdentification(DEVICE)
                .eventType(DeviceSubscribeEventType.CATALOG.getLogicalValue())
                .callId("call-id")
                .fromTag("from-tag")
                .toTag("to-tag")
                .cseq(1L)
                .expires(expires)
                .subscribedAt(SUBSCRIBED_AT)
                .expiresAt(EXPIRES_AT)
                .failureCount(0)
                .build();
    }

    private static boolean renewalUncertain(DeviceSubscribeDialog dialog) {
        try {
            return (boolean) DeviceSubscribeDialog.class
                    .getMethod("isRenewalUncertain")
                    .invoke(dialog);
        } catch (ReflectiveOperationException missingCompatibilityField) {
            throw new AssertionError("DeviceSubscribeDialog must expose primitive renewalUncertain",
                    missingCompatibilityField);
        }
    }

    private static class RecordingStore implements DeviceSubscribeManager.Store {
        private String key;
        private Object value;
        private Duration ttl;
        private String deletedKey;
        private boolean putCalled;

        @Override
        public void put(String key, Object value, Duration ttl) {
            this.key = key;
            this.value = value;
            this.ttl = ttl;
            this.putCalled = true;
        }

        @Override
        public Object get(String key) {
            this.key = key;
            return value;
        }

        @Override
        public void remove(String key) {
            this.deletedKey = key;
        }
    }

    private static final class FailingStore implements DeviceSubscribeManager.Store {
        private final RuntimeException failure;

        private FailingStore(RuntimeException failure) {
            this.failure = failure;
        }

        @Override
        public void put(String key, Object value, Duration ttl) {
            throw failure;
        }

        @Override
        public Object get(String key) {
            throw failure;
        }

        @Override
        public void remove(String key) {
            throw failure;
        }
    }
}
