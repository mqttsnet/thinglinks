package com.mqttsnet.thinglinks.base.facade.impl;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.base.converter.BaseEmployeeMcpConverter;
import com.mqttsnet.thinglinks.base.facade.BaseEmployeeFacade;
import com.mqttsnet.thinglinks.base.service.user.BaseEmployeeOrgRelService;
import com.mqttsnet.thinglinks.base.service.user.BaseEmployeeService;
import com.mqttsnet.thinglinks.base.service.user.BaseOrgService;
import com.mqttsnet.thinglinks.base.support.OrgEmployeeQuerySupport;
import com.mqttsnet.thinglinks.base.vo.result.user.BaseEmployeeListMcpResultVO;
import com.mqttsnet.thinglinks.base.vo.result.user.BaseOrgMcpResultVO;
import com.mqttsnet.thinglinks.base.vo.result.user.BaseEmployeeMcpResultVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * @author mqttsnet
 * @date 2026-08-16
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BaseEmployeeFacadeImpl implements BaseEmployeeFacade {

    private final BaseEmployeeService baseEmployeeService;

    private final BaseOrgService baseOrgService;

    private final BaseEmployeeOrgRelService baseEmployeeOrgRelService;

    @Override
    public R<BaseEmployeeMcpResultVO> findSelf(Long employeeId) {
        // 与 InnerController 走同一个 Converter，两条部署路径的出参形状不会漂
        BaseEmployeeService.EmployeeDetail detail = baseEmployeeService.findSelf(employeeId);
        return R.success(detail == null ? null : BaseEmployeeMcpConverter.toSelf(
                detail.employee(), detail.company(), detail.dept(), detail.position(), detail.orgNames()));
    }

    @Override
    public R<List<BaseOrgMcpResultVO>> listOrgsByNorthbound(String type, String name, Boolean state, Integer limit) {
        try {
            // 与 InnerController 走同一个 Support，两条部署路径的行为不会漂
            return R.success(OrgEmployeeQuerySupport.listOrgs(
                    baseOrgService, baseEmployeeOrgRelService, type, name, state, limit));
        } catch (Exception e) {
            log.error("查询组织架构失败", e);
            return R.fail("查询组织架构失败: " + e.getMessage());
        }
    }

    @Override
    public R<List<BaseEmployeeListMcpResultVO>> listEmployeesByNorthbound(String realName, Long orgId,
                                                                         String positionStatus, Integer limit) {
        try {
            return R.success(OrgEmployeeQuerySupport.listEmployees(
                    baseEmployeeService, realName, orgId, positionStatus, limit));
        } catch (Exception e) {
            log.error("查询员工清单失败", e);
            return R.fail("查询员工清单失败: " + e.getMessage());
        }
    }
}
