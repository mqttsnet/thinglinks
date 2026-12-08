package com.mqttsnet.thinglinks.video.gb28181.event.subscribe;

import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.video.manager.sip.MessageSubscribeManager;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * MESSAGE 消息订阅管理器（Redis + CompletableFuture 混合模式）。
 * <p>
 * Redis 存储事务状态（MsgSubscribeCache），本地 JVM 通过 CompletableFuture 等待结果。
 *
 * @author mqttsnet
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MessageSubscribe {

    private final MessageSubscribeManager messageSubscribeManager;

    private final Map<SubscriptionKey, CompletableFuture<MsgResult>> futures = new ConcurrentHashMap<>();

    /**
     * 注册消息订阅并返回 CompletableFuture。
     */
    public CompletableFuture<MsgResult> subscribe(String cmdType, String sn, String deviceId, long timeoutMs) {
        Long tenantId = ContextUtil.getTenantId();
        SubscriptionKey key = requireKey(tenantId, deviceId, cmdType, sn);
        if (timeoutMs <= 0) {
            throw new IllegalArgumentException("timeoutMs must be positive");
        }
        CompletableFuture<MsgResult> future = new CompletableFuture<>();
        CompletableFuture<MsgResult> existing = futures.putIfAbsent(key, future);
        if (existing != null) {
            throw new IllegalStateException("MESSAGE subscription already exists: " + key);
        }

        messageSubscribeManager.writePending(tenantId, deviceId, cmdType, sn);
        future.orTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                .whenComplete((result, ex) -> {
                    boolean removed = futures.remove(key, future);
                    if (removed && ex instanceof TimeoutException) {
                        log.debug("[MESSAGE 订阅超时] key={}", key);
                        messageSubscribeManager.writeResult(
                                key.tenantId(), key.deviceId(), key.cmdType(), key.sn(),
                                -1, "消息超时未回复");
                    }
                });
        return future;
    }

    /**
     * 完成消息订阅（收到响应时调用）。
     */
    public boolean complete(Long tenantId, String deviceId, String cmdType, String sn,
                            int code, String msg, Object data) {
        SubscriptionKey key = requireKey(tenantId, deviceId, cmdType, sn);
        CompletableFuture<MsgResult> future = futures.get(key);
        if (future == null || !futures.remove(key, future)) {
            return false;
        }
        boolean completed = future.complete(new MsgResult(code, msg, data));
        if (completed) {
            messageSubscribeManager.writeResult(tenantId, deviceId, cmdType, sn, code, msg);
        }
        return completed;
    }

    /**
     * 取消订阅
     */
    public boolean cancel(Long tenantId, String deviceId, String cmdType, String sn) {
        if (!isCompleteKey(tenantId, deviceId, cmdType, sn)) {
            return false;
        }
        SubscriptionKey key = new SubscriptionKey(tenantId, deviceId, cmdType, sn);
        CompletableFuture<MsgResult> future = futures.remove(key);
        if (future != null && !future.isDone()) {
            future.cancel(false);
        }
        messageSubscribeManager.delete(tenantId, deviceId, cmdType, sn);
        return future != null;
    }

    public boolean hasSubscribe(Long tenantId, String deviceId, String cmdType, String sn) {
        return isCompleteKey(tenantId, deviceId, cmdType, sn)
                && futures.containsKey(new SubscriptionKey(tenantId, deviceId, cmdType, sn));
    }

    public boolean isEmpty() {
        return futures.isEmpty();
    }

    public int size() {
        return futures.size();
    }

    private SubscriptionKey requireKey(Long tenantId, String deviceId, String cmdType, String sn) {
        if (tenantId == null) {
            throw new IllegalStateException("tenantId is required for MESSAGE subscriptions");
        }
        if (!isCompleteKey(tenantId, deviceId, cmdType, sn)) {
            throw new IllegalArgumentException("deviceId, cmdType and sn must not be blank");
        }
        return new SubscriptionKey(tenantId, deviceId, cmdType, sn);
    }

    private boolean isCompleteKey(Long tenantId, String deviceId, String cmdType, String sn) {
        return tenantId != null && !isBlank(deviceId) && !isBlank(cmdType) && !isBlank(sn);
    }

    private boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private record SubscriptionKey(Long tenantId, String deviceId, String cmdType, String sn) {
    }

    // ==================== 结果类型 ====================

    @Getter
    @AllArgsConstructor
    public static class MsgResult {
        private final int code;
        private final String msg;
        private final Object data;
    }
}
