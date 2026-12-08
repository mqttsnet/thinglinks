package com.mqttsnet.thinglinks.common.cache.video;

import com.mqttsnet.basic.model.cache.CacheKeyBuilder;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * 租户级 key builder 在没有绑定租户时必须 fail-fast。
 *
 * <p>不 fail-fast 的两种降级都会把数据写到跨租户可见的地方：
 * {@code getTenant()} 返回 {@code null} 会被 {@link CacheKeyBuilder} 当成
 * 「有意的全局缓存」而直接省略租户段；返回 {@code "null"} 字面量则让所有
 * 缺上下文的调用挤进同一个租户空间。两种都不报错。
 *
 * <p>本用例遍历整个 {@code common.cache.video} 包，所以今后新增的 builder
 * 漏了这道防护同样会红，不依赖有人记得回来补测试。
 */
@DisplayName("租户级 key builder 的 fail-fast 契约")
class VideoTenantScopedKeyBuilderContractTest {

    private static final String PACKAGE = "com.mqttsnet.thinglinks.common.cache.video";

    @Test
    @DisplayName("每个租户级 builder 在租户为空或非正数时都抛异常")
    void everyTenantScopedBuilderRejectsAnEmptyTenant() throws Exception {
        List<Class<?>> builders = scanBuilders();
        assertFalse(builders.isEmpty(), "没扫到任何 builder，说明扫描逻辑坏了");

        List<String> offenders = new ArrayList<>();
        int checked = 0;
        for (Class<?> type : builders) {
            Field tenantField = tenantField(type);
            if (tenantField == null) {
                // 没有 tenantId 字段的是有意全局的 builder，不在本契约范围内
                continue;
            }
            checked++;
            for (Long empty : new Long[]{null, 0L, -1L}) {
                if (!rejects(type, tenantField, empty)) {
                    offenders.add(type.getSimpleName() + " 接受了 tenantId=" + empty);
                }
            }
        }

        assertTrue(checked > 0, "没有找到任何带 tenantId 的 builder");
        if (!offenders.isEmpty()) {
            fail("以下租户级 builder 缺少 fail-fast，会静默生成跨租户 key:\n  "
                    + String.join("\n  ", offenders));
        }
    }

    @Test
    @DisplayName("绑定了正常租户时照常返回租户段")
    void boundTenantStillResolves() throws Exception {
        int verified = 0;
        for (Class<?> type : scanBuilders()) {
            Field tenantField = tenantField(type);
            if (tenantField == null) {
                continue;
            }
            Object builder = instantiate(type);
            if (builder == null) {
                continue;
            }
            markTenantScoped(type, builder);
            tenantField.setAccessible(true);
            tenantField.set(builder, 11L);
            Method getTenant = type.getMethod("getTenant");
            Object tenant = getTenant.invoke(builder);
            assertTrue("11".equals(tenant),
                    type.getSimpleName() + " 绑定租户 11 后返回了 " + tenant);
            verified++;
        }
        assertTrue(verified > 0, "没有验证到任何 builder");
    }

    // ---- helpers ----

    /** 用 tenantId 字段区分租户级与有意全局的 builder。 */
    private static Field tenantField(Class<?> type) {
        for (Field f : type.getDeclaredFields()) {
            if ("tenantId".equals(f.getName()) && Long.class.equals(f.getType())) {
                return f;
            }
        }
        return null;
    }

    private static boolean rejects(Class<?> type, Field tenantField, Long value) throws Exception {
        Object builder = instantiate(type);
        if (builder == null) {
            return true;
        }
        markTenantScoped(type, builder);
        tenantField.setAccessible(true);
        tenantField.set(builder, value);
        try {
            type.getMethod("getTenant").invoke(builder);
            return false;
        } catch (Exception expected) {
            return true;
        }
    }

    /**
     * 少数 builder 同时承载租户级与有意全局两种 key（如
     * {@code AudioBroadcastSessionCacheKeyBuilder.buildTenantRegistry}），
     * 用一个 {@code tenantScoped} 标记区分。本契约只约束租户级那条路径，
     * 所以反射构造后先把标记打开。
     */
    private static void markTenantScoped(Class<?> type, Object builder) throws Exception {
        for (Field f : type.getDeclaredFields()) {
            if ("tenantScoped".equals(f.getName())
                    && (f.getType() == boolean.class || f.getType() == Boolean.class)) {
                f.setAccessible(true);
                f.set(builder, Boolean.TRUE);
                return;
            }
        }
    }

    private static Object instantiate(Class<?> type) throws Exception {
        for (var ctor : type.getDeclaredConstructors()) {
            try {
                ctor.setAccessible(true);
                return ctor.newInstance(new Object[ctor.getParameterCount()]);
            } catch (Exception ignored) {
                // 构造器对 null 入参有校验时换下一个
            }
        }
        return null;
    }

    private static List<Class<?>> scanBuilders() throws Exception {
        List<Class<?>> found = new ArrayList<>();
        // 必须遍历全部同名根：本测试类自己也在这个包下，只取第一个会命中
        // test-classes 那份，那里一个 builder 都没有。
        var roots = Thread.currentThread().getContextClassLoader()
                .getResources(PACKAGE.replace('.', '/'));
        while (roots.hasMoreElements()) {
            collect(new File(roots.nextElement().toURI()), PACKAGE, found);
        }
        return found;
    }

    private static void collect(File dir, String pkg, List<Class<?>> out) throws Exception {
        File[] entries = dir.listFiles();
        if (entries == null) {
            return;
        }
        for (File entry : entries) {
            if (entry.isDirectory()) {
                collect(entry, pkg + "." + entry.getName(), out);
            } else if (entry.getName().endsWith("CacheKeyBuilder.class")) {
                Class<?> type = Class.forName(pkg + "." + entry.getName().replace(".class", ""));
                if (CacheKeyBuilder.class.isAssignableFrom(type)
                        && !Modifier.isAbstract(type.getModifiers())) {
                    out.add(type);
                }
            }
        }
    }
}
