package com.mqttsnet.thinglinks.mqs.bus.bridge;

import com.mqttsnet.thinglinks.mqs.bus.inbound.kafka.BusInboundDltPublisher;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import cn.hutool.core.codec.Base64;
import cn.hutool.core.util.HexUtil;
import cn.hutool.core.util.StrUtil;
import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.common.constant.CommonIotConstants;
import com.mqttsnet.thinglinks.common.event.bridge.BridgeMessageEnvelope;
import com.mqttsnet.thinglinks.constants.bus.MqsBridgeProperties;
import com.mqttsnet.thinglinks.common.event.bridge.BridgeTargetHandlerConstant;
import com.mqttsnet.thinglinks.common.mq.KafkaConsumerGroupConstant;
import com.mqttsnet.thinglinks.common.mq.KafkaTopicConstant;
import com.mqttsnet.thinglinks.common.enums.DeviceActionTypeEnum;
import com.mqttsnet.thinglinks.context.ContextAwareExecutor;
import com.mqttsnet.thinglinks.device.vo.save.DeviceActionSaveVO;
import com.mqttsnet.thinglinks.entity.device.CommonDeviceEvent;
import com.mqttsnet.thinglinks.link.facade.DeviceOpenInnerFacade;
import com.mqttsnet.thinglinks.mqs.event.processor.DevicePublishProcessor;
import com.mqttsnet.thinglinks.product.enumeration.ProtocolTypeEnum;
import com.mqttsnet.thinglinks.rule.facade.RuleJobHandlerFacade;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.listener.BatchListenerFailedException;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.stereotype.Component;

/**
 * 桥接入站 Kafka 消费器。根据消息信封里的 targetHandler 分流：
 * MQTT_FORWARD 构造 {@link CommonDeviceEvent} 调 {@link DevicePublishProcessor#process} 复用数据上报持久化链路(与出站桥接解耦);
 * RAW_INSERT 构造 {@link DeviceActionSaveVO} 调 HTTP Interface 直写 device_action 表;
 * RULE_TRIGGER 调 {@link RuleJobHandlerFacade#triggerRulePolicy} 触发场景联动。
 *
 * <p>整批并行分发到 {@code mqsBusDefaultExecutor},每条消息从信封恢复 tenantId/traceId。
 * 坏消息由 {@link BusInboundDltPublisher} 自投 DLT 后整批 ack,不走容器 seek 回滚,
 * 避免失败消息之后那些已处理完的被整段重放;仅当 DLT 也投不进去才抛
 * {@link BatchListenerFailedException} 退回容器兜底。</p>
 *
 * @author mqttsnet
 * @since 2026-04-28
 */
@Slf4j
@Component
public class BridgeIngressKafkaConsumer {

    /**
     * 整批等待上限,兜住线程池关停时 CallerRunsPolicy 静默丢任务导致 future 永不完成;
     * 需小于 {@code max.poll.interval.ms}(45s)。
     */
    private static final long BATCH_AWAIT_TIMEOUT_MS = 45_000L;

    private final DevicePublishProcessor devicePublishProcessor;
    private final DeviceOpenInnerFacade deviceOpenInnerFacade;
    private final RuleJobHandlerFacade ruleJobHandlerFacade;
    private final ContextAwareExecutor contextAwareExecutor;
    private final ThreadPoolExecutor ingressExecutor;
    private final MqsBridgeProperties bridgeProperties;
    private final BusInboundDltPublisher dltPublisher;

    public BridgeIngressKafkaConsumer(DevicePublishProcessor devicePublishProcessor,
                                      DeviceOpenInnerFacade deviceOpenInnerFacade,
                                      RuleJobHandlerFacade ruleJobHandlerFacade,
                                      ContextAwareExecutor contextAwareExecutor,
                                      @Qualifier("mqsBusDefaultExecutor") ThreadPoolExecutor ingressExecutor,
                                      MqsBridgeProperties bridgeProperties,
                                      BusInboundDltPublisher dltPublisher) {
        this.devicePublishProcessor = devicePublishProcessor;
        this.deviceOpenInnerFacade = deviceOpenInnerFacade;
        this.ruleJobHandlerFacade = ruleJobHandlerFacade;
        this.contextAwareExecutor = contextAwareExecutor;
        this.ingressExecutor = ingressExecutor;
        this.bridgeProperties = bridgeProperties;
        this.dltPublisher = dltPublisher;
    }

