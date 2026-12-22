package com.mqttsnet.basic.echo.core;

import com.google.common.cache.CacheLoader;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.ListeningExecutorService;
import com.google.common.util.concurrent.MoreExecutors;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.echo.manager.CacheLoadKeys;
import com.mqttsnet.basic.echo.properties.EchoProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.lang.NonNull;

import java.io.Serializable;
import java.util.Map;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * 默认的缓存加载器
 *
 * @author mqttsnet
 * @version v1.0
 * @date 2021/7/11 10:05 上午
 * @create [2021/7/11 10:05 上午 ] [mqttsnet] [初始创建]
 */
@Slf4j
public class DefCacheLoader extends CacheLoader<CacheLoadKeys, Map<Serializable, Object>> {
    /**
     * 侦听执行器服务
     */
    private final ListeningExecutorService backgroundRefreshPools;

    public DefCacheLoader(EchoProperties.GuavaCache guavaCache) {
        this.backgroundRefreshPools = MoreExecutors.listeningDecorator(
                new ThreadPoolExecutor(guavaCache.getRefreshThreadPoolSize(), guavaCache.getRefreshThreadPoolSize(),
                        0L, TimeUnit.MILLISECONDS,
                        new LinkedBlockingQueue<>())
        );
    }

    /**
     * 内存缓存不存在时， 调用时触发加载数据
     *
     * @param type 扩展参数
     * @return 加载后的数据
     */
    @Override
    public Map<Serializable, Object> load(@NonNull CacheLoadKeys type) {
        log.info("首次读取缓存: " + type);
        return type.loadMap();
    }

    /**
     * 重新载入数据
     *
     * <p><b>必须用 {@code setTenantId} 而不是 {@code setTenantBasePoolName}。</b>
     * 后者只设库连接池名，不设 {@code TenantId} 请求头，而 {@code getTenantId()} 读的正是后者。
     * 刷新走的是远程调用，请求头缺了租户，下游会走「无租户」分支只返回平台默认字典——
     * 于是租户自己改过的文案会在刷新周期到点后被静默换回平台默认，不报错、日志上也看不出来。
     *
     * <p><b>用完必须清理。</b>{@code ContextUtil} 底层是普通 ThreadLocal，
     * 而这里是固定大小的线程池、线程会复用。不清的话上一个租户的上下文会留在线程上，
     * 下一个任务只覆盖自己设的那几项，剩下的仍是上一个租户的值——结果不确定且难复现。
     *
     * @param key      扩展参数
     * @param oldValue 原来的值
     * @return 重新加载后的数据
     */
    @Override
    public ListenableFuture<Map<Serializable, Object>> reload(@NonNull CacheLoadKeys key, @NonNull Map<Serializable, Object> oldValue) {
        return backgroundRefreshPools.submit(() -> {
            try {
                ContextUtil.setTenantId(key.getTenantId());
                ContextUtil.setLocale(key.getLocale());
                return load(key);
            } finally {
                ContextUtil.remove();
            }
        });
    }
}
