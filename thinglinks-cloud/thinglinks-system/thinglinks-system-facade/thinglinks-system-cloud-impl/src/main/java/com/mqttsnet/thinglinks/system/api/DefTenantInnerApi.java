package com.mqttsnet.thinglinks.system.api;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.system.vo.result.tenant.DefTenantMcpResultVO;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;

/**
 * 租户内部接口。
 *
 * <p>与 {@link DefTenantApi} 分开：后者绑定在对外路径 {@code /defTenant} 上，
 * 而一个接口只能有一个基础 {@code @HttpExchange}。
 *
 * @author mqttsnet
 * @date 2026-08-16
 */
@HttpExchange("/inner/defTenant")
public interface DefTenantInnerApi {

    @GetExchange("/self")
    R<DefTenantMcpResultVO> findSelf(@RequestParam("tenantId") Long tenantId);
}
