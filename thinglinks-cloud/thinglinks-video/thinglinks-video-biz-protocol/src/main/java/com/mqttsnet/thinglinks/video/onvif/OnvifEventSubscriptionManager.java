package com.mqttsnet.thinglinks.video.onvif;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Description:
 * ONVIF 拉取点订阅登记表。
 * <p>订阅地址是设备在 {@code CreatePullPointSubscription} 时临时分配的，
 * 后续每次 {@code PullMessages} 都要发到同一个地址，所以必须留存。
 * <p>与 GB28181 的会话句柄同理，这是节点内的运行期状态，进程重启后需要重新订阅。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-07
 */
@Slf4j
@Component
public class OnvifEventSubscriptionManager {

    /**
     * 设备标识 → 订阅信息。
     */
    private final Map<String, Subscription> subscriptions = new ConcurrentHashMap<>();

    /**
     * 一条订阅。
     *
     * @param subscriptionUrl 订阅端点地址
     * @param tenantId        订阅所属租户，轮询落库时要用它恢复上下文
     * @param subscribedAt    订阅建立时刻
     */
    public record Subscription(String subscriptionUrl, Long tenantId, Instant subscribedAt) {
    }

    /**
     * 登记订阅，已有的会被替换。
     *
     * @param deviceIdentification 设备标识
     * @param subscriptionUrl      订阅端点地址
     * @param tenantId             订阅所属租户
     */
    public void put(String deviceIdentification, String subscriptionUrl, Long tenantId) {
        subscriptions.put(deviceIdentification, new Subscription(subscriptionUrl, tenantId, Instant.now()));
        log.info("[ONVIF] 告警订阅已登记: deviceIdentification={}, tenantId={}, subscriptionUrl={}",
                deviceIdentification, tenantId, subscriptionUrl);
    }

    /**
     * 取订阅。
     *
     * @param deviceIdentification 设备标识
     * @return 订阅信息
     */
    public Optional<Subscription> get(String deviceIdentification) {
        return Optional.ofNullable(subscriptions.get(deviceIdentification));
    }

    /**
     * 移除订阅。
     *
     * @param deviceIdentification 设备标识
     * @return 被移除的订阅
     */
    public Optional<Subscription> remove(String deviceIdentification) {
        return Optional.ofNullable(subscriptions.remove(deviceIdentification));
    }

    /**
     * 当前全部订阅的快照，供轮询遍历。
     *
     * @return 设备标识到订阅的映射快照
     */
    public Map<String, Subscription> snapshot() {
        return Map.copyOf(subscriptions);
    }
}
