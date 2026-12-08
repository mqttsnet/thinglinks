package com.mqttsnet.thinglinks.base.service.user;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.mqttsnet.basic.base.request.PageParams;
import com.mqttsnet.basic.base.service.SuperCacheService;
import com.mqttsnet.thinglinks.base.entity.user.BaseEmployee;
import com.mqttsnet.thinglinks.base.entity.user.BaseOrg;
import com.mqttsnet.thinglinks.base.entity.user.BasePosition;
import com.mqttsnet.thinglinks.base.vo.query.user.BaseEmployeePageQuery;
import com.mqttsnet.thinglinks.base.vo.result.user.BaseEmployeeResultVO;
import com.mqttsnet.thinglinks.base.vo.save.user.BaseEmployeeRoleRelSaveVO;

import java.util.Collection;
import java.util.List;

/**
 * <p>
 * 业务接口
 * 员工
 * </p>
 *
 * @author mqttsnet
 * @date 2021-10-18
 */
public interface BaseEmployeeService extends SuperCacheService<Long, BaseEmployee> {
    /**
     * 批量保存
     *
     * @param entityList entityList
     * @return boolean
     * @author mqttsnet
     * @date 2022/10/28 4:38 PM
     * @create [2022/10/28 4:38 PM ] [mqttsnet] [初始创建]
     */
    boolean saveBatch(Collection<BaseEmployee> entityList);

    /**
     * 给员工分配角色
     *
     * @param employeeRoleSaveVO
     * @return
     */
    /**
     * 查询员工详情，含主单位、主部门、岗位与归属组织。
     * 员工可以不属于任何组织（租户管理员通常如此），聚合项为空是常态。
     */
    EmployeeDetail findSelf(Long employeeId);

    /**
     * 员工详情聚合结果。
     *
     * @param employee 员工
     * @param company  主单位，可为 null
     * @param dept     主部门，可为 null
     * @param position 岗位，可为 null
     * @param orgNames 归属组织名称清单
     */
    record EmployeeDetail(BaseEmployee employee, BaseOrg company, BaseOrg dept,
                          BasePosition position, java.util.List<String> orgNames) {
    }

    List<Long> saveEmployeeRole(BaseEmployeeRoleRelSaveVO employeeRoleSaveVO);

    /**
     * 根据员工id查询员工的角色
     *
     * @param employeeId 员工id
     * @return
     */
    List<Long> findEmployeeRoleByEmployeeId(Long employeeId);

    /**
     * 分页查询
     *
     * @param params
     * @return
     */
    IPage<BaseEmployeeResultVO> findPageResultVO(PageParams<BaseEmployeePageQuery> params);


    /**
     * 批量保存 基础库员工和系统角色
     *
     * @param employeeList
     * @return
     */
    boolean saveBatchBaseEmployeeAndRole(List<BaseEmployee> employeeList);

    /**
     * 根据ID修改不为空的字段
     *
     * @param baseEmployee baseEmployee
     * @return boolean
     * @author mqttsnet
     * @date 2022/10/28 9:20 AM
     * @create [2022/10/28 9:20 AM ] [mqttsnet] [初始创建]
     */
    boolean updateById(BaseEmployee baseEmployee);

    /**
     * 根据ID修改所有的字段
     *
     * @param baseEmployee baseEmployee
     * @return boolean
     * @author mqttsnet
     * @date 2022/10/28 9:20 AM
     * @create [2022/10/28 9:20 AM ] [mqttsnet] [初始创建]
     */
    boolean updateAllById(BaseEmployee baseEmployee);

    /**
     * 修改员工的上次登录单位和部门id
     * @param id 员工id
     * @param lastCompanyId 上次登录单位id
     * @param lastDeptId 上次登录部门id
     */
    void updateOrgInfo(Long id, Long lastCompanyId, Long lastDeptId);
}
