package com.mqttsnet.thinglinks.system.api.fallback;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.model.vo.result.ResourceApiVO;
import com.mqttsnet.thinglinks.system.api.DefResourceApi;

import java.util.List;

/**
 * DefResourceApi 降级实现。
 *
 * <p>实例由熔断器反射创建，不是 Spring Bean，因此不能声明任何依赖。
 *
 * <p>远程不可用时显式返回失败，让网关保留最近一次成功的权限快照。
 *
 * @author mqttsnet
 */
public class DefResourceApiFallback implements DefResourceApi {

    @Override
    public R<List<ResourceApiVO>> findAllApi() {
        return R.timeout();
    }
}
