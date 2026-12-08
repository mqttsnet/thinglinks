package com.mqttsnet.thinglinks.mqs.bridge.outbound;

import com.alibaba.fastjson2.JSON;
import com.mqttsnet.thinglinks.common.event.bridge.BridgeMessageEnvelope;
import com.mqttsnet.thinglinks.common.enums.DeviceActionTypeEnum;
import com.mqttsnet.thinglinks.constants.bus.MqsBridgeProperties;
import com.mqttsnet.thinglinks.mqs.bridge.BridgeOutboundPublisher;
import com.mqttsnet.thinglinks.mqs.event.report.DeviceDataReportContext;
import com.mqttsnet.thinglinks.mqs.event.report.DeviceDataReportPostProcessor;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 把物模型匹配后的结构化数据以 {@code THING_MODEL} 形态发布为设备事件。
 *
 * <p>经 {@link BridgeOutboundPublisher} 交给桥接专属线程池,与原始报文 {@code RAW} 并行发布；
 * Rule 的实时规则和数据桥接使用独立 Consumer Group，互不影响。
 *
 * <p>信封组装(含物模型结果的 JSON 序列化)全部推迟到出站池执行 ── 主链路 worker
 * 只提交一个构建器就返回,桥接开启与否都不改变上报落库的吞吐。
 *
 * @author mqttsnet
 * @since 2026-06-03
 */
@Component
@Slf4j
@RequiredArgsConstructor
public class DataReportDeviceEventPostProcessor implements DeviceDataReportPostProcessor {

    private final BridgeOutboundPublisher bridgeOutboundPublisher;
    private final MqsBridgeProperties bridgeProperties;

    @Override
    public boolean enabled() {
        // 桥接关闭时在这里短路:上报主链路据此跳过结构化数据组装,不做后面要丢弃的 Bean 转换
        return bridgeProperties.isEnabled();
    }

    @Override
    public boolean supports(DeviceDataReportContext ctx) {
        // 其他处理器启用时主链路仍会走到这里,必须再判一次,不能只靠 enabled()
        return bridgeProperties.isEnabled();
    }

    @Override
    public void onReported(DeviceDataReportContext ctx) {
        if (ctx == null || ctx.getNormalized() == null) {
            return;
        }
        try {
            // 构建器在出站池线程上执行:ctx 组装完成后不再被主链路改动,跨线程读取安全
            bridgeOutboundPublisher.submit(() -> toEnvelope(ctx));
        } catch (Exception e) {
            // 与调用方的 try/catch 构成双重保险:桥接出站的任何问题都不得让上报落库失败
            log.warn("[DataReportDeviceEvent] submit thing-model event failed device={} err={}",
                ctx.getDeviceIdentification(), e.getMessage());
        }
    }

    /**
     * 上报上下文 → 桥接信封。运行在出站池线程,不得依赖调用线程的 ThreadLocal。
     *
     * @param ctx 上报上下文
     * @return 桥接信封
     */
    private BridgeMessageEnvelope toEnvelope(DeviceDataReportContext ctx) {
        return BridgeMessageEnvelope.builder()
            .appId(ctx.getAppId())
            .productIdentification(ctx.getProductIdentification())
            .deviceIdentification(ctx.getDeviceIdentification())
            .actionType(DeviceActionTypeEnum.PUBLISH.getValue())
            .payloadKind(BridgeMessageEnvelope.PAYLOAD_KIND_THING_MODEL)
            // 物模型结构化数据直接放 rawMessage:下游 Sink/transform/trace 与 RAW 统一处理,0 改动
            .rawMessage(JSON.toJSONString(ctx.getNormalized()))
            .ts(ctx.getTs())
            // 事件时间对齐 RAW 路的透传字段:规则引擎最新快照防回退与防抖窗口以 eventUtc 为准
            .eventUtc(ctx.getTs())
            .build();
    }
}
