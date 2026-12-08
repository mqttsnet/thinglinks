package com.mqttsnet.thinglinks.schedule;

import com.mqttsnet.thinglinks.sop.service.NotifyService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import com.mqttsnet.basic.context.ContextUtil;
import cn.hutool.core.util.IdUtil;

@Component
public class NotifySchedule {

    @Autowired
    private NotifyService notifyService;

    /**
     * 每分钟执行一次
     */
    @Scheduled(cron = "0 0/1 * * * ?")
    public void run() {
        // 定时任务是独立执行入口，注入链路 id 以便日志串联（ContextUtil 会同步写入 MDC）
        ContextUtil.setLogTraceId(IdUtil.fastSimpleUUID());
        notifyService.retry(LocalDateTime.now());
    }

}
