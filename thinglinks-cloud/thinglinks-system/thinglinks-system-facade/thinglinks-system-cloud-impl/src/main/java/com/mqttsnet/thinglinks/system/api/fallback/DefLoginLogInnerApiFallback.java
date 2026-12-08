package com.mqttsnet.thinglinks.system.api.fallback;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.system.api.DefLoginLogInnerApi;
import com.mqttsnet.thinglinks.system.vo.result.system.DefLoginLogHistoryMcpResultVO;

/**
 * DefLoginLogInnerApi 降级实现。
 *
 * <p>实例由熔断器反射创建，不是 Spring Bean，因此不能声明任何依赖。
 *
 * <p>返回 {@link R#timeout()} 而非空清单：空清单与「这段时间确实没登录过」在调用方眼里完全一样，
 * 而后者会被当成结论说出去。
 *
 * @author mqttsnet
 * @date 2026-08-16
 */
public class DefLoginLogInnerApiFallback implements DefLoginLogInnerApi {

    @Override
    public R<DefLoginLogHistoryMcpResultVO> findSelfHistory(Long tenantId, Long userId, Integer days, Integer limit) {
        return R.timeout();
    }
}
