package com.mqttsnet.thinglinks.sop.api;

import org.springframework.web.service.annotation.HttpExchange;
import org.springframework.web.service.annotation.PostExchange;
import org.springframework.web.bind.annotation.RequestBody;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.sop.dto.NotifyRequest;

/**
 *
 * @author tangyh
 * @since 2025/12/18 00:06
 */
@HttpExchange
public interface NotifyApi {

    /**
     * 回调
     *
     * @param request 参数
     * @return 返回结果 回调ID
     */
    @PostExchange(value = "/notify/exec")
    R<Long> notify(@RequestBody NotifyRequest request);

}
