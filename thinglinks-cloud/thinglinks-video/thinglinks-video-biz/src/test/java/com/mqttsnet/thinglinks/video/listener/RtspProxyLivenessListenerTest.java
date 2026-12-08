package com.mqttsnet.thinglinks.video.listener;

import com.mqttsnet.thinglinks.context.ContextAwareExecutor;
import com.mqttsnet.thinglinks.video.dto.media.VideoMediaServerResultDTO;
import com.mqttsnet.thinglinks.video.manager.stream.StreamInfoManager;
import com.mqttsnet.thinglinks.video.media.server.event.media.MediaArrivalEvent;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceService;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.function.Supplier;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 代理流到达后的在线回写约束。
 *
 * <p>要钉住的是：只认 proxy 这个 app（国标推流也会发流到达事件）、反查不到归属就放过、
 * 半截归属值绝不当设备编号用、已经在线的不重复写。
 */
class RtspProxyLivenessListenerTest {

    private static final String MEDIA_ID = "zlm-a@1";
    private static final String STREAM = "rtsp_0f1e2d3c4b5a6978";
    private static final String DEVICE = "RTSP_VERIFY_001";

    private final StreamInfoManager streamInfoManager = mock(StreamInfoManager.class);
    private final VideoDeviceService deviceService = mock(VideoDeviceService.class);
    private final RtspProxyLivenessListener listener = new RtspProxyLivenessListener(
            streamInfoManager, deviceService, inlineExecutor(), mock(ThreadPoolExecutor.class));

    /** 国标推流走的是 rtp，不能被当成代理流处理。 */
    @Test
    void ignoresStreamsFromOtherApps() {
        listener.onMediaArrival(arrival("rtp", STREAM));

        verifyNoInteractions(streamInfoManager);
        verifyNoInteractions(deviceService);
    }

    /** 反查不到归属：可能是别的来源或授权已过期，放过而不是瞎猜。 */
    @Test
    void unresolvableOwnerIsIgnored() {
        when(streamInfoManager.resolveProxyStreamOwner(MEDIA_ID, "proxy", STREAM)).thenReturn(null);

        listener.onMediaArrival(arrival("proxy", STREAM));

        verify(deviceService, never()).updateDeviceLiveness(anyString(), any(), any(), anyLong());
    }

    /** 老版本登记的是 TRUE 字面量，不含冒号，绝不能被当成设备编号。 */
    @Test
    void legacyBooleanOwnerValueIsRefused() {
        when(streamInfoManager.resolveProxyStreamOwner(MEDIA_ID, "proxy", STREAM)).thenReturn("true");

        listener.onMediaArrival(arrival("proxy", STREAM));

        verify(deviceService, never()).updateDeviceLiveness(anyString(), any(), any(), anyLong());
    }

    /** 流真的到了，而设备当前是离线：这是它活着的硬证据，置回在线。 */
    @Test
    void arrivalFlipsOfflineDeviceToOnline() {
        when(streamInfoManager.resolveProxyStreamOwner(MEDIA_ID, "proxy", STREAM))
                .thenReturn(DEVICE + ":" + DEVICE);
        when(deviceService.getByDeviceIdentification(DEVICE)).thenReturn(device(Boolean.FALSE));
        when(deviceService.updateDeviceLiveness(anyString(), any(), any(), anyLong())).thenReturn(true);

        listener.onMediaArrival(arrival("proxy", STREAM));

        verify(deviceService).updateDeviceLiveness(eq(DEVICE), anyString(), eq(Boolean.TRUE), anyLong());
    }

    /** 已经在线就不写：每次起播都写一遍会连带刷缓存、联动通道，纯属白费。 */
    @Test
    void alreadyOnlineDeviceIsNotRewritten() {
        when(streamInfoManager.resolveProxyStreamOwner(MEDIA_ID, "proxy", STREAM))
                .thenReturn(DEVICE + ":" + DEVICE);
        when(deviceService.getByDeviceIdentification(DEVICE)).thenReturn(device(Boolean.TRUE));

        listener.onMediaArrival(arrival("proxy", STREAM));

        verify(deviceService, never()).updateDeviceLiveness(anyString(), any(), any(), anyLong());
    }

    private static VideoDeviceResultVO device(Boolean online) {
        VideoDeviceResultVO device = new VideoDeviceResultVO();
        device.setDeviceIdentification(DEVICE);
        device.setOnlineStatus(online);
        return device;
    }

    private static MediaArrivalEvent arrival(String app, String stream) {
        MediaArrivalEvent event = new MediaArrivalEvent(new Object());
        event.setApp(app);
        event.setStream(stream);
        VideoMediaServerResultDTO server = new VideoMediaServerResultDTO();
        server.setMediaIdentification(MEDIA_ID);
        event.setMediaServer(server);
        return event;
    }

    /** 把异步派发拉直到当前线程，让断言不必等线程池。 */
    @SuppressWarnings("unchecked")
    private static ContextAwareExecutor inlineExecutor() {
        ContextAwareExecutor executor = mock(ContextAwareExecutor.class);
        when(executor.executeWithContext(any(Supplier.class), any(ThreadPoolExecutor.class)))
                .thenAnswer(invocation -> {
                    Supplier<?> task = invocation.getArgument(0);
                    return CompletableFuture.completedFuture(task.get());
                });
        return executor;
    }
}
