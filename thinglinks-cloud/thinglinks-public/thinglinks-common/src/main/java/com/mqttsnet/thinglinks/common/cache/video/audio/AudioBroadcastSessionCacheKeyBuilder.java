package com.mqttsnet.thinglinks.common.cache.video.audio;

import com.mqttsnet.basic.base.entity.SuperEntity;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.basic.model.cache.CacheHashKey;
import com.mqttsnet.basic.model.cache.CacheKeyBuilder;
import com.mqttsnet.thinglinks.common.cache.CacheKeyModular;
import com.mqttsnet.thinglinks.common.cache.CacheKeyTable;

import java.time.Duration;

/**
 * 租户级语音对讲通道、会话与一次性发布凭据 verifier 状态缓存键。
 */
public final class AudioBroadcastSessionCacheKeyBuilder implements CacheKeyBuilder {

    private final String table;
    private final Duration expire;
    private final ValueType valueType;
    /**
     * 作用域标记。本类同时承载两种 key：绝大多数是租户级，
     * 而 {@link #buildTenantRegistry()} 是有意全局的全租户注册表。
     * <p>用显式标记而不是"tenantId 是否为 null"来区分：后者无法分辨
     * "有意全局"和"漏装租户上下文"，而这两者的后果完全不同。
     */
    private final boolean tenantScoped;
    private Long tenantId;

    private AudioBroadcastSessionCacheKeyBuilder(String table, Duration expire, ValueType valueType,
                                                 boolean tenantScoped) {
        this.table = table;
        this.expire = expire;
        this.valueType = valueType;
        this.tenantScoped = tenantScoped;
    }

    public static CacheKey buildChannel(String deviceIdentification, String channelIdentification) {
        return buildChannel(requireTenant(ContextUtil.getTenantId()),
                deviceIdentification, channelIdentification);
    }

    public static CacheKey buildChannel(long tenantId, String deviceIdentification,
                                        String channelIdentification) {
        return builder(CacheKeyTable.Video.AUDIO_BROADCAST_CHANNEL,
                Duration.ofSeconds(20), ValueType.string, tenantId)
                .key(component(deviceIdentification, "deviceIdentification") + ":"
                        + component(channelIdentification, "channelIdentification"));
    }

    public static CacheKey buildDevice(String deviceIdentification) {
        return buildDevice(requireTenant(ContextUtil.getTenantId()), deviceIdentification);
    }

    public static CacheKey buildDevice(long tenantId, String deviceIdentification) {
        return builder(CacheKeyTable.Video.AUDIO_BROADCAST_DEVICE,
                Duration.ofSeconds(20), ValueType.string, tenantId)
                .key(requireText(deviceIdentification, "deviceIdentification"));
    }

    public static CacheKey buildSession(String sessionId) {
        return buildSession(requireTenant(ContextUtil.getTenantId()), sessionId);
    }

    public static CacheKey buildSession(long tenantId, String sessionId) {
        return builder(CacheKeyTable.Video.AUDIO_BROADCAST_SESSION,
                Duration.ofSeconds(20), ValueType.obj, tenantId)
                .key(sessionId);
    }

    public static CacheKey buildPublishToken(String sessionId) {
        return buildPublishToken(requireTenant(ContextUtil.getTenantId()), sessionId);
    }

    public static CacheKey buildPublishToken(long tenantId, String sessionId) {
        return builder(CacheKeyTable.Video.AUDIO_BROADCAST_PUBLISH_TOKEN,
                Duration.ofSeconds(60), ValueType.string, tenantId)
                .key(sessionId);
    }

    public static CacheKey buildPlay(long tenantId, String playCallId) {
        return builder(CacheKeyTable.Video.AUDIO_BROADCAST_PLAY,
                Duration.ofSeconds(20), ValueType.string, tenantId)
                .key(component(playCallId, "playCallId"));
    }

