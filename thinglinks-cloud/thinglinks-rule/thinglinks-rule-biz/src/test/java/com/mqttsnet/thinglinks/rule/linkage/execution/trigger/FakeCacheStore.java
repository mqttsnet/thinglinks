package com.mqttsnet.thinglinks.rule.linkage.execution.trigger;

import com.mqttsnet.basic.cache.redis2.CacheResult;
import com.mqttsnet.basic.cache.repository.CachePlusOps;
import com.mqttsnet.basic.model.cache.CacheKey;
import org.mockito.Answers;
import org.mockito.Mockito;

import java.util.HashMap;
import java.util.Map;

/**
 * 带状态的 {@link CachePlusOps} 替身 —— 写进去什么，下次就能读到什么。
 *
 * <p>边沿触发与持续时长这两道闸的行为全在「上一次写了什么」上，用普通打桩验证不了，
 * 必须让读写真的连起来。
 *
 * <p>没有用逐方法 {@code doAnswer().when()} 打桩：{@code CacheOps} 的 {@code get/set/del}
 * 都是 varargs 方法（{@code boolean... cacheNullValues}），而生产代码一个 varargs 实参都不传，
 * 匹配器数量与「零个可变参数」难以对齐。直接在默认 Answer 上按方法名分派更稳。
 *
 * @author mqttsnet
 */
final class FakeCacheStore {

    /**
     * 存原值而不是 toString：闸门存的是字符串，快照存的是对象，
     * 统一转字符串会让快照读回来时类型对不上，表现是"写了却读不到"。
     */
    private final Map<String, Object> values = java.util.Collections.synchronizedMap(new HashMap<>());

    /** 置 true 后所有读写抛异常，用来验证缓存故障时的兜底方向 */
    private boolean failing;

    CachePlusOps mock() {
        return Mockito.mock(CachePlusOps.class, invocation -> {
            Object[] args = invocation.getArguments();
            switch (invocation.getMethod().getName()) {
                case "get" -> {
                    if (failing) {
                        throw new IllegalStateException("redis down");
                    }
                    CacheKey key = (CacheKey) args[0];
                    return new CacheResult<>(key, values.get(key.getKey()));
                }
                case "set" -> {
                    if (failing) {
                        throw new IllegalStateException("redis down");
                    }
                    values.put(((CacheKey) args[0]).getKey(), args[1]);
                    return null;
                }
                case "incr" -> {
                    if (failing) {
                        throw new IllegalStateException("redis down");
                    }
                    // 真原子:并发下只有一个调用能拿到 1，这正是边沿闸判权的依据
                    String key = ((CacheKey) args[0]).getKey();
                    synchronized (values) {
                        long next = values.containsKey(key)
                                ? Long.parseLong(String.valueOf(values.get(key))) + 1 : 1L;
                        values.put(key, String.valueOf(next));
                        return next;
                    }
                }
                case "expire", "persist" -> {
                    return Boolean.TRUE;
                }
                case "del" -> {
                    if (failing) {
                        throw new IllegalStateException("redis down");
                    }
                    // del(CacheKey...) 的实参会被 Mockito 展开，单个 key 时拿到的是 CacheKey 本身而非数组
                    long removed = 0L;
                    synchronized (values) {
                        for (Object arg : args) {
                            if (arg instanceof CacheKey key) {
                                removed += values.remove(key.getKey()) == null ? 0 : 1;
                            } else if (arg instanceof CacheKey[] keys) {
                                for (CacheKey key : keys) {
                                    removed += values.remove(key.getKey()) == null ? 0 : 1;
                                }
                            }
                        }
                    }
                    return removed;
                }
                default -> {
                    return Answers.RETURNS_DEFAULTS.answer(invocation);
                }
            }
        });
    }

    void fail() {
        this.failing = true;
    }

    boolean isEmpty() {
        return values.isEmpty();
    }

    /** 把所有已记录的时间戳往前推，等价于「时间过去了这么久」 */
    void rewindTimestamps(long seconds) {
        values.replaceAll((k, v) -> String.valueOf(Long.parseLong(String.valueOf(v)) - seconds * 1000L));
    }

    void corrupt() {
        values.replaceAll((k, v) -> "not-a-timestamp");
    }
}
