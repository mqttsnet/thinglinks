package com.mqttsnet.thinglinks.video.facade;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.common.utils.SensitiveLogSanitizer;
import com.mqttsnet.thinglinks.video.dto.gb28181.subscribe.DeviceSubscribeEventType;
import com.mqttsnet.thinglinks.video.service.device.DeviceSubscriptionLifecycleService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.util.Objects;

/**
 * 单体部署的设备订阅续订门面。协议模块未装配时保持可启动，误调用明确失败。
 */
@Service("videoSubscriptionOpenInnerLocalFacade")
@Slf4j
public class LocalVideoSubscriptionOpenInnerFacadeImpl
        implements VideoSubscriptionOpenInnerFacade {

    private static final String RENEWAL_FAILED_MESSAGE = "设备订阅续订失败";

    private final ObjectProvider<DeviceSubscriptionLifecycleService> lifecycleProvider;

    public LocalVideoSubscriptionOpenInnerFacadeImpl(
            ObjectProvider<DeviceSubscriptionLifecycleService> lifecycleProvider) {
        this.lifecycleProvider = Objects.requireNonNull(lifecycleProvider, "lifecycleProvider");
    }

    @Override
    public R<Boolean> renewDeviceSubscription(String deviceIdentification, String eventType) {
        try {
            DeviceSubscribeEventType logicalEvent =
                    DeviceSubscribeEventType.fromLogicalValue(eventType);
            DeviceSubscriptionLifecycleService lifecycle = lifecycleProvider.getIfAvailable();
            if (lifecycle == null) {
                return R.fail(RENEWAL_FAILED_MESSAGE);
            }
            return R.success(lifecycle.renewIfDue(deviceIdentification, logicalEvent));
        } catch (Exception e) {
            log.warn("本地设备订阅续订失败: deviceIdentification={}, eventType={}, error={}",
                    SensitiveLogSanitizer.sanitize(deviceIdentification),
                    SensitiveLogSanitizer.sanitize(eventType),
                    SensitiveLogSanitizer.sanitize(e.getMessage()));
            return R.fail(RENEWAL_FAILED_MESSAGE);
        }
    }
}
