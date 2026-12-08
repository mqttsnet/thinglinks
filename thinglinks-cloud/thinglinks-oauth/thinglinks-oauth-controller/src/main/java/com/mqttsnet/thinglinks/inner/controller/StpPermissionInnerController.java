package com.mqttsnet.thinglinks.inner.controller;

import com.mqttsnet.basic.interfaces.echo.EchoService;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.base.service.user.BaseEmployeeService;
import com.mqttsnet.thinglinks.oauth.biz.StpInterfaceBiz;
import com.mqttsnet.thinglinks.oauth.support.PermissionHolderSupport;
import com.mqttsnet.thinglinks.oauth.vo.result.PermissionHolderMcpResultVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 鉴权取数内部接口（inner）
 * HTTP Interface 服务间 RPC(Nacos 直连、不过网关)：身份由入参传入、无需 Token；网关拒绝外部访问。
 *
 * <p>网关不再直连业务库取权限，改为调用本接口。
 *
 * @author mqttsnet
 */
@Slf4j
@RestController
@RequestMapping("/inner/stpPermission")
@RequiredArgsConstructor
@Tag(name = "inner-鉴权取数API")
public class StpPermissionInnerController {

    private final StpInterfaceBiz stpInterfaceBiz;

    private final BaseEmployeeService baseEmployeeService;

    private final EchoService echoService;

    @Operation(summary = "查询员工的权限码", description = "网关鉴权用")
    @GetMapping("/findPermissionCodes")
    public R<List<String>> findPermissionCodes(@RequestParam("tenantId") Long tenantId,
                                               @RequestParam("employeeId") Long employeeId) {
        return R.success(stpInterfaceBiz.getPermissionList(tenantId, employeeId));
    }

    @Operation(summary = "查询员工的角色码", description = "网关鉴权用")
    @GetMapping("/findRoleCodes")
    public R<List<String>> findRoleCodes(@RequestParam("employeeId") Long employeeId) {
        return R.success(stpInterfaceBiz.getRoleList(employeeId));
    }

    /**
     * 内部接口-反查谁拥有某个权限码
     *
     * <p>与 findPermissionCodes 是一对：那条答「我能做什么」，这条答「谁能做这件事」。
     *
     * <p>企业已开通该权限时，管理员单独返回；员工可通过个人或组织角色获得该权限。
     *
     * <p>组装逻辑与 boot 路径共用 {@link PermissionHolderSupport}，不再各写一遍。
     */
    @Operation(summary = "反查谁拥有某个权限码", description = "管理员与显式授权分开返回")
    @GetMapping("/findPermissionHolders")
    public R<PermissionHolderMcpResultVO> findPermissionHolders(@RequestParam("tenantId") Long tenantId,
                                                               @RequestParam("permissionCode") String permissionCode) {
        log.info("findPermissionHolders tenantId:{}, permissionCode:{}", tenantId, permissionCode);
        PermissionHolderMcpResultVO result = PermissionHolderSupport.build(
                stpInterfaceBiz, baseEmployeeService, tenantId, permissionCode);
        // 不回显的话调用方只拿到 10/20 这种编码，而文案是租户可改的，猜不得。
        // 必须传两个成员列表而不是外层 result：解析只遍历带 @Echo 的字段(ClassManager#getFields)，
        // grantedEmployees/adminEmployees 这两个容器字段没有注解，传外层对象会被整个跳过，不报错也不回显。
        echoService.action(result.getGrantedEmployees());
        echoService.action(result.getAdminEmployees());
        return R.success(result);
    }
}
