package com.mqttsnet.thinglinks.oauth.api;

import com.mqttsnet.basic.base.R;
import org.springframework.web.service.annotation.HttpExchange;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * 验证码
 * @author tangyh
 * @version v1.0
 * @since 2024年09月20日15:41:02
 */
@HttpExchange("/anyTenant")
public interface CaptchaApi {
    /***
     * 检查验证码是否正确
     * @param key 唯一键
     * @param code 验证码
     * @param templateCode 模版
     * @return
     */
    @GetExchange(value = "/checkCaptcha")
    R<Boolean> check(@RequestParam(value = "key") String key, @RequestParam(value = "code") String code, @RequestParam(value = "templateCode") String templateCode);
}
