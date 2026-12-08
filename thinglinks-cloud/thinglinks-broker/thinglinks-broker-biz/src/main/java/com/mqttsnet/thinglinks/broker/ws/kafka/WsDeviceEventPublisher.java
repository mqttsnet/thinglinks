package com.mqttsnet.thinglinks.broker.ws.kafka;

import java.nio.charset.StandardCharsets;

import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.jackson.JsonUtil;
import com.mqttsnet.thinglinks.constants.bus.BusKafkaHeader;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.internals.RecordHeader;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

/**
 * WS 设备事件 → Kafka 投递器(broker 接入层专用)。
 *
 * <h3>为什么不直接用 {@code KafkaProducerService}</h3>
 * 那是 util-starter 里的通用发送入口,只管 topic/key/value;而 bus 入站消费者要读
 * {@link BusKafkaHeader} 两个消息头,再加"设备事件必须按 clientId 分区"这条协议约定 ──
 * 都是<b>协议接入层特有的语义</b>,不该塞进通用工具。故在 broker 侧直接用 {@code KafkaTemplate}
 * 组装 {@link ProducerRecord},util 保持纯粹。
 *
 * <h3>两条约定</h3>
 * <ul>
 *   <li><b>key = clientId</b>:同一设备的 CONNECT / PUBLISH / DISCONNECT 落同一分区,
 *       消费侧才谈得上顺序;不带 key 会按粘性分区随机散开,与 MQTT 侧插件的分区口径也对不上。</li>
 *   <li><b>带 traceId / tenantId 头</b>:消费端 {@code AbstractProtocolKafkaInboundConsumer}
 *       从头里取,缺失就自生 UUID ── 接入层日志与 mqs 处理日志会断成两截。</li>
 * </ul>
 *
 * <p>投递失败只记日志不抛:事件投递是旁路,不得反过来打断设备的收发。
 *
 * @author mqttsnet
 */
@Slf4j
@Component
public class WsDeviceEventPublisher {

    private final KafkaTemplate<String, String> kafkaTemplate;

    public WsDeviceEventPublisher(@Qualifier("thingLinksKafkaTemplate") KafkaTemplate<String, String> kafkaTemplate) {
        this.kafkaTemplate = kafkaTemplate;
    }

    /**
     * 投递一条设备事件。
     *
     * @param topic    目标 Kafka topic(见 {@code KafkaTopicConstant} 的 {@code WEBSOCKET_*})
     * @param clientId 设备 clientId,用作分区 key
     * @param tenantId 租户 ID,写入 {@link BusKafkaHeader#TENANT_ID} 头
     * @param event    事件对象(继承 {@code BaseEvent}),序列化为 JSON 作为消息体
     */
    public void publish(String topic, String clientId, String tenantId, Object event) {
        try {
            ProducerRecord<String, String> record =
                    new ProducerRecord<>(topic, StrUtil.emptyToNull(clientId), JsonUtil.toJson(event));
            addHeader(record, BusKafkaHeader.TRACE_ID, ContextUtil.getLogTraceId());
            addHeader(record, BusKafkaHeader.TENANT_ID, tenantId);
            kafkaTemplate.send(record);
        } catch (Exception e) {
            log.error("[ws-event] 投递 Kafka 失败 topic={} clientId={} cause={}", topic, clientId, e.getMessage(), e);
        }
    }

    /**
     * 追加消息头,空值跳过 ── Kafka 允许 null 值头,但下游按"缺失"处理更直观。
     */
    private static void addHeader(ProducerRecord<String, String> record, String name, String value) {
        if (StrUtil.isBlank(value)) {
            return;
        }
        record.headers().add(new RecordHeader(name, value.getBytes(StandardCharsets.UTF_8)));
    }
}
