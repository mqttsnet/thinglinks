package com.mqttsnet.thinglinks.oauth.facde.impl;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.model.vo.result.LoginIdentityResultVO;
import com.mqttsnet.thinglinks.oauth.facade.LoginIdentityFacade;
import com.mqttsnet.thinglinks.oauth.service.LoginIdentityService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 登录身份解析
 *
 * @author mqttsnet
 * @date 2026-08-15
 */
@Service
@RequiredArgsConstructor
public class LoginIdentityFacadeImpl implements LoginIdentityFacade {
    private final LoginIdentityService loginIdentityService;

    @Override
    public R<LoginIdentityResultVO> resolve(Long userId, Long tenantId) {
        return R.success(loginIdentityService.resolve(userId, tenantId));
    }
}
