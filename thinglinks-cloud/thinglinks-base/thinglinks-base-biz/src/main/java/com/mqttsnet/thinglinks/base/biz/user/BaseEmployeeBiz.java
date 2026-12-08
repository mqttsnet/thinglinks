package com.mqttsnet.thinglinks.base.biz.user;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.IdUtil;
import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.google.common.collect.ImmutableMap;
import com.mqttsnet.basic.base.request.PageParams;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.database.mybatis.conditions.Wraps;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.basic.utils.ArgumentAssert;
import com.mqttsnet.basic.utils.CollHelper;
import com.mqttsnet.basic.utils.SnowflakeIdUtil;
import com.mqttsnet.thinglinks.base.entity.user.BaseEmployee;
import com.mqttsnet.thinglinks.base.service.user.BaseEmployeeOrgRelService;
import com.mqttsnet.thinglinks.base.service.user.BaseEmployeeRoleRelService;
import com.mqttsnet.thinglinks.base.service.user.BaseEmployeeService;
import com.mqttsnet.thinglinks.base.vo.query.user.BaseEmployeePageQuery;
import com.mqttsnet.thinglinks.base.vo.result.user.BaseEmployeeResultVO;
import com.mqttsnet.thinglinks.base.vo.save.user.BaseEmployeeSaveVO;
import com.mqttsnet.thinglinks.common.constant.RoleConstant;
import com.mqttsnet.thinglinks.model.entity.system.SysUser;
import com.mqttsnet.thinglinks.model.enumeration.base.ActiveStatusEnum;
import com.mqttsnet.thinglinks.model.enumeration.system.DefTenantStatusEnum;
import com.mqttsnet.thinglinks.system.entity.tenant.DefTenant;
import com.mqttsnet.thinglinks.system.entity.tenant.DefUser;
import com.mqttsnet.thinglinks.system.entity.tenant.DefUserTenantRel;
import com.mqttsnet.thinglinks.system.service.tenant.DefTenantService;
import com.mqttsnet.thinglinks.system.service.tenant.DefUserService;
import com.mqttsnet.thinglinks.system.service.tenant.DefUserTenantRelService;
import com.mqttsnet.thinglinks.system.vo.query.tenant.DefUserPageQuery;
import com.mqttsnet.thinglinks.system.vo.save.tenant.DefTenantBindUserVO;
import com.mqttsnet.thinglinks.system.vo.save.tenant.DefUserSaveVO;
import io.seata.spring.annotation.GlobalTransactional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Collections;
import java.util.List;

