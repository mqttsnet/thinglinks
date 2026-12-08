package com.mqttsnet.thinglinks.base.converter;

import com.mqttsnet.thinglinks.base.vo.result.user.BaseEmployeeListMcpResultVO;
import com.mqttsnet.thinglinks.base.vo.result.user.BaseEmployeeResultVO;

/**
 * Description:
 * 员工清单 MCP 出参转换器。
 *
 * <p>白名单裁剪集中在这里，Service 只取数。
 * <b>加字段前想清楚：这里的每个字段都会原样发给大模型，并进入对话记录与第三方客户端。</b>
 *
 * <p><b>源 VO 上挂着整个 {@code SysUser}（{@code defUser}），里面是
 * username / nickName / email / mobile / idCard —— 全部是加密列存的个人信息。
 * 这里逐字段列举而不是整体 copy，就是为了让「漏掉个人信息」成为默认行为</b>：
 * 用 copy 的话，源 VO 哪天多带一个身份证号就自动发给大模型了，而且不会有任何报错。
 *
 * <p>要联系某人请走控制台，本工具只回答「有哪些人、是谁、在哪个部门、在职与否」。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026/8/17
 */
public class BaseEmployeeListMcpConverter {

    private BaseEmployeeListMcpConverter() {
    }

    public static BaseEmployeeListMcpResultVO toMcp(BaseEmployeeResultVO employee) {
        if (employee == null) {
            return null;
        }
        return BaseEmployeeListMcpResultVO.builder()
                .employeeId(employee.getId())
                .realName(employee.getRealName())
                .positionStatus(employee.getPositionStatus())
                .positionStatusDesc(employee.getPositionStatus())
                .state(employee.getState())
                .activeStatus(employee.getActiveStatus())
                .orgIdList(employee.getOrgIdList())
                .companyId(employee.getLastCompanyId())
                .deptId(employee.getLastDeptId())
                .positionId(employee.getPositionId())
                .build();
    }
}
