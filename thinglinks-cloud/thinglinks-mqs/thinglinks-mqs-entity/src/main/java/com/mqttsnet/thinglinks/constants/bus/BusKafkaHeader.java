package com.mqttsnet.thinglinks.constants.bus;

/**
 * 协议总线 Kafka 消息头名称 ── 接入层(生产)与 bus 消费者(消费)共用的契约。
 *
 * <p>放在 {@code mqs-entity} 是因为它是<b>跨服务的报文契约</b>:MQTT 由 BifroMQ 插件产出、
 * WS/TCP 由 broker 接入层产出,统一由 mqs bus 消费。两端各写一份字面量迟早会漂,
 * 故与 {@link BusKafkaJsonField} 一样集中在此。
 *
 * @author mqttsnet
 */
public interface BusKafkaHeader {

    /**
     * 全链路 traceId ── 消费端设进 {@code ContextUtil.getLogTraceId()},
     * 让接入层日志与 mqs 处理日志能按同一个 id 串起来;缺失时消费端自生 UUID(链路断开)。
     */
    String TRACE_ID = "X-Trace-Id";

    /**
     * 租户 ID ── 消费端据此预置租户上下文(下游 {@code @DS(BASE_TENANT)} 切库依赖)。
     * <p>仅是"入站即用"的初值,后续 {@code DeviceCacheEnricher} 拿到设备缓存后会以缓存租户为准覆盖。
     */
    String TENANT_ID = "X-Tenant-Id";
}
