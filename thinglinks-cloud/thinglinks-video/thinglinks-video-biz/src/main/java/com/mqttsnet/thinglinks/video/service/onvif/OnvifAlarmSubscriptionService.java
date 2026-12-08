package com.mqttsnet.thinglinks.video.service.onvif;

/**
 * Description:
 * ONVIF 告警订阅重建。
 * <p>实现在 biz-protocol（需要 SOAP 客户端），而定时任务入口在 boot-impl，
 * 后者只依赖 biz，所以在这里开一个窄接口把两边接起来。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-07
 */
public interface OnvifAlarmSubscriptionService {

    /**
     * 重建当前租户下 ONVIF 设备的告警订阅，已有订阅的跳过。
     *
     * @return 本轮新建的订阅数
     */
    int reconcileSubscriptions();
}
