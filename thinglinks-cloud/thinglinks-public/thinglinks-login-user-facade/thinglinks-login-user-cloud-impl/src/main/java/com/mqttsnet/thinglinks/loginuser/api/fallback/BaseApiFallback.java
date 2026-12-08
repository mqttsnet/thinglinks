package com.mqttsnet.thinglinks.loginuser.api.fallback;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.loginuser.api.BaseApi;
import com.mqttsnet.thinglinks.model.entity.base.SysEmployee;
import com.mqttsnet.thinglinks.model.entity.base.SysOrg;
import com.mqttsnet.thinglinks.model.entity.base.SysPosition;

import java.util.List;

/**
 * BaseApi 降级实现。
 *
 * <p>实例由熔断器反射创建，不是 Spring Bean，因此不能声明任何依赖。
 *
 * @author mqttsnet
 */
public class BaseApiFallback implements BaseApi {

    @Override
    public R<SysEmployee> getEmployeeById(Long id) {
        return R.timeout();
    }

    @Override
    public R<SysOrg> getOrgById(Long id) {
        return R.timeout();
    }

    @Override
    public R<SysPosition> getPositionById(Long id) {
        return R.timeout();
    }

    @Override
    public R<List<String>> findRoleCodeByEmployeeId(Long employeeId) {
        return R.timeout();
    }

    @Override
    public R<List<SysOrg>> findDeptByEmployeeId(Long employeeId, Long companyId) {
        return R.timeout();
    }

    @Override
    public R<List<SysOrg>> findCompanyByEmployeeId(Long employeeId) {
        return R.timeout();
    }
}