/**
 * 员工大业务层
 *
 * @author mqttsnet
 * @date 2021/10/22 10:37
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class BaseEmployeeBiz {
    private final BaseEmployeeService baseEmployeeService;
    private final BaseEmployeeOrgRelService baseEmployeeOrgRelService;
    private final BaseEmployeeRoleRelService baseEmployeeRoleRelService;
    private final DefUserService defUserService;
    private final DefUserTenantRelService defUserTenantRelService;
    private final DefTenantService defTenantService;

    /**
     * 根据员工ID 查询员工、用户和他所在的机构 信息
     *
     * @param employeeId 员工ID
     * @return com.mqttsnet.thinglinks.base.vo.result.user.BaseEmployeeResultVO
     * @author mqttsnet
     * @date 2022/10/28 12:13 AM
     * @create [2022/10/28 12:13 AM ] [mqttsnet] [初始创建]
     */
    public BaseEmployeeResultVO getEmployeeUserById(Long employeeId) {
        // 租户库
        BaseEmployee employee = baseEmployeeService.getById(employeeId);
        if (employee == null) {
            return null;
        }
        // 员工信息
        BaseEmployeeResultVO resultVO = new BaseEmployeeResultVO();
        BeanUtil.copyProperties(employee, resultVO);
        // 机构信息
        resultVO.setOrgIdList(baseEmployeeOrgRelService.findOrgIdListByEmployeeId(employeeId));

        // def
        DefUserTenantRel utr = defUserTenantRelService.getById(employeeId);
        if (utr == null) {
            return resultVO;
        }


        // 用户信息
        DefUser defUser = defUserService.getById(employee.getUserId());
        resultVO.setDefUser(BeanUtil.toBean(defUser, SysUser.class));

        return resultVO;
    }

    /**
     * 删除员工
     *
     * @param ids 员工ID
     * @return java.lang.Boolean
     * @author mqttsnet
     * @date 2022/10/28 12:14 AM
     * @create [2022/10/28 12:14 AM ] [mqttsnet] [初始创建]
     */
    @GlobalTransactional
    public Boolean delete(List<Long> ids) {
        // 删除默认库的 员工
        defUserTenantRelService.removeByIds(ids);
        // 删除基础库的 员工
        return baseEmployeeService.removeByIds(ids);
    }

    /**
     * 保存员工信息
     *
     * @param saveVO saveVO
     * @return com.mqttsnet.thinglinks.base.entity.user.BaseEmployee
     * @author mqttsnet
     * @date 2022/10/28 12:15 AM
     * @create [2022/10/28 12:15 AM ] [mqttsnet] [初始创建]
     */
    @GlobalTransactional
    public BaseEmployee save(BaseEmployeeSaveVO saveVO) {
        boolean existDefUser = defUserService.checkMobile(saveVO.getMobile(), null);
        if (existDefUser) {
            throw new BizException("手机号已被注册,请重新输入手机号 或 直接邀请它加入贵公司。");
        }
        String username = StrUtil.isBlank(saveVO.getUsername()) ? SnowflakeIdUtil.nextId() : saveVO.getUsername();
        // 保存默认库的 用户表 和 员工表
        DefUserSaveVO userSaveVO = BeanUtil.toBean(saveVO, DefUserSaveVO.class);
        userSaveVO.setUsername(username);
        userSaveVO.setNickName(saveVO.getRealName());
        DefUserTenantRel defUserTenantRel = defUserService.saveUserAndEmployee(ContextUtil.getTenantId(), userSaveVO);

        // 保存 基础库的员工表
        saveVO.setUserId(defUserTenantRel.getUserId());
        saveVO.setId(defUserTenantRel.getId());
        saveVO.setActiveStatus(ActiveStatusEnum.ACTIVATED.getCode());
        saveVO.setIsDefault(true);
        return baseEmployeeService.save(saveVO);
    }

    /**
     * 分页查员工数据
     *
     * @param params 参数
     * @return IPage
     * @author mqttsnet
     * @date 2022/10/28 12:19 AM
     * @create [2022/10/28 12:19 AM ] [mqttsnet] [初始创建]
     */
    public IPage<BaseEmployeeResultVO> findPageResultVO(PageParams<BaseEmployeePageQuery> params) {
        BaseEmployeePageQuery pageQuery = params.getModel();
        List<Long> userIdList;
        if (!StrUtil.isAllEmpty(pageQuery.getMobile(), pageQuery.getEmail(), pageQuery.getUsername(), pageQuery.getIdCard())) {
            userIdList = defUserService.findUserIdList(BeanUtil.toBean(pageQuery, DefUserPageQuery.class));
            if (CollUtil.isEmpty(userIdList)) {
                return new Page<>(params.getCurrent(), params.getSize());
            }

            params.getModel().setUserIdList(userIdList);
        }
        IPage<BaseEmployeeResultVO> pageResultVO = baseEmployeeService.findPageResultVO(params);

        if (CollUtil.isNotEmpty(pageResultVO.getRecords())) {
            List<Long> userIds = pageResultVO.getRecords().stream().map(BaseEmployeeResultVO::getUserId).toList();
            List<DefUser> defUsers = defUserService.listByIds(userIds);
            List<SysUser> userResultVos = BeanUtil.copyToList(defUsers, SysUser.class);
            ImmutableMap<Long, SysUser> map = CollHelper.uniqueIndex(userResultVos, SysUser::getId, user -> user);

            pageResultVO.getRecords().forEach(item -> item.setDefUser(map.get(item.getUserId())));
        }

        return pageResultVO;
    }

    /**
     * 将用户绑定为租户管理员
     *
     * @param param param
     * @return java.lang.Boolean
     * @author mqttsnet
     * @date 2022/10/28 12:21 AM
     * @create [2022/10/28 12:21 AM ] [mqttsnet] [初始创建]
     */
    @GlobalTransactional
    public Boolean bindTenantAdmin(DefTenantBindUserVO param) {
        List<Long> employeeIdList = findEmployeeIdList(param);
        return baseEmployeeRoleRelService.bindRole(employeeIdList, RoleConstant.TENANT_ADMIN);
    }

    private List<Long> findEmployeeIdList(DefTenantBindUserVO param) {
        List<DefUserTenantRel> defEmployeeList = defUserTenantRelService.list(Wraps.<DefUserTenantRel>lbQ().eq(DefUserTenantRel::getTenantId, param.getTenantId()).in(DefUserTenantRel::getUserId, param.getUserIdList()));
        ArgumentAssert.notEmpty(defEmployeeList, "对不起，您选择的用户不是该企业的员工");
        List<Long> employeeIdList = defEmployeeList.stream().map(DefUserTenantRel::getId).toList();
        // 保存到指定租户的 base库的员工 + 租户管理员角色
        ContextUtil.setTenantBasePoolName(param.getTenantId());
        return employeeIdList;
    }

    /**
     * 在运营平台 将用户解绑为某个租户的 租户管理员
     *
     * @param param param
     * @return java.lang.Boolean
     * @author mqttsnet
     * @date 2022/10/28 12:21 AM
     * @create [2022/10/28 12:21 AM ] [mqttsnet] [初始创建]
     */
    @GlobalTransactional
    public Boolean unBindTenantAdmin(DefTenantBindUserVO param) {
        List<Long> employeeIdList = findEmployeeIdList(param);
        return baseEmployeeRoleRelService.unBindRole(employeeIdList, RoleConstant.TENANT_ADMIN);
    }

    /**
     * 将用户绑定某个租户的员工
     *
     * @param param param
     * @return java.lang.Boolean
     * @author mqttsnet
     * @date 2022/10/28 12:21 AM
     * @create [2022/10/28 12:21 AM ] [mqttsnet] [初始创建]
     */
    @GlobalTransactional
    public Boolean bindUser(DefTenantBindUserVO param) {
        List<BaseEmployee> baseEmployeeList = findEmployeeList(param);
        return baseEmployeeService.saveBatchBaseEmployeeAndRole(baseEmployeeList);
    }

    private List<BaseEmployee> findEmployeeList(DefTenantBindUserVO param) {
        Long tenantId = param.getTenantId();
        ArgumentAssert.notNull(tenantId, "请选择租户");


        List<DefUser> defUsers = defUserService.listByIds(param.getUserIdList());
        ArgumentAssert.notEmpty(defUsers, "请选择用户");
        long employeeCount = defUserTenantRelService.count(Wraps.<DefUserTenantRel>lbQ().eq(DefUserTenantRel::getTenantId, tenantId).in(DefUserTenantRel::getUserId, param.getUserIdList()));
        ArgumentAssert.isFalse(employeeCount > 0, "对不起，您选择的用户已经是该企业的员工");

        // 保存def库的员工
        List<DefUserTenantRel> employeeList = param.getUserIdList().stream().map(userId -> {
            DefUserTenantRel employee = new DefUserTenantRel();
            employee.setUserId(userId);
            employee.setTenantId(tenantId);
            employee.setState(true);
            employee.setIsDefault(false);
            return employee;
        }).toList();
        defUserTenantRelService.saveBatch(employeeList);

        ImmutableMap<Long, String> userMap = CollHelper.uniqueIndex(defUsers, DefUser::getId, DefUser::getNickName);
        List<BaseEmployee> baseEmployeeList = BeanUtil.copyToList(employeeList, BaseEmployee.class);
        baseEmployeeList.forEach(employee -> {
            employee.setActiveStatus(ActiveStatusEnum.ACTIVATED.getCode());
            employee.setState(true);
            employee.setRealName(userMap.get(employee.getUserId()));
        });

        // 保存到指定租户的 base库的员工 + 租户管理员角色
        ContextUtil.setTenantBasePoolName(tenantId);
        return baseEmployeeList;
    }

    /**
     * 邀请某个用户加入 他自己所在的租户
     *
     * @param param param
     * @return java.lang.Boolean
     * @author mqttsnet
     * @date 2022/10/28 12:22 AM
     * @create [2022/10/28 12:22 AM ] [mqttsnet] [初始创建]
     */
    @GlobalTransactional
    public Boolean invitationUser(DefTenantBindUserVO param) {
        Long tenantId = ContextUtil.getTenantId();
        param.setTenantId(tenantId);
        List<BaseEmployee> baseEmployeeList = findEmployeeList(param);
        return baseEmployeeService.saveBatch(baseEmployeeList);
    }

    /**
     * 在基础平台 将用户取消保定到自己所在的企业
     *
     * @param param param
     * @return java.lang.Boolean
     * @author mqttsnet
     * @date 2022/10/28 12:22 AM
     * @create [2022/10/28 12:22 AM ] [mqttsnet] [初始创建]
     * @update [2022/10/28 12:22 AM ] [mqttsnet] [变更描述]
     */
    @GlobalTransactional
    public Boolean unInvitationUser(DefTenantBindUserVO param) {
        Long tenantId = ContextUtil.getTenantId();
        List<Long> employeeIdList = findEmployeeIdList(param, tenantId);

        return baseEmployeeService.removeByIds(employeeIdList);
    }

    private List<Long> findEmployeeIdList(DefTenantBindUserVO param, Long tenantId) {
        List<DefUser> defUsers = defUserService.listByIds(param.getUserIdList());
        ArgumentAssert.notEmpty(defUsers, "请选择用户");
        List<DefUserTenantRel> defEmployeeList = defUserTenantRelService.list(Wraps.<DefUserTenantRel>lbQ().eq(DefUserTenantRel::getTenantId, tenantId).in(DefUserTenantRel::getUserId, param.getUserIdList()));
        ArgumentAssert.notEmpty(defEmployeeList, "对不起，您选择的用户不是该企业的员工");
        List<Long> employeeIdList = defEmployeeList.stream().map(DefUserTenantRel::getId).toList();
        defUserTenantRelService.removeByIds(employeeIdList);
        return employeeIdList;
    }

    /**
     * 在运营平台 将用户取消绑定到某个企业
     *
     * @param param param
     * @return java.lang.Boolean
     * @author mqttsnet
     * @date 2022/10/28 12:23 AM
     * @create [2022/10/28 12:23 AM ] [mqttsnet] [初始创建]
     */
    @GlobalTransactional
    public Boolean unBindUser(DefTenantBindUserVO param) {
        Long tenantId = param.getTenantId();
        ArgumentAssert.notNull(tenantId, "请选择租户");

        // 演示环境专用标识，用于WriteInterceptor拦截器判断演示环境需要禁止用户执行sql，若您无需搭建演示环境，可以删除下面一行代码
        ContextUtil.setStop();

        List<Long> employeeIdList = findEmployeeIdList(param, tenantId);

        ContextUtil.setTenantBasePoolName(tenantId);
        return baseEmployeeService.removeByIds(employeeIdList);
    }

    @GlobalTransactional
    public Boolean toExamineTenantAndBindUser(Long tenantId, String reviewComments) {
        DefTenant defTenant = defTenantService.getById(tenantId);
        ArgumentAssert.notNull(defTenant, "你要审核的租户不存在");

        ArgumentAssert.notNull(defTenant.getCreatedBy(), "企业申请缺少申请人");
        ArgumentAssert.isTrue(defTenantService.updateStatus(tenantId, DefTenantStatusEnum.AGREED.getCode(), reviewComments),
                "企业申请状态已变更，请刷新后重试");
        var binding = DefTenantBindUserVO.builder().tenantId(tenantId).isBind(true)
                .userIdList(Collections.singletonList(defTenant.getCreatedBy())).build();
        ArgumentAssert.isTrue(bindUser(binding), "绑定企业申请人为管理员失败");
        return true;
    }
}
