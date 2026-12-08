package com.mqttsnet.thinglinks.mqs.bus.bridge;

import java.util.Optional;

import cn.hutool.core.util.StrUtil;
import com.mqttsnet.thinglinks.bus.stage.AbstractDeviceEventStage;
import com.mqttsnet.thinglinks.bus.stage.StageContext;
import com.mqttsnet.thinglinks.common.event.bridge.BridgeMessageEnvelope;
import com.mqttsnet.thinglinks.common.mq.KafkaTopicConstant;
import com.mqttsnet.thinglinks.constants.bus.MqsBridgeProperties;
import com.mqttsnet.thinglinks.entity.protocol.DeviceProtocolEvent;
import com.mqttsnet.thinglinks.enumeration.bus.StagePhaseEnum;
import com.mqttsnet.thinglinks.mqs.bridge.BridgeOutboundPublisher;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 设备事件旁路投递 Stage，POST 阶段把 {@code RAW} 协议事件交给桥接出站池。
 *
 * <p>本 Stage 不做序列化,只把信封构建器交给 {@link BridgeOutboundPublisher};
 * 桥接的任何积压都停在出站池,不会传导回设备数据上报主链路。
 *
 * @author mqttsnet
 * @since 2026-05-10
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class DeviceEventRelayStage extends AbstractDeviceEventStage {

    private static final String PROTOCOL_FALLBACK = "INTERNAL";

    private final BridgeOutboundPublisher bridgeOutboundPublisher;
    private final MqsBridgeProperties bridgeProperties;

    @Override
    public StagePhaseEnum getPhase() {
        return StagePhaseEnum.POST;
    }

    @Override
    public int getOrder() {
        return 100;
    }

    @Override
    public boolean supports(DeviceProtocolEvent event) {
        // 桥接关闭时在这里短路:AsyncStageRunner 按 supports() 过滤,返回 false 则连线程池任务
        // 和上下文快照都不会创建,零开销跳过,也不打日志
        return bridgeProperties.isEnabled() && event != null && event.getEventType() != null;
    }

    @Override
    protected void doExecute(DeviceProtocolEvent event, StageContext context) {
        // 只提交构建器:信封组装与序列化都在桥接出站池执行。
        // 本 Stage 虽已跑在 POST 池上,但 mqsBusDefaultExecutor 是 CallerRunsPolicy ──
        // 队列满时任务会退回主链路 worker,所以这里必须保持轻,不能做序列化。
        try {
            bridgeOutboundPublisher.submit(() -> {
                BridgeMessageEnvelope envelope = toEnvelope(event);
                warnIfIdentityIncomplete(envelope);
                return envelope;
            });
        } catch (Exception e) {
            // 与 AsyncStageRunner 的 try/catch 构成双重保险:桥接出站的任何问题都不得冒泡
            log.warn("[bus.device-event.relay] submit failed traceId={} clientId={} action={} err={}",
                event.getTraceId(), event.getClientId(), event.getEventType(), e.getMessage());
        }
    }

    /**
     * event → envelope 字段映射.
     * <p>{@code ts} 优先 {@code eventUtc}(事件真实发生瞬间)后 {@code ts}(adapter 入站瞬间)兜底;
     * {@code eventHlc} 透传因果时钟供 rule 端 dedup / 排序;
     * {@code eventUtc} 透传设备事件真实发生瞬间供下游业务展示 / 时序入库.
     */
    private BridgeMessageEnvelope toEnvelope(DeviceProtocolEvent event) {
        return BridgeMessageEnvelope.builder()
            .traceId(event.getTraceId())
            .tenantId(event.getTenantId())
            .protocolType(StrUtil.nullToDefault(event.getProtocolType(), PROTOCOL_FALLBACK))
            .actionType(event.getEventType())
            .clientId(StrUtil.nullToDefault(event.getClientId(), StrUtil.EMPTY))
            .userId(event.getUserId())
            .address(event.getAddress())
            .appId(event.getAppId())
            .productIdentification(event.getProductIdentification())
            .deviceIdentification(event.getDeviceIdentification())
            .topic(event.getTopic())
            .rawMessage(event.getRawMessage())
            .payloadKind(BridgeMessageEnvelope.PAYLOAD_KIND_RAW)
            .ts(Optional.ofNullable(event.getEventUtc()).orElse(event.getTs()))
            .eventHlc(event.getEventHlc())
            .eventUtc(event.getEventUtc())
            .build();
    }

    private void warnIfIdentityIncomplete(BridgeMessageEnvelope envelope) {
        if (StrUtil.hasBlank(envelope.getTenantId(), envelope.getProductIdentification(),
            envelope.getDeviceIdentification())) {
            log.warn("[bus.device-event.relay] identity incomplete before Kafka send traceId={} clientId={} tenantId={} product={} device={} action={} topic={}",
                envelope.getTraceId(), envelope.getClientId(), envelope.getTenantId(),
                envelope.getProductIdentification(), envelope.getDeviceIdentification(),
                envelope.getActionType(), envelope.getTopic());
        }
    }
}
