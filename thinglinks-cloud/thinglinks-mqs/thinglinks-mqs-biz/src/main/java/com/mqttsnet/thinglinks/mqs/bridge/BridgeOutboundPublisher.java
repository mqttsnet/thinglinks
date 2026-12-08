package com.mqttsnet.thinglinks.mqs.bridge;

import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.common.event.bridge.BridgeMessageEnvelope;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationContext;
import org.springframework.stereotype.Component;

/**
 * 桥接出站统一入口。RAW 与 THING_MODEL 两条出站链路都从这里交出去。
 *
 * <p>唯一职责是把出站的全部开销搬离设备数据上报主链路。调用方交出一个
 * <b>还没执行的</b>信封构建器,{@link #submit} 立即返回;信封组装、JSON 序列化、
 * lz4 压缩和 Kafka 送出全部发生在本类持有的专属线程池上。
 *
 * <p>为什么不能直接调 {@code KafkaTemplate.send()} 了事:它返回 Future 看似异步,
 * 但序列化与压缩是在调用线程上同步完成的(lz4 发生在 {@code RecordAccumulator.append}
 * 内)。压测中桥接开启导致主链路吞吐腰斩,主要就是这部分 CPU 压在了
 * {@code mqsMqttExecutor} 的 worker 上。传 {@link Supplier} 而不是传现成信封,
 * 是为了把 THING_MODEL 那条链路里对物模型结果的 JSON 序列化也一并推迟到池里。
 *
 * <p>投递语义是 at-most-once 旁路:池满按拒绝策略丢弃,主链路既不阻塞也不回滚。
 * 丢弃量由 DynamicTp 的 rejectCount 统计,本类只兜底记录抛出型拒绝。
 *
 * @author mqttsnet
 */
@Component
@Slf4j
@RequiredArgsConstructor
public class BridgeOutboundPublisher {

    /**
     * 专属出站线程池(dynamictp.yml 定义)。必须与主链路的 {@code mqsMqttExecutor}
     * 和 POST 阶段的 {@code mqsBusDefaultExecutor} 分开,避免互相挤占与背压传导。
     */
    private static final String POOL_NAME = "mqsBridgeOutboundExecutor";

    /**
     * 拒绝日志限流间隔。桥接积压时拒绝是成片发生的,逐条打日志会二次拖垮服务。
     */
    private static final long REJECT_LOG_INTERVAL_MS = 10_000L;

    private final ApplicationContext applicationContext;
    private final DeviceEventKafkaPublisher deviceEventKafkaPublisher;

    private final AtomicLong rejectTotal = new AtomicLong();
    private final AtomicLong lastRejectLogAtMs = new AtomicLong();

    private ThreadPoolExecutor outboundExecutor;

    /**
     * 启动期解析专属池,缺失直接拒绝启动。
     *
     * <p>不做 inline 兜底 ── 回落到调用线程执行恰好就是本类要消除的问题,
     * 与其在生产上静默降级,不如在发布时就暴露配置缺失。
     */
    @PostConstruct
    void resolveOutboundExecutor() {
        if (!applicationContext.containsBean(POOL_NAME)) {
            throw new IllegalStateException("桥接出站线程池 '" + POOL_NAME
                + "' 缺失,请在 dynamictp.yml 中配置;禁止回落到调用线程执行");
        }
        this.outboundExecutor = applicationContext.getBean(POOL_NAME, ThreadPoolExecutor.class);
        log.info("[bridge.outbound] 专属出站池 '{}' 就绪 core={} max={}", POOL_NAME,
            outboundExecutor.getCorePoolSize(), outboundExecutor.getMaximumPoolSize());
    }

