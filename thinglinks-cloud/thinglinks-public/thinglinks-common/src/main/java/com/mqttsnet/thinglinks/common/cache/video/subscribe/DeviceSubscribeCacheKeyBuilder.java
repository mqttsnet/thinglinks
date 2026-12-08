package com.mqttsnet.thinglinks.common.cache.video.subscribe;

import com.mqttsnet.basic.base.entity.SuperEntity;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.basic.model.cache.CacheKeyBuilder;
import com.mqttsnet.thinglinks.common.cache.CacheKeyModular;
import com.mqttsnet.thinglinks.common.cache.CacheKeyTable;

import java.time.Duration;
import java.util.Set;

/**
 * 平台发往设备的 SIP SUBSCRIBE dialog 缓存键。
 *
 * <p>键空间由租户、设备国标编号与逻辑事件三者共同隔离。逻辑事件不接受
 * {@code presence} 等 SIP Header 别名，协议映射应留在协议模块。</p>
 */
public final class DeviceSubscribeCacheKeyBuilder implements CacheKeyBuilder {

    private static final Set<String> LOGICAL_EVENTS = Set.of(
            "Catalog", "Alarm", "MobilePosition", "RecordStatus");

    private final Duration expire;
    private final String field;
    private Long tenantId;

    private DeviceSubscribeCacheKeyBuilder(Duration expire, String field) {
        this.expire = expire;
        this.field = field;
    }

    public static CacheKey build(long tenantId, String deviceIdentification,
                                 String logicalEventType, Duration expire) {
        requireTenant(tenantId);
        String device = requireText(deviceIdentification, "deviceIdentification");
        String eventType = requireLogicalEvent(logicalEventType);
        if (expire != null && expire.isNegative()) {
            throw new IllegalArgumentException("expire must not be negative");
        }
        return new DeviceSubscribeCacheKeyBuilder(expire, SuperEntity.ID_FIELD)
                .setTenantId(tenantId)
                .key(device + ":" + eventType);
    }

    /**
     * 首次订阅发送前的独立 pending 标记。该 key 与完整 Dialog 分离，不能被反序列化成
     * 缺少 Call-ID/Tag 的非法 Dialog。
     */
    public static CacheKey buildPending(long tenantId, String deviceIdentification,
                                        String logicalEventType, Duration expire) {
        requireTenant(tenantId);
        String device = requireText(deviceIdentification, "deviceIdentification");
        String eventType = requireLogicalEvent(logicalEventType);
        if (expire != null && expire.isNegative()) {
            throw new IllegalArgumentException("expire must not be negative");
        }
        return new DeviceSubscribeCacheKeyBuilder(expire, "pending")
                .setTenantId(tenantId)
                .key(device + ":" + eventType);
    }

    private static void requireTenant(long tenantId) {
        if (tenantId <= 0) {
            throw new IllegalArgumentException("tenantId must be positive");
        }
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }

    private static String requireLogicalEvent(String logicalEventType) {
        String eventType = requireText(logicalEventType, "logicalEventType");
        if (!LOGICAL_EVENTS.contains(eventType)) {
            throw new IllegalArgumentException("unsupported logicalEventType: " + logicalEventType);
        }
        return eventType;
    }

    @Override
    public DeviceSubscribeCacheKeyBuilder setTenantId(Long tenantId) {
        this.tenantId = tenantId;
        return this;
    }

    @Override
    public String getTenant() {
        if (this.tenantId == null || this.tenantId <= 0) {
            // 与工厂方法的 requireTenant 是纵深防御：工厂方法先失败、错误信息更具体，
            // 这里兜住任何绕过工厂方法的构造路径。缺租户段的 key 会跨租户可见。
            throw new IllegalStateException(
                    "DeviceSubscribeCacheKeyBuilder is tenant-scoped but no tenant is bound");
        }
        return String.valueOf(this.tenantId);
    }

    @Override
    public String getTable() {
        return CacheKeyTable.Video.DEVICE_SUBSCRIBE_DIALOG;
    }

    @Override
    public String getModular() {
        return CacheKeyModular.VIDEO;
    }

    @Override
    public String getField() {
        return field;
    }

    @Override
    public ValueType getValueType() {
        return ValueType.obj;
    }

    @Override
    public Duration getExpire() {
        return expire;
    }
}