    /**
     * 批量消费回灌消息；单条失败时精确标记失败索引。
     *
     * @param records Kafka 记录
     * @param acknowledgment 手动提交句柄
     */
    @KafkaListener(
        topics = KafkaTopicConstant.BRIDGE_INGRESS,
        groupId = KafkaConsumerGroupConstant.BRIDGE_INGRESS,
        containerFactory = "kafkaListenerContainerFactory"
    )
    public void onBatch(List<ConsumerRecord<String, String>> records, Acknowledgment acknowledgment) {
        // 桥接关闭:直接 ACK 跳过,不反序列化、不建上下文、不打日志
        if (!bridgeProperties.isEnabled() || records == null || records.isEmpty()) {
            Optional.ofNullable(acknowledgment).ifPresent(Acknowledgment::acknowledge);
            return;
        }
        List<CompletableFuture<BatchListenerFailedException>> futures = new ArrayList<>(records.size());
        try {
            records.forEach(record -> futures.add(submitRecord(record)));
        } finally {
            try {
                awaitAll(futures);
            } finally {
                ContextUtil.remove();
                MDC.clear();
            }
        }
        Optional<BatchListenerFailedException> failure = futures.stream()
            .map(CompletableFuture::join)
            .filter(Objects::nonNull)
            .findFirst();
        if (failure.isPresent()) {
            throw failure.get();
        }
        Optional.ofNullable(acknowledgment).ifPresent(Acknowledgment::acknowledge);
    }

    /**
     * 提交单条消息:先在 listener 线程解信封建上下文,由 {@link ContextAwareExecutor} 快照后带进 worker。
     * 任务恒正常完成,返回 null 表示成功,非 null 为 DLT 也投递失败、需退回容器的记录。
     */
    private CompletableFuture<BatchListenerFailedException> submitRecord(ConsumerRecord<String, String> record) {
        // 每条消息从空上下文起建 ── 上一条的 tenantId 不能顺延给解析失败的下一条
        ContextUtil.remove();
        BridgeMessageEnvelope envelope;
        try {
            envelope = JSON.parseObject(record.value(), BridgeMessageEnvelope.class);
            restoreContext(envelope);
        } catch (Exception e) {
            // 信封坏在 listener 线程就暴露了,没必要再丢给线程池
            return CompletableFuture.completedFuture(consumeFailure(record, e));
        }
        BridgeMessageEnvelope resolved = envelope;
        return contextAwareExecutor
            .executeWithContext(() -> processRecord(resolved, record), ingressExecutor)
            .exceptionally(e -> consumeFailure(record, e));
    }

    /**
     * worker 线程处理单条消息。成功返 null,失败先记日志再投 DLT。
     */
    private BatchListenerFailedException processRecord(BridgeMessageEnvelope envelope,
                                                       ConsumerRecord<String, String> record) {
        try {
            handleMessage(envelope, record);
            return null;
        } catch (Exception e) {
            return consumeFailure(record, e);
        }
    }

