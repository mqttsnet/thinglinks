package com.mqttsnet.thinglinks.video.facade;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextConstants;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.common.utils.SensitiveLogSanitizer;
import com.mqttsnet.thinglinks.video.dto.device.config.Gb28181DeviceConfig;
import com.mqttsnet.thinglinks.video.dto.device.config.VideoDeviceProtocolConfig;
import com.mqttsnet.thinglinks.video.dto.gb28181.subscribe.DeviceSubscribeDialog;
import com.mqttsnet.thinglinks.video.dto.gb28181.subscribe.DeviceSubscribeEventType;
import com.mqttsnet.thinglinks.video.manager.sip.DeviceSubscribeManager;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceService;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * 在线 GB28181 设备订阅续订计划器。
 *
 * <p>本地只做到期判断，真正的缓存锁与 SIP 状态机始终在 Video 服务内执行。</p>
 */
@Component
@Slf4j
public class DeviceSubscriptionRefreshPlanner {

    public static final String REMOTE_FACADE_BEAN =
            "videoSubscriptionOpenInnerRemoteFacade";
    public static final String LOCAL_FACADE_BEAN =
            "videoSubscriptionOpenInnerLocalFacade";

    private final VideoDeviceService videoDeviceService;
    private final DeviceSubscribeManager deviceSubscribeManager;
    private final ObjectProvider<VideoSubscriptionOpenInnerFacade> remoteFacadeProvider;
    private final ObjectProvider<VideoSubscriptionOpenInnerFacade> localFacadeProvider;
    private final Clock clock;

    @Autowired
    public DeviceSubscriptionRefreshPlanner(
            VideoDeviceService videoDeviceService,
            DeviceSubscribeManager deviceSubscribeManager,
            @Qualifier(REMOTE_FACADE_BEAN)
            ObjectProvider<VideoSubscriptionOpenInnerFacade> remoteFacadeProvider,
            @Qualifier(LOCAL_FACADE_BEAN)
            ObjectProvider<VideoSubscriptionOpenInnerFacade> localFacadeProvider,
            ObjectProvider<Clock> clockProvider) {
        this(videoDeviceService, deviceSubscribeManager, remoteFacadeProvider, localFacadeProvider,
                clockProvider.getIfAvailable(Clock::systemUTC));
    }

