package com.mqttsnet.thinglinks.video.facade;

import com.mqttsnet.basic.base.R;

/**
 * 设备侧 GB28181 SUBSCRIBE 续订的部署无关门面。
 */
public interface VideoSubscriptionOpenInnerFacade {

    /**
     * 按严格逻辑事件值触发到期续订或缺失 Dialog 的恢复首订。
     *
     * @param deviceIdentification 设备国标编号
     * @param eventType             Catalog/Alarm/MobilePosition
     * @return 调用结果；data=false 只表示本次无须续订或未获得生命周期锁
     */
    R<Boolean> renewDeviceSubscription(String deviceIdentification, String eventType);
}
