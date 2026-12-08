package com.mqttsnet.thinglinks.loginuser.api.fallback;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.loginuser.api.SystemApi;
import com.mqttsnet.thinglinks.model.entity.system.SysUser;

/**
 * SystemApi 降级实现。
 *
 * <p>实例由熔断器反射创建，不是 Spring Bean，因此不能声明任何依赖。
 *
 * @author mqttsnet
 */
public class SystemApiFallback implements SystemApi {

    @Override
    public R<SysUser> getUserById(Long id) {
        return R.timeout();
    }
}
