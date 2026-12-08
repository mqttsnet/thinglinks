package com.mqttsnet.thinglinks.video.service.device.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.mqttsnet.thinglinks.video.service.group.VideoCatalogGroupSyncService;
import com.mqttsnet.basic.cache.lock.DistributedLock;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.video.cache.VideoCacheDataHelper;
import com.mqttsnet.thinglinks.video.entity.device.VideoChannel;
import com.mqttsnet.thinglinks.video.entity.device.VideoDevice;
import com.mqttsnet.thinglinks.video.enumeration.device.AccessProtocolEnum;
import com.mqttsnet.thinglinks.video.manager.device.VideoDeviceManager;
import com.mqttsnet.thinglinks.video.manager.jt1078.Jt1078TenantIndexManager;
import com.mqttsnet.thinglinks.video.service.device.VideoChannelService;
import com.mqttsnet.thinglinks.video.service.media.VideoMediaServerService;
import com.mqttsnet.thinglinks.video.service.support.VideoWriteTransactionExecutor;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoChannelResultVO;
import com.mqttsnet.thinglinks.video.vo.save.device.VideoDeviceSaveVO;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Description:
 * JT/T 1078 建档时物化逻辑通道行。
 *
 * <p>1078 的通道号是标准约定的逻辑位，终端不上报通道清单，平台也没有国标那样的 Catalog 同步——
 * 不按通道数生成通道行，回放和云台这些校验「通道属于设备且在线」的入口一律报
 * 「通道不存在，请先完成 Catalog 同步」，而 1078 根本没有 Catalog 同步，用户照提示做也修不好。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-09
 */
@ExtendWith(MockitoExtension.class)
class Jt1078ChannelMaterializationTest {

    private static final String SIM = "13800138000";

    private VideoChannelService channelService;
    private VideoDeviceServiceImpl service;

    @BeforeEach
    void setUp() {
        TableInfoHelper.initTableInfo(
                new MapperBuilderAssistant(new MybatisConfiguration(), ""), VideoDevice.class);
        ContextUtil.setTenantId("42");
        channelService = mock(VideoChannelService.class);
        service = new VideoDeviceServiceImpl(
                mock(VideoMediaServerService.class),
                mock(VideoCacheDataHelper.class),
                mock(ApplicationEventPublisher.class),
                channelService,
                mock(DistributedLock.class),
                mock(VideoWriteTransactionExecutor.class),
                mock(Jt1078TenantIndexManager.class),
                mock(VideoCatalogGroupSyncService.class),
                mock(com.mqttsnet.thinglinks.video.event.publisher.VideoDeviceEventPublisher.class));
        ReflectionTestUtils.setField(service, "superManager", mock(VideoDeviceManager.class));
    }

    @AfterEach
    void clearContext() {
        ContextUtil.remove();
    }

    @Test
    void everyLogicalChannelGetsARowKeyedBySimAndChannelNo() {
        lenient().when(channelService.listByDeviceIdentification(SIM)).thenReturn(List.of());

        service.saveAfter(saveVO(), device(4));

        List<VideoChannel> saved = captureSaved(4);
        // 通道标识在租户内要全局唯一：两台车都用裸「1」会互相顶掉，所以带上手机号前缀
        assertEquals(List.of(SIM + "_1", SIM + "_2", SIM + "_3", SIM + "_4"),
                saved.stream().map(VideoChannel::getChannelIdentification).toList());
        assertEquals(List.of(1, 2, 3, 4), saved.stream().map(VideoChannel::getChannelNo).toList());
        assertTrue(saved.stream().allMatch(c -> SIM.equals(c.getDeviceIdentification())));
    }

    @Test
    void existingChannelsAreNotDuplicatedOnResave() {
        when(channelService.listByDeviceIdentification(SIM))
                .thenReturn(List.of(channelVO(SIM + "_1"), channelVO(SIM + "_2")));

        service.saveAfter(saveVO(), device(3));

        // 只补缺的那一路：重复建会撞唯一性，或者攒出一堆同号通道
        List<VideoChannel> saved = captureSaved(1);
        assertEquals(SIM + "_3", saved.get(0).getChannelIdentification());
    }

