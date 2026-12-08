package com.mqttsnet.thinglinks.base.controller.user;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.mqttsnet.basic.annotation.log.WebLog;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.base.controller.SuperCacheController;
import com.mqttsnet.basic.base.request.PageParams;
import com.mqttsnet.basic.interfaces.echo.EchoService;
import com.mqttsnet.thinglinks.base.biz.user.BaseEmployeeBiz;
import com.mqttsnet.thinglinks.base.entity.user.BaseEmployee;
import com.mqttsnet.thinglinks.base.service.user.BaseEmployeeService;
import com.mqttsnet.thinglinks.base.vo.query.user.BaseEmployeePageQuery;
import com.mqttsnet.thinglinks.base.vo.result.user.BaseEmployeeResultVO;
import com.mqttsnet.thinglinks.base.vo.save.user.BaseEmployeeRoleRelSaveVO;
import com.mqttsnet.thinglinks.base.vo.save.user.BaseEmployeeSaveVO;
import com.mqttsnet.thinglinks.base.vo.update.user.BaseEmployeeUpdateVO;
import com.mqttsnet.thinglinks.system.vo.save.tenant.DefTenantBindUserVO;
import com.mqttsnet.thinglinks.oauth.support.OperationsAccess;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;


/**
 * <p>
 * 前端控制器
 * 员工
 * </p>
 *
 * @author mqttsnet
 * @date 2021-10-18
 */
@Slf4j
@Validated
@RequiredArgsConstructor
@RestController
@RequestMapping("/baseEmployee")
@Tag(name = "员工")
public class BaseEmployeeController extends SuperCacheController<BaseEmployeeService, Long, BaseEmployee, BaseEmployeeSaveVO, BaseEmployeeUpdateVO,
        BaseEmployeePageQuery, BaseEmployeeResultVO> {

    private final EchoService echoService;
    private final BaseEmployeeBiz baseEmployeeBiz;
    private final OperationsAccess operationsAccess;

    @Override
    public EchoService getEchoService() {
        return echoService;
    }

    @Override
    @WebLog(value = "'分页列表查询:第' + #params?.current + '页, 显示' + #params?.size + '行'", response = false)
    public R<IPage<BaseEmployeeResultVO>> page(@RequestBody @Validated PageParams<BaseEmployeePageQuery> params) {
        IPage<BaseEmployeeResultVO> page = baseEmployeeBiz.findPageResultVO(params);
        handlerResult(page);
        return R.success(page);
    }

    @Override
    @WebLog("'查询:' + #id")
    public R<BaseEmployeeResultVO> get(@PathVariable Long id) {
        return success(baseEmployeeBiz.getEmployeeUserById(id));
    }

    /**
     * 给员工分配角色
     *
     * @param employeeRoleSaveVO 参数
     * @return 新增结果
     */
    @Operation(summary = "给员工分配角色", description = "给员工分配角色")
    @PostMapping("/employeeRole")
    @WebLog("给员工分配角色")
    public R<List<Long>> saveEmployeeRole(@RequestBody BaseEmployeeRoleRelSaveVO employeeRoleSaveVO) {
        return success(superService.saveEmployeeRole(employeeRoleSaveVO));
    }

    /**
     * 查询员工的角色
     *
     * @param employeeId 员工id
     * @return 新增结果
     */
    @Operation(summary = "查询员工的角色")
    @GetMapping("/findEmployeeRoleByEmployeeId")
    @WebLog("查询员工的角色")
    public R<List<Long>> findEmployeeRoleByEmployeeId(@RequestParam Long employeeId) {
        return success(superService.findEmployeeRoleByEmployeeId(employeeId));
    }

    @Override
    public R<BaseEmployee> handlerSave(BaseEmployeeSaveVO model) {
        return R.success(baseEmployeeBiz.save(model));
    }

    @Override
    public R<Boolean> handlerDelete(List<Long> ids) {
        return R.success(baseEmployeeBiz.delete(ids));
    }

    @Operation(summary = "运营者将非该企业的用户，添加进企业使其成为员工并设置为租户管理员")
    @PostMapping(value = "/bindUser")
    @WebLog("运营者将非该企业的用户，添加进企业使其成为员工并设置为租户管理员")
    public R<Boolean> bindUser(@RequestBody @Validated DefTenantBindUserVO param) {
        checkAdminBindingPermission(param);
        return R.success(param.getIsBind() != null && param.getIsBind() ? baseEmployeeBiz.bindUser(param) : baseEmployeeBiz.unBindUser(param));
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record TenantApproval(@NotNull @Positive Long tenantId, String reviewComments) {}

    @Operation(summary = "运营者通过租户申请，并将申请者设为管理员")
    @PostMapping(value = "/toExamineTenantAndBindUser")
    @WebLog("运营者通过租户申请，并将申请者设为管理员")
    public R<Boolean> toExamineTenantAndBindUser(@RequestBody @Validated TenantApproval approval) {
        operationsAccess.require("tenant:tenant:tenant:toExamine");
        return R.success(baseEmployeeBiz.toExamineTenantAndBindUser(approval.tenantId(), approval.reviewComments()));
    }

    @Operation(summary = "租户管理员邀请用户进入企业")
    @PostMapping(value = "/invitationUser")
    @WebLog("租户管理员邀请用户进入企业")
    public R<Boolean> invitationUser(@RequestBody @Validated DefTenantBindUserVO param) {
        return R.success(param.getIsBind() != null && param.getIsBind() ? baseEmployeeBiz.invitationUser(param) : baseEmployeeBiz.unInvitationUser(param));
    }

    @Operation(summary = "运营者将用户设置为某个租户的租户管理员")
    @PostMapping(value = "/bindTenantAdmin")
    @WebLog("运营者将用户设置为某个租户的租户管理员")
    public R<Boolean> bindTenantAdmin(@RequestBody @Validated DefTenantBindUserVO param) {
        checkAdminBindingPermission(param);
        return R.success(param.getIsBind() != null && param.getIsBind() ? baseEmployeeBiz.bindTenantAdmin(param) : baseEmployeeBiz.unBindTenantAdmin(param));
    }

    private void checkAdminBindingPermission(DefTenantBindUserVO param) {
        if (Boolean.TRUE.equals(param.getIsBind())) {
            operationsAccess.require("tenant:tenant:tenant:bindUser");
        } else {
            operationsAccess.require("tenant:tenant:tenant:bindUser", "tenant:tenant:tenant:view:unBind");
        }
    }

}
