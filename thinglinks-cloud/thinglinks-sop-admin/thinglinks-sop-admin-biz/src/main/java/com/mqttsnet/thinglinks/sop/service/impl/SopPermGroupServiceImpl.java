package com.mqttsnet.thinglinks.sop.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.CollectionUtils;
import com.mqttsnet.basic.base.service.impl.SuperServiceImpl;
import com.mqttsnet.thinglinks.sop.entity.SopPermGroup;
import com.mqttsnet.thinglinks.sop.entity.SopPermGroupPermission;
import com.mqttsnet.thinglinks.sop.entity.SopPermIsvGroup;
import com.mqttsnet.thinglinks.sop.manager.SopPermGroupManager;
import com.mqttsnet.thinglinks.sop.manager.SopPermGroupPermissionManager;
import com.mqttsnet.thinglinks.sop.manager.SopPermIsvGroupManager;
import com.mqttsnet.thinglinks.sop.service.SopPermGroupService;
import com.mqttsnet.thinglinks.sop.vo.save.SopPermIsvGroupSaveVO;

import java.util.Collection;
import java.util.List;

/**
 * <p>
 * 业务实现类
 * 分组表
 * </p>
 *
 * @author zuihou
 * @since 2025-05-07 10:52:47
 *
 */
@Slf4j
@RequiredArgsConstructor
@Service
@Transactional(readOnly = true)
public class SopPermGroupServiceImpl extends SuperServiceImpl<SopPermGroupManager, Long, SopPermGroup> implements SopPermGroupService {
    private final SopPermIsvGroupManager sopPermIsvGroupManager;
    private final SopPermGroupPermissionManager sopPermGroupPermissionManager;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Boolean updateIsvGroup(SopPermIsvGroupSaveVO param) {
        sopPermIsvGroupManager.remove(Wrappers.<SopPermIsvGroup>lambdaQuery().eq(SopPermIsvGroup::getIsvId, param.getIsvId()));
        if (CollectionUtils.isEmpty(param.getGroupIdList())) {
            return true;
        }
        List<SopPermIsvGroup> saveList = param.getGroupIdList()
                .stream()
                .map(groupId -> {
                    SopPermIsvGroup permIsvGroup = new SopPermIsvGroup();
                    permIsvGroup.setIsvId(param.getIsvId());
                    permIsvGroup.setGroupId(groupId);
                    return permIsvGroup;
                }).toList();
        boolean cnt = sopPermIsvGroupManager.saveBatch(saveList);
        superManager.sendChangeEvent(param.getIsvId());
        return cnt;
    }

    /**
     * 覆写父类 removeByIds,必须自己带上 @Transactional：
     * 类上是 @Transactional(readOnly = true),Spring 按 "当前方法 → 当前类 → 父类方法" 找事务属性,
     * 覆写方法自身没有注解就会命中类上的只读事务。这里要连删三张表,缺了回滚会留下半截脏数据。
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean removeByIds(Collection<Long> idList) {
        boolean cnt = super.removeByIds(idList);
        sopPermIsvGroupManager.remove(Wrappers.<SopPermIsvGroup>lambdaQuery().in(SopPermIsvGroup::getGroupId, idList));
        sopPermGroupPermissionManager.remove(Wrappers.<SopPermGroupPermission>lambdaQuery().in(SopPermGroupPermission::getGroupId, idList));
        return cnt;
    }
}


