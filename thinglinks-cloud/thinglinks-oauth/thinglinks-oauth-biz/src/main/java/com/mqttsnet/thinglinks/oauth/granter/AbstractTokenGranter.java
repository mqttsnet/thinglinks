/*
 * Copyright 2006-2011 the original author or authors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except in compliance with
 * the License. You may obtain a copy of the License at
 *
 * https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software distributed under the License is distributed on
 * an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied. See the License for the
 * specific language governing permissions and limitations under the License.
 */
package com.mqttsnet.thinglinks.oauth.granter;

import com.mqttsnet.thinglinks.common.utils.UserSessionVersion;
import cn.dev33.satoken.config.SaTokenConfig;
import cn.dev33.satoken.session.SaSession;
import cn.dev33.satoken.stp.StpUtil;
import cn.dev33.satoken.stp.parameter.SaLoginParameter;
import cn.hutool.core.util.StrUtil;
import cn.hutool.extra.servlet.JakartaServletUtil;
import com.alibaba.fastjson2.JSONObject;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.boot.utils.WebUtils;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.basic.exception.UnauthorizedException;
import com.mqttsnet.basic.exception.code.ExceptionCode;
import com.mqttsnet.basic.utils.ArgumentAssert;
import com.mqttsnet.basic.utils.SpringUtils;
import com.mqttsnet.basic.utils.StrPool;
import com.mqttsnet.thinglinks.common.properties.SystemProperties;
import com.mqttsnet.thinglinks.common.utils.Base64Util;
import com.mqttsnet.thinglinks.model.vo.result.LoginIdentityResultVO;
import com.mqttsnet.thinglinks.oauth.event.LoginEvent;
import com.mqttsnet.thinglinks.oauth.event.model.LoginStatusDTO;
import com.mqttsnet.thinglinks.oauth.service.LoginIdentityService;
import com.mqttsnet.thinglinks.oauth.vo.param.LoginParamVO;
import com.mqttsnet.thinglinks.oauth.vo.result.LoginResultVO;
import com.mqttsnet.thinglinks.system.entity.system.DefClient;
import com.mqttsnet.thinglinks.system.entity.tenant.DefTenant;
import com.mqttsnet.thinglinks.system.entity.tenant.DefUser;
import com.mqttsnet.thinglinks.system.entity.tenant.DefUserTenantRel;
import com.mqttsnet.thinglinks.system.enumeration.system.LoginStatusEnum;
import com.mqttsnet.thinglinks.system.service.system.DefClientService;
import com.mqttsnet.thinglinks.system.service.tenant.DefTenantService;
import com.mqttsnet.thinglinks.system.service.tenant.DefUserService;
import com.mqttsnet.thinglinks.system.service.tenant.DefUserTenantRelService;
import com.mqttsnet.thinglinks.system.service.tenant.UserSessionService;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

import static com.mqttsnet.basic.context.ContextConstants.CLIENT_KEY;
import static com.mqttsnet.basic.context.ContextConstants.DEF_TENANT_ID;
import static com.mqttsnet.basic.context.ContextConstants.JWT_KEY_COMPANY_ID;
import static com.mqttsnet.basic.context.ContextConstants.JWT_KEY_DEPT_ID;
import static com.mqttsnet.basic.context.ContextConstants.JWT_KEY_EMPLOYEE_ID;
import static com.mqttsnet.basic.context.ContextConstants.JWT_KEY_TOP_COMPANY_ID;
import static com.mqttsnet.basic.context.ContextConstants.JWT_KEY_USER_ID;
import static com.mqttsnet.basic.context.ContextConstants.TENANT_ID_KEY;

/**
 * 验证码TokenGranter
 *
 * @author mqttsnet
 */
@Slf4j
public abstract class AbstractTokenGranter implements TokenGranter {

    @Autowired
    protected UserSessionService userSessions;

    @Autowired
    protected SystemProperties systemProperties;
    @Autowired
    protected DefClientService defClientService;
    @Resource
    protected DefTenantService defTenantService;
    @Autowired
    protected DefUserTenantRelService defUserTenantRelService;
    @Autowired
    protected DefUserService defUserService;
    @Autowired
    protected SaTokenConfig saTokenConfig;
    /**
     * 员工、单位、部门的解析与状态判定，与 MCP 凭证校验共用，避免两处各写一套
     */
    @Autowired
    protected LoginIdentityService loginIdentityService;


