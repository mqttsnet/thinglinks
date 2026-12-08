package com.mqttsnet.thinglinks.oauth.service;

import com.mqttsnet.thinglinks.model.vo.result.LoginIdentityResultVO;

/**
 * <p>
 * 登录身份解析
 * </p>
 * 由用户与租户解析出员工、单位、部门，并校验员工与企业状态。
 * 登录发放令牌与 MCP 凭证校验共用本服务，避免两处各写一套判定。
 *
 * @author mqttsnet
 * @date 2026-08-15
 */
public interface LoginIdentityService {

    /**
     * 解析登录身份。
     *
     * @param userId   用户ID
     * @param tenantId 指定租户；为空时取用户的默认租户（登录场景）
     * @return 身份，其中 userStatus 非 NORMAL 表示不应放行
     */
    LoginIdentityResultVO resolve(Long userId, Long tenantId);

    LoginIdentityResultVO resolveForRefresh(Long userId, Long tenantId, Long companyId, Long deptId);

    /**
     * 切换单位或部门，并记为员工上次使用的机构。
     * 调用方需已校验用户、企业与员工状态。
     *
     * @param userId     用户ID
     * @param tenantId   要切换到的租户
     * @param employeeId 用户在该租户下的员工ID
     * @param orgId      要切换到的单位或部门，必须是员工所属的机构；为空时沿用上次使用的机构
     * @return 切换后的身份
     */
    LoginIdentityResultVO switchOrg(Long userId, Long tenantId, Long employeeId, Long orgId);
}
