package com.mqttsnet.thinglinks.oauth.facde.impl;

import com.mqttsnet.basic.interfaces.echo.EchoService;
import com.mqttsnet.thinglinks.oauth.biz.StpInterfaceBiz;
import com.mqttsnet.thinglinks.oauth.facade.StpPermissionFacade;
import com.mqttsnet.thinglinks.base.service.user.BaseEmployeeService;
import com.mqttsnet.thinglinks.oauth.support.PermissionHolderSupport;
import com.mqttsnet.thinglinks.oauth.vo.result.PermissionHolderMcpResultVO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 内嵌实现：同进程内直接查库取权限。
 *
 * @author mqttsnet
 */
@Service
@RequiredArgsConstructor
public class StpPermissionFacadeImpl implements StpPermissionFacade {

    private final StpInterfaceBiz stpInterfaceBiz;

    private final BaseEmployeeService baseEmployeeService;

    private final EchoService echoService;

    @Override
    public List<String> findPermissionCodes(Long tenantId, Long employeeId) {
        return stpInterfaceBiz.getPermissionList(tenantId, employeeId);
    }

    @Override
    public List<String> findRoleCodes(Long employeeId) {
        return stpInterfaceBiz.getRoleList(employeeId);
    }

    @Override
    public PermissionHolderMcpResultVO findPermissionHolders(Long tenantId, String permissionCode) {
        // 与 InnerController 走同一个 Support，两条部署路径的行为不会漂
        PermissionHolderMcpResultVO result =
                PermissionHolderSupport.build(stpInterfaceBiz, baseEmployeeService, tenantId, permissionCode);
        // 与 StpPermissionInnerController 成对：少一处回显，单体部署就只剩编码。
        // 传成员列表而非外层 result 的原因同 InnerController。
        echoService.action(result.getGrantedEmployees());
        echoService.action(result.getAdminEmployees());
        return result;
    }
}
