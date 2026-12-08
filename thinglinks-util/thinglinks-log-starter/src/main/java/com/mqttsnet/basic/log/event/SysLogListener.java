package com.mqttsnet.basic.log.event;


import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.model.log.OptLogDTO;
import lombok.AllArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.scheduling.annotation.Async;

import java.util.Map;
import java.util.function.Consumer;


/**
 * 异步监听日志事件
 *
 * @author mqttsnet
 * @date 2019-07-01 15:13
 */
@Slf4j
@AllArgsConstructor
public class SysLogListener {

    private final Consumer<OptLogDTO> consumer;

    @Async
    @Order
    @EventListener(SysLogEvent.class)
    public void saveSysLog(SysLogEvent event) {
        OptLogDTO sysLog = (OptLogDTO) event.getSource();
        ContextUtil.setLogTraceId(sysLog.getTrace());
        ContextUtil.setToken(sysLog.getToken());
        ContextUtil.setTenantId(sysLog.getTenantId());
        ContextUtil.setUserId(sysLog.getUserId());
        if (sysLog.getBasePoolNameHeader() != null) {
            ContextUtil.setTenantBasePoolName(sysLog.getBasePoolNameHeader());
        }
        if (sysLog.getExtendPoolNameHeader() != null) {
            ContextUtil.setTenantExtendPoolName(sysLog.getExtendPoolNameHeader());
        }

        Map<String, String> localMap = ContextUtil.getLocalMap();
        localMap.forEach(MDC::put);

        consumer.accept(sysLog);
    }

}
