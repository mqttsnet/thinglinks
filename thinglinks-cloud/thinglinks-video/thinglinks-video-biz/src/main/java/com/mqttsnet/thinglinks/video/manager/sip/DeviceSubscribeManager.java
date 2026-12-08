package com.mqttsnet.thinglinks.video.manager.sip;

import com.mqttsnet.basic.cache.redis2.CacheResult;
import com.mqttsnet.basic.cache.repository.CachePlusOps;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.basic.utils.BeanPlusUtil;
import com.mqttsnet.thinglinks.common.cache.video.subscribe.DeviceSubscribeCacheKeyBuilder;
import com.mqttsnet.thinglinks.video.dto.gb28181.subscribe.DeviceSubscribeDialog;
import com.mqttsnet.thinglinks.video.dto.gb28181.subscribe.DeviceSubscribeEventType;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Objects;
import java.util.Optional;

/**
 * 平台发往设备的 SIP SUBSCRIBE dialog 缓存所有者。
 *
 * <p>Redis 故障必须向上传播；调用方不能把“缓存不可用”误判成“没有 dialog”
 * 后重新创建一条设备订阅。</p>
 */
@Component
public class DeviceSubscribeManager {

    private static final Duration KEY_ONLY_EXPIRE = null;
    private static final String PENDING_MARKER = "FIRST_SUBSCRIBE_PENDING";

    private final Store store;

    @Autowired
    public DeviceSubscribeManager(CachePlusOps cachePlusOps) {
        this(new RedisStore(cachePlusOps));
    }

    DeviceSubscribeManager(Store store) {
        this.store = Objects.requireNonNull(store, "store");
    }

    /**
     * 保存完整 dialog，TTL 严格取订阅有效期的两倍。
     */
    public void put(long tenantId, DeviceSubscribeDialog dialog) {
        Objects.requireNonNull(dialog, "dialog");
        validateDialog(dialog);
        DeviceSubscribeEventType eventType = DeviceSubscribeEventType
                .fromLogicalValue(dialog.getEventType());
        Duration ttl = Duration.ofSeconds(Math.multiplyExact((long) dialog.getExpires(), 2L));
        String key = DeviceSubscribeCacheKeyBuilder.build(
                tenantId, dialog.getDeviceIdentification(), eventType.getLogicalValue(), ttl).getKey();
        store.put(key, dialog, ttl);
    }

    /**
     * 只有 Redis 明确未命中时返回 empty；连接、反序列化及数据损坏均失败关闭。
     */
    public Optional<DeviceSubscribeDialog> get(long tenantId, String deviceIdentification,
                                                DeviceSubscribeEventType eventType) {
        String key = buildLookupKey(tenantId, deviceIdentification, eventType);
        Object rawValue = store.get(key);
        if (rawValue == null) {
            return Optional.empty();
        }

        DeviceSubscribeDialog dialog = toDialog(rawValue);
        try {
            validateDialog(dialog);
            if (!deviceIdentification.equals(dialog.getDeviceIdentification())
                    || !eventType.getLogicalValue().equals(dialog.getEventType())) {
                throw new IllegalArgumentException("cached dialog identity does not match its key");
            }
        } catch (RuntimeException invalidCacheEntry) {
            throw new IllegalStateException("invalid device subscribe dialog in cache: " + key,
                    invalidCacheEntry);
        }
        return Optional.of(dialog);
    }

    public void remove(long tenantId, String deviceIdentification,
                       DeviceSubscribeEventType eventType) {
        store.remove(buildLookupKey(tenantId, deviceIdentification, eventType));
    }

    /**
     * 在首次 SUBSCRIBE 发包前写入独立 pending 标记。TTL 取有效期两倍，保证即使设备
     * 已接受订阅但完整 Dialog 写入失败，也不会在旧订阅仍可能有效时生成新 Call-ID。
     */
    public void putPending(long tenantId, String deviceIdentification,
                           DeviceSubscribeEventType eventType, int expires) {
        if (expires <= 0) {
            throw new IllegalArgumentException("expires must be positive");
        }
        Duration ttl = Duration.ofSeconds(Math.multiplyExact((long) expires, 2L));
        store.put(buildPendingKey(tenantId, deviceIdentification, eventType, ttl),
                PENDING_MARKER, ttl);
    }

    /**
     * Redis 明确未命中才返回 false；读取故障继续向上传播并阻止重新订阅。
     */
    public boolean hasPending(long tenantId, String deviceIdentification,
                              DeviceSubscribeEventType eventType) {
        return store.get(buildPendingKey(
                tenantId, deviceIdentification, eventType, KEY_ONLY_EXPIRE)) != null;
    }

