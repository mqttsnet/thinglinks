package com.mqttsnet.thinglinks.oauth.support;

import com.mqttsnet.thinglinks.base.entity.user.BaseEmployee;
import com.mqttsnet.thinglinks.base.service.user.BaseEmployeeService;
import com.mqttsnet.thinglinks.datascope.DataScopeHelper;
import com.mqttsnet.thinglinks.oauth.biz.StpInterfaceBiz;
import com.mqttsnet.thinglinks.oauth.vo.result.PermissionHolderMcpResultVO;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 反向权限查询的出参组装。
 *
 * <p><b>放在 biz 之外的 support 里是为了让两条部署路径共用同一份实现</b>：
 * {@code StpPermissionInnerController}（cloud 路径）与 {@code StpPermissionFacadeImpl}（boot 路径）
 * 的 classpath 不重叠，各写一遍就会漂。
 *
 * <p>员工实名一次批量取回，不逐个查——一个权限可能挂着几十号人。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026/8/17
 */
public final class PermissionHolderSupport {

    private PermissionHolderSupport() {
    }

    public static PermissionHolderMcpResultVO build(StpInterfaceBiz stpInterfaceBiz,
                                                    BaseEmployeeService employeeService,
                                                    Long tenantId, String permissionCode) {
        StpInterfaceBiz.PermissionHolders holders = stpInterfaceBiz.findPermissionHolders(tenantId, permissionCode);

        // 一次把两批人的实名都取回来，避免按人逐个查
        List<Long> allIds = java.util.stream.Stream
                .concat(holders.grantedEmployeeIds().stream(), holders.adminEmployeeIds().stream())
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        Map<Long, BaseEmployee> employees = visibleEmployees(employeeService, allIds);

        return PermissionHolderMcpResultVO.builder()
                .permissionCode(permissionCode)
                .permissionExists(holders.permissionExists())
                .grantedEmployees(toHolders(holders.grantedEmployeeIds(), employees))
                .adminEmployees(toHolders(holders.adminEmployeeIds(), employees))
                .matchedRoleCount(holders.matchedRoleIds().size())
                .build();
    }

    private static Map<Long, BaseEmployee> visibleEmployees(BaseEmployeeService employeeService, List<Long> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        // 数据权限只作用于接下来的一次查询，必须在员工查询前设置。
        DataScopeHelper.startDataScope("base_employee");
        try {
            return employeeService.listByIds(ids).stream().filter(employee -> employee.getId() != null)
                    .collect(Collectors.toMap(BaseEmployee::getId, Function.identity(), (first, duplicate) -> first));
        } finally {
            DataScopeHelper.clearDataScope();
        }
    }

    private static List<PermissionHolderMcpResultVO.Holder> toHolders(Collection<Long> employeeIds,
                                                                      Map<Long, BaseEmployee> employees) {
        return employeeIds.stream()
                .filter(Objects::nonNull)
                .distinct()
                .map(employees::get)
                .filter(Objects::nonNull)
                .map(employee -> PermissionHolderMcpResultVO.Holder.builder()
                            .employeeId(employee.getId())
                            .realName(employee.getRealName())
                            .positionStatus(employee.getPositionStatus())
                            // 回显是就地替换：先填原始编码，echoService 再把它换成当前租户的文案
                            .positionStatusDesc(employee.getPositionStatus())
                            .build())
                .toList();
    }
}
