package com.mqttsnet.thinglinks.video.manager.hook;

import com.alibaba.fastjson2.JSON;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.model.cache.CacheHashKey;
import com.mqttsnet.basic.model.cache.CacheKeyBuilder;
import com.mqttsnet.thinglinks.common.cache.video.media.MediaServerHookCredentialCacheKeyBuilder;
import com.mqttsnet.thinglinks.video.cache.ZlmHookCredentialCacheVO;
import com.mqttsnet.thinglinks.video.enumeration.hook.ZlmHookCredentialStatus;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertFalse;

class ZlmHookCredentialContractTest {

    @AfterEach
    void clearContext() {
        ContextUtil.remove();
    }

    @Test
    void credentialCacheUsesOneGlobalPersistentHashAndExactMediaField() {
        String previousPrefix = CacheKeyBuilder.Key.getPrefix();
        CacheKeyBuilder.Key.setPrefix("lc");
        ContextUtil.setTenantId(999L);
        try {
            CacheHashKey hash = MediaServerHookCredentialCacheKeyBuilder.builder();
            CacheHashKey field = MediaServerHookCredentialCacheKeyBuilder.builder("zlm-a@tenant-41");

            assertEquals("lc:video:def_media_server_hook_credential:id:string:credentials",
                    hash.getKey());
            assertEquals(hash.getKey(), field.getKey());
            assertEquals("zlm-a@tenant-41", field.getField());
            // 常驻 = 不设过期 = getExpire() 返回 null。
            // 这里原来断言的是 Duration.ZERO，那不是"永不过期"：BaseRedis.setExpire 只判 != null，
            // ZERO 会被下发成 `EXPIRE key 0`，等于写完立刻把整把 Hash 删掉。
            assertNull(hash.getExpire());
            assertFalse(hash.getKey().contains(":999:"));
        } finally {
            CacheKeyBuilder.Key.setPrefix(previousPrefix);
        }
    }

    @Test
    void serializedCredentialContainsOnlyTheFrozenNonSecretFields() {
        ZlmHookCredentialCacheVO credential = ZlmHookCredentialCacheVO.builder()
                .mediaIdentification("zlm-a")
                .tenantId(41L)
                .createdOrgId(4101L)
                .hookTokenVerifier("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa")
                .status(ZlmHookCredentialStatus.ACTIVE)
                .updatedAt(1000L)
                .build();

        String json = JSON.toJSONString(credential);
        var object = JSON.parseObject(json);

        assertEquals(Set.of("mediaIdentification", "tenantId", "createdOrgId",
                        "hookTokenVerifier", "status", "updatedAt"), object.keySet());
        assertFalse(json.toLowerCase(java.util.Locale.ROOT).contains("secret"));
        assertFalse(json.toLowerCase(java.util.Locale.ROOT).contains("password"));
        assertFalse(credential.toString().contains(credential.getHookTokenVerifier()));
    }
}
