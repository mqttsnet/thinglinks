package com.mqttsnet.thinglinks.base.api.fallback;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.base.api.BaseOperationLogInnerApi;
import com.mqttsnet.thinglinks.base.vo.result.system.BaseOperationLogAuditMcpResultVO;
import com.mqttsnet.thinglinks.base.vo.result.system.BaseOperationLogHistoryMcpResultVO;

/**
 * BaseOperationLogInnerApi 降级实现。
 *
 * <p>实例由熔断器反射创建，不是 Spring Bean，不能声明依赖。
 * 返回 {@link R#timeout()} 而非空清单：空清单与「这段时间确实没操作过」无法区分。
 *
 * @author mqttsnet
 * @date 2026-08-16
 */
public class BaseOperationLogInnerApiFallback implements BaseOperationLogInnerApi {

    @Override
    public R<BaseOperationLogHistoryMcpResultVO> findSelfHistory(Long userId, Integer days, Integer limit) {
        return R.timeout();
    }

    @Override
    public R<BaseOperationLogAuditMcpResultVO> findAuditHistory(String operator, String description, String type,
                                                               Integer days, Integer limit) {
        return R.timeout();
    }
}
