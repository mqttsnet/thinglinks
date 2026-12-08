package com.mqttsnet.thinglinks.base.facade.impl;

import com.mqttsnet.thinglinks.base.api.BaseEmployeeApi;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.base.facade.BaseEmployeeFacade;
import com.mqttsnet.thinglinks.base.vo.result.user.BaseEmployeeMcpResultVO;
import com.mqttsnet.thinglinks.base.vo.result.user.BaseEmployeeListMcpResultVO;
import com.mqttsnet.thinglinks.base.vo.result.user.BaseOrgMcpResultVO;

import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;

/**
 * @author mqttsnet
 * @date 2026-08-16
 */
@Service
@RequiredArgsConstructor
public class BaseEmployeeFacadeImpl implements BaseEmployeeFacade {

    @Autowired
    @Lazy  // 一定要延迟加载，否则thinglinks-gateway-server无法启动
    private BaseEmployeeApi baseEmployeeApi;

    @Override
    public R<BaseEmployeeMcpResultVO> findSelf(Long employeeId) {
        return baseEmployeeApi.findSelf(employeeId);
    }

    @Override
    public R<List<BaseOrgMcpResultVO>> listOrgsByNorthbound(String type, String name, Boolean state, Integer limit) {
        return baseEmployeeApi.listOrgsByNorthbound(type, name, state, limit);
    }

    @Override
    public R<List<BaseEmployeeListMcpResultVO>> listEmployeesByNorthbound(String realName, Long orgId,
                                                                         String positionStatus, Integer limit) {
        return baseEmployeeApi.listEmployeesByNorthbound(realName, orgId, positionStatus, limit);
    }
}
