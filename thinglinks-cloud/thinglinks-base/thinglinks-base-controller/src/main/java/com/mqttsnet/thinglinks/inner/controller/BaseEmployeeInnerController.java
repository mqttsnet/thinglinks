package com.mqttsnet.thinglinks.inner.controller;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.base.converter.BaseEmployeeMcpConverter;
import com.mqttsnet.basic.interfaces.echo.EchoService;
import com.mqttsnet.thinglinks.base.service.user.BaseEmployeeOrgRelService;
import com.mqttsnet.thinglinks.base.service.user.BaseEmployeeService;
import com.mqttsnet.thinglinks.base.service.user.BaseOrgService;
import com.mqttsnet.thinglinks.base.support.OrgEmployeeQuerySupport;
import com.mqttsnet.thinglinks.base.vo.result.user.BaseEmployeeListMcpResultVO;
import com.mqttsnet.thinglinks.base.vo.result.user.BaseOrgMcpResultVO;
import com.mqttsnet.thinglinks.base.vo.result.user.BaseEmployeeMcpResultVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * <p>
 * 内部控制器
 * 员工
 * </p>
 *
 * @author mqttsnet
 * @date 2026-08-16
 */
@Slf4j
@RestController
@RequestMapping("/inner/baseEmployee")
@RequiredArgsConstructor
@Tag(name = "inner-员工")
public class BaseEmployeeInnerController {

    private final EchoService echoService;
    private final BaseEmployeeService baseEmployeeService;
    private final BaseOrgService baseOrgService;
    private final BaseEmployeeOrgRelService baseEmployeeOrgRelService;

    @Parameter(name = "employeeId", description = "员工ID", schema = @Schema(type = "long"), in = ParameterIn.QUERY)
    @Operation(summary = "查询员工自身信息", description = "岗位与组织回显为名称")
    @GetMapping("/self")
    public R<BaseEmployeeMcpResultVO> findSelf(@RequestParam Long employeeId) {
        BaseEmployeeService.EmployeeDetail detail = baseEmployeeService.findSelf(employeeId);
        // 白名单裁剪集中在 Converter，Service 只取数不掺出参形态
        BaseEmployeeMcpResultVO result = detail == null ? null : BaseEmployeeMcpConverter.toSelf(
                detail.employee(), detail.company(), detail.dept(), detail.position(), detail.orgNames());
        // 字典回显在数据 owner 一侧完成，echo 底层走 /echo/**，不该由调用方触发
        echoService.action(result);
        return R.success(result);
    }

    /**
     * 内部接口-组织架构清单
     *
     * <p>扁平返回带 parentId 与 treeGrade，不返回嵌套 children——组织树套进 JSON 后模型很难稳定读取。
     * 查询逻辑与 boot 路径共用 {@link OrgEmployeeQuerySupport}，不再各写一遍。
     */
    @Operation(summary = "组织架构清单", description = "扁平返回带 parentId 与员工数，类型回显为名称")
    @GetMapping("/listOrgs")
    public R<List<BaseOrgMcpResultVO>> listOrgsByNorthbound(
            @RequestParam(value = "type", required = false) String type,
            @RequestParam(value = "name", required = false) String name,
            @RequestParam(value = "state", required = false) Boolean state,
            @RequestParam(value = "limit", required = false) Integer limit) {
        log.info("listOrgsByNorthbound type:{}, name:{}, state:{}, limit:{}", type, name, state, limit);
        List<BaseOrgMcpResultVO> result = OrgEmployeeQuerySupport.listOrgs(
                baseOrgService, baseEmployeeOrgRelService, type, name, state, limit);
        // 字典回显在数据 owner 一侧完成
        echoService.action(result);
        return R.success(result);
    }

    /**
     * 内部接口-员工清单
     *
     * <p><b>不返回任何联系方式</b>：源 VO 上挂着整个 SysUser（用户名/邮箱/手机/身份证全是加密列），
     * 转换器逐字段白名单，不整体 copy。
     */
    @Operation(summary = "员工清单", description = "可按实名/组织/职位状态筛，不返回任何联系方式")
    @GetMapping("/listEmployees")
    public R<List<BaseEmployeeListMcpResultVO>> listEmployeesByNorthbound(
            @RequestParam(value = "realName", required = false) String realName,
            @RequestParam(value = "orgId", required = false) Long orgId,
            @RequestParam(value = "positionStatus", required = false) String positionStatus,
            @RequestParam(value = "limit", required = false) Integer limit) {
        log.info("listEmployeesByNorthbound realName:{}, orgId:{}, positionStatus:{}, limit:{}",
                realName, orgId, positionStatus, limit);
        List<BaseEmployeeListMcpResultVO> result = OrgEmployeeQuerySupport.listEmployees(
                baseEmployeeService, realName, orgId, positionStatus, limit);
        echoService.action(result);
        return R.success(result);
    }
}
