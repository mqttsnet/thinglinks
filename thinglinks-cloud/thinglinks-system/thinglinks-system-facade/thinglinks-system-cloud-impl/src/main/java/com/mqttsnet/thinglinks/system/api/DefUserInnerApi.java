package com.mqttsnet.thinglinks.system.api;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.system.vo.result.tenant.DefUserMcpResultVO;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;

/**
 * 用户内部接口。
 *
 * <p>与 {@link DefUserApi} 分开：后者的方法绑定在对外路径 {@code /defUser/**} 与
 * {@code /echo/**} 上，而一个接口只能有一个基础 {@code @HttpExchange}。
 *
 * @author mqttsnet
 * @date 2026-08-16
 */
@HttpExchange("/inner/defUser")
public interface DefUserInnerApi {

    @GetExchange("/self")
    R<DefUserMcpResultVO> findSelf(@RequestParam("userId") Long userId);
}
