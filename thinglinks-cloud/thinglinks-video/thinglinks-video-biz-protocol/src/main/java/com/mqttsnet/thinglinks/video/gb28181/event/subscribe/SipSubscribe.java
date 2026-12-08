package com.mqttsnet.thinglinks.video.gb28181.event.subscribe;

import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.video.dto.gb28181.cache.SipSubscribeOwnerContext;
import com.mqttsnet.thinglinks.video.dto.gb28181.event.DeviceNotFoundEvent;
import com.mqttsnet.thinglinks.video.manager.sip.SipSubscribeManager;
import gov.nist.javax.sip.message.SIPRequest;
import gov.nist.javax.sip.message.SIPResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import javax.sip.DialogTerminatedEvent;
import javax.sip.ResponseEvent;
import javax.sip.TimeoutEvent;
import javax.sip.TransactionTerminatedEvent;
import javax.sip.header.WarningHeader;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

/**
 * SIP 事务订阅管理器（Redis + CompletableFuture 混合模式）。
 * <p>
 * Redis 存储可序列化的事务状态（SipSubscribeCache），提供分布式可观测性；
 * 本地 JVM 通过 CompletableFuture 同步等待结果（SIP 响应在同一 JVM 到达）。
 *
 * @author mqttsnet
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SipSubscribe {

    private static final int LOCK_STRIPE_COUNT = 64;
    private static final Object[] REGISTRATION_LOCKS = createRegistrationLocks();

    private final SipSubscribeManager sipSubscribeManager;

    /**
     * 本地 CompletableFuture 注册表（key = callId + cSeqNumber）
     */
    private final Map<String, Registration> registrations = new ConcurrentHashMap<>();

    /**
     * 每个事务 key 的 Redis 可观测写队列。队列本身只在对应 stripe 内变更，
     * Manager 调用由锁外 drainer 串行执行。
     */
    private final Map<String, ObservationLane> observationLanes = new ConcurrentHashMap<>();

    private final AtomicLong generationSequence = new AtomicLong();

    /**
     * 注册订阅并返回 CompletableFuture。
     * <p>
     * 写入 PENDING 状态到 Redis，注册本地 Future 等待结果。
     * 超时任务与响应、取消和外部 Future 终态通过同一个 registration CAS 仲裁。
     *
     * @param key       订阅 key（callId + cSeqNumber）
     * @param timeoutMs 超时毫秒数
     * @return 可等待结果的 CompletableFuture
     */
    public CompletableFuture<EventResult<?>> subscribe(String key, long timeoutMs) {
        requireKeyAndTimeout(key, timeoutMs);
        SipSubscribeOwnerContext owner = new SipSubscribeOwnerContext(
                ContextUtil.getTenantId(), ContextUtil.getCurrentCompanyId());
        Registration registration = new Registration(
                key, generationSequence.incrementAndGet(), owner);
        Registration previous;
        boolean replacedPrevious;
        ObservationLane lane;
        ObservationGate pendingGate = new ObservationGate();

        synchronized (registrationLock(key)) {
            lane = observationLanes.computeIfAbsent(key, ignored -> new ObservationLane());
            SipSubscribeOwnerContext previousOwner = lane.latestOwner;
            lane.latestGeneration = registration.generation;
            lane.latestOwner = owner;
            previous = registrations.put(key, registration);
            replacedPrevious = previous != null
                    && previous.state.compareAndSet(RegistrationState.ACTIVE,
                    RegistrationState.REPLACED);
            if (previousOwner != null) {
                lane.observations.addLast(new RedisObservation(
                        registration, pendingGate, ObservationGuard.ALWAYS,
                        () -> sipSubscribeManager.delete(previousOwner, key)));
            }
            lane.observations.addLast(new RedisObservation(
                    registration, pendingGate, ObservationGuard.LATEST,
                    () -> sipSubscribeManager.writePending(owner, key)));
        }

        // Future.cancel 会同步执行依赖回调，必须在 stripe 外触发。
        if (replacedPrevious) {
            previous.future.cancelFromStateMachine();
        }
        activateAndDrain(key, lane, pendingGate);

        CompletableFuture.delayedExecutor(timeoutMs, TimeUnit.MILLISECONDS)
                .execute(() -> terminate(registration, RegistrationState.TIMEOUT,
                        null, new TimeoutException()));
        log.info("[SIP 订阅注册] key={}, tenantId={}, createdOrgId={}, mapSize={}, timeoutMs={}",
                key, owner.tenantId(), owner.createdOrgId(), registrations.size(), timeoutMs);
        return registration.future;
    }

    /**
     * 完成订阅（收到 SIP 响应时调用）。
     * <p>
     * 顺序至关重要：<b>必须先 remove map + complete Future，再写 Redis</b>。
     * 理由：writeResult 调用远端 Redis 可能阻塞几百毫秒，期间 JAIN-SIP 会对同一事务触发
     * {@code TransactionTerminatedEvent}；如果 Redis 在前、remove 在后，
     * 那么 registration map 仍包含 key → processTransactionTerminated 看到 hasSubscribe=true
     * → 抢先用 "事务已结束"(-1024) complete Future，业务拿到的是错误结果而不是真实的 200 OK。
     * 改为先 remove+complete，registration map 瞬间就没有这个 key，并发的事务终止事件不会干扰；
     * Redis 慢点写不影响业务路径。
     */
    public void complete(String key, EventResult<?> eventResult) {
        if (StrUtil.isBlank(key)) {
            return;
        }
        Registration registration = registrations.get(key);
        if (registration != null) {
            terminate(registration, RegistrationState.SIP_RESPONSE, eventResult, null);
        }
    }

    /**
     * 取消订阅（发送异常时调用）
     */
    public void cancel(String key) {
        if (StrUtil.isBlank(key)) {
            return;
        }
        Registration registration = registrations.get(key);
        if (registration != null) {
            terminate(registration, RegistrationState.API_CANCEL, null, null);
        }
    }

    /**
     * 检查是否有活跃订阅
     */
    public boolean hasSubscribe(String key) {
        return registrations.containsKey(key);
    }

    public boolean isEmpty() {
        return registrations.isEmpty();
    }

    public int size() {
        return registrations.size();
    }

    private void requireKeyAndTimeout(String key, long timeoutMs) {
        if (StrUtil.isBlank(key)) {
            throw new IllegalArgumentException("key must not be blank");
        }
        if (timeoutMs <= 0) {
            throw new IllegalArgumentException("timeoutMs must be positive");
        }
    }

    private Object registrationLock(String key) {
        return REGISTRATION_LOCKS[Math.floorMod(key.hashCode(), LOCK_STRIPE_COUNT)];
    }

    private static Object[] createRegistrationLocks() {
        Object[] locks = new Object[LOCK_STRIPE_COUNT];
        for (int i = 0; i < locks.length; i++) {
            locks[i] = new Object();
        }
        return locks;
    }

    /**
     * 所有终态的单一仲裁点。CAS 胜出者先从本地表移除，再在锁外通知 Future，
     * 最后激活 Redis 观察；失败者不再产生本地或 Redis 副作用。
     */
    private boolean terminate(Registration registration, RegistrationState terminalState,
                              EventResult<?> eventResult, Throwable failure) {
        if (!registration.state.compareAndSet(RegistrationState.ACTIVE, terminalState)) {
            return false;
        }

        String key = registration.key;
        ObservationLane lane;
        ObservationGate terminalGate = new ObservationGate();
        synchronized (registrationLock(key)) {
            registrations.remove(key, registration);
            lane = observationLanes.computeIfAbsent(key, ignored -> new ObservationLane());
            lane.observations.addLast(new RedisObservation(
                    registration, terminalGate, ObservationGuard.LATEST,
                    terminalRedisAction(registration, terminalState, eventResult)));
        }

        // 不得在 stripe 内执行：CompletableFuture 会同步触发用户依赖回调。
        boolean futureChanged = notifyFuture(registration, terminalState, eventResult, failure);
        activateAndDrain(key, lane, terminalGate);
        return futureChanged;
    }

    private Runnable terminalRedisAction(Registration registration,
                                         RegistrationState terminalState,
                                         EventResult<?> eventResult) {
        SipSubscribeOwnerContext owner = registration.owner;
        String key = registration.key;
        if (terminalState == RegistrationState.TIMEOUT) {
            return () -> {
                log.debug("[SIP 订阅超时] key={}, tenantId={}, createdOrgId={}",
                        key, owner.tenantId(), owner.createdOrgId());
                sipSubscribeManager.writeResult(owner, key,
                        EventResultType.timeout.name(), -1024,
                        "消息超时未回复", null);
            };
        }
        if ((terminalState == RegistrationState.SIP_RESPONSE
                || terminalState == RegistrationState.EXTERNAL_COMPLETE)
                && eventResult != null) {
            return () -> sipSubscribeManager.writeResult(
                    owner,
                    key,
                    eventResult.type != null ? eventResult.type.name() : null,
                    eventResult.statusCode,
                    eventResult.msg,
                    eventResult.callId);
        }
        return () -> sipSubscribeManager.delete(owner, key);
    }

    private boolean notifyFuture(Registration registration, RegistrationState terminalState,
                                 EventResult<?> eventResult, Throwable failure) {
        return switch (terminalState) {
            case SIP_RESPONSE, EXTERNAL_COMPLETE ->
                    registration.future.completeFromStateMachine(eventResult);
            case TIMEOUT, EXTERNAL_EXCEPTION ->
                    registration.future.failFromStateMachine(
                            Objects.requireNonNull(failure, "failure"));
            case API_CANCEL, EXTERNAL_CANCEL ->
                    registration.future.cancelFromStateMachine();
            default -> throw new IllegalStateException(
                    "unsupported terminal state " + terminalState);
        };
    }

    private void activateAndDrain(String key, ObservationLane lane, ObservationGate gate) {
        synchronized (registrationLock(key)) {
            gate.ready = true;
        }
        drainObservations(key, lane);
    }

    /**
     * 同一事务 key 的 Manager 操作按入队顺序执行；stripe 只保护队列元数据，
     * Manager/Redis 调用始终发生在 monitor 外。
     */
    private void drainObservations(String key, ObservationLane lane) {
        synchronized (registrationLock(key)) {
            if (lane.draining) {
                return;
            }
            lane.draining = true;
        }

        while (true) {
            RedisObservation observation;
            boolean eligible;
            synchronized (registrationLock(key)) {
                observation = lane.observations.peekFirst();
                if (observation == null || !observation.gate.ready) {
                    lane.draining = false;
                    if (observation == null && registrations.get(key) == null) {
                        observationLanes.remove(key, lane);
                    }
                    return;
                }
                lane.observations.removeFirst();
                eligible = observation.guard == ObservationGuard.ALWAYS
                        || lane.latestGeneration == observation.registration.generation;
            }

            if (eligible) {
                try {
                    observation.action.run();
                } catch (Exception e) {
                    log.warn("[SIP 订阅] Redis 观察执行失败: key={}, tenantId={}, createdOrgId={}, errorType={}",
                            key,
                            observation.registration.owner.tenantId(),
                            observation.registration.owner.createdOrgId(),
                            e.getClass().getSimpleName());
                }
            }
        }
    }

    private final class Registration {
        private final String key;
        private final long generation;
        private final SipSubscribeOwnerContext owner;
        private final OwnerBoundFuture future;
        private final AtomicReference<RegistrationState> state =
                new AtomicReference<>(RegistrationState.ACTIVE);

        private Registration(String key, long generation, SipSubscribeOwnerContext owner) {
            this.key = key;
            this.generation = generation;
            this.owner = owner;
            this.future = new OwnerBoundFuture(this);
        }
    }

    /** Returned Future whose externally invoked terminal methods enter the same CAS. */
    private final class OwnerBoundFuture extends CompletableFuture<EventResult<?>> {
        private final Registration registration;

        private OwnerBoundFuture(Registration registration) {
            this.registration = registration;
        }

        @Override
        public boolean complete(EventResult<?> value) {
            return terminate(registration, RegistrationState.EXTERNAL_COMPLETE, value, null);
        }

        @Override
        public boolean completeExceptionally(Throwable ex) {
            return terminate(registration, RegistrationState.EXTERNAL_EXCEPTION,
                    null, Objects.requireNonNull(ex, "ex"));
        }

        @Override
        public boolean cancel(boolean mayInterruptIfRunning) {
            return terminate(registration, RegistrationState.EXTERNAL_CANCEL, null, null);
        }

        @Override
        public CompletableFuture<EventResult<?>> completeAsync(
                Supplier<? extends EventResult<?>> supplier) {
            return completeAsync(supplier, ForkJoinPool.commonPool());
        }

        @Override
        public CompletableFuture<EventResult<?>> completeAsync(
                Supplier<? extends EventResult<?>> supplier, Executor executor) {
            Objects.requireNonNull(supplier, "supplier");
            Objects.requireNonNull(executor, "executor");
            try {
                executor.execute(() -> {
                    try {
                        complete(supplier.get());
                    } catch (Throwable failure) {
                        completeExceptionally(failure);
                    }
                });
            } catch (RuntimeException schedulingFailure) {
                completeExceptionally(schedulingFailure);
                throw schedulingFailure;
            }
            return this;
        }

        @Override
        public void obtrudeValue(EventResult<?> value) {
            throw new UnsupportedOperationException(
                    "obtrudeValue is not supported for an owner-bound SIP registration");
        }

        @Override
        public void obtrudeException(Throwable ex) {
            throw new UnsupportedOperationException(
                    "obtrudeException is not supported for an owner-bound SIP registration");
        }

        private boolean completeFromStateMachine(EventResult<?> value) {
            return super.complete(value);
        }

        private boolean failFromStateMachine(Throwable failure) {
            return super.completeExceptionally(failure);
        }

        private boolean cancelFromStateMachine() {
            return super.cancel(false);
        }
    }

    private final class ObservationLane {
        private final Deque<RedisObservation> observations = new ArrayDeque<>();
        private long latestGeneration;
        private SipSubscribeOwnerContext latestOwner;
        private boolean draining;
    }

    private static final class ObservationGate {
        private boolean ready;
    }

    private final class RedisObservation {
        private final Registration registration;
        private final ObservationGate gate;
        private final ObservationGuard guard;
        private final Runnable action;

        private RedisObservation(Registration registration, ObservationGate gate,
                                 ObservationGuard guard, Runnable action) {
            this.registration = registration;
            this.gate = gate;
            this.guard = guard;
            this.action = action;
        }

    }

    private enum ObservationGuard {
        ALWAYS,
        LATEST
    }

    private enum RegistrationState {
        ACTIVE,
        SIP_RESPONSE,
        TIMEOUT,
        API_CANCEL,
        EXTERNAL_COMPLETE,
        EXTERNAL_CANCEL,
        EXTERNAL_EXCEPTION,
        REPLACED
    }

    // ==================== 内部类型 ====================

    public enum EventResultType {
        timeout,
        response,
        transactionTerminated,
        dialogTerminated,
        deviceNotFoundEvent,
        cmdSendFailEvent,
        failedToGetPort,
        failedResult
    }

    public static class EventResult<T> {
        public int statusCode;
        public EventResultType type;
        public String msg;
        public String callId;
        public T event;

        public EventResult() {
        }

        public EventResult(T event) {
            this.event = event;
            if (event instanceof ResponseEvent responseEvent) {
                SIPResponse response = (SIPResponse) responseEvent.getResponse();
                this.type = EventResultType.response;
                // 注意：JAIN-SIP SIPResponse.equals(null) 实现有 bug（会 NPE），
                // Hutool ObjectUtil.isNotNull 内部用 Objects.equals 触发 equals，因此此处必须用原生 != null
                if (response != null) {
                    WarningHeader warningHeader = (WarningHeader) response.getHeader(WarningHeader.NAME);
                    if (warningHeader != null && StrUtil.isNotBlank(warningHeader.getText())) {
                        StringBuilder msgBuilder = new StringBuilder();
                        if (warningHeader.getCode() > 0) {
                            msgBuilder.append(warningHeader.getCode()).append(':');
                        }
                        if (StrUtil.isNotBlank(warningHeader.getAgent())) {
                            msgBuilder.append(warningHeader.getAgent()).append(':');
                        }
                        msgBuilder.append(warningHeader.getText());
                        this.msg = msgBuilder.toString();
                    } else {
                        this.msg = response.getReasonPhrase();
                    }
                    this.statusCode = response.getStatusCode();
                    this.callId = response.getCallIdHeader().getCallId();
                }
            } else if (event instanceof TimeoutEvent timeoutEvent) {
                this.type = EventResultType.timeout;
                this.msg = "消息超时未回复";
                this.statusCode = -1024;
                if (timeoutEvent.isServerTransaction()) {
                    this.callId = ((SIPRequest) timeoutEvent.getServerTransaction().getRequest()).getCallIdHeader().getCallId();
                } else {
                    this.callId = ((SIPRequest) timeoutEvent.getClientTransaction().getRequest()).getCallIdHeader().getCallId();
                }
            } else if (event instanceof TransactionTerminatedEvent transactionTerminatedEvent) {
                this.type = EventResultType.transactionTerminated;
                this.msg = "事务已结束";
                this.statusCode = -1024;
                if (transactionTerminatedEvent.isServerTransaction()) {
                    this.callId = ((SIPRequest) transactionTerminatedEvent.getServerTransaction().getRequest()).getCallIdHeader().getCallId();
                } else {
                    this.callId = ((SIPRequest) transactionTerminatedEvent.getClientTransaction().getRequest()).getCallIdHeader().getCallId();
                }
            } else if (event instanceof DialogTerminatedEvent dialogTerminatedEvent) {
                this.type = EventResultType.dialogTerminated;
                this.msg = "会话已结束";
                this.statusCode = -1024;
                this.callId = dialogTerminatedEvent.getDialog().getCallId().getCallId();
            } else if (event instanceof DeviceNotFoundEvent deviceNotFoundEvent) {
                this.type = EventResultType.deviceNotFoundEvent;
                this.msg = "设备未找到";
                this.statusCode = -1024;
                this.callId = deviceNotFoundEvent.getCallId();
            }
        }
    }
}
