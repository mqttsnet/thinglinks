package com.mqttsnet.thinglinks.ai.tool.platform.org;

import com.mqttsnet.thinglinks.ai.tool.ToolErrors;
import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.basic.utils.ArgumentAssert;
import com.mqttsnet.thinglinks.ai.vo.result.EmployeesResultVO;
import com.mqttsnet.thinglinks.base.facade.BaseEmployeeFacade;
import com.mqttsnet.thinglinks.base.vo.result.user.BaseEmployeeListMcpResultVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * 员工清单。取数走 {@link BaseEmployeeFacade#listEmployeesByNorthbound}，
 * 底层为 {@code /inner/baseEmployee}。
 *
 * <p><b>平台侧「拿到 employeeId」的入口</b>，地位等同设备侧的 {@code list_devices}：
 * 其余按人查的工具都需要 employeeId，这个工具负责把它找出来。
 *
 * <p>两件事是硬约束：
 * <ol>
 * <li>条数上限。一个企业几百号人全回给模型，既读不完也会把上下文占满。</li>
 * <li><b>零联系方式</b>。源 VO 上挂着整个 {@code SysUser}（username / nickName / email /
 * mobile / idCard 全是加密列存的个人信息），下游的转换器逐字段列举而不是整体 copy，
 * 让「漏掉个人信息」成为默认行为——用 copy 的话，源 VO 哪天多带一个身份证号就自动发出去了。</li>
 * </ol>
 *
 * <p>{@code realName} 模糊匹配是<b>真的生效</b>的（员工实名未加密）。用户表的用户名与昵称是加密列，
 * 那两个搜不了，所以这里只提供按实名搜。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EmployeeListTool {

    private static final int DEFAULT_LIMIT = 20;
    private static final int MAX_LIMIT = 200;

    private final BaseEmployeeFacade baseEmployeeFacade;

    /**
     * @param realName       实名关键字，可空
     * @param orgId          组织ID，可空
     * @param positionStatus 职位状态（10-在职 20-离职），可空
     * @param limit          返回条数上限，可空
     */
    public EmployeesResultVO listEmployees(String realName, Long orgId, String positionStatus, Integer limit) {
        Long tenantId = ContextUtil.getTenantId();
        ArgumentAssert.notNull(tenantId, "无法获取当前租户");

        int normalizedLimit = limit == null || limit <= 0 ? DEFAULT_LIMIT : Math.min(limit, MAX_LIMIT);

        R<List<BaseEmployeeListMcpResultVO>> result = baseEmployeeFacade.listEmployeesByNorthbound(
                realName, orgId, positionStatus, normalizedLimit);
        if (result.getCode() == R.TIMEOUT_CODE) {
            throw ToolErrors.downstreamUnavailable("员工服务");
        }
        if (!result.getIsSuccess()) {
            throw BizException.wrap(StrUtil.blankToDefault(result.getMsg(), "查询员工清单失败，请稍后重试"));
        }
        List<BaseEmployeeListMcpResultVO> source = Optional.ofNullable(result.getData())
                .orElseGet(Collections::emptyList);
        // 下游多取一条用于判断截断，这里据此设标记并裁回上限
        boolean truncated = source.size() > normalizedLimit;
        List<BaseEmployeeListMcpResultVO> kept = truncated ? source.subList(0, normalizedLimit) : source;

        List<EmployeesResultVO.Employee> employees = kept.stream()
                .filter(Objects::nonNull)
                .map(EmployeeListTool::toEmployee)
                .toList();

        log.info("[ai-mcp] listEmployees tenantId={} realName={} orgId={} positionStatus={} employees={} truncated={}",
                tenantId, realName, orgId, positionStatus, employees.size(), truncated);

        return EmployeesResultVO.builder()
                .realName(realName)
                .orgId(orgId)
                .positionStatus(positionStatus)
                .total(employees.size())
                .truncated(truncated)
                .employees(employees)
                .build();
    }

    private static EmployeesResultVO.Employee toEmployee(BaseEmployeeListMcpResultVO employee) {
        return EmployeesResultVO.Employee.builder()
                .employeeId(employee.getEmployeeId())
                .realName(employee.getRealName())
                .positionStatusDesc(employee.getPositionStatusDesc())
                .state(employee.getState())
                .orgIdList(employee.getOrgIdList())
                .companyId(employee.getCompanyId())
                .deptId(employee.getDeptId())
                .build();
    }
}
