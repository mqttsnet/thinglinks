package com.mqttsnet.thinglinks.oauth.facade;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.model.vo.result.LoginIdentityResultVO;

/**
 * 登录身份解析
 *
 * @author mqttsnet
 * @date 2026-08-15
 */
public interface LoginIdentityFacade {

    /**
     * 由用户与租户解析出员工、单位、部门，并校验员工与企业状态。
     * 与登录发放令牌时走同一套判定。
     *
     * @param userId   用户ID
     * @param tenantId 指定租户；为空时取用户的默认租户
     * @return 身份，其中 userStatus 非 NORMAL 表示不应放行
     */
    R<LoginIdentityResultVO> resolve(Long userId, Long tenantId);
}