    @Override
    public R<LoginResultVO> login(LoginParamVO loginParam) {
        // 0. 参数校验
        R<LoginResultVO> result = checkParam(loginParam);
        if (!result.getIsSuccess()) {
            return result;
        }
        result = checkClient();
        if (!result.getIsSuccess()) {
            return result;
        }

        // 1. 验证码
        result = checkCaptcha(loginParam);
        if (!result.getIsSuccess()) {
            return result;
        }


        // 2. 查找用户
        DefUser defUser = getUser(loginParam);

        // 账户不存在
        if (defUser == null) {
            SpringUtils.publishEvent(new LoginEvent(LoginStatusDTO.fail(null, loginParam.getUsername(), LoginStatusEnum.USER_ERROR, "用户不存在！")));
            return R.fail(ExceptionCode.JWT_USER_INVALID);
        }

        // 3. 获取员工、租户与所属单位部门；与 MCP 凭证校验共用同一套解析
        LoginIdentityResultVO identity = loginIdentityService.resolve(defUser.getId(), null);

        // 4. 判断密码
        result = checkUserPassword(loginParam, defUser, identity.getTenantId());
        if (!result.getIsSuccess()) {
            return result;
        }

        // 5. 检查用户状态
        result = checkUserState(defUser, identity.getTenantId());
        if (!result.getIsSuccess()) {
            return result;
        }

        // 6. 封装token
        LoginResultVO loginResultVO = buildResult(identity, defUser);

        LoginStatusDTO loginStatus = LoginStatusDTO.success(defUser.getId(), identity.getTenantId(), identity.getEmployeeId());
        SpringUtils.publishEvent(new LoginEvent(loginStatus));
        return R.success(loginResultVO);
    }

    /**
     * 检查参数
     *
     * @param loginParam 登录参数
     * @return com.mqttsnet.basic.base.R<com.mqttsnet.thinglinks.oauth.vo.result.LoginResultVO>
     * @author mqttsnet
     * @date 2022/10/5 12:38 PM
     * @create [2022/10/5 12:38 PM ] [mqttsnet] [初始创建]
     */
    protected abstract R<LoginResultVO> checkParam(LoginParamVO loginParam);

    /**
     * 检测客户端
     *
     * @return com.mqttsnet.basic.base.R<com.mqttsnet.thinglinks.oauth.vo.result.LoginResultVO>
     * @author mqttsnet
     * @date 2022/10/5 12:38 PM
     * @create [2022/10/5 12:38 PM ] [mqttsnet] [初始创建]
     */
    protected R<LoginResultVO> checkClient() {
        String basicHeader = JakartaServletUtil.getHeader(WebUtils.request(), CLIENT_KEY, StrPool.UTF_8);
        String[] client = Base64Util.getClient(basicHeader);
        DefClient defClient = defClientService.getClient(client[0], client[1]);

        if (defClient == null) {
            return R.fail("请在.env文件中配置正确的客户端ID或者客户端秘钥");
        }
        if (!defClient.getState()) {
            return R.fail("客户端[%s]已被禁用", defClient.getClientId());
        }
        return R.success(null);
    }


    /**
     * 检查验证码
     *
     * @param loginParam 登录参数
     * @return com.mqttsnet.basic.base.R<com.mqttsnet.thinglinks.oauth.vo.result.LoginResultVO>
     * @author mqttsnet
     * @date 2022/10/5 12:38 PM
     * @create [2022/10/5 12:38 PM ] [mqttsnet] [初始创建]
     */
    protected R<LoginResultVO> checkCaptcha(LoginParamVO loginParam) {
        return R.success(null);
    }

    /**
     * 查询用户
     *
     * @param loginParam 登录参数
     * @return com.mqttsnet.thinglinks.system.entity.tenant.DefUser
     * @author mqttsnet
     * @date 2022/10/5 12:38 PM
     * @create [2022/10/5 12:38 PM ] [mqttsnet] [初始创建]
     */
    protected abstract DefUser getUser(LoginParamVO loginParam);

    /**
     * 检查用户账号密码是否正确
     *
     * @param loginParam loginParam
     * @param user       user
     * @return com.mqttsnet.basic.base.R<com.mqttsnet.thinglinks.oauth.vo.result.LoginResultVO>
     * @author mqttsnet
     * @date 2022/10/5 12:38 PM
     * @create [2022/10/5 12:38 PM ] [mqttsnet] [初始创建]
     */