    /**
     * 等整批任务到终态。超时不 ack,整批退回容器重试。
     */
    private void awaitAll(List<CompletableFuture<BatchListenerFailedException>> futures) {
        try {
            CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new))
                .get(BATCH_AWAIT_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("bridge ingress batch await interrupted", e);
        } catch (TimeoutException e) {
            log.error("[BridgeIngressConsumer] batch await timeout size={} timeoutMs={}", futures.size(), BATCH_AWAIT_TIMEOUT_MS);
            throw new IllegalStateException("bridge ingress batch await timeout size=" + futures.size(), e);
        } catch (ExecutionException e) {
            throw new IllegalStateException("bridge ingress batch await failed", e.getCause());
        }
    }

    /**
     * DLT 成功返回 null；DLT 失败返回精确失败记录，交回容器重试。
     */
    private BatchListenerFailedException consumeFailure(ConsumerRecord<String, String> record, Throwable throwable) {
        Throwable cause = (throwable instanceof CompletionException && throwable.getCause() != null)
            ? throwable.getCause() : throwable;
        log.error("[BridgeIngressConsumer] record failed topic={} partition={} offset={} err={}",
            record.topic(), record.partition(), record.offset(), cause.getMessage());
        if (dltPublisher.publish(record, cause)) {
            return null;
        }
        return new BatchListenerFailedException(
            "bridge ingress failed topic=" + record.topic() + " partition=" + record.partition()
                + " offset=" + record.offset() + " cause=" + cause.getMessage(), cause, record);
    }

    /**
     * 处理单条回灌消息。
     */
    private void handleMessage(BridgeMessageEnvelope envelope, ConsumerRecord<String, String> record) {
        if (envelope == null) {
            throw new IllegalArgumentException("bridge ingress envelope must not be null");
        }
        String targetHandler = StrUtil.blankToDefault(envelope.getTargetHandler(),
            BridgeTargetHandlerConstant.MQTT_FORWARD);
        long start = System.currentTimeMillis();
        try {
            switch (targetHandler) {
                case BridgeTargetHandlerConstant.MQTT_FORWARD:
                    handleMqttForward(envelope);
                    break;
                case BridgeTargetHandlerConstant.RAW_INSERT:
                    handleRawInsert(envelope);
                    break;
                case BridgeTargetHandlerConstant.RULE_TRIGGER:
                    handleRuleTrigger(envelope);
                    break;
                default:
                    // 未知处理器必须进入 Kafka 重试/DLT，不能静默丢弃。
                    throw new IllegalArgumentException(
                        "unknown targetHandler=" + targetHandler
                            + " traceId=" + envelope.getTraceId()
                            + "; expected MQTT_FORWARD / RAW_INSERT / RULE_TRIGGER");
            }
            if (log.isDebugEnabled()) {
                log.debug("[BridgeIngressConsumer] handled targetHandler={} traceId={} latencyMs={}",
                    targetHandler, envelope.getTraceId(), System.currentTimeMillis() - start);
            }
        } catch (Exception e) {
            log.error("[BridgeIngressConsumer] handle failed targetHandler={} topic={} offset={} traceId={}",
                targetHandler, record.topic(), record.offset(), envelope.getTraceId(), e);
            throw e;
        }
    }

    /**
     * 从信封恢复租户和 trace 上下文。
     */
    private void restoreContext(BridgeMessageEnvelope envelope) {
        if (envelope == null || StrUtil.isBlank(envelope.getTenantId())) {
            throw new IllegalArgumentException("bridge ingress tenantId must not be blank");
        }
        try {
            ContextUtil.setTenantId(Long.parseLong(envelope.getTenantId()));
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("invalid bridge ingress tenantId=" + envelope.getTenantId(), e);
        }
        if (StrUtil.isNotBlank(envelope.getTraceId())) {
            ContextUtil.setLogTraceId(envelope.getTraceId());
        }
    }

    // ============================== MQTT_FORWARD ==============================

    /**
     * 处理 MQTT_FORWARD:把 envelope 伪装成本平台设备 publish 注入 mqs 主流程,后续业务对入站完全透明。
     * 直接调 {@link DevicePublishProcessor#process} 而非 dispatcher ── 入站桥接无连接生命周期,也不算真实设备上行,
     * 跳过 hook / uplink 计数。
     *
     * @param envelope 桥接消息封装
     */
    private void handleMqttForward(BridgeMessageEnvelope envelope) {
        String topic = envelope.getTopic();
        if (StrUtil.isBlank(topic)) {
            log.warn("[BridgeIngressConsumer] MQTT_FORWARD missing topic traceId={} skip",
                envelope.getTraceId());
            return;
        }
        // 处理 rawMessage：BridgeMessageEnvelope.rawMessage 是上游整原 JSON 报文 String(纯透传);
        // MQTT 协议链路要求 payload 字段是 Base64(保证二进制安全),payloadHex 是 16 进制。
        byte[] rawBytes = envelope.getRawMessage() == null
            ? new byte[0]
            : envelope.getRawMessage().getBytes(StandardCharsets.UTF_8);
        String payloadBase64 = Base64.encode(rawBytes);
        String payloadHex = HexUtil.encodeHexStr(rawBytes);
        Long ts = Optional.ofNullable(envelope.getTs()).orElseGet(System::currentTimeMillis);

        // 重建 mqtt 风格 rawMessage(下游 sink 审计 / bridgeIngressTraceId 追溯用)
        JSONObject mqttMsg = new JSONObject();
        mqttMsg.put(CommonIotConstants.EVENT_TYPE, DeviceActionTypeEnum.PUBLISH.name());
        mqttMsg.put(CommonIotConstants.TENANT_ID, envelope.getTenantId());
        mqttMsg.put(CommonIotConstants.TOPIC, topic);
        mqttMsg.put(CommonIotConstants.QOS, "1");
        mqttMsg.put(CommonIotConstants.PAYLOAD, payloadBase64);
        mqttMsg.put(CommonIotConstants.PAYLOAD_HEX, payloadHex);
        mqttMsg.put(CommonIotConstants.ORIGINAL_SIZE, String.valueOf(rawBytes.length));
        mqttMsg.put(CommonIotConstants.ENCODING, "BASE64");
        mqttMsg.put(CommonIotConstants.EVENT_UTC, ts);
        mqttMsg.put("bridgeIngressTraceId", envelope.getTraceId());

        CommonDeviceEvent event = CommonDeviceEvent.builder()
            .source(this)
            .protocolType(ProtocolTypeEnum.MQTT)
            .actionType(DeviceActionTypeEnum.PUBLISH)
            .clientId(envelope.getClientId())
            .tenantId(envelope.getTenantId())
            .appId(envelope.getAppId())
            .productIdentification(envelope.getProductIdentification())
            .deviceIdentification(envelope.getDeviceIdentification())
            .topic(topic)
            .qos(1)
            .payload(payloadBase64)
            .payloadHex(payloadHex)
            .encoding("BASE64")
            .originalSize(rawBytes.length)
            .ts(ts)
            .rawMessage(JSON.toJSONString(mqttMsg))
            .build();

        // 桥接入站只复用"数据上报持久化"链路;出站桥接是独立业务,不在入站触发(两条流解耦)
        devicePublishProcessor.process(event);

        log.info("[BridgeIngressConsumer] MQTT_FORWARD dispatched traceId={} topic={} payloadBytes={}",
            envelope.getTraceId(), topic, rawBytes.length);
    }

    // ============================== RAW_INSERT ==============================

    /**
     * 处理 RAW_INSERT:直接调 link-api HTTP Interface 写 device_action 表(旁路 protocol handler 链路)。
     * 适合外部历史数据回填等场景 ── 不走物模型解析 / 时序入库,仅留 audit 痕迹。
     *
     * @param envelope 桥接消息封装
     */
    private void handleRawInsert(BridgeMessageEnvelope envelope) {
        if (StrUtil.isBlank(envelope.getDeviceIdentification())) {
            log.warn("[BridgeIngressConsumer] RAW_INSERT missing deviceIdentification traceId={} skip",
                envelope.getTraceId());
            return;
        }
        DeviceActionSaveVO vo = new DeviceActionSaveVO();
        vo.setDeviceIdentification(envelope.getDeviceIdentification());
        // 入站固定标记，方便筛选审计；同时把 envelope.actionType（如 INBOUND）带在 message 里
        vo.setActionType("BRIDGE_INBOUND");
        vo.setMessage(StrUtil.maxLength(StrUtil.nullToEmpty(envelope.getRawMessage()), 4000));
        vo.setStatus(1);
        vo.setRemark(StrUtil.format("trace={}", envelope.getTraceId()));

        R<?> result = deviceOpenInnerFacade.saveDeviceAction(vo);
        if (result == null || !result.getIsSuccess()) {
            String msg = result == null ? "null result" : result.getMsg();
            log.warn("[BridgeIngressConsumer] RAW_INSERT HTTP Interface saveDeviceAction failed traceId={} deviceId={} msg={}",
                envelope.getTraceId(), vo.getDeviceIdentification(), msg);
            // 抛出后由 Kafka 批监听器按失败索引重试，超过上限进入 DLT。
            throw BizException.wrap("RAW_INSERT failed: " + msg);
        }
        log.info("[BridgeIngressConsumer] RAW_INSERT saved traceId={} deviceId={}",
            envelope.getTraceId(), vo.getDeviceIdentification());
    }

    // ============================== RULE_TRIGGER ==============================

    /**
     * 处理 RULE_TRIGGER:调 rule-api HTTP Interface 触发场景联动规则。
     * ruleIdentification 优先取 triggerRuleIdentification,兜底 triggerRuleId(见 resolveTriggerRule);
     * tenantId 来自 ContextUtil(已由父类恢复)。
     *
     * @param envelope 桥接消息封装
     */
    private void handleRuleTrigger(BridgeMessageEnvelope envelope) {
        String ruleIdentification = resolveTriggerRule(envelope);
        if (StrUtil.isBlank(ruleIdentification)) {
            log.warn("[BridgeIngressConsumer] RULE_TRIGGER missing triggerRuleIdentification traceId={}",
                envelope.getTraceId());
            return;
        }
        Long tenantId = ContextUtil.getTenantId();
        if (tenantId == null && StrUtil.isNotBlank(envelope.getTenantId())) {
            try {
                tenantId = Long.valueOf(envelope.getTenantId());
            } catch (NumberFormatException ignore) {
                // 解析失败用 null，下游 HTTP Interface 自行处理
            }
        }
        try {
            R<?> result = ruleJobHandlerFacade.triggerRulePolicy(tenantId, ruleIdentification);
            if (result == null || !result.getIsSuccess()) {
                String msg = result == null ? "null result" : result.getMsg();
                log.warn("[BridgeIngressConsumer] RULE_TRIGGER HTTP Interface failed traceId={} rule={} msg={}",
                    envelope.getTraceId(), ruleIdentification, msg);
                return;  // 触发失败不重投（避免规则反复触发的副作用）
            }
            log.info("[BridgeIngressConsumer] RULE_TRIGGER fired traceId={} tenantId={} rule={}",
                envelope.getTraceId(), tenantId, ruleIdentification);
        } catch (Exception e) {
            log.error("[BridgeIngressConsumer] RULE_TRIGGER exception traceId={} rule={}",
                envelope.getTraceId(), ruleIdentification, e);
            // 不抛 ── 规则触发的副作用不可重复执行（重投放大故障）
        }
    }

    /**
     * 从 envelope.rawMessage(JSON)顶层解析触发规则标识:优先 triggerRuleIdentification(业务唯一编码),
     * 兜底 triggerRuleId(数字主键转字符串);无则返回 null。
     *
     * @param envelope 桥接消息封装
     * @return 触发规则标识;无则返回 null
     */
    private String resolveTriggerRule(BridgeMessageEnvelope envelope) {
        String rawMessage = envelope.getRawMessage();
        if (StrUtil.isBlank(rawMessage) || !JSON.isValidObject(rawMessage)) {
            return null;
        }
        JSONObject json = JSON.parseObject(rawMessage);
        String ident = json.getString("triggerRuleIdentification");
        if (StrUtil.isNotBlank(ident)) {
            return ident;
        }
        Object id = json.get("triggerRuleId");
        if (id != null) {
            return String.valueOf(id);
        }
        return null;
    }
}
