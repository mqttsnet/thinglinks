package com.mqttsnet.thinglinks.mqs.uplink.handler;

import java.nio.charset.StandardCharsets;

import cn.hutool.core.util.StrUtil;
import com.mqttsnet.thinglinks.entity.uplink.source.UplinkMessageEventSource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * @program: thinglinks-cloud
 * @description: 其他默认Topic处理器
 * @author: ShiHuan Sun
 * @e-mainl: 13733918655@163.com
 * @date: 2023-05-05 22:55
 **/
@Service
@Slf4j
public class DefaultHandler implements TopicHandler {

    /**
     * 未命中任何 topic 处理器时的兜底 ── 只记录,不落库、不解析物模型。
     *
     * <p>用 warn 而非 info:走到这里意味着设备发上来的报文平台没有真正处理
     * (常见于厂商私有 topic 没配前置转换脚本,或 WS 无 topic 报文兜底成 {@code #}),
     * 设备侧却以为发送成功 —— 这属于需要被看见的静默丢弃,不该淹没在 info 噪声里。
     *
     * @param eventSource 上行消息源
     */
    @Override
    public void handle(UplinkMessageEventSource eventSource) {
        String topic = eventSource.getTopic();
        String qos = eventSource.getQos();
        byte[] payloadBytes = eventSource.getPayloadBytes();
        String body = StrUtil.str(payloadBytes, StandardCharsets.UTF_8);
        log.warn("[DefaultHandler] 未匹配到 topic 处理器,报文未落库, topic: {}, qos: {}, payload(body): {}", topic, qos, body);
    }
}
