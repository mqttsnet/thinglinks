package com.mqttsnet.thinglinks.video.gb28181.service.talk;

import com.mqttsnet.thinglinks.context.ContextAwareExecutor;
import com.mqttsnet.thinglinks.video.cache.TenantSipConfig;
import com.mqttsnet.thinglinks.video.cache.TenantSipConfigHolder;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/** Context-aware, rejection-safe submission boundary for exact RTP start attempts. */
@Slf4j
@Component
public class AudioTalkRtpStartDispatcher {

    private final AudioTalkRtpService service;
    private final ContextAwareExecutor contextExecutor;
    private final ThreadPoolExecutor executor;
    private final ConcurrentMap<AttemptKey, SubmissionMarker> inFlight = new ConcurrentHashMap<>();

    public AudioTalkRtpStartDispatcher(
            AudioTalkRtpService service,
            ContextAwareExecutor contextExecutor,
            @Qualifier(AudioTalkRtpStartExecutorConfiguration.EXECUTOR_BEAN)
            ThreadPoolExecutor executor) {
        this.service = Objects.requireNonNull(service, "service");
        this.contextExecutor = Objects.requireNonNull(contextExecutor, "contextExecutor");
        this.executor = Objects.requireNonNull(executor, "executor");
    }

    /** Returns false only when the bounded executor did not accept this exact attempt. */
    public boolean submit(String sessionId, String startAttemptId) {
        if (sessionId == null || sessionId.isBlank() || sessionId.length() > 128
                || startAttemptId == null || startAttemptId.isBlank()
                || startAttemptId.length() > 128) {
            return false;
        }
        TenantSipConfig capturedSip = TenantSipConfigHolder.get();
        Map<String, String> capturedMdc = MDC.getCopyOfContextMap();
        AttemptKey attemptKey = new AttemptKey(sessionId, startAttemptId);
        SubmissionMarker marker = new SubmissionMarker();
        if (inFlight.putIfAbsent(attemptKey, marker) != null) {
            return true;
        }
        try {
            var completion = contextExecutor.executeWithContext(() -> {
                TenantSipConfig previousSip = TenantSipConfigHolder.get();
                Map<String, String> previousMdc = MDC.getCopyOfContextMap();
                try {
                    TenantSipConfigHolder.remove();
                    if (capturedSip != null) TenantSipConfigHolder.set(capturedSip);
                    MDC.clear();
                    if (capturedMdc != null) MDC.setContextMap(new HashMap<>(capturedMdc));
                    service.start(sessionId, startAttemptId);
                } finally {
                    TenantSipConfigHolder.remove();
                    if (previousSip != null) TenantSipConfigHolder.set(previousSip);
                    MDC.clear();
                    if (previousMdc != null) MDC.setContextMap(new HashMap<>(previousMdc));
                }
                return null;
            }, executor);
            completion.whenComplete((ignored, failure) -> {
                complete(attemptKey, marker);
                if (failure != null) {
                    log.warn("audio talk RTP start attempt failed; errorType={}",
                            failure.getClass().getName());
                }
            });
            return true;
        } catch (RuntimeException rejected) {
            complete(attemptKey, marker);
            log.warn("audio talk RTP start submission rejected; errorType={}",
                    rejected.getClass().getName());
            return false;
        }
    }

    private void complete(AttemptKey attemptKey, SubmissionMarker marker) {
        inFlight.remove(attemptKey, marker);
    }

    private record AttemptKey(String sessionId, String startAttemptId) {
    }

    private static final class SubmissionMarker {
    }
}
