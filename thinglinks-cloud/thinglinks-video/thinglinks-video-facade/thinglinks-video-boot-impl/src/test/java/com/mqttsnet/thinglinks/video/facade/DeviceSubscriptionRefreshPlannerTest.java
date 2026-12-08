package com.mqttsnet.thinglinks.video.facade;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.common.utils.SensitiveLogSanitizer;
import com.mqttsnet.thinglinks.video.dto.device.config.Gb28181DeviceConfig;
import com.mqttsnet.thinglinks.video.dto.device.config.VideoDeviceProtocolConfig;
import com.mqttsnet.thinglinks.video.dto.gb28181.subscribe.DeviceSubscribeDialog;
import com.mqttsnet.thinglinks.video.dto.gb28181.subscribe.DeviceSubscribeEventType;
import com.mqttsnet.thinglinks.video.manager.sip.DeviceSubscribeManager;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceService;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;

import java.lang.reflect.Constructor;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(OutputCaptureExtension.class)
class DeviceSubscriptionRefreshPlannerTest {

    private static final long TENANT = 42L;
    private static final String DEVICE = "34020000001110000001";
    private static final Instant NOW = Instant.parse("2026-08-29T12:00:00Z");

    private VideoDeviceService deviceService;
    private DeviceSubscribeManager manager;
    private VideoSubscriptionOpenInnerFacade remoteFacade;
    private VideoSubscriptionOpenInnerFacade localFacade;
    private ObjectProvider<VideoSubscriptionOpenInnerFacade> remoteProvider;
    private ObjectProvider<VideoSubscriptionOpenInnerFacade> localProvider;
    private DeviceSubscriptionRefreshPlanner planner;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        deviceService = mock(VideoDeviceService.class);
        manager = mock(DeviceSubscribeManager.class);
        remoteFacade = mock(VideoSubscriptionOpenInnerFacade.class);
        localFacade = mock(VideoSubscriptionOpenInnerFacade.class);
        remoteProvider = mock(ObjectProvider.class);
        localProvider = mock(ObjectProvider.class);
        when(remoteProvider.getIfAvailable()).thenReturn(remoteFacade);
        when(remoteFacade.renewDeviceSubscription(anyString(), anyString()))
                .thenReturn(R.success(Boolean.TRUE));
        when(localProvider.getIfAvailable()).thenReturn(localFacade);
        when(localFacade.renewDeviceSubscription(anyString(), anyString()))
                .thenReturn(R.success(Boolean.TRUE));
        planner = new DeviceSubscriptionRefreshPlanner(
                deviceService, manager, remoteProvider, localProvider,
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void missingDialogsTriggerOnlyThreeEnabledLogicalEvents() {
        when(deviceService.listOnlineDevices()).thenReturn(List.of(device(
                DEVICE, "GB28181", config(true, true, true))));

        planner.refresh(TENANT);

        verify(remoteFacade).renewDeviceSubscription(DEVICE, "Catalog");
        verify(remoteFacade).renewDeviceSubscription(DEVICE, "Alarm");
        verify(remoteFacade).renewDeviceSubscription(DEVICE, "MobilePosition");
        verify(remoteFacade, never()).renewDeviceSubscription(DEVICE, "RecordStatus");
        verify(localFacade, never()).renewDeviceSubscription(anyString(), anyString());
    }

    @Test
    void springConstructorQualifiesTheRemoteFacadeProviderExplicitly() {
        Constructor<?> springConstructor = java.util.Arrays.stream(
                        DeviceSubscriptionRefreshPlanner.class.getConstructors())
                .filter(candidate -> candidate.isAnnotationPresent(Autowired.class))
                .findFirst()
                .orElseThrow();
        Qualifier remoteQualifier = springConstructor.getParameters()[2]
                .getAnnotation(Qualifier.class);
        Qualifier localQualifier = springConstructor.getParameters()[3]
                .getAnnotation(Qualifier.class);

        assertNotNull(remoteQualifier);
        assertNotNull(localQualifier);
        assertEquals("videoSubscriptionOpenInnerRemoteFacade", remoteQualifier.value());
        assertEquals("videoSubscriptionOpenInnerLocalFacade", localQualifier.value());
    }

    @Test
    void nullAccessProtocolRemainsCompatibleWithLegacyGbDevices() {
        when(deviceService.listOnlineDevices()).thenReturn(List.of(device(
                DEVICE, null, config(true, false, false))));

        planner.refresh(TENANT);

        verify(remoteFacade).renewDeviceSubscription(DEVICE, "Catalog");
    }

    @Test
    void nonGbAndDisabledOrDefaultedConfigurationsAreSkipped() {
        VideoDeviceResultVO nonGb = device("rtsp-device", "RTSP", config(true, true, true));
        VideoDeviceResultVO disabled = device("disabled-device", "GB28181", config(false, false, false));
        VideoDeviceResultVO missingOuterConfig = device("default-device", "GB28181", null);
        when(deviceService.listOnlineDevices()).thenReturn(
                List.of(nonGb, disabled, missingOuterConfig));

        planner.refresh(TENANT);

        verify(manager, never()).get(anyLong(), anyString(), any());
        verify(remoteFacade, never()).renewDeviceSubscription(anyString(), anyString());
    }

    @Test
    void exactHalfLifeIsDueButOneSecondAfterBoundaryIsNot() {
        VideoDeviceResultVO exact = device("exact-device", "GB28181", config(true, false, false));
        VideoDeviceResultVO after = device("after-device", "GB28181", config(true, false, false));
        when(deviceService.listOnlineDevices()).thenReturn(List.of(exact, after));
        when(manager.get(TENANT, "exact-device", DeviceSubscribeEventType.CATALOG))
                .thenReturn(Optional.of(dialog("exact-device", 3600, NOW.plusSeconds(1800).toString())));
        when(manager.get(TENANT, "after-device", DeviceSubscribeEventType.CATALOG))
                .thenReturn(Optional.of(dialog("after-device", 3600, NOW.plusSeconds(1801).toString())));

        planner.refresh(TENANT);

        verify(remoteFacade).renewDeviceSubscription("exact-device", "Catalog");
        verify(remoteFacade, never()).renewDeviceSubscription("after-device", "Catalog");
    }

    @Test
    void managerRejectedCorruptDialogsFailClosedWithoutRemoteRecovery() {
        VideoDeviceResultVO malformed = device("malformed-device", "GB28181", config(true, false, false));
        VideoDeviceResultVO invalidDuration = device("invalid-duration", "GB28181", config(true, false, false));
        when(deviceService.listOnlineDevices()).thenReturn(List.of(malformed, invalidDuration));
        when(manager.get(TENANT, "malformed-device", DeviceSubscribeEventType.CATALOG))
                .thenThrow(new IllegalStateException("invalid cached expiresAt"));
        when(manager.get(TENANT, "invalid-duration", DeviceSubscribeEventType.CATALOG))
                .thenThrow(new IllegalStateException("invalid cached expires"));

        planner.refresh(TENANT);

        verify(remoteFacade, never()).renewDeviceSubscription("malformed-device", "Catalog");
        verify(remoteFacade, never()).renewDeviceSubscription("invalid-duration", "Catalog");
    }

    @Test
    void redisFailureFailsClosedForThatEventWithoutRemoteCall() {
        when(deviceService.listOnlineDevices()).thenReturn(List.of(device(
                DEVICE, "GB28181", config(true, true, false))));
        when(manager.get(TENANT, DEVICE, DeviceSubscribeEventType.CATALOG))
                .thenThrow(new IllegalStateException("redis unavailable"));

        DeviceSubscriptionRefreshPlanner.RefreshResult result = planner.refresh(TENANT);

        verify(remoteFacade, never()).renewDeviceSubscription(DEVICE, "Catalog");
        verify(remoteFacade).renewDeviceSubscription(DEVICE, "Alarm");
        assertEquals(2, result.processed());
        assertEquals(1, result.succeeded());
        assertEquals(1, result.failed());
    }

    @Test
    void configurationFailureLogUsesSharedCredentialSanitizer(CapturedOutput output) {
        VideoDeviceProtocolConfig brokenConfig = mock(VideoDeviceProtocolConfig.class);
        when(brokenConfig.gb28181OrDefault()).thenThrow(new IllegalStateException(
                "{\"password\":\"configuration-secret\"}"));
        when(deviceService.listOnlineDevices()).thenReturn(List.of(device(
                DEVICE, "GB28181", brokenConfig)));

        planner.refresh(TENANT);

        assertTrue(output.getAll().contains("***"));
        assertFalse(output.getAll().contains("configuration-secret"));
        verify(remoteFacade, never()).renewDeviceSubscription(anyString(), anyString());
    }

    @Test
    void cacheFailureLogUsesSharedCredentialSanitizer(CapturedOutput output) {
        when(deviceService.listOnlineDevices()).thenReturn(List.of(device(
                DEVICE, "GB28181", config(true, false, false))));
        when(manager.get(TENANT, DEVICE, DeviceSubscribeEventType.CATALOG))
                .thenThrow(new IllegalStateException(
                        "Authorization: Bearer cache-secret-token"));

        planner.refresh(TENANT);

        assertTrue(output.getAll().contains("Authorization: ***"));
        assertFalse(output.getAll().contains("cache-secret-token"));
        verify(remoteFacade, never()).renewDeviceSubscription(DEVICE, "Catalog");
    }

    @Test
    void remoteNullTimeoutAndExceptionDoNotBlockRemainingEventsOrDevices() {
        VideoDeviceResultVO first = device("first-device", "GB28181", config(true, true, true));
        VideoDeviceResultVO second = device("second-device", "GB28181", config(true, false, false));
        when(deviceService.listOnlineDevices()).thenReturn(List.of(first, second));
        when(remoteFacade.renewDeviceSubscription("first-device", "Catalog")).thenReturn(null);
        when(remoteFacade.renewDeviceSubscription("first-device", "Alarm")).thenReturn(R.timeout());
        when(remoteFacade.renewDeviceSubscription("first-device", "MobilePosition"))
                .thenThrow(new IllegalStateException("synthetic HTTP failure"));

        DeviceSubscriptionRefreshPlanner.RefreshResult result = planner.refresh(TENANT);

        verify(remoteFacade).renewDeviceSubscription("first-device", "Catalog");
        verify(remoteFacade).renewDeviceSubscription("first-device", "Alarm");
        verify(remoteFacade).renewDeviceSubscription("first-device", "MobilePosition");
        verify(remoteFacade).renewDeviceSubscription("second-device", "Catalog");
        assertEquals(4, result.processed());
        assertEquals(1, result.succeeded());
        assertEquals(3, result.failed());
    }

    @Test
    void remoteExceptionLogUsesSharedCredentialSanitizer(CapturedOutput output) {
        when(deviceService.listOnlineDevices()).thenReturn(List.of(device(
                DEVICE, "GB28181", config(true, false, false))));
        when(remoteFacade.renewDeviceSubscription(DEVICE, "Catalog"))
                .thenThrow(new IllegalStateException("token=remote-secret-token"));

        planner.refresh(TENANT);

        assertTrue(output.getAll().contains("token=***"));
        assertFalse(output.getAll().contains("remote-secret-token"));
    }

    @Test
    void missingRemoteFacadeFallsBackToLocalFacade() {
        when(remoteProvider.getIfAvailable()).thenReturn(null);
        when(deviceService.listOnlineDevices()).thenReturn(List.of(device(
                DEVICE, "GB28181", config(true, false, false))));

        planner.refresh(TENANT);

        verify(localFacade).renewDeviceSubscription(DEVICE, "Catalog");
        verify(remoteFacade, never()).renewDeviceSubscription(anyString(), anyString());
    }

    @Test
    void missingBothFacadesFailsClearlyButDoesNotAbortScan() {
        when(remoteProvider.getIfAvailable()).thenReturn(null);
        when(localProvider.getIfAvailable()).thenReturn(null);
        when(deviceService.listOnlineDevices()).thenReturn(List.of(device(
                DEVICE, "GB28181", config(true, true, false))));

        planner.refresh(TENANT);

        verify(manager, times(2)).get(eq(TENANT), eq(DEVICE), any());
        verify(remoteFacade, never()).renewDeviceSubscription(anyString(), anyString());
        verify(localFacade, never()).renewDeviceSubscription(anyString(), anyString());
    }

    @Test
    void remoteFailureLogMessageSanitizerMasksCredentialsAndControlsLength() {
        String safe = SensitiveLogSanitizer.sanitize(
                "token=super-secret\npassword:another-secret " + "x".repeat(300));

        assertFalse(safe.contains("super-secret"));
        assertFalse(safe.contains("another-secret"));
        assertFalse(safe.contains("\n"));
        assertTrue(safe.contains("***"));
        assertTrue(safe.length() <= 160);
    }

    private VideoDeviceResultVO device(String id, String accessProtocol,
                                       VideoDeviceProtocolConfig protocolConfig) {
        return new VideoDeviceResultVO()
                .setDeviceIdentification(id)
                .setAccessProtocol(accessProtocol)
                .setProtocolConfig(protocolConfig)
                .setOnlineStatus(true);
    }

    private VideoDeviceProtocolConfig config(boolean catalog, boolean alarm, boolean mobile) {
        return VideoDeviceProtocolConfig.builder()
                .gb28181(Gb28181DeviceConfig.builder()
                        .subscribeCycleForCatalog(catalog)
                        .subscribeCycleForAlarm(alarm)
                        .subscribeCycleForMobilePosition(mobile)
                        .build())
                .build();
    }

    private DeviceSubscribeDialog dialog(String deviceIdentification, int expires,
                                         String expiresAt) {
        return DeviceSubscribeDialog.builder()
                .deviceIdentification(deviceIdentification)
                .eventType("Catalog")
                .callId("call-id")
                .fromTag("from-tag")
                .cseq(1L)
                .expires(expires)
                .subscribedAt(NOW.minusSeconds(1800).toString())
                .expiresAt(expiresAt)
                .failureCount(0)
                .build();
    }
}
