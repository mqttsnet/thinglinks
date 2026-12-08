package com.mqttsnet.thinglinks.base.service.user.impl;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.convert.Convert;
import com.baomidou.dynamic.datasource.annotation.DS;
import com.mqttsnet.basic.base.service.impl.SuperServiceImpl;
import com.mqttsnet.basic.database.mybatis.conditions.Wraps;
import com.mqttsnet.basic.utils.ArgumentAssert;
import com.mqttsnet.thinglinks.base.entity.user.BaseEmployeeOrgRel;
import com.mqttsnet.thinglinks.base.manager.user.BaseEmployeeOrgRelManager;
import com.mqttsnet.thinglinks.base.service.user.BaseEmployeeOrgRelService;
import com.mqttsnet.thinglinks.common.constant.DsConstant;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * <p>
 * 业务实现类
 * 员工所在部门
 * </p>
 *
 * @author mqttsnet
 * @date 2021-10-18
 */
@Slf4j
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
@DS(DsConstant.BASE_TENANT)
public class BaseEmployeeOrgRelServiceImpl extends SuperServiceImpl<BaseEmployeeOrgRelManager, Long, BaseEmployeeOrgRel> implements BaseEmployeeOrgRelService {
    @Override
    public List<Long> findOrgIdListByEmployeeId(Long employeeId) {
        ArgumentAssert.notNull(employeeId, "员工id不能为空");
        return superManager.listObjs(Wraps.<BaseEmployeeOrgRel>lbQ().select(BaseEmployeeOrgRel::getOrgId).eq(BaseEmployeeOrgRel::getEmployeeId, employeeId), Convert::toLong);
    }

    @Override
    public Map<Long, Long> countEmployeesByOrgIds(Collection<Long> orgIdList) {
        if (CollUtil.isEmpty(orgIdList)) {
            return Map.of();
        }
        // 一次 in 查询拉回关系行，归属在 Java 侧聚合：组织树几十个节点，逐组查就是几十次往返。
        // 同一员工可能挂在多个组织下，所以按组织去重员工再计数
        return superManager.list(Wraps.<BaseEmployeeOrgRel>lbQ()
                        .in(BaseEmployeeOrgRel::getOrgId, orgIdList))
                .stream()
                .filter(rel -> rel.getOrgId() != null && rel.getEmployeeId() != null)
                .collect(Collectors.groupingBy(BaseEmployeeOrgRel::getOrgId,
                        Collectors.mapping(BaseEmployeeOrgRel::getEmployeeId,
                                Collectors.collectingAndThen(Collectors.toSet(), set -> (long) set.size()))));
    }
}
