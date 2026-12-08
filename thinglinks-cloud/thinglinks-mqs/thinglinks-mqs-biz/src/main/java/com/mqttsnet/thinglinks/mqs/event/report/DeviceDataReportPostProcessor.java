package com.mqttsnet.thinglinks.mqs.event.report;

import org.springframework.core.Ordered;

/**
 * 数据上报后置处理器(SPI)── 设备上行 PUBLISH 经物模型匹配落库后触发的扩展点。
 *
 * <p>默认实现 {@link DataReportDeviceEventPostProcessor} 把物模型结构化数据发布为 Kafka 设备事件;
 * 二开可再注册 {@code @Component implements DeviceDataReportPostProcessor} 实现自定义输出
 * (推送自有系统 / 实时分析等),无需改动上报落库主链路。
 *
 * <p>触发处统一 try/catch 包裹,任一处理器异常只 warn 不阻断主链路。
 *
 * @author mqttsnet
 * @since 2026-06-03
 */
public interface DeviceDataReportPostProcessor extends Ordered {

    /**
     * 处理器当前是否启用(默认启用)。
     *
     * <p>不接受上下文,因此可以在主链路构造结构化数据【之前】判定 ── 全部处理器都未启用时,
     * 上报链路会跳过物模型结果对象的组装,不做后面注定要丢弃的 Bean 转换。
     * 实现应保持极轻量(读开关即可),它会在每条上报上被调用。
     *
     * <p>与 {@link #supports(DeviceDataReportContext)} 的分工:本方法是与单条上报无关的
     * 全局开关,用于省掉数据准备;{@code supports} 是按上下文的逐条过滤。
     *
     * @return {@code true} 启用
     */
    default boolean enabled() {
        return true;
    }

    /**
     * 是否处理本次上报(默认全部处理)。
     *
     * @param ctx 上报上下文
     * @return {@code true} 处理
     */
    default boolean supports(DeviceDataReportContext ctx) {
        return true;
    }

    /**
     * 物模型匹配落库后回调。
     *
     * @param ctx 上报上下文(含物模型结构化数据)
     */
    void onReported(DeviceDataReportContext ctx);

    @Override
    default int getOrder() {
        return 100;
    }
}
