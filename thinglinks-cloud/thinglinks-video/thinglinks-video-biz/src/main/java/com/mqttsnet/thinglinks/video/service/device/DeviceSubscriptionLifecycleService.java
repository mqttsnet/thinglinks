package com.mqttsnet.thinglinks.video.service.device;

import com.mqttsnet.thinglinks.video.dto.gb28181.subscribe.DeviceSubscribeEventType;

/**
 * GB28181 设备侧 SIP SUBSCRIBE 生命周期。
 *
 * <p>实现必须以当前租户、设备编号和逻辑事件类型为互斥维度，串行完成
 * Dialog 缓存检查、SIP 发送/等待和缓存更新。</p>
 */
public interface DeviceSubscriptionLifecycleService {

    /**
     * Dialog 不存在时发起首次订阅。
     *
     * @return true 表示本次已成功建立并保存 Dialog；false 表示已有 Dialog 或未抢到锁，未发送
     * @throws RuntimeException SIP、响应校验或缓存操作失败时向上抛出
     */
    boolean subscribeIfAbsent(String deviceIdentification, DeviceSubscribeEventType eventType);

    /**
     * 使用显式上报间隔发起移动位置首次订阅。已有 Dialog 或 pending 时保持幂等。
     *
     * @param interval 正数秒值；仅适用于 {@link DeviceSubscribeEventType#MOBILE_POSITION}
     */
    boolean subscribeIfAbsent(String deviceIdentification,
                              DeviceSubscribeEventType eventType,
                              int interval);

    /**
     * Dialog 已到半周期续订点时续订；三次连续失败后删除旧 Dialog。
     * Dialog 不存在时执行恢复型首次订阅。
     *
     * @return true 表示本次已成功建立或续订 Dialog；false 表示锁内复查后尚未到续订点，
     * 或本次未抢到锁
     * @throws RuntimeException SIP、响应校验或缓存操作失败时，在按规则累计失败次数后向上抛出
     */
    boolean renewIfDue(String deviceIdentification, DeviceSubscribeEventType eventType);

    /**
     * Dialog 存在时发送同 Dialog 的 expires=0 取消订阅，并在同步发送成功后删除缓存。
     *
     * @return true 表示已发出取消订阅并删除 Dialog；false 表示 Dialog 不存在或未抢到锁
     * @throws RuntimeException 同步发送或缓存操作失败时向上抛出
     */
    boolean unsubscribeIfPresent(String deviceIdentification, DeviceSubscribeEventType eventType);
}
