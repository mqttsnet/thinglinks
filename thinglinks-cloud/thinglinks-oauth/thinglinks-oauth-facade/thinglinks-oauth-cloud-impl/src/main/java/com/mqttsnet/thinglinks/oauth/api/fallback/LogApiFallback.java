package com.mqttsnet.thinglinks.oauth.api.fallback;

import com.mqttsnet.basic.model.log.OptLogDTO;
import com.mqttsnet.thinglinks.oauth.api.LogApi;
import lombok.extern.slf4j.Slf4j;

/**
 * LogApi 降级实现。
 *
 * <p>实例由熔断器反射创建，不是 Spring Bean，因此不能声明任何依赖。
 *
 * @author mqttsnet
 */
@Slf4j
public class LogApiFallback implements LogApi {

    /**
     * 返回值为 void，调用方无法感知失败，这里必须留下日志，避免操作日志静默丢失。
     */
    @Override
    public void save(OptLogDTO optLog) {
        log.warn("[LogApi.save] 降级：操作日志未能写入 oauth 服务，已丢弃。uri={}, userName={}, trace={}",
                optLog != null ? optLog.getRequestUri() : null,
                optLog != null ? optLog.getUserName() : null,
                optLog != null ? optLog.getTrace() : null);
    }
}
