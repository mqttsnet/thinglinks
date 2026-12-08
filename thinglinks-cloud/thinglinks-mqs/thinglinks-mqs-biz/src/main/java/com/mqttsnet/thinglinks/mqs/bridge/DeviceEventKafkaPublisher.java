package com.mqttsnet.thinglinks.mqs.bridge;

import java.util.Optional;
import java.util.concurrent.CompletableFuture;

import cn.hutool.core.util.StrUtil;
import com.alibaba.fastjson2.JSON;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.kafka.producer.KafkaProducerService;
import com.mqttsnet.thinglinks.common.event.bridge.BridgeMessageEnvelope;
import com.mqttsnet.thinglinks.common.mq.KafkaTopicConstant;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.support.SendResult;
import org.springframework.stereotype.Component;

/**
 * MQS 设备事件 Kafka 发布器。
 *
 * <p>RAW 协议事件和 THING_MODEL 数据共用设备事件 Topic。设备标识作为 key，
 * 保证单设备事件在同一 Kafka 分区内有序。发送为异步旁路，调用方不得等待 Future，
 * 以免阻塞设备数据主流程。</p>
 *
 * @author mqttsnet
 * @since 2026-07-29
 */
@Component
@Slf4j
@RequiredArgsConstructor
public class DeviceEventKafkaPublisher {

    private final KafkaProducerService kafkaProducerService;

    /**
     * 异步发布设备事件。
     *
     * @param envelope 设备事件信封
     * @return Kafka 异步发送结果；参数为空时返回失败 Future
     */
    public CompletableFuture<SendResult<String, String>> publish(BridgeMessageEnvelope envelope) {
        if (envelope == null) {
            return CompletableFuture.failedFuture(
                new IllegalArgumentException("device event envelope must not be null"));
        }
        fillContext(envelope);
        String key = Optional.ofNullable(envelope.getDeviceIdentification())
            .filter(StrUtil::isNotBlank)
            .orElseGet(() -> StrUtil.blankToDefault(envelope.getClientId(), envelope.getTraceId()));
        return kafkaProducerService.thingLinksKafkaTemplateSendMsg(KafkaTopicConstant.DEVICE_EVENT, key, JSON.toJSONString(envelope));
    }

    /**
     * 补齐异步消费端恢复上下文所需字段。
     *
     * @param envelope 设备事件信封
     */
    private void fillContext(BridgeMessageEnvelope envelope) {
        if (StrUtil.isBlank(envelope.getTraceId())) {
            envelope.setTraceId(ContextUtil.getLogTraceId());
        }
        if (StrUtil.isBlank(envelope.getTenantId())) {
            envelope.setTenantId(ContextUtil.getTenantIdStr());
        }
        if (envelope.getTs() == null) {
            envelope.setTs(System.currentTimeMillis());
        }
    }
}
