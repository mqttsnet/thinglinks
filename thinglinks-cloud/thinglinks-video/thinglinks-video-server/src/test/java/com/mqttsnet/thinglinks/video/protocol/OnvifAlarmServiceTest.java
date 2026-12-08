package com.mqttsnet.thinglinks.video.protocol;

import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.video.entity.device.VideoDeviceAlarm;
import com.mqttsnet.thinglinks.video.enumeration.gb28181.AlarmMethodEnum;
import com.mqttsnet.thinglinks.video.onvif.OnvifAlarmService;
import com.mqttsnet.thinglinks.video.onvif.OnvifEndpointResolver;
import com.mqttsnet.thinglinks.video.onvif.OnvifEventSubscriptionManager;
import com.mqttsnet.thinglinks.video.onvif.OnvifSoapClient;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceAlarmService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceService;

/**
 * ONVIF 是拉取点模型：先建订阅拿到临时端点，再周期性 PullMessages。
 * <p>这里钉住三件要紧事：订阅地址必须留存（丢了就再也拉不到）；状态型事件只记「发生」不记「结束」
 * （都记会让告警列表翻倍）；没有事件服务的设备要当场说清楚，而不是建一个拉不到东西的空订阅。
 *
 * @author mqttsnet
 */
@ExtendWith(MockitoExtension.class)
class OnvifAlarmServiceTest {

    private static final String DEVICE = "ONVIF_192.0.2.10_8899";
    private static final String EVENT_URL = "http://192.0.2.10:8899/onvif/event_service";
    private static final String SUB_URL = "http://192.0.2.10:8899/onvif/subscription/1";

    private OnvifSoapClient soapClient;
    private VideoDeviceAlarmService alarmService;
    private OnvifEventSubscriptionManager subscriptionManager;
    private OnvifAlarmService service;

    @BeforeEach
    void setUp() {
        soapClient = mock(OnvifSoapClient.class);
        alarmService = mock(VideoDeviceAlarmService.class);
        subscriptionManager = new OnvifEventSubscriptionManager();
        OnvifEndpointResolver resolver = mock(OnvifEndpointResolver.class);
        lenient().when(resolver.resolve(DEVICE)).thenReturn(new OnvifEndpointResolver.OnvifEndpoint(
                "http://192.0.2.10:8899/onvif/device_service",
                "http://192.0.2.10:8899/onvif/media_service",
                "http://192.0.2.10:8899/onvif/ptz_service",
                EVENT_URL, null, null, "Profile_1", "admin", "secret"));
        service = new OnvifAlarmService(resolver, soapClient, subscriptionManager, alarmService,
                mock(VideoDeviceService.class));
    }

    private void givenSubscribed() {
        when(soapClient.createPullPointSubscription(EVENT_URL, "admin", "secret", 300)).thenReturn(SUB_URL);
        service.subscribe(DEVICE);
    }

    private void givenEvents(List<OnvifSoapClient.OnvifEvent> events) {
        when(soapClient.pullMessages(anyString(), anyString(), anyString(), anyInt(), anyInt()))
                .thenReturn(events);
    }

    @Test
    void subscriptionUrlIsRememberedSoLaterPullsHaveSomewhereToGo() {
        givenSubscribed();

        assertEquals(SUB_URL, subscriptionManager.get(DEVICE).orElseThrow().subscriptionUrl());
    }

    @Test
    void pullingWithoutASubscriptionDoesNothingRatherThanFailing() {
        assertEquals(0, service.pullOnce(DEVICE));

        verifyNoInteractions(soapClient);
    }

