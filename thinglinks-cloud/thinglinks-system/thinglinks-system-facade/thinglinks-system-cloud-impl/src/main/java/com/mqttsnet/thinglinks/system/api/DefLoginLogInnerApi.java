package com.mqttsnet.thinglinks.system.api;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.system.vo.result.system.DefLoginLogHistoryMcpResultVO;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;

/**
 * 登录日志内部接口。
 *
 * <p>单列一个接口而不是往对外的 Api 上加方法：一个接口只能有一个基础 {@code @HttpExchange}，
 * 与 {@link DefTenantInnerApi} 同理。
 *
 * @author mqttsnet
 * @date 2026-08-16
 */
@HttpExchange("/inner/defLoginLog")
public interface DefLoginLogInnerApi {

    /**
     * days 与 limit 必须标 {@code required = false}：HTTP Interface 的 {@code @RequestParam}
     * 默认必填，传 null 会抛 {@code Missing request parameter value}，
     * 而这两个参数按设计就是可省略的（省略即取服务端缺省值）。
     */
    @GetExchange("/selfHistory")
    R<DefLoginLogHistoryMcpResultVO> findSelfHistory(@RequestParam("tenantId") Long tenantId,
                                                  @RequestParam("userId") Long userId,
                                                  @RequestParam(name = "days", required = false) Integer days,
                                                  @RequestParam(name = "limit", required = false) Integer limit);
}
