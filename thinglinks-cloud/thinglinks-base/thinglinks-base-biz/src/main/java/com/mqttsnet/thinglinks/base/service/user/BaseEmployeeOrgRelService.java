package com.mqttsnet.thinglinks.base.service.user;

import com.mqttsnet.basic.base.service.SuperService;
import com.mqttsnet.thinglinks.base.entity.user.BaseEmployeeOrgRel;

import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * <p>
 * 业务接口
 * 员工所在部门
 * </p>
 *
 * @author mqttsnet
 * @date 2021-10-18
 */
public interface BaseEmployeeOrgRelService extends SuperService<Long, BaseEmployeeOrgRel> {
    /**
     * 根据员工id查询员工的机构id
     *
     * @param employeeId 员工id
     * @return
     */
    List<Long> findOrgIdListByEmployeeId(Long employeeId);

    /**
     * 统计每个组织下的员工数。
     *
     * <p>一次查询算完全部组织，不要逐组调用——组织树动辄几十个节点，逐个查就是几十次往返。
     *
     * @param orgIdList 组织id列表
     * @return 组织id到员工数的映射；某个组织没有员工时<b>不会</b>出现在返回值里，由调用方按 0 处理
     */
    Map<Long, Long> countEmployeesByOrgIds(Collection<Long> orgIdList);
}
