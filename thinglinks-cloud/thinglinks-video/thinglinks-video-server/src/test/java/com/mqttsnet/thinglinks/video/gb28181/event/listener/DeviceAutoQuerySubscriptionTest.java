package com.mqttsnet.thinglinks.video.gb28181.event.listener;

import com.mqttsnet.thinglinks.context.ContextAwareExecutor;
import com.mqttsnet.thinglinks.video.dto.device.config.Gb28181DeviceConfig;
import com.mqttsnet.thinglinks.video.dto.device.config.VideoDeviceProtocolConfig;
import com.mqttsnet.thinglinks.video.dto.gb28181.subscribe.DeviceSubscribeEventType;
import com.mqttsnet.thinglinks.video.gb28181.cmd.QueryCommander;
import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolVersionResolver;
import com.mqttsnet.thinglinks.video.service.device.DeviceSubscriptionLifecycleService;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.concurrent.ThreadPoolExecutor;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class DeviceAutoQuerySubscriptionTest {

    private static final String DEVICE_ID = "34020000001110000001";

    private QueryCommander queryCommander;
    private GbProtocolVersionResolver resolver;
    private DeviceSubscriptionLifecycleService lifecycleService;
    private DeviceAutoQueryService service;

    @BeforeEach
    void setUp() {
        queryCommander = mock(QueryCommander.class);
        resolver = mock(GbProtocolVersionResolver.class);
        lifecycleService = mock(DeviceSubscriptionLifecycleService.class);
        service = new DeviceAutoQueryService(queryCommander, resolver,
                mock(ContextAwareExecutor.class), mock(ThreadPoolExecutor.class), lifecycleService);
    }

    @Test
    void nullProtocolConfigUsesNormalizedDefaultsAndDoesNotAutoSubscribe() {
        VideoDeviceResultVO device = device("GB28181", null);

        service.subscribeConfiguredEvents(device);

        verify(lifecycleService, never()).subscribeIfAbsent(
                org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    void onlyThreeEnabledEventsAreSubscribedAndRecordStatusIsNeverAutomatic() {
        VideoDeviceResultVO device = device("GB28181", VideoDeviceProtocolConfig.builder()
                .gb28181(Gb28181DeviceConfig.builder()
                        .subscribeCycleForCatalog(true)
                        .subscribeCycleForAlarm(true)
                        .subscribeCycleForMobilePosition(true)
                        .build())
                .build());

        service.subscribeConfiguredEvents(device);

        verify(lifecycleService).subscribeIfAbsent(DEVICE_ID, DeviceSubscribeEventType.CATALOG);
        verify(lifecycleService).subscribeIfAbsent(DEVICE_ID, DeviceSubscribeEventType.ALARM);
        verify(lifecycleService).subscribeIfAbsent(DEVICE_ID, DeviceSubscribeEventType.MOBILE_POSITION);
        verify(lifecycleService, never()).subscribeIfAbsent(DEVICE_ID, DeviceSubscribeEventType.RECORD_STATUS);
    }

    @Test
    void oneSubscriptionFailureDoesNotBlockOtherEnabledEvents() {
        VideoDeviceResultVO device = device("GB28181", VideoDeviceProtocolConfig.builder()
                .gb28181(Gb28181DeviceConfig.builder()
                        .subscribeCycleForCatalog(true)
                        .subscribeCycleForAlarm(true)
                        .subscribeCycleForMobilePosition(true)
                        .build())
                .build());
        doThrow(new IllegalStateException("catalog subscribe failed"))
                .when(lifecycleService).subscribeIfAbsent(DEVICE_ID, DeviceSubscribeEventType.CATALOG);

        assertDoesNotThrow(() -> service.subscribeConfiguredEvents(device));

        verify(lifecycleService).subscribeIfAbsent(DEVICE_ID, DeviceSubscribeEventType.ALARM);
        verify(lifecycleService).subscribeIfAbsent(DEVICE_ID, DeviceSubscribeEventType.MOBILE_POSITION);
    }

    @Test
    void nonGb28181DeviceNeverEntersSipSubscriptionLifecycle() {
        VideoDeviceResultVO device = device("RTSP", VideoDeviceProtocolConfig.builder()
                .gb28181(Gb28181DeviceConfig.builder()
                        .subscribeCycleForCatalog(true)
                        .subscribeCycleForAlarm(true)
                        .subscribeCycleForMobilePosition(true)
                        .build())
                .build());

        service.subscribeConfiguredEvents(device);

        verify(lifecycleService, never()).subscribeIfAbsent(
                org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    void blankLegacyAccessProtocolStillUsesGbSubscriptionSwitches() {
        VideoDeviceResultVO device = device(null, VideoDeviceProtocolConfig.builder()
                .gb28181(Gb28181DeviceConfig.builder().subscribeCycleForCatalog(true).build())
                .build());

        service.subscribeConfiguredEvents(device);

        verify(lifecycleService).subscribeIfAbsent(DEVICE_ID, DeviceSubscribeEventType.CATALOG);
    }

    private VideoDeviceResultVO device(String accessProtocol, VideoDeviceProtocolConfig protocolConfig) {
        return new VideoDeviceResultVO()
                .setDeviceIdentification(DEVICE_ID)
                .setAccessProtocol(accessProtocol)
                .setHost("192.0.2.60")
                .setPort(5060)
                .setTransport("UDP")
                .setOnlineStatus(true)
                .setProtocolConfig(protocolConfig);
    }
}
