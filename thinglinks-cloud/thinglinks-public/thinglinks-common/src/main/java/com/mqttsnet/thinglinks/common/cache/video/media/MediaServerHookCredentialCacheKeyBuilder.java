package com.mqttsnet.thinglinks.common.cache.video.media;

import com.mqttsnet.basic.base.entity.SuperEntity;
import com.mqttsnet.basic.model.cache.CacheHashKey;
import com.mqttsnet.basic.model.cache.CacheKeyBuilder;
import com.mqttsnet.thinglinks.common.cache.CacheKeyModular;
import com.mqttsnet.thinglinks.common.cache.CacheKeyTable;

import java.time.Duration;

/** Global persistent Hash for per-ZLM derived Hook credentials. */
public final class MediaServerHookCredentialCacheKeyBuilder implements CacheKeyBuilder {

    private static final String HASH_BUCKET = "credentials";

    private MediaServerHookCredentialCacheKeyBuilder() {
    }

    public static CacheHashKey builder() {
        return new MediaServerHookCredentialCacheKeyBuilder().hashKey(HASH_BUCKET);
    }

    public static CacheHashKey builder(String mediaIdentification) {
        return new MediaServerHookCredentialCacheKeyBuilder()
                .hashFieldKey(requireMediaIdentification(mediaIdentification), HASH_BUCKET);
    }

    private static String requireMediaIdentification(String mediaIdentification) {
        if (mediaIdentification == null || mediaIdentification.isBlank()
                || !mediaIdentification.equals(mediaIdentification.strip())
                || mediaIdentification.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("mediaIdentification must be a strict non-blank value");
        }
        return mediaIdentification;
    }

    @Override
    public String getTenant() {
        return null;
    }

    @Override
    public String getTable() {
        return CacheKeyTable.Video.MEDIA_SERVER_HOOK_CREDENTIAL;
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
        return ValueType.string;
    }

    @Override
    public Duration getExpire() {
        // 本 key 目前只被 Lua 脚本 / 字符串模式访问，不经过 setExpire，所以 ZERO 暂时无害。
        // 但仍然改成 null：ZERO 会被 BaseRedis.setExpire 下发成 `EXPIRE key 0` 而立刻删 key，
        // 一旦将来有人改用 hSet(CacheHashKey) 就会踩到。null 才表示不设过期。
        return null;
    }
}
