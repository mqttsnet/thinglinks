package com.mqttsnet.thinglinks.video.service.device.impl;

import cn.hutool.core.util.StrUtil;
import com.baomidou.dynamic.datasource.annotation.DS;
import com.mqttsnet.basic.cache.lock.DistributedLock;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.thinglinks.common.constant.DsConstant;
import com.mqttsnet.thinglinks.common.lock.video.VideoLockKeyBuilder;
import com.mqttsnet.thinglinks.common.utils.SensitiveLogSanitizer;
import com.mqttsnet.thinglinks.video.dto.device.config.Gb28181DeviceConfig;
import com.mqttsnet.thinglinks.video.dto.device.config.VideoDeviceProtocolConfig;
import com.mqttsnet.thinglinks.video.dto.gb28181.subscribe.DeviceSubscribeDialog;
import com.mqttsnet.thinglinks.video.dto.gb28181.subscribe.DeviceSubscribeEventType;
import com.mqttsnet.thinglinks.video.enumeration.device.AccessProtocolEnum;
import com.mqttsnet.thinglinks.video.gb28181.cmd.SubscribeCommander;
import com.mqttsnet.thinglinks.video.gb28181.event.subscribe.SipSubscribe;
import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolAdapter;
import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolVersionResolver;
import com.mqttsnet.thinglinks.video.manager.sip.DeviceSubscribeManager;
import com.mqttsnet.thinglinks.video.service.device.DeviceSubscriptionLifecycleService;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceService;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import gov.nist.javax.sip.message.SIPResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import javax.sip.ResponseEvent;
import javax.sip.header.CSeqHeader;
import javax.sip.header.CallIdHeader;
import javax.sip.header.FromHeader;
import javax.sip.header.ToHeader;
import javax.sip.message.Request;
import java.time.Clock;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

/**
 * GB28181 设备侧 SIP SUBSCRIBE 生命周期实现。
 */
@Slf4j
@Service
@DS(DsConstant.BASE_TENANT)
public class DeviceSubscriptionLifecycleServiceImpl implements DeviceSubscriptionLifecycleService {

    private static final int SUBSCRIBE_EXPIRES_SECONDS = 3600;
    private static final long RESPONSE_WAIT_SECONDS = 6L;
    private static final int LOCK_RETRY_TIMES = 60;
    private static final long LOCK_RETRY_SLEEP_MILLIS = 50L;

    private final DeviceSubscribeManager deviceSubscribeManager;
    private final VideoDeviceService videoDeviceService;
    private final SubscribeCommander subscribeCommander;
    private final GbProtocolVersionResolver gbProtocolVersionResolver;
    private final DistributedLock distributedLock;
    private final Clock clock;

    /**
     * 生产构造固定使用 UTC，避免应用因未声明 Clock Bean 而启动失败。
     */
    @Autowired
    public DeviceSubscriptionLifecycleServiceImpl(DeviceSubscribeManager deviceSubscribeManager,
                                                  VideoDeviceService videoDeviceService,
                                                  SubscribeCommander subscribeCommander,
                                                  GbProtocolVersionResolver gbProtocolVersionResolver,
                                                  DistributedLock distributedLock) {
        this(deviceSubscribeManager, videoDeviceService, subscribeCommander,
                gbProtocolVersionResolver, distributedLock, Clock.systemUTC());
    }

