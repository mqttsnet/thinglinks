package com.mqttsnet.thinglinks.base.api;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.base.vo.result.system.BaseOperationLogAuditMcpResultVO;
import com.mqttsnet.thinglinks.base.vo.result.system.BaseOperationLogHistoryMcpResultVO;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;

/**
 * 操作日志内部接口。
 *
 * @author mqttsnet
 * @date 2026-08-16
 */
@HttpExchange("/inner/baseOperationLog")
public interface BaseOperationLogInnerApi {

    /**
     * days 与 limit 必须标 {@code required = false}：HTTP Interface 的 {@code @RequestParam}
     * 默认必填，传 null 会抛 {@code Missing request parameter value}，
     * 而这两个参数按设计就是可省略的（省略即取服务端缺省值）。
     */
    @GetExchange("/selfHistory")
    R<BaseOperationLogHistoryMcpResultVO> findSelfHistory(@RequestParam("userId") Long userId,
                                                       @RequestParam(name = "days", required = false) Integer days,
                                                       @RequestParam(name = "limit", required = false) Integer limit);

    @GetExchange("/audit")
    R<BaseOperationLogAuditMcpResultVO> findAuditHistory(
            @RequestParam(value = "operator", required = false) String operator,
            @RequestParam(value = "description", required = false) String description,
            @RequestParam(value = "type", required = false) String type,
            @RequestParam(value = "days", required = false) Integer days,
            @RequestParam(value = "limit", required = false) Integer limit);
}