    /**
     * 交出一条桥接消息后立即返回。本方法保证不抛异常、不阻塞、不做序列化。
     *
     * <p>调用线程只做两件事:读两个 ThreadLocal 字符串,提交任务。
     *
     * @param envelopeSupplier 信封构建器,在出站池线程上执行;不得依赖调用线程的 ThreadLocal
     */
    public void submit(Supplier<BridgeMessageEnvelope> envelopeSupplier) {
        if (envelopeSupplier == null) {
            return;
        }
        // 上下文必须在【调用线程】捕获:traceId / tenantId 存在 ContextUtil 的 ThreadLocal 里,
        // 任务一旦转到出站池线程就取不到,信封会丢失租户导致下游无法切库。
        String traceId = ContextUtil.getLogTraceId();
        String tenantId = ContextUtil.getTenantIdStr();
        long submittedAtMs = System.currentTimeMillis();
        try {
            outboundExecutor.execute(() -> publishQuietly(envelopeSupplier, traceId, tenantId, submittedAtMs));
        } catch (RejectedExecutionException reject) {
            // 仅在拒绝策略为抛出型时走到这里;DiscardOldest / Discard 由 DynamicTp 计入 rejectCount
            recordReject(reject.getMessage());
        } catch (Exception e) {
            // 兜底:桥接的任何问题都不允许冒泡回主链路
            log.warn("[bridge.outbound] 提交失败 err={}", e.getMessage());
        }
    }

    /**
     * 出站池线程内的组装与投递。异常在此终结,不向线程池的未捕获处理器传播。
     *
     * @param envelopeSupplier 信封构建器
     * @param traceId          调用线程捕获的 traceId
     * @param tenantId         调用线程捕获的 tenantId
     * @param submittedAtMs    提交时刻,信封未带 ts 时兜底
     */
    private void publishQuietly(Supplier<BridgeMessageEnvelope> envelopeSupplier,
                                String traceId, String tenantId, long submittedAtMs) {
        BridgeMessageEnvelope envelope = null;
        try {
            envelope = envelopeSupplier.get();
            if (envelope == null) {
                return;
            }
            applyCapturedContext(envelope, traceId, tenantId, submittedAtMs);
            deviceEventKafkaPublisher.publish(envelope);
        } catch (Exception e) {
            log.warn("[bridge.outbound] 投递失败 device={} kind={} err={}",
                envelope == null ? null : envelope.getDeviceIdentification(),
                envelope == null ? null : envelope.getPayloadKind(), e.getMessage());
        }
    }

    /**
     * 用调用线程捕获的值补齐信封,只填空值。
     *
     * <p>信封自带的字段优先:RAW 链路的 tenantId 来自协议事件,比 ThreadLocal 更权威。
     *
     * @param envelope      信封
     * @param traceId       调用线程捕获的 traceId
     * @param tenantId      调用线程捕获的 tenantId
     * @param submittedAtMs 提交时刻
     */
    private void applyCapturedContext(BridgeMessageEnvelope envelope,
                                      String traceId, String tenantId, long submittedAtMs) {
        if (StrUtil.isBlank(envelope.getTraceId()) && StrUtil.isNotBlank(traceId)) {
            envelope.setTraceId(traceId);
        }
        if (StrUtil.isBlank(envelope.getTenantId()) && StrUtil.isNotBlank(tenantId)) {
            envelope.setTenantId(tenantId);
        }
        if (envelope.getTs() == null) {
            envelope.setTs(submittedAtMs);
        }
    }

    /**
     * 累计拒绝数并限流输出,避免积压时日志风暴。
     *
     * @param reason 拒绝原因
     */
    private void recordReject(String reason) {
        long total = rejectTotal.incrementAndGet();
        long now = System.currentTimeMillis();
        long last = lastRejectLogAtMs.get();
        if (now - last < REJECT_LOG_INTERVAL_MS || !lastRejectLogAtMs.compareAndSet(last, now)) {
            return;
        }
        log.error("[bridge.outbound] 出站被拒,桥接消息已丢弃 rejectTotal={} reason={}", total, reason);
    }

    /**
     * 累计被拒绝(丢弃)的桥接消息数,供监控与排障读取。
     *
     * @return 累计拒绝数
     */
    public long getRejectTotal() {
        return rejectTotal.get();
    }
}
