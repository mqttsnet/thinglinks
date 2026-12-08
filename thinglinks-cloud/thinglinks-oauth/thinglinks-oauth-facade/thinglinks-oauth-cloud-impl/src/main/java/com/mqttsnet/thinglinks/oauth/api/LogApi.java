package com.mqttsnet.thinglinks.oauth.api;

import com.mqttsnet.basic.model.log.OptLogDTO;
import org.springframework.web.service.annotation.HttpExchange;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.service.annotation.PostExchange;

/**
 * 操作日志保存 API
 *
 * @author zuihou
 * @date 2019/07/02
 */
@HttpExchange
public interface LogApi {

    /**
     * 保存日志
     *
     * @param log 操作日志
     */
    @PostExchange("/optLog")
    void save(@RequestBody OptLogDTO log);

}