    public void removePending(long tenantId, String deviceIdentification,
                              DeviceSubscribeEventType eventType) {
        store.remove(buildPendingKey(tenantId, deviceIdentification, eventType, KEY_ONLY_EXPIRE));
    }

    private static String buildLookupKey(long tenantId, String deviceIdentification,
                                         DeviceSubscribeEventType eventType) {
        Objects.requireNonNull(eventType, "eventType");
        return DeviceSubscribeCacheKeyBuilder.build(
                tenantId, deviceIdentification, eventType.getLogicalValue(), KEY_ONLY_EXPIRE).getKey();
    }

    private static String buildPendingKey(long tenantId, String deviceIdentification,
                                          DeviceSubscribeEventType eventType, Duration expire) {
        Objects.requireNonNull(eventType, "eventType");
        return DeviceSubscribeCacheKeyBuilder.buildPending(
                tenantId, deviceIdentification, eventType.getLogicalValue(), expire).getKey();
    }

    private static DeviceSubscribeDialog toDialog(Object rawValue) {
        if (rawValue instanceof DeviceSubscribeDialog dialog) {
            return dialog;
        }
        DeviceSubscribeDialog converted = BeanPlusUtil.toBeanIgnoreError(
                rawValue, DeviceSubscribeDialog.class);
        if (converted == null) {
            throw new IllegalStateException("cached dialog cannot be deserialized");
        }
        return converted;
    }

    private static void validateDialog(DeviceSubscribeDialog dialog) {
        requireText(dialog.getDeviceIdentification(), "dialog.deviceIdentification");
        DeviceSubscribeEventType eventType = DeviceSubscribeEventType.fromLogicalValue(dialog.getEventType());
        requireText(dialog.getCallId(), "dialog.callId");
        requireText(dialog.getFromTag(), "dialog.fromTag");
        if (dialog.getCseq() <= 0) {
            throw new IllegalArgumentException("dialog.cseq must be positive");
        }
        if (dialog.getExpires() <= 0) {
            throw new IllegalArgumentException("dialog.expires must be positive");
        }
        Instant subscribedAt = requireInstant(dialog.getSubscribedAt(), "dialog.subscribedAt");
        Instant expiresAt = requireInstant(dialog.getExpiresAt(), "dialog.expiresAt");
        if (!expiresAt.isAfter(subscribedAt)) {
            throw new IllegalArgumentException("dialog.expiresAt must be after dialog.subscribedAt");
        }
        if (dialog.getFailureCount() < 0) {
            throw new IllegalArgumentException("dialog.failureCount must not be negative");
        }
        if (eventType == DeviceSubscribeEventType.MOBILE_POSITION
                && dialog.getInterval() != null && dialog.getInterval() <= 0) {
            throw new IllegalArgumentException("dialog.interval must be positive for MobilePosition");
        }
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }

    private static Instant requireInstant(String value, String name) {
        requireText(value, name);
        try {
            return Instant.parse(value);
        } catch (DateTimeParseException invalidInstant) {
            throw new IllegalArgumentException(name + " must be an ISO-8601 Instant", invalidInstant);
        }
    }

    interface Store {
        void put(String key, Object value, Duration ttl);

        Object get(String key);

        void remove(String key);
    }

    /**
     * 走通用 {@link CachePlusOps}，不直连 RedisTemplate、不写 Lua。
     *
     * <p>TTL 由 {@link CacheKey} 携带：非 null 时 {@code set} 会一并设置过期；
     * 传 null 表示不改动过期时间。<b>不要传 {@link Duration#ZERO}</b>，那会被当成
     * {@code EXPIRE key 0} 直接删除。</p>
     */
    private static final class RedisStore implements Store {
        private final CachePlusOps cachePlusOps;

        private RedisStore(CachePlusOps cachePlusOps) {
            this.cachePlusOps = Objects.requireNonNull(cachePlusOps, "cachePlusOps");
        }

        @Override
        public void put(String key, Object value, Duration ttl) {
            cachePlusOps.set(new CacheKey(key, ttl), value);
        }

        @Override
        public Object get(String key) {
            CacheResult<Object> result = cachePlusOps.get(key);
            if (result == null) {
                throw new IllegalStateException("Redis returned no CacheResult for key: " + key);
            }
            return result.getRawValue();
        }

        @Override
        public void remove(String key) {
            cachePlusOps.del(key);
        }
    }
}
