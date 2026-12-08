package com.mqttsnet.thinglinks.oauth.facade.impl;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.model.vo.result.LoginIdentityResultVO;
import com.mqttsnet.thinglinks.oauth.api.LoginIdentityApi;
import com.mqttsnet.thinglinks.oauth.facade.LoginIdentityFacade;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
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
    @Autowired
    @Lazy  // 一定要延迟加载，否则thinglinks-gateway-server无法启动
    private LoginIdentityApi loginIdentityApi;

    @Override
    public R<LoginIdentityResultVO> resolve(Long userId, Long tenantId) {
        return loginIdentityApi.resolve(userId, tenantId);
    }
}
