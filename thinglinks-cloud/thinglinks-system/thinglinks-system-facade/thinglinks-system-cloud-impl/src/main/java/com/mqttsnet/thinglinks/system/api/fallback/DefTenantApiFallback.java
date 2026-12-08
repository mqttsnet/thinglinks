package com.mqttsnet.thinglinks.system.api.fallback;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.system.api.DefTenantApi;
import com.mqttsnet.thinglinks.system.entity.tenant.DefTenant;

import java.util.List;

/**
 * DefTenantApi 降级实现。
 *
 * <p>实例由熔断器反射创建，不是 Spring Bean，因此不能声明任何依赖。
 *
 * @author mqttsnet
 */
public class DefTenantApiFallback implements DefTenantApi {

    @Override
    public R<List<DefTenant>> findAllTenant() {
        return R.timeout();
    }
}