    @Test
    void shrinkingChannelCountDoesNotDeleteExistingRows() {
        when(channelService.listByDeviceIdentification(SIM))
                .thenReturn(List.of(channelVO(SIM + "_1"), channelVO(SIM + "_2"), channelVO(SIM + "_3")));

        service.saveAfter(saveVO(), device(1));

        // 多出来的通道上可能已经挂了录像计划或告警配置，静默删掉比留着更糟
        verify(channelService, never()).save(any(VideoChannel.class));
        verify(channelService, never()).removeByChannelIdentification(any(), any());
    }

    @Test
    void otherProtocolsAreLeftToTheirOwnChannelSource() {
        VideoDevice gb = device(4);
        gb.setAccessProtocol(AccessProtocolEnum.GB28181.getValue());

        service.saveAfter(saveVO(), gb);

        // 国标通道由 Catalog 同步建立，凭通道数臆测会造出设备侧根本不存在的通道
        verify(channelService, never()).save(any(VideoChannel.class));
    }

    @Test
    void channelCountBeyondTheWireLimitIsClamped() {
        lenient().when(channelService.listByDeviceIdentification(SIM)).thenReturn(List.of());

        service.saveAfter(saveVO(), device(300));

        // 报文里通道号只有一个字节，生成 256 号以上的通道等于生成永远用不了的行
        assertEquals(255, captureSaved(255).size());
    }

    @Test
    void jt1078DeviceWithoutChannelCountIsRejectedOnSave() {
        VideoDeviceSaveVO vo = saveVO();

        // 不填通道数就生成不出通道，这台终端建完档也没法点播
        assertThrows(BizException.class, () -> service.saveBefore(vo));
    }

    @Test
    void jt1078ChannelCountOutsideTheWireRangeIsRejectedOnSave() {
        VideoDeviceSaveVO vo = saveVO();

        vo.setChannelCount(0);
        assertThrows(BizException.class, () -> service.saveBefore(vo));
        vo.setChannelCount(256);
        assertThrows(BizException.class, () -> service.saveBefore(vo));
    }

    @Test
    void jt1078ChannelCountWithinRangeIsAcceptedOnSave() {
        VideoDeviceSaveVO vo = saveVO();
        vo.setChannelCount(4);

        assertDoesNotThrow(() -> service.saveBefore(vo));
    }

    @Test
    void otherProtocolsDoNotRequireChannelCountOnSave() {
        VideoDeviceSaveVO vo = saveVO();
        vo.setAccessProtocol(AccessProtocolEnum.GB28181.getValue());

        assertDoesNotThrow(() -> service.saveBefore(vo));
    }

    private List<VideoChannel> captureSaved(int expectedCount) {
        ArgumentCaptor<VideoChannel> captor = ArgumentCaptor.forClass(VideoChannel.class);
        verify(channelService, org.mockito.Mockito.times(expectedCount)).save(captor.capture());
        return captor.getAllValues();
    }

    private VideoDeviceSaveVO saveVO() {
        VideoDeviceSaveVO vo = new VideoDeviceSaveVO();
        vo.setDeviceIdentification(SIM);
        vo.setAccessProtocol(AccessProtocolEnum.JT1078.getValue());
        return vo;
    }

    private VideoDevice device(int channelCount) {
        VideoDevice device = new VideoDevice();
        device.setDeviceIdentification(SIM);
        device.setAccessProtocol(AccessProtocolEnum.JT1078.getValue());
        device.setChannelCount(channelCount);
        device.setDeviceName("粤B12345");
        return device;
    }

    private VideoChannelResultVO channelVO(String channelIdentification) {
        VideoChannelResultVO vo = new VideoChannelResultVO();
        vo.setChannelIdentification(channelIdentification);
        vo.setDeviceIdentification(SIM);
        return vo;
    }
}
