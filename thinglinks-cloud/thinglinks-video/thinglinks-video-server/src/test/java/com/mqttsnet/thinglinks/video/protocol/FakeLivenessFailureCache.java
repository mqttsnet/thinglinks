package com.mqttsnet.thinglinks.video.protocol;

import com.mqttsnet.basic.cache.repository.CachePlusOps;
import com.mqttsnet.basic.model.cache.CacheHashKey;
import org.mockito.Answers;
import org.mockito.Mockito;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/**
 * 带状态的 {@link CachePlusOps} 替身——累加进去多少，下次就能读到多少。
 *
 * <p>存活探测的全部行为都压在「上一轮累计到几了」上：累加、探通清零、够阈值才写库。
 * 用普通打桩固定返回值验证不了这条链，必须让读写真的连起来。
 *
 * <p>没有用逐方法 {@code doAnswer().when()}：{@code CachePlusOps} 的 {@code hSet/del} 等
 * 都是 varargs 方法（{@code boolean... cacheNullValues}），而生产代码一个可变参数都不传，
 * 匹配器数量与「零个可变参数」对不齐，打桩会静默失效。直接在默认 Answer 上按方法名分派更稳。
 *
 * <p>Key 用 {@code key + "#" + field} 拼，正是要让不同租户、不同设备天然落在不同槽位——
 * 跨租户互相清零那个缺陷，在这里应当表现为测试失败而不是悄悄通过。
 *
 * @author mqttsnet
 */
final class FakeLivenessFailureCache {

    private final Map<String, Long> counters = Collections.synchronizedMap(new HashMap<>());

    /** 记录被续期过的 Hash Key，用来验证累加之后确实续了期 */
    private final Map<String, Integer> expireCalls = Collections.synchronizedMap(new HashMap<>());

    /** 记录发布到 Redis 的消息：频道 → 消息体列表 */
    private final Map<String, java.util.List<String>> published =
            Collections.synchronizedMap(new HashMap<>());

    CachePlusOps mock() {
        return Mockito.mock(CachePlusOps.class, invocation -> {
            Object[] args = invocation.getArguments();
            switch (invocation.getMethod().getName()) {
                case "hIncrBy" -> {
                    CacheHashKey key = (CacheHashKey) args[0];
                    long increment = ((Number) args[1]).longValue();
                    synchronized (counters) {
                        long next = counters.getOrDefault(slot(key), 0L) + increment;
                        counters.put(slot(key), next);
                        return next;
                    }
                }
                case "hDel" -> {
                    if (args[0] instanceof CacheHashKey key) {
                        return counters.remove(slot(key)) == null ? 0L : 1L;
                    }
                    return 0L;
                }
                case "expire" -> {
                    if (args[0] instanceof CacheHashKey key) {
                        expireCalls.merge(key.getKey(), 1, Integer::sum);
                    }
                    return Boolean.TRUE;
                }
                case "publish" -> {
                    published.computeIfAbsent(String.valueOf(args[0]),
                            ignored -> Collections.synchronizedList(new java.util.ArrayList<>()))
                            .add(String.valueOf(args[1]));
                    return null;
                }
                default -> {
                    return Answers.RETURNS_DEFAULTS.answer(invocation);
                }
            }
        });
    }

    /** Hash 的一个槽位：同一把 Hash 下按 field 区分，field 为空时退化为整把 Hash */
    private static String slot(CacheHashKey key) {
        return key.getKey() + "#" + (key.getField() == null ? "" : key.getField());
    }

    long counterOf(String redisKey, String field) {
        return counters.getOrDefault(redisKey + "#" + field, 0L);
    }

    int distinctSlots() {
        return counters.size();
    }

    int expireCallCount() {
        return expireCalls.values().stream().mapToInt(Integer::intValue).sum();
    }

    java.util.List<String> publishedTo(String channel) {
        return published.getOrDefault(channel, java.util.List.of());
    }

    boolean isEmpty() {
        return counters.isEmpty();
    }
}
