package com.mqttsnet.thinglinks.base.support;

import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.base.request.PageParams;
import com.mqttsnet.thinglinks.base.converter.BaseEmployeeListMcpConverter;
import com.mqttsnet.thinglinks.base.converter.BaseOrgMcpConverter;
import com.mqttsnet.thinglinks.base.service.user.BaseOrgService;
import com.mqttsnet.thinglinks.base.service.user.BaseEmployeeOrgRelService;
import com.mqttsnet.thinglinks.base.service.user.BaseEmployeeService;
import com.mqttsnet.thinglinks.base.vo.query.user.BaseEmployeePageQuery;
import com.mqttsnet.thinglinks.base.vo.query.user.BaseOrgPageQuery;
import com.mqttsnet.thinglinks.base.vo.result.user.BaseEmployeeListMcpResultVO;
import com.mqttsnet.thinglinks.base.vo.result.user.BaseOrgMcpResultVO;
import com.mqttsnet.thinglinks.base.vo.result.user.BaseOrgResultVO;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 组织与员工的北向查询逻辑。
 *
 * <p><b>放在 biz 层是为了让两条部署路径真正共用同一份实现</b>：
 * {@code BaseEmployeeInnerController}（cloud 路径）与 {@code BaseEmployeeFacadeImpl}（boot 路径）
 * 的 classpath 不重叠，本仓多数北向接口因此各写了一遍、靠注释提醒「行为不能漂」。
 * 两个模块都依赖 base-biz，所以这里能真正收口。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026/8/17
 */
public final class OrgEmployeeQuerySupport {

    private static final int DEFAULT_ORG_LIMIT = 50;
    private static final int MAX_ORG_LIMIT = 200;
    private static final int DEFAULT_EMPLOYEE_LIMIT = 20;
    private static final int MAX_EMPLOYEE_LIMIT = 200;

    private OrgEmployeeQuerySupport() {
    }

    /**
     * 组织清单。扁平返回带 parentId 与 treeGrade，附每个组织的员工数。
     *
     * @param type  组织类型（10-单位 20-部门），可空
     * @param name  组织名称关键字，模糊匹配，可空
     * @param state 是否启用，可空
     * @param limit 返回条数上限，可空
     */
    public static List<BaseOrgMcpResultVO> listOrgs(BaseOrgService orgService,
                                                    BaseEmployeeOrgRelService orgRelService,
                                                    String type, String name, Boolean state, Integer limit) {
        int safeLimit = limit == null || limit <= 0 ? DEFAULT_ORG_LIMIT : Math.min(limit, MAX_ORG_LIMIT);

        BaseOrgPageQuery query = new BaseOrgPageQuery();
        query.setType(type);
        query.setName(name);
        query.setState(state);

        // 多取一条：让调用方能判断还有更多，而不是把取满上限当成「刚好这么多」
        List<BaseOrgResultVO> orgs = orgService.list(query).stream()
                .filter(Objects::nonNull)
                .limit(safeLimit + 1L)
                .toList();

        // 员工数一次批量算完，不要逐组查
        Map<Long, Long> counts = orgRelService.countEmployeesByOrgIds(
                orgs.stream().map(BaseOrgResultVO::getId).filter(Objects::nonNull).toList());

        return orgs.stream()
                .map(org -> BaseOrgMcpConverter.toMcp(org, counts))
                .toList();
    }

    /**
     * 员工清单。
     *
     * <p>{@code orgId} 走 {@code base_employee_org_rel} 的子查询（在 BaseEmployeeMapper.xml 里），
     * <b>不需要像设备分组那样先取成员再 IN</b>，所以没有成员数上限的问题。
     *
     * <p>{@code realName} 模糊匹配是<b>真的生效</b>的——员工实名未加密。
     * 用户表的 username / nickName 是加密列，那两个字段传明文一行都匹配不到，所以这里不提供。
     *
     * @param realName       实名关键字，可空
     * @param orgId          组织ID，可空
     * @param positionStatus 职位状态（10-在职 20-离职），可空
     * @param limit          返回条数上限，可空
     */
    public static List<BaseEmployeeListMcpResultVO> listEmployees(BaseEmployeeService employeeService,
                                                                  String realName, Long orgId,
                                                                  String positionStatus, Integer limit) {
        int safeLimit = limit == null || limit <= 0 ? DEFAULT_EMPLOYEE_LIMIT : Math.min(limit, MAX_EMPLOYEE_LIMIT);

        BaseEmployeePageQuery model = new BaseEmployeePageQuery();
        model.setRealName(StrUtil.blankToDefault(realName, null));
        model.setPositionStatus(StrUtil.blankToDefault(positionStatus, null));
        if (orgId != null) {
            model.setOrgIdList(List.of(orgId));
        }

        PageParams<BaseEmployeePageQuery> params = new PageParams<>();
        params.setModel(model);
        params.setCurrent(1);
        params.setSize(safeLimit + 1L);

        return employeeService.findPageResultVO(params).getRecords().stream()
                .filter(Objects::nonNull)
                .map(BaseEmployeeListMcpConverter::toMcp)
                .toList();
    }
}
