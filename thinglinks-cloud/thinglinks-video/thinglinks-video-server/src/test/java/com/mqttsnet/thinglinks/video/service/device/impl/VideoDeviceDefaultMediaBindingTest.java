package com.mqttsnet.thinglinks.video.service.device.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.mqttsnet.thinglinks.video.service.group.VideoCatalogGroupSyncService;
import com.mqttsnet.thinglinks.video.manager.jt1078.Jt1078TenantIndexManager;
import com.mqttsnet.basic.cache.lock.DistributedLock;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.video.cache.VideoCacheDataHelper;
import com.mqttsnet.thinglinks.video.constants.VideoDeviceDefaults;
import com.mqttsnet.thinglinks.video.entity.device.VideoDevice;
import com.mqttsnet.thinglinks.video.manager.device.VideoDeviceManager;
import com.mqttsnet.thinglinks.video.service.device.VideoChannelService;
import com.mqttsnet.thinglinks.video.service.media.VideoMediaServerService;
import com.mqttsnet.thinglinks.video.service.support.VideoWriteTransactionExecutor;
import com.mqttsnet.thinglinks.video.vo.save.device.VideoDeviceSaveVO;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * 页面新增设备时绑定默认流媒体节点。
 *
 * <p>页面「新增」走的是基类的通用保存（{@code SaveController.save} → {@code SuperServiceImpl.save}
 * → {@code saveBefore}），<b>不经过 {@code saveDeviceInfo}</b>——后者只有 GB28181 注册链路在调。
 * 绑定若挂在 {@code saveDeviceInfo} 上，页面建出来的设备节点仍然是空的，且单测照样全绿。
 * 这组用例钉住的就是「挂在通用保存这条路上」。
 *
 * @author mqttsnet
 */
@ExtendWith(MockitoExtension.class)
class VideoDeviceDefaultMediaBindingTest {

    private VideoDeviceManager manager;
    private VideoMediaServerService mediaServerService;
    private VideoDeviceServiceImpl service;

    @BeforeEach
    void setUp() {
        TableInfoHelper.initTableInfo(
                new MapperBuilderAssistant(new MybatisConfiguration(), ""), VideoDevice.class);
        ContextUtil.setTenantId("42");
        manager = mock(VideoDeviceManager.class);
        mediaServerService = mock(VideoMediaServerService.class);
        service = new VideoDeviceServiceImpl(
                mediaServerService,
                mock(VideoCacheDataHelper.class),
                mock(ApplicationEventPublisher.class),
                mock(VideoChannelService.class),
                mock(DistributedLock.class),
                mock(VideoWriteTransactionExecutor.class),
                mock(Jt1078TenantIndexManager.class),
                mock(VideoCatalogGroupSyncService.class),
                mock(com.mqttsnet.thinglinks.video.event.publisher.VideoDeviceEventPublisher.class));
        ReflectionTestUtils.setField(service, "superManager", manager);
    }

    @AfterEach
    void clearTenantContext() {
        ContextUtil.remove();
    }

    @Test
    void pageCreateWithoutANodeBindsTheDefaultOne() {
        lenient().when(mediaServerService.resolveBindingMediaIdentification()).thenReturn("zlm-a@1");

        VideoDevice entity = saveBefore(saveVO(null));

        assertEquals("zlm-a@1", entity.getMediaIdentification(),
                "页面新增没填节点就该绑默认节点——这条路不经过 saveDeviceInfo");
    }

    @Test
    void blankNodeInTheFormIsTreatedAsUnspecified() {
        lenient().when(mediaServerService.resolveBindingMediaIdentification()).thenReturn("zlm-a@1");

        assertEquals("zlm-a@1", saveBefore(saveVO("   ")).getMediaIdentification());
        assertEquals("zlm-a@1",
                saveBefore(saveVO(VideoDeviceDefaults.MEDIA_IDENTIFICATION_AUTO))
                        .getMediaIdentification());
    }

    @Test
    void aNodeTypedInTheFormIsNeverOverwritten() {
        VideoDevice entity = saveBefore(saveVO("zlm-manual@1"));

        assertEquals("zlm-manual@1", entity.getMediaIdentification(),
                "表单里填了节点就是用户的意图");
        verify(mediaServerService, never()).resolveBindingMediaIdentification();
    }

    @Test
    void registrationPathBindsThroughTheSameRule() {
        lenient().when(mediaServerService.resolveBindingMediaIdentification()).thenReturn("zlm-b@1");

        service.saveDeviceInfo(saveVO(null));

        verify(manager).save(org.mockito.ArgumentMatchers.argThat(
                (VideoDevice d) -> "zlm-b@1".equals(d.getMediaIdentification())));
    }

    private VideoDevice saveBefore(VideoDeviceSaveVO saveVO) {
        return (VideoDevice) ReflectionTestUtils.invokeMethod(service, "saveBefore", saveVO);
    }

    private static VideoDeviceSaveVO saveVO(String mediaIdentification) {
        VideoDeviceSaveVO vo = new VideoDeviceSaveVO();
        vo.setDeviceIdentification("34020000001320000001");
        vo.setAccessProtocol("GB28181");
        vo.setDeviceName("测试设备");
        vo.setMediaIdentification(mediaIdentification);
        return vo;
    }
}
