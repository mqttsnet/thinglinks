package com.mqttsnet.thinglinks.base.api.fallback;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.base.api.BaseEmployeeApi;
import com.mqttsnet.thinglinks.base.vo.result.user.BaseEmployeeMcpResultVO;
import com.mqttsnet.thinglinks.base.vo.result.user.BaseEmployeeListMcpResultVO;
import com.mqttsnet.thinglinks.base.vo.result.user.BaseOrgMcpResultVO;

import java.util.List;

/**
 * BaseEmployeeApi 降级实现。
 *
 * <p>实例由熔断器反射创建，不是 Spring Bean，因此不能声明任何依赖。
 *
 * <p>返回 {@link R#timeout()} 而非空对象：调用方据此区分「上游不可用」与「确实没有数据」。
 *
 * @author mqttsnet
 * @date 2026-08-16
 */
public class BaseEmployeeApiFallback implements BaseEmployeeApi {

    @Override
    public R<BaseEmployeeMcpResultVO> findSelf(Long employeeId) {
        return R.timeout();
    }

    @Override
    public R<List<BaseOrgMcpResultVO>> listOrgsByNorthbound(String type, String name, Boolean state, Integer limit) {
        return R.timeout();
    }

    @Override
    public R<List<BaseEmployeeListMcpResultVO>> listEmployeesByNorthbound(String realName, Long orgId,
                                                                         String positionStatus, Integer limit) {
        return R.timeout();
    }
}
