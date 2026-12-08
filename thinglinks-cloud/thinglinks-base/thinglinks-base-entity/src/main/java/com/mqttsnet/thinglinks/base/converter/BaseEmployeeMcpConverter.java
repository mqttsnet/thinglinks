package com.mqttsnet.thinglinks.base.converter;

import com.mqttsnet.thinglinks.base.entity.user.BaseEmployee;
import com.mqttsnet.thinglinks.base.entity.user.BaseOrg;
import com.mqttsnet.thinglinks.base.entity.user.BasePosition;
import com.mqttsnet.thinglinks.base.vo.result.user.BaseEmployeeMcpResultVO;

import java.util.List;

/**
 * Description:
 * 员工 MCP 出参转换器
 *
 * <p>白名单裁剪集中在这里，Service 只取数。
 * <b>加字段前想清楚：这里的每个字段都会原样发给大模型，并进入对话记录与第三方客户端。</b>
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026/8/16
 */
public class BaseEmployeeMcpConverter {

    private BaseEmployeeMcpConverter() {
    }

    /**
     * @param employee 员工
     * @param company  主单位，员工未挂组织时为 null，是常态
     * @param dept     主部门，同上
     * @param position 岗位，可为 null
     * @param orgNames 归属组织名称清单，可为空
     */
    public static BaseEmployeeMcpResultVO toSelf(BaseEmployee employee, BaseOrg company, BaseOrg dept,
                                                 BasePosition position, List<String> orgNames) {
        if (employee == null) {
            return null;
        }
        return BaseEmployeeMcpResultVO.builder()
                .id(employee.getId())
                .realName(employee.getRealName())
                .isDefault(employee.getIsDefault())
                .state(employee.getState())
                .positionStatus(employee.getPositionStatus())
                .activeStatus(employee.getActiveStatus())
                .positionId(employee.getPositionId())
                .positionName(position == null ? null : position.getName())
                .companyId(employee.getLastCompanyId())
                .companyName(company == null ? null : company.getName())
                .deptId(employee.getLastDeptId())
                .deptName(dept == null ? null : dept.getName())
                .orgNames(orgNames)
                .build();
    }
}
