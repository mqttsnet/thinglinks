package com.mqttsnet.thinglinks.video.gb28181.event.listener;

import com.mqttsnet.thinglinks.video.cache.TenantSipConfigHolder;
import com.mqttsnet.thinglinks.video.cache.VideoCacheDataHelper;
import com.mqttsnet.thinglinks.video.cache.VideoDeviceCacheVO;
import com.mqttsnet.thinglinks.video.dto.device.event.DeviceInfoOnlineEvent;
import com.mqttsnet.thinglinks.video.dto.gb28181.SipTransactionInfo;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceService;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CatalogCacheListenerTransactionTest {

    @AfterEach
    void clearTenantSipConfig() {
        TenantSipConfigHolder.remove();
    }

    @ParameterizedTest
    @MethodSource("cacheListenerTypes")
    void cacheListenerRunsAfterCommitAndStillSupportsNonTransactionalPublishers(Class<?> listenerType) {
        Method handler = Arrays.stream(listenerType.getDeclaredMethods())
                .filter(method -> method.getParameterCount() == 1)
                .filter(method -> method.getName().startsWith("handle"))
                .findFirst()
                .orElseThrow();

        TransactionalEventListener annotation = handler.getAnnotation(TransactionalEventListener.class);

        assertNotNull(annotation);
        assertEquals(TransactionPhase.AFTER_COMMIT, annotation.phase());
        assertTrue(annotation.fallbackExecution());
    }

    @Test
    void onlineListenerStillRefreshesCacheThenStartsAutoQueryWhenInvokedOutsideTransaction() {
        VideoCacheDataHelper cache = mock(VideoCacheDataHelper.class);
        VideoDeviceService deviceService = mock(VideoDeviceService.class);
        DeviceAutoQueryService autoQueryService = mock(DeviceAutoQueryService.class);
        DeviceInfoOnlineEventListener listener = new DeviceInfoOnlineEventListener();
        ReflectionTestUtils.setField(listener, "videoCacheDataHelper", cache);
        ReflectionTestUtils.setField(listener, "videoDeviceService", deviceService);
        ReflectionTestUtils.setField(listener, "deviceAutoQueryService", autoQueryService);

        VideoDeviceResultVO source = new VideoDeviceResultVO();
        source.setDeviceIdentification("34020000001110000001");
        VideoDeviceResultVO latest = new VideoDeviceResultVO();
        latest.setId(10L);
        latest.setDeviceIdentification(source.getDeviceIdentification());
        latest.setHost("192.0.2.60");
        latest.setPort(5060);
        latest.setTransport("UDP");
        SipTransactionInfo transactionInfo = new SipTransactionInfo();
        transactionInfo.setCallId("synthetic-call-id");
        when(deviceService.getByDeviceIdentification(source.getDeviceIdentification())).thenReturn(latest);

        listener.handleOnlineEvent(new DeviceInfoOnlineEvent(source, transactionInfo));

        ArgumentCaptor<VideoDeviceCacheVO> cached = ArgumentCaptor.forClass(VideoDeviceCacheVO.class);
        InOrder order = inOrder(cache, autoQueryService);
        order.verify(cache).setDeviceInfo(cached.capture());
        order.verify(autoQueryService).autoQueryDevice(eqSame(latest), isNull());
        assertEquals(10L, cached.getValue().getId());
        assertSame(transactionInfo, cached.getValue().getSipTransactionInfo());
    }

    private VideoDeviceResultVO eqSame(VideoDeviceResultVO expected) {
        return org.mockito.ArgumentMatchers.same(expected);
    }

    private static Stream<Class<?>> cacheListenerTypes() {
        return Stream.of(
                ChannelInfoOnlineEventListener.class,
                ChannelInfoOfflineEventListener.class,
                ChannelInfoUpdatedEventListener.class,
                DeviceInfoUpdatedEventListener.class,
                DeviceInfoOnlineEventListener.class,
                DeviceInfoOfflineEventListener.class);
    }
}
