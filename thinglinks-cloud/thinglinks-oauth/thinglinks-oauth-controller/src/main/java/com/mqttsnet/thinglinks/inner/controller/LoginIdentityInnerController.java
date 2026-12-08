package com.mqttsnet.thinglinks.inner.controller;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.model.vo.result.LoginIdentityResultVO;
import com.mqttsnet.thinglinks.oauth.service.LoginIdentityService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 登录身份内部接口（inner）
 * HTTP Interface 服务间 RPC(Nacos 直连、不过网关)：无需 Token；网关拒绝外部访问。
 *
 * <p>供凭证类入口还原请求上下文，与登录发放令牌走同一套解析与状态判定。
 *
 * @author mqttsnet
 * @date 2026-08-15
 */
@Slf4j
@RestController
@RequestMapping("/inner/loginIdentity")
@RequiredArgsConstructor
@Tag(name = "inner-登录身份")
public class LoginIdentityInnerController {

    private final LoginIdentityService loginIdentityService;

    @Operation(summary = "解析登录身份", description = "由用户与租户解析出员工、单位、部门")
    @GetMapping("/resolve")
    public R<LoginIdentityResultVO> resolve(@RequestParam Long userId,
                                      @RequestParam(required = false) Long tenantId) {
        return R.success(loginIdentityService.resolve(userId, tenantId));
    }
}