    public static CacheKey buildNotify(long tenantId, String deviceIdentification,
                                       long broadcastSn) {
        if (broadcastSn <= 0L) {
            throw new IllegalArgumentException("broadcastSn must be positive");
        }
        return builder(CacheKeyTable.Video.AUDIO_BROADCAST_NOTIFY,
                Duration.ofSeconds(20), ValueType.string, tenantId)
                .key(component(deviceIdentification, "deviceIdentification") + ":" + broadcastSn);
    }

    public static CacheKey buildCall(long tenantId, String inviteCallId) {
        return builder(CacheKeyTable.Video.AUDIO_BROADCAST_CALL,
                Duration.ofSeconds(20), ValueType.string, tenantId)
                .key(component(inviteCallId, "inviteCallId"));
    }

    public static CacheKey buildSender(long tenantId, String mediaIdentification, String ssrc) {
        return builder(CacheKeyTable.Video.AUDIO_BROADCAST_SENDER,
                Duration.ofSeconds(20), ValueType.string, tenantId)
                .key(component(mediaIdentification, "mediaIdentification") + ":"
                        + component(ssrc, "ssrc"));
    }

    public static CacheKey buildSequence(long tenantId) {
        return builder(CacheKeyTable.Video.AUDIO_BROADCAST_SEQUENCE,
                null, ValueType.string, tenantId).key("tenant");
    }

    /**
     * 全租户注册表。**有意全局**：它的用途就是列出有活跃会话的租户，
     * 带租户段就退化成"每个租户一份只含自己的表"，恢复扫描将无从下手。
     */
    public static CacheHashKey buildTenantRegistry() {
        return new AudioBroadcastSessionCacheKeyBuilder(
                CacheKeyTable.Video.AUDIO_BROADCAST_TENANTS,
                null, ValueType.string, false).hashKey("tenants");
    }

    public static CacheHashKey buildRecovery(long tenantId) {
        return builder(CacheKeyTable.Video.AUDIO_BROADCAST_RECOVERY,
                null, ValueType.string, tenantId).hashKey("sessions");
    }

    /** Raw Redis ZSet key; CacheKey carries the platform key namespace only. */
    public static CacheKey buildDue(long tenantId) {
        return builder(CacheKeyTable.Video.AUDIO_BROADCAST_DUE,
                null, ValueType.string, tenantId).key("sessions");
    }

    private static AudioBroadcastSessionCacheKeyBuilder builder(String table, Duration expire, ValueType valueType) {
        return builder(table, expire, valueType, requireTenant(ContextUtil.getTenantId()));
    }

    private static AudioBroadcastSessionCacheKeyBuilder builder(String table, Duration expire,
                                                                 ValueType valueType, long tenantId) {
        return new AudioBroadcastSessionCacheKeyBuilder(table, expire, valueType, true)
                .setTenantId(tenantId);
    }

    private static long requireTenant(Long tenantId) {
        if (tenantId == null || tenantId <= 0L) {
            throw new IllegalStateException("positive tenant context is required");
        }
        return tenantId;
    }

    private static String component(String value, String name) {
        String text = requireText(value, name);
        return text.length() + ":" + text;
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }

    @Override
    public AudioBroadcastSessionCacheKeyBuilder setTenantId(Long tenantId) {
        this.tenantId = tenantId;
        return this;
    }

    @Override
    public String getTenant() {
        if (!this.tenantScoped) {
            // 有意全局，见 buildTenantRegistry
            return null;
        }
        if (this.tenantId == null || this.tenantId <= 0) {
            // 与工厂方法的 requireTenant 是纵深防御：工厂方法先失败、错误信息更具体，
            // 这里兜住任何绕过工厂方法的构造路径。缺租户段的 key 会跨租户可见。
            throw new IllegalStateException(
                    "AudioBroadcastSessionCacheKeyBuilder is tenant-scoped but no tenant is bound");
        }
        return String.valueOf(this.tenantId);
    }

    @Override
    public String getTable() {
        return table;
    }

    @Override
    public String getModular() {
        return CacheKeyModular.VIDEO;
    }

    @Override
    public String getField() {
        return SuperEntity.ID_FIELD;
    }

    @Override
    public ValueType getValueType() {
        return valueType;
    }

    @Override
    public Duration getExpire() {
        return expire;
    }
}
