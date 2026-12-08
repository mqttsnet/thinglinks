package com.mqttsnet.thinglinks.ai.tool.platform.org;

import com.mqttsnet.thinglinks.ai.tool.ToolErrors;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.basic.utils.ArgumentAssert;
import com.mqttsnet.thinglinks.ai.vo.result.MyProfileResultVO;
import com.mqttsnet.thinglinks.base.facade.BaseEmployeeFacade;
import com.mqttsnet.thinglinks.base.vo.result.user.BaseEmployeeMcpResultVO;
import com.mqttsnet.thinglinks.system.facade.DefTenantFacade;
import com.mqttsnet.thinglinks.system.facade.DefUserFacade;
import com.mqttsnet.thinglinks.system.vo.result.tenant.DefTenantMcpResultVO;
import com.mqttsnet.thinglinks.system.vo.result.tenant.DefUserMcpResultVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Collections;
import java.util.List;

/**
 * 完整身份画像。跨两个库取数：账号在默认库（system），员工与组织在租户库（base）。
 *
 * @author mqttsnet
 * @date 2026-08-16
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ProfileTool {

    private final DefUserFacade defUserFacade;
    private final BaseEmployeeFacade baseEmployeeFacade;
    private final DefTenantFacade defTenantFacade;

    public MyProfileResultVO currentProfile() {
        Long userId = ContextUtil.getUserId();
        Long employeeId = ContextUtil.getEmployeeId();
        Long tenantId = ContextUtil.getTenantId();
        ArgumentAssert.notNull(userId, "无法获取当前用户");
        ArgumentAssert.notNull(employeeId, "无法获取当前员工身份");

        DefUserMcpResultVO user = unwrap(defUserFacade.findSelf(userId), "账号信息");
        BaseEmployeeMcpResultVO employee = unwrap(baseEmployeeFacade.findSelf(employeeId), "员工信息");
        // 企业名称属于锦上添花，取不到不影响画像本身，因此单独兜底而非整体失败
        String tenantName = tenantId == null ? null : tenantName(tenantId);

        List<String> orgNames = employee == null || employee.getOrgNames() == null
                ? Collections.emptyList() : employee.getOrgNames();

        return MyProfileResultVO.builder()
                .userId(userId)
                .username(user == null ? null : user.getUsername())
                .nickName(user == null ? null : user.getNickName())
                .realName(employee == null ? null : employee.getRealName())
                .employeeId(employeeId)
                .tenantId(tenantId)
                .tenantName(tenantName)
                .positionName(employee == null ? null : employee.getPositionName())
                .companyName(employee == null ? null : employee.getCompanyName())
                .deptName(employee == null ? null : employee.getDeptName())
                .orgNames(orgNames)
                .positionStatus(employee == null ? null : employee.getPositionStatus())
                .activeStatus(employee == null ? null : employee.getActiveStatus())
                .employeeEnabled(employee == null ? null : employee.getState())
                .withoutOrg(orgNames.isEmpty())
                .build();
    }

    /**
     * 上游降级与"确实没有数据"必须区分：都返回 null 的话，画像会缺字段而看不出原因
     */
    private <T> T unwrap(R<T> result, String what) {
        if (result.getCode() == R.TIMEOUT_CODE) {
            throw ToolErrors.downstreamUnavailable(what + "服务");
        }
        return result.getData();
    }

    private String tenantName(Long tenantId) {
        R<DefTenantMcpResultVO> result = defTenantFacade.findSelf(tenantId);
        if (result.getCode() == R.TIMEOUT_CODE || result.getData() == null) {
            log.warn("[ai-mcp] 画像取企业名称失败 tenantId={} code={}", tenantId, result.getCode());
            return null;
        }
        return result.getData().getName();
    }
}
