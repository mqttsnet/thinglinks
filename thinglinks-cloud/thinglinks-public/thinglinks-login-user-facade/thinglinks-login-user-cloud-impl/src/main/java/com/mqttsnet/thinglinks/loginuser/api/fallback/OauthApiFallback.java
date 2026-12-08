package com.mqttsnet.thinglinks.loginuser.api.fallback;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.loginuser.api.OauthApi;

import java.util.List;

/**
 * OauthApi 降级实现。
 *
 * <p>实例由熔断器反射创建，不是 Spring Bean，因此不能声明任何依赖。
 *
 * @author mqttsnet
 */
public class OauthApiFallback implements OauthApi {

    /**
     * 可见资源查询降级为失败，不返回空集合：空集合会被鉴权侧理解为"该用户无任何权限"。
     */
    @Override
    public R<List<String>> findVisibleResource(Long employeeId, Long applicationId) {
        return R.timeout();
    }
}