    protected R<LoginResultVO> checkUserPassword(LoginParamVO loginParam, DefUser user, Long tenantId) {
        return R.success(null);
    }

    /**
     * 检查用户状态是否正常
     *
     * @param user user
     * @return com.mqttsnet.basic.base.R<com.mqttsnet.thinglinks.oauth.vo.result.LoginResultVO>
     * @author mqttsnet
     * @date 2022/10/5 12:38 PM
     * @create [2022/10/5 12:38 PM ] [mqttsnet] [初始创建]
     */
    protected R<LoginResultVO> checkUserState(DefUser user, Long tenantId) {
        // 用户被禁用
        if (!user.getState()) {
            String msg = "您已被禁用，请联系管理员开通账号！";
            SpringUtils.publishEvent(new LoginEvent(LoginStatusDTO.fail(tenantId, user.getId(), LoginStatusEnum.USER_ERROR, msg)));
            return R.fail(msg);
        }
        return R.success(null);
    }

    /**
     * 构建返回值
     *
     * @param identity 登录身份
     * @param defUser  用户信息
     * @return com.mqttsnet.thinglinks.oauth.vo.result.LoginResultVO
     * @author mqttsnet
     * @date 2022/10/5 12:41 PM
     * @create [2022/10/5 12:41 PM ] [mqttsnet] [初始创建]
     */
    protected LoginResultVO buildResult(LoginIdentityResultVO identity, DefUser defUser) {
        String version = userSessions.accountVersion(defUser.getId());
        DefUser current = defUserService.getById(defUser.getId());
        if (current == null || !Boolean.TRUE.equals(current.getState())) {
            throw UnauthorizedException.wrap(ExceptionCode.JWT_USER_DISABLE);
        }
        LoginResultVO resultVO = issueToken(identity, saTokenConfig.getTimeout(), userSessions,
                version, UUID.randomUUID().toString());
        log.info("用户：{}  {} 登录成功", defUser.getUsername(), defUser.getNickName());
        return resultVO;
    }

    /**
     * 签发 token：把身份写入 token 会话，并生成 refreshToken。登录、切换企业、刷新 token 共用。
     *
     * @param identity 登录身份
     * @param timeout  token 有效期（秒），refreshToken 的有效期是它的 2 倍
     * @return com.mqttsnet.thinglinks.oauth.vo.result.LoginResultVO
     */
    static LoginResultVO issueToken(LoginIdentityResultVO identity, long timeout, UserSessionService sessions,
                                    String accountVersion, String family) {
        //此登录接口登录web端
        StpUtil.login(identity.getUserId(), new SaLoginParameter().setDeviceType("PC").setIsShare(false).setTimeout(timeout));

        String access = StpUtil.getTokenValue();
        try {
            return initializeToken(identity, timeout, sessions, accountVersion, family, access);
        } catch (RuntimeException e) {
            StpUtil.logoutByTokenValue(access);
            throw e;
        }
    }

