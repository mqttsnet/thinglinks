package com.mqttsnet.thinglinks.oauth.service.impl;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.collection.CollUtil;
import com.mqttsnet.basic.cache.redis2.CacheResult;
import com.mqttsnet.basic.cache.repository.CacheOps;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.basic.utils.ArgumentAssert;
import com.mqttsnet.basic.utils.BeanPlusUtil;
import com.mqttsnet.thinglinks.base.entity.user.BaseEmployee;
import com.mqttsnet.thinglinks.base.entity.user.BaseOrg;
import com.mqttsnet.thinglinks.base.service.user.BaseEmployeeService;
import com.mqttsnet.thinglinks.base.service.user.BaseOrgService;
import com.mqttsnet.thinglinks.common.cache.common.CaptchaCacheKeyBuilder;
import com.mqttsnet.thinglinks.common.properties.SystemProperties;
import com.mqttsnet.thinglinks.oauth.service.UserInfoService;
import com.mqttsnet.thinglinks.oauth.vo.param.RegisterByEmailVO;
import com.mqttsnet.thinglinks.oauth.vo.param.RegisterByMobileVO;
import com.mqttsnet.thinglinks.oauth.vo.result.OrgResultVO;
import com.mqttsnet.thinglinks.oauth.vo.result.TenantResultVO;
import com.mqttsnet.thinglinks.system.entity.tenant.DefUser;
import com.mqttsnet.thinglinks.system.service.tenant.DefTenantService;
import com.mqttsnet.thinglinks.system.service.tenant.DefUserService;
import com.mqttsnet.thinglinks.system.vo.result.tenant.DefTenantResultVO;
import lombok.RequiredArgsConstructor;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * @author mqttsnet
 * @version v1.0
 * @date 2022/9/16 12:21 PM
 * @create [2022/9/16 12:21 PM ] [mqttsnet] [初始创建]
 */
@Service
@RequiredArgsConstructor
public class UserInfoServiceImpl implements UserInfoService {
    protected final BaseEmployeeService baseEmployeeService;
    protected final BaseOrgService baseOrgService;
    protected final DefUserService defUserService;
    protected final DefTenantService defTenantService;
    protected final CacheOps cacheOps;
    protected final SystemProperties systemProperties;

    @Override
    public OrgResultVO findCompanyAndDept(Long tenantId) {
        Long userId = ContextUtil.getUserId();
        Long companyId = ContextUtil.getCurrentCompanyId();
        Long deptId = ContextUtil.getCurrentDeptId();
        List<DefTenantResultVO> defTenantList = defTenantService.listTenantByUserId(userId);
        if (CollUtil.isEmpty(defTenantList)) {
            return OrgResultVO.builder().build();
        }

        List<TenantResultVO> tenantList = BeanPlusUtil.toBeanList(defTenantList, TenantResultVO.class);

        BaseEmployee baseEmployee = null;
        for (TenantResultVO tenant : tenantList) {
            boolean activeMembership = active(tenant);
            BaseEmployee profile = activeMembership ? activeProfile(tenant, userId) : null;
            if (activeMembership && profile == null) {
                tenant.setEmployeeState(false);
            } else if (tenant.getId().equals(tenantId)) {
                baseEmployee = profile;
            }
            if (tenantId != null) {
                tenant.setOrgList(profile == null ? List.of()
                        : inTenant(tenant.getId(), () -> baseOrgService.findOrgByEmployeeId(tenant.getEmployeeId())));
            }
        }
        if (tenantId == null) {
            return OrgResultVO.builder().tenantList(tenantList).build();
        }
        ArgumentAssert.notNull(baseEmployee, "请选择有效的企业");

        // 上次登录的单位
        Long currentCompanyId = tenantId.equals(ContextUtil.getTenantId()) ? companyId : baseEmployee.getLastCompanyId();
        // 上次登录的部门
        Long currentDeptId = tenantId.equals(ContextUtil.getTenantId()) ? deptId : baseEmployee.getLastDeptId();
        return OrgResultVO.builder()
                .tenantList(tenantList)
                .employeeId(baseEmployee.getId())
                .currentCompanyId(currentCompanyId)
                .currentDeptId(currentDeptId).build();
    }

