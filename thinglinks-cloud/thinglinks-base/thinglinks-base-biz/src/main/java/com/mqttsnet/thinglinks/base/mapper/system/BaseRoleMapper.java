package com.mqttsnet.thinglinks.base.mapper.system;

import com.mqttsnet.basic.base.mapper.SuperMapper;
import com.mqttsnet.thinglinks.base.entity.system.BaseRole;
import org.apache.ibatis.annotations.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;

/**
 * <p>
 * Mapper 接口
 * 角色
 * </p>
 *
 * @author mqttsnet
 * @date 2021-10-18
 */
@Repository
public interface BaseRoleMapper extends SuperMapper<BaseRole> {

    /**
     * 根据角色id查询员工id
     *
     * @param roleIds roleIds
     * @return java.util.List<java.lang.Long>
     * @author mqttsnet
     * @date 2021/12/28 12:22 上午
     * @create [2021/12/28 12:22 上午 ] [mqttsnet] [初始创建]
     */
    List<Long> listEmployeeIdByRoleId(@Param("roleIds") List<Long> roleIds);

    List<Long> listActiveRoleIdsByResourceIds(@Param("resourceIds") Collection<Long> resourceIds);

    /**
     * 根据机构id查询对应的角色
     *
     * @param orgId orgId
     * @return java.util.List<java.lang.Long>
     * @author mqttsnet
     * @date 2022/10/20 4:06 PM
     * @create [2022/10/20 4:06 PM ] [mqttsnet] [初始创建]
     */
    List<Long> selectRoleIdByOrgId(@Param("orgId") Long orgId);

    /**
     * 查询员工拥有的角色
     *
     * @param employeeId employeeId
     * @return java.util.List<java.lang.Long>
     * @author mqttsnet
     * @date 2022/10/20 3:44 PM
     * @create [2022/10/20 3:44 PM ] [mqttsnet] [初始创建]
     */
    List<Long> selectRoleByEmployeeId(@Param("employeeId") Long employeeId);

    /**
     * 查询员工拥有的角色
     *
     * @param employeeId 员工id
     * @param codes      角色编码
     * @return java.util.List<BaseRole> 角色
     * @author tangyh
     * @date 2022/10/20 3:44 PM
     * @create [2022/10/20 3:44 PM ] [tangyh] [初始创建]
     */
    List<BaseRole> selectRoleByEmployee(@Param("employeeId") Long employeeId, @Param("codes") String... codes);

}