    DeviceSubscriptionRefreshPlanner(
            VideoDeviceService videoDeviceService,
            DeviceSubscribeManager deviceSubscribeManager,
            ObjectProvider<VideoSubscriptionOpenInnerFacade> remoteFacadeProvider,
            ObjectProvider<VideoSubscriptionOpenInnerFacade> localFacadeProvider,
            Clock clock) {
        this.videoDeviceService = Objects.requireNonNull(videoDeviceService, "videoDeviceService");
        this.deviceSubscribeManager = Objects.requireNonNull(
                deviceSubscribeManager, "deviceSubscribeManager");
        this.remoteFacadeProvider = Objects.requireNonNull(
                remoteFacadeProvider, "remoteFacadeProvider");
        this.localFacadeProvider = Objects.requireNonNull(
                localFacadeProvider, "localFacadeProvider");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * 扫描当前租户在线设备；每个设备/事件独立失败，避免一个坏点阻断整批。
     */
    public RefreshResult refresh(Long tenantId) {
        if (tenantId == null || tenantId <= 0) {
            throw new IllegalArgumentException("tenantId must be positive");
        }
        Map<String, String> originalContext = new HashMap<>(ContextUtil.getLocalMap());
        Map<String, String> originalMdc = MDC.getCopyOfContextMap();
        try {
            ContextUtil.remove();
            MDC.clear();
            ContextUtil.setTenantId(tenantId);
            MDC.put(ContextConstants.TENANT_ID_HEADER, String.valueOf(tenantId));
            RefreshAccumulator accumulator = new RefreshAccumulator();
            List<VideoDeviceResultVO> devices = Optional
                    .ofNullable(videoDeviceService.listOnlineDevices())
                    .orElse(Collections.emptyList());
            Instant now = clock.instant();
            for (VideoDeviceResultVO device : devices) {
                if (!isGb28181OrLegacy(device)) {
                    continue;
                }
                List<DeviceSubscribeEventType> events;
                try {
                    events = enabledEvents(device);
                } catch (RuntimeException invalidDeviceConfig) {
                    log.warn("读取设备订阅开关失败，跳过本设备: tenantId={}, device={}, error={}",
                            tenantId, device == null ? null : device.getDeviceIdentification(),
                            SensitiveLogSanitizer.sanitize(invalidDeviceConfig.getMessage()));
                    accumulator.failed++;
                    continue;
                }
                for (DeviceSubscribeEventType eventType : events) {
                    accumulator.add(refreshEvent(
                            tenantId, device.getDeviceIdentification(), eventType, now));
                }
            }
            return accumulator.finish();
        } finally {
            ContextUtil.remove();
            if (!originalContext.isEmpty()) {
                ContextUtil.setLocalMap(new HashMap<>(originalContext));
            }
            if (originalMdc == null) {
                MDC.clear();
            } else {
                MDC.setContextMap(new HashMap<>(originalMdc));
            }
        }
    }

    private RefreshOutcome refreshEvent(long tenantId, String deviceIdentification,
                                        DeviceSubscribeEventType eventType, Instant now) {
        if (deviceIdentification == null || deviceIdentification.isBlank()) {
            log.warn("跳过缺少设备编号的订阅续订: tenantId={}, eventType={}", tenantId, eventType);
            return RefreshOutcome.FAILED;
        }

        Optional<DeviceSubscribeDialog> existing;
        try {
            existing = Objects.requireNonNull(
                    deviceSubscribeManager.get(tenantId, deviceIdentification, eventType),
                    "deviceSubscribeManager.get result");
        } catch (RuntimeException cacheFailure) {
            // Redis 不可用或缓存数据损坏均失败关闭，不能误判为 Dialog 缺失。
            log.warn("读取设备订阅 Dialog 失败，跳过本事件: tenantId={}, device={}, event={}, error={}",
                    tenantId, deviceIdentification, eventType.getLogicalValue(),
                    SensitiveLogSanitizer.sanitize(cacheFailure.getMessage()));
            return RefreshOutcome.FAILED;
        }
        if (existing.isPresent() && !isDue(existing.get(), now)) {
            return RefreshOutcome.SKIPPED;
        }

        try {
            VideoSubscriptionOpenInnerFacade facade = selectFacade();
            if (facade == null) {
                log.error("设备订阅门面未装配: tenantId={}, device={}, event={}, remoteBean={}, localBean={}",
                        tenantId, deviceIdentification, eventType.getLogicalValue(),
                        REMOTE_FACADE_BEAN, LOCAL_FACADE_BEAN);
                return RefreshOutcome.FAILED;
            }
            R<Boolean> result = facade.renewDeviceSubscription(
                    deviceIdentification, eventType.getLogicalValue());
            if (result == null || !Boolean.TRUE.equals(result.getIsSuccess())) {
                log.warn("设备订阅续订失败: tenantId={}, device={}, event={}, code={}, message={}",
                        tenantId, deviceIdentification, eventType.getLogicalValue(),
                        result == null ? null : result.getCode(),
                        result == null ? "null response"
                                : SensitiveLogSanitizer.sanitize(result.getMsg()));
                return RefreshOutcome.FAILED;
            }
            return RefreshOutcome.SUCCEEDED;
        } catch (RuntimeException facadeFailure) {
            log.warn("设备订阅续订异常: tenantId={}, device={}, event={}, error={}",
                    tenantId, deviceIdentification, eventType.getLogicalValue(),
                    SensitiveLogSanitizer.sanitize(facadeFailure.getMessage()));
            return RefreshOutcome.FAILED;
        }
    }

    private VideoSubscriptionOpenInnerFacade selectFacade() {
        VideoSubscriptionOpenInnerFacade remote = remoteFacadeProvider.getIfAvailable();
        return remote != null ? remote : localFacadeProvider.getIfAvailable();
    }

    private boolean isDue(DeviceSubscribeDialog dialog, Instant now) {
        // Manager 的正式实现已校验这两个字段；防御性分支同样保持 fail-closed。
        if (dialog.getExpires() <= 0) {
            return false;
        }
        try {
            Instant expiresAt = Instant.parse(dialog.getExpiresAt());
            Instant halfLifeBoundary = now.plusSeconds(dialog.getExpires() / 2L);
            return !expiresAt.isAfter(halfLifeBoundary);
        } catch (RuntimeException invalidDialog) {
            return false;
        }
    }

    private boolean isGb28181OrLegacy(VideoDeviceResultVO device) {
        if (device == null) {
            return false;
        }
        String accessProtocol = device.getAccessProtocol();
        // access_protocol 上线前所有 video_device 都是 GB28181，空值按历史数据兼容。
        return accessProtocol == null || accessProtocol.isBlank()
                || "GB28181".equalsIgnoreCase(accessProtocol);
    }

    private List<DeviceSubscribeEventType> enabledEvents(VideoDeviceResultVO device) {
        VideoDeviceProtocolConfig protocolConfig = device.getProtocolConfig();
        Gb28181DeviceConfig gbConfig = protocolConfig == null
                ? new Gb28181DeviceConfig()
                : protocolConfig.gb28181OrDefault();
        List<DeviceSubscribeEventType> events = new ArrayList<>(3);
        if (Boolean.TRUE.equals(gbConfig.getSubscribeCycleForCatalog())) {
            events.add(DeviceSubscribeEventType.CATALOG);
        }
        if (Boolean.TRUE.equals(gbConfig.getSubscribeCycleForAlarm())) {
            events.add(DeviceSubscribeEventType.ALARM);
        }
        if (Boolean.TRUE.equals(gbConfig.getSubscribeCycleForMobilePosition())) {
            events.add(DeviceSubscribeEventType.MOBILE_POSITION);
        }
        return events;
    }

    /** 单租户一次续订扫描的可观测结果。 */
    public record RefreshResult(int processed, int succeeded, int skipped, int failed) {
    }

    private enum RefreshOutcome {
        SUCCEEDED,
        SKIPPED,
        FAILED
    }

    private static final class RefreshAccumulator {
        private int succeeded;
        private int skipped;
        private int failed;

        private void add(RefreshOutcome outcome) {
            switch (outcome) {
                case SUCCEEDED -> succeeded++;
                case SKIPPED -> skipped++;
                case FAILED -> failed++;
            }
        }

        private RefreshResult finish() {
            return new RefreshResult(succeeded + skipped + failed, succeeded, skipped, failed);
        }
    }
}