    DeviceSubscriptionLifecycleServiceImpl(DeviceSubscribeManager deviceSubscribeManager,
                                           VideoDeviceService videoDeviceService,
                                           SubscribeCommander subscribeCommander,
                                           GbProtocolVersionResolver gbProtocolVersionResolver,
                                           DistributedLock distributedLock,
                                           Clock clock) {
        this.deviceSubscribeManager = Objects.requireNonNull(deviceSubscribeManager, "deviceSubscribeManager");
        this.videoDeviceService = Objects.requireNonNull(videoDeviceService, "videoDeviceService");
        this.subscribeCommander = Objects.requireNonNull(subscribeCommander, "subscribeCommander");
        this.gbProtocolVersionResolver = Objects.requireNonNull(gbProtocolVersionResolver,
                "gbProtocolVersionResolver");
        this.distributedLock = Objects.requireNonNull(distributedLock, "distributedLock");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public boolean subscribeIfAbsent(String deviceIdentification,
                                     DeviceSubscribeEventType eventType) {
        return subscribeIfAbsentInternal(deviceIdentification, eventType, null);
    }

    @Override
    public boolean subscribeIfAbsent(String deviceIdentification,
                                     DeviceSubscribeEventType eventType,
                                     int interval) {
        if (eventType != DeviceSubscribeEventType.MOBILE_POSITION) {
            throw BizException.wrap("显式上报间隔仅适用于移动位置订阅");
        }
        if (interval <= 0) {
            throw BizException.wrap("移动位置上报间隔必须为正数");
        }
        return subscribeIfAbsentInternal(deviceIdentification, eventType, interval);
    }

    private boolean subscribeIfAbsentInternal(String deviceIdentification,
                                              DeviceSubscribeEventType eventType,
                                              Integer requestedInterval) {
        long tenantId = requireTenantId();
        requireIdentity(deviceIdentification, eventType);
        return withSubscriptionLock(tenantId, deviceIdentification, eventType, () -> {
            Optional<DeviceSubscribeDialog> current = deviceSubscribeManager.get(
                    tenantId, deviceIdentification, eventType);
            if (current.isPresent()) {
                return false;
            }
            if (deviceSubscribeManager.hasPending(tenantId, deviceIdentification, eventType)) {
                return false;
            }
            VideoDeviceResultVO device = requireDevice(deviceIdentification, true);
            return establishFirstSubscription(
                    tenantId, device, eventType, requestedInterval);
        });
    }

    @Override
    public boolean renewIfDue(String deviceIdentification,
                              DeviceSubscribeEventType eventType) {
        long tenantId = requireTenantId();
        requireIdentity(deviceIdentification, eventType);
        return withSubscriptionLock(tenantId, deviceIdentification, eventType, () -> {
            Optional<DeviceSubscribeDialog> cached = deviceSubscribeManager.get(
                    tenantId, deviceIdentification, eventType);
            if (cached.isEmpty()) {
                if (deviceSubscribeManager.hasPending(tenantId, deviceIdentification, eventType)) {
                    return false;
                }
                VideoDeviceResultVO device = requireDevice(deviceIdentification, true);
                return establishFirstSubscription(tenantId, device, eventType, null);
            }

            DeviceSubscribeDialog current = cached.get();
            if (!isRenewalDue(current)) {
                return false;
            }

            VideoDeviceResultVO device = requireDevice(deviceIdentification, true);
            int interval = resolveInterval(device, eventType, current.getInterval());
            DeviceSubscribeDialog reserved = reserveNextCseq(current);
            // 发 SIP 前同时预留下一 CSeq 并标记外部副作用不确定。即使随后进程退出或
            // 最终状态写失败，下一轮也只会继续前进，不会复用 CSeq 或生成新 Call-ID。
            deviceSubscribeManager.put(tenantId, reserved);

            CompletableFuture<SipSubscribe.EventResult<?>> future;
            try {
                future = send(device, eventType, current, SUBSCRIBE_EXPIRES_SECONDS, interval);
            } catch (RuntimeException definitelyNotSent) {
                recordRenewalFailure(tenantId, deviceIdentification, eventType,
                        current, reserved, RenewalFailureCertainty.DEFINITE, definitelyNotSent);
                throw definitelyNotSent;
            }

            SipSubscribe.EventResult<?> result;
            try {
                result = awaitResponse(future, deviceIdentification, eventType);
            } catch (RuntimeException uncertainResponseFailure) {
                recordRenewalFailure(tenantId, deviceIdentification, eventType,
                        current, reserved, RenewalFailureCertainty.UNCERTAIN, uncertainResponseFailure);
                throw uncertainResponseFailure;
            }

            DeviceSubscribeDialog renewed;
            try {
                renewed = buildDialogFromResult(
                        device, eventType, current, SUBSCRIBE_EXPIRES_SECONDS, interval, result);
            } catch (RuntimeException validationFailure) {
                RenewalFailureCertainty certainty = isExplicitNon2xxSipResponse(result)
                        ? RenewalFailureCertainty.DEFINITE
                        : RenewalFailureCertainty.UNCERTAIN;
                recordRenewalFailure(tenantId, deviceIdentification, eventType,
                        current, reserved, certainty, validationFailure);
                throw validationFailure;
            }

            try {
                deviceSubscribeManager.put(tenantId, renewed);
                return true;
            } catch (RuntimeException finalStateWriteFailure) {
                recordRenewalFailure(tenantId, deviceIdentification, eventType,
                        current, reserved, RenewalFailureCertainty.UNCERTAIN, finalStateWriteFailure);
                throw finalStateWriteFailure;
            }
        });
    }

    @Override
    public boolean unsubscribeIfPresent(String deviceIdentification,
                                        DeviceSubscribeEventType eventType) {
        long tenantId = requireTenantId();
        requireIdentity(deviceIdentification, eventType);
        return withSubscriptionLock(tenantId, deviceIdentification, eventType, () -> {
            Optional<DeviceSubscribeDialog> cached = deviceSubscribeManager.get(
                    tenantId, deviceIdentification, eventType);
            if (cached.isEmpty()) {
                return false;
            }

            DeviceSubscribeDialog current = cached.get();
            VideoDeviceResultVO device = requireDevice(deviceIdentification, false);
            // Commander 同步完成请求构建、Future 注册与底层 send；退订不等待设备应答。
            int interval = resolveInterval(device, eventType, current.getInterval());
            CompletableFuture<SipSubscribe.EventResult<?>> sendFuture = send(
                    device, eventType, current, 0, interval);
            if (sendFuture == null || sendFuture.isCompletedExceptionally()) {
                throw BizException.wrap("取消设备订阅未成功发出: deviceIdentification="
                        + deviceIdentification + ", eventType=" + eventType.getLogicalValue());
            }
            deviceSubscribeManager.remove(tenantId, deviceIdentification, eventType);
            return true;
        });
    }

    private boolean establishFirstSubscription(long tenantId,
                                               VideoDeviceResultVO device,
                                               DeviceSubscribeEventType eventType,
                                               Integer requestedInterval) {
        String deviceIdentification = device.getDeviceIdentification();
        int interval = resolveInterval(device, eventType, requestedInterval);
        deviceSubscribeManager.putPending(
                tenantId, deviceIdentification, eventType, SUBSCRIBE_EXPIRES_SECONDS);

        CompletableFuture<SipSubscribe.EventResult<?>> future;
        try {
            future = send(device, eventType, null, SUBSCRIBE_EXPIRES_SECONDS, interval);
        } catch (RuntimeException synchronousSendFailure) {
            // Commander 同步失败发生在请求构建/底层 send 阶段，设备没有建立订阅。
            clearPendingAfterFailedFirst(
                    tenantId, deviceIdentification, eventType, synchronousSendFailure);
            throw synchronousSendFailure;
        }

        // Future 已返回后，请求可能已经被设备接受；响应超时、中断或异步异常都不能清
        // pending，否则下一次会在旧订阅仍有效时生成新的 Call-ID。
        SipSubscribe.EventResult<?> result = awaitResponse(
                future, deviceIdentification, eventType);

        boolean explicitlyRejected = isExplicitNon2xxSipResponse(result);
        DeviceSubscribeDialog established;
        try {
            established = buildDialogFromResult(
                    device, eventType, null, SUBSCRIBE_EXPIRES_SECONDS, interval, result);
        } catch (RuntimeException validationFailure) {
            // 只有真实 SIP 非 2xx 响应能证明设备拒绝订阅，可清 pending。超时、事务终止、
            // 非 ResponseEvent 以及 2xx 状态残缺都可能已经被设备接受，必须保留。
            if (explicitlyRejected) {
                clearPendingAfterFailedFirst(
                        tenantId, deviceIdentification, eventType, validationFailure);
            }
            throw validationFailure;
        }

        // 2xx 后完整 Dialog 写失败时故意保留 pending，直到 2x expires TTL 自动释放。
        deviceSubscribeManager.put(tenantId, established);
        deviceSubscribeManager.removePending(tenantId, deviceIdentification, eventType);
        return true;
    }

    private void clearPendingAfterFailedFirst(long tenantId,
                                              String deviceIdentification,
                                              DeviceSubscribeEventType eventType,
                                              RuntimeException originalFailure) {
        try {
            deviceSubscribeManager.removePending(tenantId, deviceIdentification, eventType);
        } catch (RuntimeException cleanupFailure) {
            originalFailure.addSuppressed(cleanupFailure);
        }
    }

    private DeviceSubscribeDialog reserveNextCseq(DeviceSubscribeDialog current) {
        try {
            return current.toBuilder()
                    .cseq(Math.incrementExact(current.getCseq()))
                    .renewalUncertain(true)
                    .build();
        } catch (ArithmeticException overflow) {
            throw BizException.wrap("设备订阅 Dialog CSeq 已溢出");
        }
    }

    private boolean withSubscriptionLock(long tenantId,
                                         String deviceIdentification,
                                         DeviceSubscribeEventType eventType,
                                         Supplier<Boolean> action) {
        CacheKey lockKey = VideoLockKeyBuilder.forDeviceSubscription(
                tenantId, deviceIdentification, eventType.getLogicalValue());
        boolean locked = distributedLock.lock(lockKey.getKey(), lockKey.getExpire().toMillis(),
                LOCK_RETRY_TIMES, LOCK_RETRY_SLEEP_MILLIS);
        if (!locked) {
            return false;
        }
        try {
            return action.get();
        } finally {
            try {
                if (!distributedLock.releaseLock(lockKey.getKey())) {
                    log.warn("释放设备订阅锁失败（锁已过期或当前线程未持有）: key={}", lockKey.getKey());
                }
            } catch (Exception releaseFailure) {
                log.warn("释放设备订阅锁异常，忽略释放副作用: key={}, error={}",
                        lockKey.getKey(), SensitiveLogSanitizer.sanitize(releaseFailure.getMessage()));
            }
        }
    }

    private DeviceSubscribeDialog buildDialogFromResult(VideoDeviceResultVO device,
                                                        DeviceSubscribeEventType eventType,
                                                        DeviceSubscribeDialog current,
                                                        int expires,
                                                        int interval,
                                                        SipSubscribe.EventResult<?> result) {
        ResponseFields response = validateResponse(result, current);
        Instant now = clock.instant();
        String toTag = StrUtil.isNotBlank(response.toTag())
                ? response.toTag()
                : current == null ? null : current.getToTag();
        return DeviceSubscribeDialog.builder()
                .deviceIdentification(device.getDeviceIdentification())
                .eventType(eventType.getLogicalValue())
                .callId(response.callId())
                .fromTag(response.fromTag())
                .toTag(toTag)
                .cseq(response.cseq())
                .expires(expires)
                .subscribedAt(now.toString())
                .expiresAt(now.plusSeconds(expires).toString())
                .failureCount(0)
                .renewalUncertain(false)
                .interval(eventType == DeviceSubscribeEventType.MOBILE_POSITION ? interval : null)
                .build();
    }

    private CompletableFuture<SipSubscribe.EventResult<?>> send(VideoDeviceResultVO device,
                                                                DeviceSubscribeEventType eventType,
                                                                DeviceSubscribeDialog dialog,
                                                                int expires,
                                                                int interval) {
        GbProtocolAdapter adapter = gbProtocolVersionResolver.resolveAdapter(device);
        int port = device.getPort() == null ? 5060 : device.getPort();
        String transport = StrUtil.isBlank(device.getTransport()) ? "UDP" : device.getTransport();
        return subscribeCommander.subscribe(
                device.getDeviceIdentification(), device.getHost(), port, transport, adapter,
                eventType, interval, expires, dialog);
    }

    private int resolveInterval(VideoDeviceResultVO device,
                                DeviceSubscribeEventType eventType,
                                Integer requestedInterval) {
        if (eventType != DeviceSubscribeEventType.MOBILE_POSITION) {
            return 0;
        }
        VideoDeviceProtocolConfig protocolConfig = device.getProtocolConfig() == null
                ? new VideoDeviceProtocolConfig()
                : device.getProtocolConfig();
        Gb28181DeviceConfig gbConfig = protocolConfig.gb28181OrDefault();
        Integer interval = requestedInterval != null
                ? requestedInterval
                : gbConfig.getMobilePositionSubmissionInterval();
        if (interval == null || interval <= 0) {
            throw BizException.wrap("移动位置上报间隔必须为正数");
        }
        return interval;
    }

    private SipSubscribe.EventResult<?> awaitResponse(
            CompletableFuture<SipSubscribe.EventResult<?>> future,
            String deviceIdentification,
            DeviceSubscribeEventType eventType) {
        if (future == null) {
            throw BizException.wrap("订阅命令未返回应答 Future: deviceIdentification="
                    + deviceIdentification + ", eventType=" + eventType.getLogicalValue());
        }
        try {
            return future.get(RESPONSE_WAIT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw BizException.wrap("等待设备订阅应答被中断: deviceIdentification=" + deviceIdentification
                    + ", eventType=" + eventType.getLogicalValue());
        } catch (TimeoutException timeout) {
            throw BizException.wrap("等待设备订阅应答超时: deviceIdentification=" + deviceIdentification
                    + ", eventType=" + eventType.getLogicalValue());
        } catch (ExecutionException executionFailure) {
            Throwable cause = executionFailure.getCause();
            if (cause instanceof RuntimeException runtimeException) {
                throw runtimeException;
            }
            throw BizException.wrap("设备订阅应答失败: deviceIdentification=" + deviceIdentification
                    + ", eventType=" + eventType.getLogicalValue() + ", error="
                    + SensitiveLogSanitizer.sanitize(
                            cause == null ? executionFailure.getMessage() : cause.getMessage()));
        }
    }

    private ResponseFields validateResponse(SipSubscribe.EventResult<?> result,
                                            DeviceSubscribeDialog current) {
        if (result == null || result.type != SipSubscribe.EventResultType.response
                || !(result.event instanceof ResponseEvent responseEvent)
                || !(responseEvent.getResponse() instanceof SIPResponse response)) {
            throw BizException.wrap("设备订阅未收到有效 SIP ResponseEvent");
        }
        int statusCode = response.getStatusCode();
        if (statusCode < 200 || statusCode >= 300) {
            throw BizException.wrap("设备订阅应答非 2xx: statusCode=" + statusCode);
        }

        CallIdHeader callIdHeader = response.getCallIdHeader();
        FromHeader fromHeader = (FromHeader) response.getHeader(FromHeader.NAME);
        ToHeader toHeader = (ToHeader) response.getHeader(ToHeader.NAME);
        CSeqHeader cSeqHeader = response.getCSeqHeader();
        String callId = callIdHeader == null ? null : callIdHeader.getCallId();
        String fromTag = fromHeader == null ? null : fromHeader.getTag();
        String toTag = toHeader == null ? null : toHeader.getTag();
        long cseq = cSeqHeader == null ? -1L : cSeqHeader.getSeqNumber();
        if (StrUtil.isBlank(callId) || StrUtil.isBlank(fromTag) || cSeqHeader == null
                || !Request.SUBSCRIBE.equals(cSeqHeader.getMethod()) || cseq <= 0L) {
            throw BizException.wrap("设备订阅应答缺少有效 Call-ID、From-tag 或 SUBSCRIBE CSeq");
        }
        if (StrUtil.isNotBlank(result.callId) && !callId.equals(result.callId)) {
            throw BizException.wrap("设备订阅应答 Call-ID 与关联结果不一致");
        }

        if (current == null) {
            if (cseq != 1L) {
                throw BizException.wrap("首次设备订阅应答 CSeq 必须为 1");
            }
        } else {
            long expectedCseq;
            try {
                expectedCseq = Math.incrementExact(current.getCseq());
            } catch (ArithmeticException overflow) {
                throw BizException.wrap("设备订阅 Dialog CSeq 已溢出");
            }
            if (!current.getCallId().equals(callId)
                    || !current.getFromTag().equals(fromTag)
                    || expectedCseq != cseq) {
                throw BizException.wrap("设备续订应答 Dialog 标识或 CSeq 不匹配");
            }
            if (StrUtil.isNotBlank(current.getToTag()) && StrUtil.isNotBlank(toTag)
                    && !current.getToTag().equals(toTag)) {
                throw BizException.wrap("设备续订应答 To-tag 发生变化");
            }
        }
        return new ResponseFields(callId, fromTag, toTag, cseq);
    }

    private boolean isExplicitNon2xxSipResponse(SipSubscribe.EventResult<?> result) {
        if (result == null || !(result.event instanceof ResponseEvent responseEvent)
                || !(responseEvent.getResponse() instanceof SIPResponse response)) {
            return false;
        }
        return response.getStatusCode() < 200 || response.getStatusCode() >= 300;
    }

    private boolean isRenewalDue(DeviceSubscribeDialog dialog) {
        if (dialog.getExpires() <= 0 || StrUtil.isBlank(dialog.getExpiresAt())) {
            throw BizException.wrap("设备订阅 Dialog 的有效期状态损坏");
        }
        try {
            Instant expiresAt = Instant.parse(dialog.getExpiresAt());
            long halfCycleSeconds = dialog.getExpires() / 2L;
            return !expiresAt.isAfter(clock.instant().plusSeconds(halfCycleSeconds));
        } catch (DateTimeParseException invalidTime) {
            throw BizException.wrap("设备订阅 Dialog 的 expiresAt 不是 ISO-8601 Instant");
        }
    }

    private void recordRenewalFailure(long tenantId,
                                      String deviceIdentification,
                                      DeviceSubscribeEventType eventType,
                                      DeviceSubscribeDialog current,
                                      DeviceSubscribeDialog reserved,
                                      RenewalFailureCertainty certainty,
                                      RuntimeException originalFailure) {
        int failures = certainty == RenewalFailureCertainty.DEFINITE && current.isRenewalUncertain()
                ? 1
                : incrementFailureCount(current.getFailureCount());
        try {
            if (certainty == RenewalFailureCertainty.DEFINITE && failures >= 3) {
                deviceSubscribeManager.remove(tenantId, deviceIdentification, eventType);
            } else {
                deviceSubscribeManager.put(tenantId, reserved.toBuilder()
                        .failureCount(failures)
                        .renewalUncertain(certainty == RenewalFailureCertainty.UNCERTAIN)
                        .build());
            }
        } catch (RuntimeException cacheFailure) {
            originalFailure.addSuppressed(cacheFailure);
        }
        log.warn("设备订阅续订失败: deviceIdentification={}, eventType={}, certainty={}, failureCount={}, error={}",
                deviceIdentification, eventType.getLogicalValue(), certainty, failures,
                SensitiveLogSanitizer.sanitize(originalFailure.getMessage()));
    }

    private int incrementFailureCount(int currentFailures) {
        return currentFailures == Integer.MAX_VALUE ? Integer.MAX_VALUE : currentFailures + 1;
    }

    private VideoDeviceResultVO requireDevice(String deviceIdentification, boolean requireOnline) {
        VideoDeviceResultVO device = videoDeviceService.getByDeviceIdentification(deviceIdentification);
        if (device == null) {
            throw BizException.wrap("视频设备不存在: " + deviceIdentification);
        }
        if (StrUtil.isNotBlank(device.getAccessProtocol())
                && !AccessProtocolEnum.GB28181.getValue().equalsIgnoreCase(device.getAccessProtocol())) {
            throw BizException.wrap("设备不是 GB28181 接入协议: " + deviceIdentification);
        }
        if (StrUtil.isBlank(device.getHost())) {
            throw BizException.wrap("设备缺少 SIP 访问地址: " + deviceIdentification);
        }
        if (requireOnline && !Boolean.TRUE.equals(device.getOnlineStatus())) {
            throw BizException.wrap("设备离线，不能执行 SIP 订阅: " + deviceIdentification);
        }
        return device;
    }

    private long requireTenantId() {
        Long tenantId = ContextUtil.getTenantId();
        if (tenantId == null || tenantId <= 0L) {
            throw BizException.wrap("设备订阅缺少有效租户上下文");
        }
        return tenantId;
    }

    private void requireIdentity(String deviceIdentification,
                                 DeviceSubscribeEventType eventType) {
        if (StrUtil.isBlank(deviceIdentification)) {
            throw BizException.wrap("设备编号不能为空");
        }
        Objects.requireNonNull(eventType, "eventType");
    }

    private record ResponseFields(String callId, String fromTag, String toTag, long cseq) {
    }

    private enum RenewalFailureCertainty {
        DEFINITE,
        UNCERTAIN
    }
}
