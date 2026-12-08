package com.mqttsnet.thinglinks.oauth.api;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.model.vo.result.LoginIdentityResultVO;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;

/**
 * 登录身份解析
 *
 * @author mqttsnet
 * @date 2026-08-15
 */
@HttpExchange("/inner/loginIdentity")
public interface LoginIdentityApi {

    /**
     * 由用户与租户解析出员工、单位、部门
     */
    @GetExchange("/resolve")
    R<LoginIdentityResultVO> resolve(@RequestParam("userId") Long userId, @RequestParam("tenantId") Long tenantId);
}