    @Override
    public List<BaseOrg> findDeptByCompany(Long tenantId, Long companyId) {
        // 员工取当前登录用户在该企业下的身份，不接受前端指定，否则可以查看任意企业任意员工的部门
        Long userId = ContextUtil.getUserId();
        DefTenantResultVO tenant = requireMembership(tenantId, defTenantService.listTenantByUserId(userId));
        ArgumentAssert.notNull(activeProfile(tenant, userId), "请选择有效的企业");
        return inTenant(tenantId, () -> baseOrgService.findDeptByEmployeeId(tenant.getEmployeeId(), companyId));
    }

    private DefTenantResultVO requireMembership(Long tenantId, List<DefTenantResultVO> tenants) {
        return tenants.stream().filter(tenant -> tenant.getId().equals(tenantId) && active(tenant))
                .findFirst().orElseThrow(() -> BizException.wrap("请选择有效的企业"));
    }

    private BaseEmployee activeProfile(DefTenantResultVO tenant, Long userId) {
        BaseEmployee profile = inTenant(tenant.getId(), () -> baseEmployeeService.getById(tenant.getEmployeeId()));
        return profile != null && Boolean.TRUE.equals(profile.getState()) && userId.equals(profile.getUserId()) ? profile : null;
    }

    private boolean active(DefTenantResultVO tenant) {
        return tenant.getEmployeeId() != null && Boolean.TRUE.equals(tenant.getEmployeeState())
                && Boolean.TRUE.equals(tenant.getState())
                && (tenant.getExpirationTime() == null || tenant.getExpirationTime().isAfter(LocalDateTime.now()));
    }

    private <T> T inTenant(Long tenantId, Supplier<T> query) {
        Map<String, String> context = ContextUtil.getLocalMap();
        Map<String, String> mdc = MDC.getCopyOfContextMap();
        try {
            ContextUtil.setLocalMap(new HashMap<>(context));
            ContextUtil.setTenantId(tenantId);
            return query.get();
        } finally {
            ContextUtil.setLocalMap(context);
            if (mdc == null) {
                MDC.clear();
            } else {
                MDC.setContextMap(mdc);
            }
        }
    }

    @Override
    public String registerByMobile(RegisterByMobileVO register) {
        if (systemProperties.getVerifyCaptcha()) {
//            短信验证码
            CacheKey cacheKey = new CaptchaCacheKeyBuilder().key(register.getMobile(), register.getKey());
            CacheResult<String> code = cacheOps.get(cacheKey);
            ArgumentAssert.equals(code.getValue(), register.getCode(), "验证码不正确");
        }
        ArgumentAssert.equals(register.getConfirmPassword(), register.getPassword(), "密码和确认密码不一致");
        DefUser defUser = BeanUtil.toBean(register, DefUser.class);

        defUserService.register(defUser);

        return defUser.getMobile();
    }

    @Override
    public String registerByEmail(RegisterByEmailVO register) {
        if (systemProperties.getVerifyCaptcha()) {
//            短信验证码
            CacheKey cacheKey = new CaptchaCacheKeyBuilder().key(register.getEmail(), register.getKey());
            CacheResult<String> code = cacheOps.get(cacheKey);
            ArgumentAssert.equals(code.getValue(), register.getCode(), "验证码不正确");
        }
        ArgumentAssert.equals(register.getConfirmPassword(), register.getPassword(), "密码和确认密码不一致");
        DefUser defUser = BeanUtil.toBean(register, DefUser.class);

        defUserService.registerByEmail(defUser);

        return defUser.getEmail();
    }
}
