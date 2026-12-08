package com.mqttsnet.thinglinks.system.api.fallback;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.system.api.DefUserInnerApi;
import com.mqttsnet.thinglinks.system.vo.result.tenant.DefUserMcpResultVO;

/**
 * DefUserInnerApi 降级实现。
 *
 * <p>实例由熔断器反射创建，不是 Spring Bean，因此不能声明任何依赖。
 *
 * <p>返回 {@link R#timeout()} 而非空对象：调用方据此区分「上游不可用」与「确实没有数据」。
 *
 * @author mqttsnet
 * @date 2026-08-16
 */
public class DefUserInnerApiFallback implements DefUserInnerApi {

    @Override
    public R<DefUserMcpResultVO> findSelf(Long userId) {
        return R.timeout();
    }
}
