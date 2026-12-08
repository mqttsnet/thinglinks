package com.mqttsnet.thinglinks.oauth.api.fallback;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.oauth.api.CaptchaApi;

/**
 * CaptchaApi 降级实现。
 *
 * <p>实例由熔断器反射创建，不是 Spring Bean，因此不能声明任何依赖。
 *
 * @author mqttsnet
 */
public class CaptchaApiFallback implements CaptchaApi {

    /**
     * 验证码校验降级为失败结果，不能返回校验通过。
     */
    @Override
    public R<Boolean> check(String key, String code, String templateCode) {
        return R.timeout();
    }
}
