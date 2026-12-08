package com.mqttsnet.thinglinks.sop.api.fallback;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.sop.api.NotifyApi;
import com.mqttsnet.thinglinks.sop.dto.NotifyRequest;

/**
 * NotifyApi 降级实现。
 *
 * <p>实例由熔断器反射创建，不是 Spring Bean，因此不能声明任何依赖。
 *
 * @author mqttsnet
 */
public class NotifyApiFallback implements NotifyApi {

    @Override
    public R<Long> notify(NotifyRequest request) {
        return R.timeout();
    }
}
