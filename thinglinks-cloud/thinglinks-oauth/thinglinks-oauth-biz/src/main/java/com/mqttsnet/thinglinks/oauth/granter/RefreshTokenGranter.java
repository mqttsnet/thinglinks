/*
 * Copyright 2002-2011 the original author or authors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.mqttsnet.thinglinks.oauth.granter;

import java.util.Objects;
import static com.mqttsnet.basic.context.ContextConstants.JWT_KEY_EMPLOYEE_ID;
import com.mqttsnet.thinglinks.common.utils.UserSessionVersion;
import cn.dev33.satoken.config.SaTokenConfig;
import cn.dev33.satoken.stp.StpUtil;
import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import com.mqttsnet.basic.exception.UnauthorizedException;
import com.mqttsnet.basic.exception.code.ExceptionCode;
import com.mqttsnet.thinglinks.model.enumeration.base.UserStatusEnum;
import com.mqttsnet.thinglinks.model.vo.result.LoginIdentityResultVO;
import com.mqttsnet.thinglinks.oauth.service.LoginIdentityService;
import com.mqttsnet.thinglinks.oauth.vo.result.LoginResultVO;
import com.mqttsnet.thinglinks.system.service.tenant.UserSessionService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import static com.mqttsnet.basic.context.ContextConstants.JWT_KEY_COMPANY_ID;
import static com.mqttsnet.basic.context.ContextConstants.JWT_KEY_DEPT_ID;
import static com.mqttsnet.basic.context.ContextConstants.JWT_KEY_USER_ID;
import static com.mqttsnet.basic.context.ContextConstants.TENANT_ID_KEY;

/**
 * RefreshTokenGranter
 *
 * @author mqttsnet
 * @date 2020年03月31日10:23:53
 */
@Component
@Slf4j
public class RefreshTokenGranter {

    @Autowired
    protected SaTokenConfig saTokenConfig;
    @Autowired
    protected UserSessionService userSessions;
    @Autowired
    protected LoginIdentityService loginIdentityService;

    public LoginResultVO refresh(String refreshToken) {
        JSONObject payload = JSON.parseObject(userSessions.inspect(refreshToken));
        Long userId = payload.getLong(JWT_KEY_USER_ID);
        String version = payload.getString("accountVersion");
        String family = payload.getString("family");
        if (!userSessions.isCurrent(userId, version, family)) {
            throw UnauthorizedException.wrap(ExceptionCode.JWT_TOKEN_EXPIRED);
        }

        Long tenantId = payload.getLong(TENANT_ID_KEY);
        LoginIdentityResultVO identity = loginIdentityService.resolveForRefresh(userId, tenantId,
                payload.getLong(JWT_KEY_COMPANY_ID), payload.getLong(JWT_KEY_DEPT_ID));
        Long previousEmployee = payload.getLong(JWT_KEY_EMPLOYEE_ID);
        if (!Objects.equals(previousEmployee, identity.getEmployeeId())
                || !Objects.equals(payload.getString(UserSessionVersion.EMPLOYEE_VERSION), identity.getEmployeeVersion())
                || UserStatusEnum.USER_DISABLE.getValue().equals(identity.getUserStatus())
                || (tenantId != null && !UserStatusEnum.NORMAL.getValue().equals(identity.getUserStatus()))) {
            throw UnauthorizedException.wrap(ExceptionCode.JWT_TOKEN_EXPIRED);
        }
        userSessions.consume(refreshToken);
        StpUtil.logoutByTokenValue(payload.getString("access"));
        return AbstractTokenGranter.issueToken(identity, saTokenConfig.getTimeout(), userSessions, version, family);
    }
}
