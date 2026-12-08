package com.mqttsnet.thinglinks.video.architecture;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 冻结 Lua 与裸 RedisTemplate 的使用面。
 *
 * <p>这条测试<b>不主张去掉现有的 Lua</b>。`18-Manager拆解评估.md` 的结论是：
 * 三个大 Manager 之所以要 Lua，是因为它们承担了本不该由缓存层承担的职责
 * （会话状态只活在 Redis、跨进程恢复在缓存层自己实现了一遍调度器、状态机迁移靠 CAS），
 * <b>按清单机械去掉 Lua 只会让它们更难维护</b>。真正的解是改设计，那是另一个项目。</p>
 *
 * <p>本测试守的是另一件事：<b>不让 Lua 悄悄扩散到新的类里。</b>
 * 现有的每一处都有记录在案的理由（见下面的白名单注释）；
 * 新增一个用 Lua 或裸 RedisTemplate 的类，就必须在这里显式登记并写清理由——
 * 逼着写理由，是为了下一个人不会又"照着旁边那个类的写法"再加一处。</p>
 *
 * @author mqttsnet
 */
class RedisLuaFootprintTest {

    private static final Path VIDEO_ROOT = Path.of("..").toAbsolutePath().normalize();

    /**
     * 允许出现 {@code redis.call} 的类，以及各自的理由。
     *
     * <ul>
     *   <li>{@code AudioBroadcastManager} / {@code CascadeRecordQueryManager} /
     *       {@code CatalogSyncManager} —— 会话状态与跨进程恢复都压在缓存层，
     *       状态机迁移靠 CAS。属于 `18` 号文档「改设计」的范围，不是去 Lua 能解决的。</li>
     *   <li>{@code VideoNestedSafeRedisDistributedLock} —— 基础设施，
     *       `16` 的 RDL-008 已明确列为例外。</li>
     *   <li>{@code SendRtpInfoManager} —— 只有一处，要的是<b>原始 HSCAN 游标</b>，
     *       好在多次调用之间续着分页扫。Spring 的 {@code opsForHash().scan()}
     *       返回自动迭代的 Cursor，不暴露原始游标，所以换不掉。</li>
     * </ul>
     */
    private static final Set<String> LUA_ALLOWED = Set.of(
            "AudioBroadcastManager",
            "CascadeRecordQueryManager",
            "CatalogSyncManager",
            "VideoNestedSafeRedisDistributedLock",
            "SendRtpInfoManager");

    /**
     * 允许直接持有 {@code RedisTemplate} / {@code RedisCallback} 的类。
     *
     * <p>业务代码应当走 {@code CachePlusOps}：它统一了序列化与 key 构造。
     * 下面这些要么是基础设施，要么需要 {@code CachePlusOps} 没有封装的原语。</p>
     */
    private static final Set<String> TEMPLATE_ALLOWED = Set.of(
            "VideoNestedSafeRedisLockConfiguration",
            "VideoNestedSafeRedisDistributedLock",
            "CascadeRecordQueryManager",
            "SendRtpInfoManager",
            "DeviceSubscribeManager",
            "AudioBroadcastManager",
            "CatalogSyncManager",
            "ZlmHookCredentialManager");

    @Test
    void luaStaysWithinTheRecordedSet() throws IOException {
        Set<String> actual = scanFor("redis.call");

        assertEquals(new TreeSet<>(LUA_ALLOWED), new TreeSet<>(actual),
                "Lua 使用面变了。新增的类必须在 LUA_ALLOWED 里登记并写明为什么非 Lua 不可；"
                        + "去掉的类请同时从白名单移除，别让白名单变成许愿池");
    }

    @Test
    void rawRedisTemplateStaysWithinTheRecordedSet() throws IOException {
        Set<String> actual = scanFor("RedisTemplate", "RedisCallback");

        assertEquals(new TreeSet<>(TEMPLATE_ALLOWED), new TreeSet<>(actual),
                "裸 RedisTemplate 使用面变了。业务代码应走 CachePlusOps——"
                        + "它统一了序列化与 key 构造，绕过去就会出现同一把 key 两种序列化的情况");
    }

    @Test
    void scanActuallyReachesTheSources() throws IOException {
        // 防止本测试自己失效：路径写错时 scanFor 会返回空集，
        // 而空集恰好也能让上面两条在白名单为空时通过。
        assertTrue(Files.isDirectory(VIDEO_ROOT.resolve("thinglinks-video-biz")),
                "源码根路径假设已失效: " + VIDEO_ROOT);
        assertTrue(scanFor("redis.call").size() >= 3, "扫描没有命中预期数量的源文件，路径假设可能已变");
    }

    private Set<String> scanFor(String... needles) throws IOException {
        Set<String> hits = new TreeSet<>();
        try (Stream<Path> modules = Files.list(VIDEO_ROOT)) {
            for (Path module : modules.filter(Files::isDirectory).toList()) {
                Path main = module.resolve("src/main/java");
                if (!Files.isDirectory(main)) {
                    continue;
                }
                try (Stream<Path> files = Files.walk(main)) {
                    for (Path file : files.filter(p -> p.toString().endsWith(".java")).toList()) {
                        String text = Files.readString(file);
                        for (String needle : needles) {
                            if (text.contains(needle)) {
                                String name = file.getFileName().toString();
                                hits.add(name.substring(0, name.length() - ".java".length()));
                                break;
                            }
                        }
                    }
                }
            }
        }
        return hits;
    }
}
