package com.mqttsnet.thinglinks.system.api.fallback;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.system.api.DefApplicationInnerApi;
import com.mqttsnet.thinglinks.system.vo.result.application.DefApplicationMcpResultVO;

import java.util.List;

/**
 * DefApplicationInnerApi 降级实现。
 *
 * <p>实例由熔断器反射创建，不是 Spring Bean，因此不能声明任何依赖。
 *
 * <p>返回 {@link R#timeout()} 而非空列表：空列表与「确实没开通任何应用」无法区分。
 *
 * @author mqttsnet
 * @date 2026-08-16
 */
public class DefApplicationInnerApiFallback implements DefApplicationInnerApi {

    @Override
    public R<List<DefApplicationMcpResultVO>> listSelf(Long tenantId) {
        return R.timeout();
    }
}
