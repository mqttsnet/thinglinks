package com.mqttsnet.thinglinks.oauth.api;

import com.mqttsnet.basic.base.R;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;

import com.mqttsnet.thinglinks.oauth.vo.result.PermissionHolderMcpResultVO;

import java.util.List;

/**
 * 鉴权取数API
 *
 * @author mqttsnet
 */
@HttpExchange("/inner/stpPermission")
public interface StpPermissionApi {

    /**
     * 查询员工的权限码
     *
     * @param tenantId   租户id
     * @param employeeId 员工id
     */
    @GetExchange("/findPermissionCodes")
    R<List<String>> findPermissionCodes(@RequestParam("tenantId") Long tenantId,
                                        @RequestParam("employeeId") Long employeeId);

    /**
     * 查询员工的角色码
     *
     * @param employeeId 员工id
     */
    @GetExchange("/findRoleCodes")
    R<List<String>> findRoleCodes(@RequestParam("employeeId") Long employeeId);

    /**
     * 反查谁拥有某个权限码
     */
    @GetExchange("/findPermissionHolders")
    R<PermissionHolderMcpResultVO> findPermissionHolders(@RequestParam("tenantId") Long tenantId,
                                                        @RequestParam("permissionCode") String permissionCode);
}
