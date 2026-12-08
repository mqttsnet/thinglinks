package com.mqttsnet.thinglinks.bridge.consumer;

import java.util.List;
import java.util.concurrent.ThreadPoolExecutor;

import com.mqttsnet.thinglinks.bridge.dispatcher.SinkDispatcher;
import com.mqttsnet.thinglinks.bridge.matcher.BridgeRuleMatcher;
import com.mqttsnet.thinglinks.cache.vo.bridge.DataBridgeCacheVO;
import com.mqttsnet.thinglinks.common.event.bridge.BridgeMessageEnvelope;
import com.mqttsnet.thinglinks.common.mq.KafkaConsumerGroupConstant;
import com.mqttsnet.thinglinks.common.mq.KafkaTopicConstant;
import com.mqttsnet.thinglinks.context.ContextAwareExecutor;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.stereotype.Component;

/**
 * 桥接设备事件 Kafka 消费器。
 *
 * <p>MQS 设备事件发布器 → {@link KafkaTopicConstant#DEVICE_EVENT} → 本 Consumer
 * → matcher 命中 N 条 → dispatcher 顺序 dispatch(下游 Sink 各自异步发送)。
 *
 * @author mqttsnet
 * @since 2026-04-28
 */
@Slf4j
@Component
public class BridgeDeviceEventConsumer extends AbstractBridgeEventKafkaConsumer {

    private final BridgeRuleMatcher matcher;
    private final SinkDispatcher dispatcher;

    public BridgeDeviceEventConsumer(BridgeRuleMatcher matcher,
                                     SinkDispatcher dispatcher,
                                     ContextAwareExecutor contextAwareExecutor,
                                     BridgeDltPublisher dltPublisher,
                                     @Qualifier("ruleDefaultExecutor") ThreadPoolExecutor eventExecutor) {
        super(contextAwareExecutor, dltPublisher, eventExecutor);
        this.matcher = matcher;
        this.dispatcher = dispatcher;
    }

    @KafkaListener(
        topics = KafkaTopicConstant.DEVICE_EVENT,
        groupId = KafkaConsumerGroupConstant.DEVICE_EVENT_BRIDGE,
        containerFactory = "kafkaListenerContainerFactory",
        // 关闭时容器只注册不启动:不订阅、不 poll、不参与 rebalance,比在 onBatch 里丢弃彻底。
        // 需要运行期开启时通过 KafkaListenerEndpointRegistry 启动对应容器。
        autoStartup = "${thinglinks.rule.bridge.enabled:true}"
    )
    public void onBatch(List<ConsumerRecord<String, String>> records, Acknowledgment acknowledgment) {
        consumeBatch(records, acknowledgment);
    }

    @Override
    protected void handle(BridgeMessageEnvelope envelope, ConsumerRecord<String, String> raw) {
        Runnable task = prepareDispatch(envelope, raw);
        if (task != null) {
            task.run();
        }
    }

    /**
     * 桥接匹配在 listener 线程完成。没有命中的消息不进入可能被慢 Sink 占满的共享线程池，
     * 整批均未命中时可立即 ACK。
     */
    @Override
    protected Runnable prepareHandle(BridgeMessageEnvelope envelope, ConsumerRecord<String, String> raw) {
        return prepareDispatch(envelope, raw);
    }

    private Runnable prepareDispatch(BridgeMessageEnvelope envelope, ConsumerRecord<String, String> raw) {
        if (envelope == null) {
            throw new IllegalArgumentException("bridge device event envelope must not be null");
        }
        String msgId = messageId(raw);
        String traceId = envelope.getTraceId();
        String clientId = envelope.getClientId();
        String actionType = envelope.getActionType();
        log.debug("[BridgeDeviceEventConsumer] consume msgId={} traceId={} clientId={} product={} device={} action={} payloadKind={} topic={}",
            msgId, traceId, clientId, envelope.getProductIdentification(),
            envelope.getDeviceIdentification(), actionType, envelope.getPayloadKind(), envelope.getTopic());
        long matchStart = System.currentTimeMillis();
        List<DataBridgeCacheVO> hits;
        try {
            hits = matcher.matchOutbound(envelope);
        } catch (Exception e) {
            log.error("[BridgeDeviceEventConsumer] match failed msgId={} traceId={} clientId={} action={}",
                msgId, traceId, clientId, actionType, e);
            throw e;
        }
        long matchLatencyMs = System.currentTimeMillis() - matchStart;
        if (hits.isEmpty()) {
            log.debug("[BridgeDeviceEventConsumer] no matched bridge rules traceId={} clientId={} action={} topic={} latency={}ms",
                traceId, clientId, actionType, envelope.getTopic(), matchLatencyMs);
            return null;
        }
        log.debug("[BridgeDeviceEventConsumer] matched {} rules traceId={} clientId={} action={} topic={} latency={}ms",
            hits.size(), traceId, clientId, actionType, envelope.getTopic(), matchLatencyMs);
        // 命中后才提交 worker；各规则串行 dispatch，连接由下游 Sink 复用。
        return () -> {
            try {
                hits.forEach(rule -> dispatcher.dispatch(rule, envelope, matchLatencyMs));
            } catch (Exception e) {
                log.error("[BridgeDeviceEventConsumer] dispatch failed msgId={} traceId={} clientId={} action={}",
                    msgId, traceId, clientId, actionType, e);
                throw e;
            }
        };
    }
}
