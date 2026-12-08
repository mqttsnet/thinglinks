package com.mqttsnet.thinglinks.oauth.controller;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.oauth.enumeration.GrantType;
import com.mqttsnet.thinglinks.oauth.granter.RefreshTokenGranter;
import com.mqttsnet.thinglinks.oauth.granter.TokenGranterBuilder;
import com.mqttsnet.thinglinks.oauth.service.UserInfoService;
import com.mqttsnet.thinglinks.oauth.vo.param.LoginParamVO;
import com.mqttsnet.thinglinks.oauth.vo.param.RegisterByEmailVO;
import com.mqttsnet.thinglinks.oauth.vo.param.RegisterByMobileVO;
import com.mqttsnet.thinglinks.oauth.vo.result.LoginResultVO;
import com.mqttsnet.thinglinks.system.service.tenant.DefUserService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.AllArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 登录页 Controller
 *
 * @author mqttsnet
 * @date 2020年03月31日10:10:36
 */
@Slf4j
@RestController
@RequestMapping
@AllArgsConstructor
@Tag(name = "登录-退出-注册")
public class RootController {

    private final TokenGranterBuilder tokenGranterBuilder;
    private final RefreshTokenGranter refreshTokenGranter;
    private final DefUserService defUserService;
    private final UserInfoService userInfoService;

    /**
     * 登录接口
     * grantType 表示登录类型 可选值为：CAPTCHA,REFRESH_TOKEN,PASSWORD,MOBILE
     * <p>
     * CAPTCHA： 用户名 + 密码 + 图片验证码登录
     * key：验证码唯一字符窜
     * code：图片验证码
     * username：用户名
     * password：密码
     * <p>
     * PASSWORD：用户名 + 密码 登录
     * username：用户名
     * password：密码
     * <p>
     * MOBILE：手机号 + 短信验证码登录
     * username：手机号
     * code：短信验证码
     * <p>
     * REFRESH_TOKEN：刷新token （未实现）
     *
     * @param login login
     * @return com.mqttsnet.basic.base.R<com.mqttsnet.thinglinks.oauth.vo.result.LoginResultVO>
     * @author mqttsnet
     * @date 2022/9/29 9:33 PM
     * @create [2022/9/29 9:33 PM ] [mqttsnet] [初始创建]
     */
    @Operation(summary = "登录接口", description = "登录或者清空缓存时调用")
    @PostMapping(value = "/anyTenant/login")
    public R<LoginResultVO> login(@Validated @RequestBody LoginParamVO login) throws BizException {
        return tokenGranterBuilder.getGranter(login.getGrantType()).login(login);
    }

    @Operation(summary = "刷新token[前端 vben5版本 有效]", description = "token过期时，刷新token使用")
    @PostMapping(value = "/anyTenant/refresh", params = "refreshToken")
    public R<LoginResultVO> refresh(@RequestParam String refreshToken) throws BizException {
        return R.success(refreshTokenGranter.refresh(refreshToken));
    }

    public record RefreshRequest(String refreshToken) {}

    @Operation(summary = "刷新token")
    @PostMapping(value = "/anyTenant/refresh", params = "!refreshToken", consumes = "application/json")
    public R<LoginResultVO> refreshJson(@RequestBody RefreshRequest body) {
        return refresh(body.refreshToken());
    }

    @Operation(summary = "退出", description = "退出")
    @PostMapping(value = "/anyUser/logout")
    public R<Boolean> logout() {
        return tokenGranterBuilder.getGranter().logout();
    }

    @Operation(summary = "切换企业")
    @PutMapping("/anyone/switchTenantAndOrg")
    public R<LoginResultVO> switchTenantAndOrg(@RequestParam Long tenantId,
                                               @RequestParam(required = false) Long orgId) {
        return R.success(tokenGranterBuilder.getGranter(GrantType.PASSWORD).switchTenantAndOrg(tenantId, orgId));
    }


    /**
     * 注册
     */
    @Operation(summary = "根据手机号注册", description = "根据手机号注册")
    @PostMapping(value = "/anyTenant/registerByMobile")
    public R<String> register(@Validated @RequestBody RegisterByMobileVO register) throws BizException {
        return R.success(userInfoService.registerByMobile(register));
    }

    @Operation(summary = "根据邮箱注册", description = "根据邮箱注册")
    @PostMapping(value = "/anyTenant/registerByEmail")
    public R<String> register(@Validated @RequestBody RegisterByEmailVO register) throws BizException {
        return R.success(userInfoService.registerByEmail(register));
    }

    @Operation(summary = "检测手机号是否存在")
    @GetMapping("/anyTenant/checkMobile")
    public R<Boolean> checkMobile(@RequestParam String mobile) {
        return R.success(defUserService.checkMobile(mobile, null));
    }


}