    private static LoginResultVO initializeToken(LoginIdentityResultVO identity, long timeout,
                                                 UserSessionService sessions, String accountVersion,
                                                 String family, String access) {
        JSONObject payload = new JSONObject();
        payload.put("accountVersion", accountVersion);
        payload.put("family", family);
        payload.put(UserSessionVersion.EMPLOYEE_VERSION, identity.getEmployeeVersion());
        payload.put("access", access);
        payload.put(JWT_KEY_USER_ID, identity.getUserId());
        payload.put(JWT_KEY_TOP_COMPANY_ID, identity.getCurrentTopCompanyId());
        payload.put(JWT_KEY_COMPANY_ID, identity.getCurrentCompanyId());
        payload.put(JWT_KEY_DEPT_ID, identity.getCurrentDeptId());
        payload.put(JWT_KEY_EMPLOYEE_ID, identity.getEmployeeId());
        payload.put(TENANT_ID_KEY, identity.getTenantId());

        // 身份写入 token 会话；值为空的项要删掉，避免会话复用时沿用旧值
        SaSession tokenSession = StpUtil.getTokenSession();
        tokenSession.setLoginId(identity.getUserId());
        Stream.of(JWT_KEY_TOP_COMPANY_ID, JWT_KEY_COMPANY_ID, JWT_KEY_DEPT_ID, JWT_KEY_EMPLOYEE_ID, UserSessionVersion.EMPLOYEE_VERSION)
                .forEach(key -> Optional.ofNullable(payload.get(key))
                        .ifPresentOrElse(value -> tokenSession.set(key, value), () -> tokenSession.delete(key)));
        // 会话绑定租户，网关据此校验客户端自报的 TenantId；尚未加入任何企业时记为默认租户
        tokenSession.set(TENANT_ID_KEY, Optional.ofNullable(identity.getTenantId()).orElse(DEF_TENANT_ID));

        LoginResultVO resultVO = new LoginResultVO();
        resultVO.setToken(access);
        resultVO.setExpire(StpUtil.getTokenTimeout());
        if (resultVO.getExpire() > 0) {
            resultVO.setExpiration(LocalDateTime.now().plusSeconds(resultVO.getExpire()));
        }
        resultVO.setTenantId(identity.getTenantId());
        resultVO.setRefreshToken(sessions.saveGrant(payload.toString(), access, family, timeout));
        if (!UserSessionVersion.employeeIsCurrent(identity.getEmployeeId(), identity.getEmployeeVersion())
                || !sessions.isCurrent(identity.getUserId(), accountVersion, family)
                || !identity.getUserId().toString().equals(String.valueOf(StpUtil.getLoginIdByToken(access)))) {
            throw UnauthorizedException.wrap(ExceptionCode.JWT_TOKEN_EXPIRED);
        }
        return resultVO;
    }

    @Override
    public R<Boolean> logout() {
        String access = StpUtil.getTokenValue();
        if (StrUtil.isNotBlank(access)) {
            userSessions.revokeToken(access, false);
            StpUtil.logout();
        }
        return R.success(true);
    }

    @Override
    public LoginResultVO switchTenantAndOrg(Long tenantId, Long orgId) {
        StpUtil.checkLogin();

        String oldAccess = StpUtil.getTokenValue();
        Long userId = StpUtil.getLoginIdAsLong();
        DefUser defUser = Optional.ofNullable(defUserService.getById(userId))
                .orElseThrow(() -> UnauthorizedException.wrap(ExceptionCode.JWT_TOKEN_EXPIRED));
        if (!Boolean.TRUE.equals(defUser.getState())) {
            throw UnauthorizedException.wrap(ExceptionCode.JWT_USER_DISABLE);
        }

        DefTenant defTenant = defTenantService.getById(tenantId);
        ArgumentAssert.notNull(defTenant, "您要切换的企业不存在！");
        if (!Boolean.TRUE.equals(defTenant.getState())) {
            throw BizException.wrap(ExceptionCode.JWT_TENANT_DISABLE);
        }
        if (defTenant.getExpirationTime() != null) {
            ArgumentAssert.checkGt(defTenant.getExpirationTime(), LocalDateTime.now(), "企业已过期");
        }

        DefUserTenantRel employee = defUserTenantRelService.getEmployeeByTenantAndUser(tenantId, userId);
        ArgumentAssert.notNull(employee, "您不属于该公司，无法切换");
        if (!Boolean.TRUE.equals(employee.getState())) {
            throw BizException.wrap(ExceptionCode.JWT_EMPLOYEE_DISABLE);
        }

        // 切换单位/部门：只能切到员工自己所属的机构
        LoginIdentityResultVO identity = loginIdentityService.switchOrg(userId, tenantId, employee.getId(), orgId);

        JSONObject previous = JSONObject.parseObject(userSessions.rotateForSwitch(oldAccess));
        if (!UserSessionVersion.employeeIsCurrent(previous.getLong(JWT_KEY_EMPLOYEE_ID),
                previous.getString(UserSessionVersion.EMPLOYEE_VERSION))) {
            throw UnauthorizedException.wrap(ExceptionCode.JWT_TOKEN_EXPIRED);
        }
        StpUtil.logoutByTokenValue(oldAccess);
        LoginResultVO loginResultVO = issueToken(identity, saTokenConfig.getTimeout(), userSessions,
                previous.getString("accountVersion"), previous.getString("family"));

        LoginStatusDTO loginStatus = LoginStatusDTO.switchTenant(defUser.getId(), employee.getTenantId(), employee.getId());
        SpringUtils.publishEvent(new LoginEvent(loginStatus));
        return loginResultVO;
    }

}
