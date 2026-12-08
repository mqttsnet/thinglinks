package com.mqttsnet.thinglinks.oauth.api.fallback;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.model.vo.result.LoginIdentityResultVO;
import com.mqttsnet.thinglinks.oauth.api.LoginIdentityApi;

/**
 * LoginIdentityApi 降级实现。
 *
 * <p>实例由熔断器反射创建，不是 Spring Bean，因此不能声明任何依赖。
 *
 * <p>解析不可用时返回超时而非空身份，避免调用方把降级结果当成"该用户不属于任何企业"。
 *
 * @author mqttsnet
 */
public class LoginIdentityApiFallback implements LoginIdentityApi {

    @Override
    public R<LoginIdentityResultVO> resolve(Long userId, Long tenantId) {
        return R.timeout();
    }
}
