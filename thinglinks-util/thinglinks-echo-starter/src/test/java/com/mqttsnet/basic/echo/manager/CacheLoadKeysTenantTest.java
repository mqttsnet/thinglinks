package com.mqttsnet.basic.echo.manager;

import com.mqttsnet.basic.context.ContextUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.Serializable;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

/**
 * 回显缓存的键必须按租户分开。
 *
 * <p>字典是「平台默认 + 租户覆盖」两层：{@code def_dict} 存平台文案，
 * {@code base_dict} 存租户改过的，取数时后者覆盖前者。而字典键跨租户完全一样
 * （都是 {@code LINK_DEVICE_STATUS###1} 这种字面量），所以键里不带租户的话，
 * 先查的租户会把自己的叫法写进缓存，后查的租户直接命中——拿到别人的文案，
 * 结构完全正常，谁都看不出取错了。
 *
 * @author mqttsnet
 * @date 2026-08-18
 */
class CacheLoadKeysTenantTest {

    private static final Set<Serializable> SAME_KEYS = Set.of("LINK_DEVICE_STATUS###1");

    @AfterEach
    void tearDown() {
        ContextUtil.remove();
    }

    private static CacheLoadKeys keyOf(Long tenantId, Set<Serializable> keys) {
        ContextUtil.setTenantId(tenantId);
        LoadKey loadKey = new LoadKey();
        loadKey.setApi("dictFacadeImpl");
        return new CacheLoadKeys(loadKey, null, keys);
    }

    @Test
    void 同一字典键在不同租户下不是同一个缓存项() {
        CacheLoadKeys tenantOne = keyOf(1L, SAME_KEYS);
        CacheLoadKeys tenantTwo = keyOf(483305815051076198L, SAME_KEYS);

        assertNotEquals(tenantOne, tenantTwo,
                "键里没带租户，租户 A 改过的字典文案会被租户 B 命中");
        assertNotEquals(tenantOne.hashCode(), tenantTwo.hashCode(),
                "hashCode 不区分租户，两个租户会落进同一个桶并被 equals 判为相同");
    }

    @Test
    void 同租户同键仍然命中同一个缓存项() {
        assertEquals(keyOf(1L, SAME_KEYS), keyOf(1L, Set.of("LINK_DEVICE_STATUS###1")),
                "同租户同键必须判等，否则缓存永远不命中，等于白开");
        assertEquals(keyOf(1L, SAME_KEYS).hashCode(),
                keyOf(1L, Set.of("LINK_DEVICE_STATUS###1")).hashCode());
    }

    @Test
    void 同租户不同键不是同一个缓存项() {
        assertNotEquals(keyOf(1L, SAME_KEYS), keyOf(1L, Set.of("LINK_DEVICE_STATUS###2")));
    }

    /** 字典名称按语言返回不同的翻译，中文用户先查过之后，英文用户不能命中中文的缓存 */
    @Test
    void 同一字典键在不同语言下不是同一个缓存项() {
        ContextUtil.setLocale("zh-CN");
        CacheLoadKeys chinese = keyOf(1L, SAME_KEYS);
        ContextUtil.setLocale("en-US");
        CacheLoadKeys english = keyOf(1L, SAME_KEYS);

        assertNotEquals(chinese, english, "键里没带语言，先访问的语言会被其他语言的用户命中");
        assertEquals(english, keyOf(1L, SAME_KEYS), "同一语言必须命中同一个缓存项");
    }

    /** 无租户上下文（如定时任务）走平台默认字典，不能和某个具体租户混用同一份缓存 */
    @Test
    void 无租户与有租户不是同一个缓存项() {
        ContextUtil.remove();
        LoadKey loadKey = new LoadKey();
        loadKey.setApi("dictFacadeImpl");
        CacheLoadKeys noTenant = new CacheLoadKeys(loadKey, null, SAME_KEYS);

        assertNotEquals(noTenant, keyOf(1L, SAME_KEYS));
    }
}