    @Test
    void anEventBecomesAnAlarmCarryingTheTopicAndItems() {
        givenSubscribed();
        givenEvents(List.of(new OnvifSoapClient.OnvifEvent(
                "tns1:RuleEngine/CellMotionDetector/Motion",
                "2026-09-07T06:30:00Z", Map.of("State", "true"))));

        assertEquals(1, service.pullOnce(DEVICE));

        ArgumentCaptor<VideoDeviceAlarm> captor = ArgumentCaptor.captor();
        verify(alarmService).saveAlarm(captor.capture());
        VideoDeviceAlarm alarm = captor.getValue();
        assertEquals(DEVICE, alarm.getDeviceIdentification());
        assertEquals(AlarmMethodEnum.DEVICE.getValue(), alarm.getAlarmMethod());
        assertTrue(alarm.getAlarmDescription().contains("CellMotionDetector"),
                "描述要保留原始主题: " + alarm.getAlarmDescription());
        assertTrue(alarm.getAlarmDescription().contains("State=true"),
                "描述要保留事件取值: " + alarm.getAlarmDescription());
        assertNotNull(alarm.getAlarmTime());
    }

    @Test
    void theEndOfAStatefulEventIsNotRecordedAsAnotherAlarm() {
        givenSubscribed();
        givenEvents(List.of(
                new OnvifSoapClient.OnvifEvent("tns1:VideoSource/MotionAlarm", "", Map.of("State", "true")),
                new OnvifSoapClient.OnvifEvent("tns1:VideoSource/MotionAlarm", "", Map.of("State", "false"))));

        // State=false 是「告警结束」，记进去会让告警列表翻倍
        assertEquals(1, service.pullOnce(DEVICE));
        verify(alarmService, times(1)).saveAlarm(any());
    }

    @Test
    void anEventWithoutAStateFlagIsAlwaysRecorded() {
        givenSubscribed();
        givenEvents(List.of(new OnvifSoapClient.OnvifEvent(
                "tns1:Device/HardwareFailure/StorageFailure", "", Map.of())));

        assertEquals(1, service.pullOnce(DEVICE));
    }

    @Test
    void anUnparsableDeviceTimeFallsBackToNowInsteadOfFailingTheWholePull() {
        givenSubscribed();
        givenEvents(List.of(new OnvifSoapClient.OnvifEvent(
                "tns1:VideoSource/MotionAlarm", "不是时间", Map.of("State", "true"))));

        assertEquals(1, service.pullOnce(DEVICE));

        ArgumentCaptor<VideoDeviceAlarm> captor = ArgumentCaptor.captor();
        verify(alarmService).saveAlarm(captor.capture());
        assertTrue(captor.getValue().getAlarmTime().isAfter(LocalDateTime.now().minusMinutes(1)));
    }

    @Test
    void aCameraWithoutAnEventServiceIsRefusedInsteadOfGettingAnEmptySubscription() {
        OnvifEndpointResolver resolver = mock(OnvifEndpointResolver.class);
        when(resolver.resolve(DEVICE)).thenReturn(new OnvifEndpointResolver.OnvifEndpoint(
                "http://192.0.2.10:8899/onvif/device_service", null, null, null, null, null, "Profile_1", "admin", "secret"));
        OnvifAlarmService noEvents = new OnvifAlarmService(resolver, soapClient, subscriptionManager, alarmService,
                mock(VideoDeviceService.class));

        BizException error = assertThrows(BizException.class, () -> noEvents.subscribe(DEVICE));

        assertTrue(error.getMessage().contains("事件服务地址"), error.getMessage());
        verifyNoInteractions(soapClient);
    }

    @Test
    void unsubscribeClearsTheLocalRegistrationEvenWhenTheDeviceRefuses() {
        givenSubscribed();
        org.mockito.Mockito.doThrow(new IllegalStateException("device gone"))
                .when(soapClient).unsubscribe(anyString(), anyString(), anyString());

        service.unsubscribe(DEVICE);

        // 设备侧订阅到期会自动消失，本地登记必须清掉，否则会一直拉一个死端点
        assertTrue(subscriptionManager.get(DEVICE).isEmpty());
    }

    @Test
    void unsubscribingSomethingNeverSubscribedIsSilent() {
        service.unsubscribe(DEVICE);

        verify(soapClient, never()).unsubscribe(anyString(), anyString(), anyString());
    }
}
