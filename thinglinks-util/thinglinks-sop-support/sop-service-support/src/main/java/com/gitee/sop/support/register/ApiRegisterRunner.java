package com.gitee.sop.support.register;

import java.util.Collection;
import java.util.List;
import java.util.concurrent.RejectedExecutionHandler;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;

import com.gitee.sop.support.service.ApiRegisterService;
import com.gitee.sop.support.service.dto.RegisterDTO;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.concurrent.BasicThreadFactory;

/**
 * @author 六如
 */
@Slf4j
public class ApiRegisterRunner {

    private static final int PERIOD = 5;
    private static final int CORE_POOL_SIZE = 1;
    private static ApiRegister apiRegister = null;
    private static ScheduledExecutorService scheduledExecutorService;

    // 线程工厂
    private static final ThreadFactory THREAD_FACTORY = new BasicThreadFactory.Builder()
            .namingPattern("sop-api-register-pool-%d")
            .daemon(true)
            .build();

    // 拒绝策略（记录日志后丢弃任务）
    private static final RejectedExecutionHandler REJECTION_HANDLER = (r, executor) ->
            log.warn("API注册任务被拒绝，当前活跃线程数：{}", executor.getActiveCount());

    public static void reg(
            String appName,
            ApiRegisterService apiRegisterService,
            Collection<Object> objects
    ) {
        if (apiRegister == null) {
            apiRegister = new ApiRegister(apiRegisterService);
        }
        try {
            apiRegister.reg(appName, objects);
        } catch (ApiRegException e) {
            log.warn("注册接口失败，{}秒后进行重试", PERIOD, e);
            initScheduledExecutor();
            scheduledExecutorService.scheduleAtFixedRate(
                    () -> retry(e.getRegisterDTOS()),
                    PERIOD, PERIOD, TimeUnit.SECONDS);
        }
    }

    // 初始化线程池
    private static synchronized void initScheduledExecutor() {
        if (scheduledExecutorService == null || scheduledExecutorService.isShutdown()) {
            scheduledExecutorService = new ScheduledThreadPoolExecutor(
                    CORE_POOL_SIZE,
                    THREAD_FACTORY,
                    REJECTION_HANDLER
            );
        }
    }

    private static void retry(List<RegisterDTO> registerDTOS) {
        try {
            apiRegister.reg(registerDTOS);
            shutdownExecutor();
        } catch (Exception e) {
            log.warn("注册接口失败，{}秒后进行重试, errorMsg={}", PERIOD, e.getMessage());
        }
    }

    // 安全关闭线程池
    private static void shutdownExecutor() {
        if (scheduledExecutorService != null) {
            scheduledExecutorService.shutdown();
            try {
                if (!scheduledExecutorService.awaitTermination(5, TimeUnit.SECONDS)) {
                    scheduledExecutorService.shutdownNow();
                }
            } catch (InterruptedException e) {
                scheduledExecutorService.shutdownNow();
                Thread.currentThread().interrupt();
            }
        }
    }

}
