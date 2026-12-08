package com.mqttsnet.thinglinks.video.gb28181.service.talk;

import com.mqttsnet.thinglinks.context.ContextAwareExecutor;
import com.mqttsnet.thinglinks.video.cache.TenantSipConfig;
import com.mqttsnet.thinglinks.video.cache.TenantSipConfigHolder;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.slf4j.MDC;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ThreadPoolExecutor;

/** Submits one immediate cleanup attempt without ever inheriting work on the caller thread. */
@Slf4j
@Component
public class AudioTalkCleanupDispatcher {

    private final AudioTalkCleanupService cleanup;
    private final ContextAwareExecutor contextExecutor;
    private final ThreadPoolExecutor executor;

    @Autowired
    public AudioTalkCleanupDispatcher(
            AudioTalkCleanupService cleanup,
            ContextAwareExecutor contextExecutor,
            @Qualifier(AudioTalkCleanupExecutorConfiguration.EXECUTOR_BEAN)
            ThreadPoolExecutor executor) {
        this.cleanup = Objects.requireNonNull(cleanup, "cleanup");
        this.contextExecutor = Objects.requireNonNull(contextExecutor, "contextExecutor");
        this.executor = Objects.requireNonNull(executor, "executor");
    }

    /** Returns whether the bounded executor accepted the attempt; durable recovery owns rejection. */
    public boolean submit(AudioTalkCleanupService.CleanupCommand command) {
        AudioTalkCleanupService.CleanupCommand request =
                Objects.requireNonNull(command, "command");
        TenantSipConfig capturedSip = TenantSipConfigHolder.get();
        Map<String, String> capturedMdc = MDC.getCopyOfContextMap();
        try {
            contextExecutor.executeWithContext(() -> {
                TenantSipConfig previousSip = TenantSipConfigHolder.get();
                Map<String, String> previousMdc = MDC.getCopyOfContextMap();
                try {
                    TenantSipConfigHolder.remove();
                    if (capturedSip != null) TenantSipConfigHolder.set(capturedSip);
                    MDC.clear();
                    if (capturedMdc != null) {
                        MDC.setContextMap(new HashMap<>(capturedMdc));
                    }
                    cleanup.cleanup(request);
                } finally {
                    TenantSipConfigHolder.remove();
                    if (previousSip != null) TenantSipConfigHolder.set(previousSip);
                    MDC.clear();
                    if (previousMdc != null) {
                        MDC.setContextMap(new HashMap<>(previousMdc));
                    }
                }
                return null;
            }, executor).exceptionally(failure -> {
                log.warn("audio talk cleanup attempt failed; errorType={}",
                        failure.getClass().getName());
                return null;
            });
            return true;
        } catch (RuntimeException rejected) {
            log.warn("audio talk cleanup submission rejected; errorType={}",
                    rejected.getClass().getName());
            return false;
        }
    }
}
