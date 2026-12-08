package com.mqttsnet.thinglinks.mqs.uplink.handler.support;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.cloud.context.config.annotation.RefreshScope;
import org.springframework.stereotype.Component;

/**
 * 物模型查询(model/query)的下行体积闸。
 *
 * <p>超过 broker 单消息上限的报文会被 broker 静默丢弃 ── 设备侧表现为"什么都没收到",
 * 极难排查。所以宁可分片多跑几轮,也不能一次超发。
 *
 * @author mqttsnet
 */
@Getter
@Setter
@Component
@RefreshScope
@ConfigurationProperties(prefix = "thinglinks.mqs.model-query")
public class ModelQueryProperties {

    /**
     * 单片 dataBody(明文 JSON)的字节上限。默认 192 KB,给协议信封留出余量。
     *
     * <p>口径是**明文 dataBody 的 UTF-8 字节数**,不是最终报文长度。设备开启加密时
     * 装配器会自动按 {@link #cipherInflationPercent} 折算有效预算,无需运维另行调低。
     *
     * <p>需按 broker 实际的单消息上限回调:BifroMQ 侧配置项为 {@code maxUserPayloadBytes}。
     */
    private int payloadMaxBytes = 192 * 1024;

    /**
     * 密文相对明文的体积膨胀百分比,默认 140(即密文按明文的 1.4 倍估算)。
     *
     * <p>对 {@code encryptMethod != 0} 的设备,有效预算 = payloadMaxBytes * 100 / 该值。
     * 取 140 是对「分组密码补齐 + Base64 编码(约 4/3)」的保守估计;
     * 估算偏差大时调这个值,不用动 payloadMaxBytes。
     */
    private int cipherInflationPercent = 140;
}
