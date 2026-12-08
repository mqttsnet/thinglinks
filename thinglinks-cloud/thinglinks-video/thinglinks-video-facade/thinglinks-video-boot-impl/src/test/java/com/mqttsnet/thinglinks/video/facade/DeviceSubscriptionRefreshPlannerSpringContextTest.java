package com.mqttsnet.thinglinks.video.facade;

import com.mqttsnet.thinglinks.video.dto.device.config.Gb28181DeviceConfig;
import com.mqttsnet.thinglinks.video.dto.device.config.VideoDeviceProtocolConfig;
import com.mqttsnet.thinglinks.video.dto.gb28181.subscribe.DeviceSubscribeEventType;
import com.mqttsnet.thinglinks.video.manager.sip.DeviceSubscribeManager;
import com.mqttsnet.thinglinks.video.service.device.DeviceSubscriptionLifecycleService;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceService;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DeviceSubscriptionRefreshPlannerSpringContextTest {

    private static final long TENANT = 42L;
    private static final String DEVICE = "34020000001110000001";

    private VideoDeviceService videoDeviceService;
    private DeviceSubscribeManager manager;
    private DeviceSubscriptionLifecycleService lifecycleService;
    private VideoSubscriptionOpenInnerFacade remoteFacade;

    @BeforeEach
    void setUp() {
        videoDeviceService = mock(VideoDeviceService.class);
        manager = mock(DeviceSubscribeManager.class);
        lifecycleService = mock(DeviceSubscriptionLifecycleService.class);
        remoteFacade = mock(VideoSubscriptionOpenInnerFacade.class);
        when(videoDeviceService.listOnlineDevices()).thenReturn(List.of(onlineCatalogDevice()));
    }

    @Test
    void bootOnlyContextUsesTheNamedLocalFacade() {
        when(lifecycleService.renewIfDue(DEVICE, DeviceSubscribeEventType.CATALOG)).thenReturn(true);
        baseRunner().run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBeansOfType(VideoSubscriptionOpenInnerFacade.class))
                    .containsOnlyKeys("videoSubscriptionOpenInnerLocalFacade");

            context.getBean(DeviceSubscriptionRefreshPlanner.class).refresh(TENANT);

            verify(lifecycleService).renewIfDue(DEVICE, DeviceSubscribeEventType.CATALOG);
            verify(remoteFacade, never()).renewDeviceSubscription(DEVICE, "Catalog");
        });
    }

    @Test
    void combinedContextKeepsBothNamedFacadesAndPlannerPrefersRemote() {
        baseRunner()
                .withBean(DeviceSubscriptionRefreshPlanner.REMOTE_FACADE_BEAN,
                        VideoSubscriptionOpenInnerFacade.class, () -> remoteFacade)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBeansOfType(VideoSubscriptionOpenInnerFacade.class))
                            .containsOnlyKeys(
                                    "videoSubscriptionOpenInnerLocalFacade",
                                    "videoSubscriptionOpenInnerRemoteFacade");

                    context.getBean(DeviceSubscriptionRefreshPlanner.class).refresh(TENANT);

                    verify(remoteFacade).renewDeviceSubscription(DEVICE, "Catalog");
                    verify(lifecycleService, never()).renewIfDue(
                            DEVICE, DeviceSubscribeEventType.CATALOG);
                });
    }

    private ApplicationContextRunner baseRunner() {
        return new ApplicationContextRunner()
                .withBean(VideoDeviceService.class, () -> videoDeviceService)
                .withBean(DeviceSubscribeManager.class, () -> manager)
                .withBean(DeviceSubscriptionLifecycleService.class, () -> lifecycleService)
                .withBean(Clock.class, () -> Clock.fixed(
                        Instant.parse("2026-08-29T12:00:00Z"), ZoneOffset.UTC))
                .withBean("videoSubscriptionOpenInnerLocalFacade",
                        LocalVideoSubscriptionOpenInnerFacadeImpl.class)
                .withBean(DeviceSubscriptionRefreshPlanner.class);
    }

    private VideoDeviceResultVO onlineCatalogDevice() {
        return new VideoDeviceResultVO()
                .setDeviceIdentification(DEVICE)
                .setAccessProtocol("GB28181")
                .setOnlineStatus(true)
                .setProtocolConfig(VideoDeviceProtocolConfig.builder()
                        .gb28181(Gb28181DeviceConfig.builder()
                                .subscribeCycleForCatalog(true)
                                .build())
                        .build());
    }
}
