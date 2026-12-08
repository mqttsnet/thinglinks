package com.mqttsnet.thinglinks.video.startup;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.system.entity.tenant.DefTenant;
import com.mqttsnet.thinglinks.system.facade.DefTenantFacade;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Objects;

/**
 * Description:
 * 取租户列表，依赖暂不可达时短退避重试。
 *
 * <p>本服务可能早于依赖服务完成注册中心注册，启动后首轮按租户遍历的任务会取不到租户列表。
 * 定时任务下一轮还能补上，但一次性的启动任务（如 {@link ZlmStartupProbeRunner}）错过即不再执行，
 * 因此取数统一在此做短退避。
 *
 * <p><b>只对「依赖不可达」重试，不对业务失败重试</b>。判据是抛异常、响应为空，
 * 或者返回码是 {@link R#TIMEOUT_CODE}（熔断降级 {@code R.timeout()} 的返回码）。
 * 可达的下游给出的业务失败是确定答复，重试没有意义；而「查得到、恰好一个租户都没有」
 * 是成功响应带空列表，不走失败路径，不会被退避拖住。
 *
 * <p>默认退避 2.5s、5s、10s、20s，总时长约 37.5 秒。不宜更长：调用方跑在共享的
 * {@code @Scheduled} 线程池上（见 {@code VideoTaskSchedulingConfiguration}），
 * 多个任务同时退避会占住线程，拖慢同池的高频任务。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-13
 */
@Slf4j
@Component
public class TenantListLoader {

    /** 退避间隔上限，防止 max-retries 调大后单轮睡到不可接受的时长。 */
    private static final long MAX_INTERVAL_MS = 30_000L;

    private final DefTenantFacade defTenantFacade;

    private final int maxRetries;

    private final long initialIntervalMs;

    private final double multiplier;

    /**
     * @param defTenantFacade   租户查询
     * @param maxRetries        最大重试次数（不含首次）
     * @param initialIntervalMs 首次重试间隔（毫秒）
     * @param multiplier        退避倍率
     */
    public TenantListLoader(
            DefTenantFacade defTenantFacade,
            @Value("${video.tenant-lookup.max-retries:4}") int maxRetries,
            @Value("${video.tenant-lookup.retry-interval-ms:2500}") long initialIntervalMs,
            @Value("${video.tenant-lookup.retry-multiplier:2.0}") double multiplier) {
        this.defTenantFacade = Objects.requireNonNull(defTenantFacade, "defTenantFacade");
        this.maxRetries = maxRetries;
        this.initialIntervalMs = initialIntervalMs;
        this.multiplier = multiplier;
    }

    /**
     * 取全部租户，失败按退避重试。
     *
     * @param taskName 调用方名字，只用于日志
     * @return 租户列表；始终取不到时返回 {@code null}，调用方本轮跳过
     */
    public List<DefTenant> loadAllTenants(String taskName) {
        long intervalMs = initialIntervalMs;
        String lastFailure = "";

        for (int attempt = 0; attempt <= maxRetries; attempt++) {
            if (attempt > 0) {
                log.warn("{}第{}次重试取租户列表, 间隔={}ms, 上次失败={}",
                        taskName, attempt, intervalMs, lastFailure);
                if (!sleepQuietly(intervalMs)) {
                    log.warn("{}取租户列表重试被中断, 本轮跳过", taskName);
                    return null;
                }
                intervalMs = Math.min((long) (intervalMs * multiplier), MAX_INTERVAL_MS);
            }

            Attempt result = attemptLoad();
            if (result.tenants() != null) {
                if (attempt > 0) {
                    log.info("{}重试后取到租户列表: 重试={}次, 租户数={}",
                            taskName, attempt, result.tenants().size());
                }
                return result.tenants();
            }
            lastFailure = result.failure();
            if (!result.retryable()) {
                break;
            }
        }

        log.warn("{}未获取到有效租户列表, 本轮跳过: 失败={}", taskName, lastFailure);
        return null;
    }

    /**
     * 单次尝试。异常与熔断降级都算「依赖不可达」，其余算确定答复。
     */
    private Attempt attemptLoad() {
        try {
            R<List<DefTenant>> response = defTenantFacade.findAllTenant();
            if (response == null) {
                return new Attempt(null, true, "响应为空");
            }
            if (Boolean.TRUE.equals(response.getIsSuccess()) && response.getData() != null) {
                return new Attempt(response.getData(), false, "");
            }
            return new Attempt(null, response.getCode() == R.TIMEOUT_CODE,
                    "code=" + response.getCode());
        } catch (RuntimeException lookupFailure) {
            return new Attempt(null, true, lookupFailure.getClass().getSimpleName());
        }
    }

    /**
     * @return 睡满返回 true；被中断返回 false（中断标记已还原，调用方应当放弃本轮）
     */
    private static boolean sleepQuietly(long intervalMs) {
        if (intervalMs <= 0L) {
            return true;
        }
        try {
            Thread.sleep(intervalMs);
            return true;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /**
     * @param tenants   取到的租户列表，失败时为 null
     * @param retryable 这次失败是否值得再等一轮
     * @param failure   失败描述，只用于日志（不带下游原始报文，避免带出凭据）
     */
    private record Attempt(List<DefTenant> tenants, boolean retryable, String failure) {
    }
}
