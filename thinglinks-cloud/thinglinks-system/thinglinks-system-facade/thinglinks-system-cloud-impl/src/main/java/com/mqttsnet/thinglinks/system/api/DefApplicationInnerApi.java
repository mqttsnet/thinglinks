package com.mqttsnet.thinglinks.system.api;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.system.vo.result.application.DefApplicationMcpResultVO;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;

import java.util.List;

/**
 * 应用内部接口。
 *
 * @author mqttsnet
 * @date 2026-08-16
 */
@HttpExchange("/inner/defApplication")
public interface DefApplicationInnerApi {

    @GetExchange("/listSelf")
    R<List<DefApplicationMcpResultVO>> listSelf(@RequestParam("tenantId") Long tenantId);
}
