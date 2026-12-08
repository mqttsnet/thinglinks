package com.mqttsnet.thinglinks.base.facade;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.base.vo.result.user.BaseEmployeeMcpResultVO;
import com.mqttsnet.thinglinks.base.vo.result.user.BaseEmployeeListMcpResultVO;
import com.mqttsnet.thinglinks.base.vo.result.user.BaseOrgMcpResultVO;

import java.util.List;

/**
 * 员工对外能力。
 *
 * @author mqttsnet
 * @date 2026-08-16
 */
public interface BaseEmployeeFacade {

    /**
     * 查询员工在本企业的身份，岗位与组织已回显为名称
     */
    R<BaseEmployeeMcpResultVO> findSelf(Long employeeId);

    /**
     * 内部接口-组织架构清单。扁平返回并带 parentId 与 treeGrade，附每个组织的员工数。
     *
     * <p>不返回嵌套 children：组织树套进 JSON 后模型很难稳定读取，parentId 足够还原层级。
     *
     * @param type   组织类型（10-单位 20-部门），可空
     * @param name   组织名称关键字，模糊匹配，可空。<b>组织名未加密，这个筛选是真的生效的</b>
     * @param state  是否启用，可空
     * @param limit  返回条数上限，可空
     * @return {@link R} 组织清单
     */
    R<List<BaseOrgMcpResultVO>> listOrgsByNorthbound(String type, String name, Boolean state, Integer limit);

    /**
     * 内部接口-员工清单。平台侧「拿到 employeeId」的入口。
     *
     * <p><b>不返回任何联系方式</b>：源 VO 上挂着整个 SysUser（用户名/邮箱/手机/身份证全是加密列），
     * 转换器逐字段白名单，不整体 copy。
     *
     * <p>{@code realName} 是平台里唯一可搜的人名字段——用户表的 username / nickName 是加密列，
     * 传明文一行都匹配不到。
     *
     * @param realName       实名关键字，模糊匹配，可空
     * @param orgId          组织ID，可空。走 base_employee_org_rel 子查询，不需要成员上限
     * @param positionStatus 职位状态（10-在职 20-离职），可空
     * @param limit          返回条数上限，可空
     * @return {@link R} 员工清单
     */
    R<List<BaseEmployeeListMcpResultVO>> listEmployeesByNorthbound(String realName, Long orgId,
                                                                  String positionStatus, Integer limit);
}
