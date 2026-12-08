package com.mqttsnet.thinglinks.video.protocol;

import com.mqttsnet.thinglinks.video.dto.device.config.VideoDeviceProtocolConfig;
import com.mqttsnet.thinglinks.video.entity.device.VideoChannel;
import com.mqttsnet.thinglinks.video.entity.device.VideoDevice;
import com.mqttsnet.thinglinks.video.onvif.OnvifDiscoveryService;
import com.mqttsnet.thinglinks.video.onvif.OnvifService;
import com.mqttsnet.thinglinks.video.onvif.OnvifSoapClient;
import com.mqttsnet.thinglinks.video.service.device.VideoChannelService;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceService;
import com.mqttsnet.thinglinks.video.vo.save.device.VideoDeviceSaveVO;
import org.junit.jupiter.api.BeforeEach;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import com.mqttsnet.thinglinks.video.vo.update.device.VideoDeviceUpdateVO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import com.mqttsnet.thinglinks.video.onvif.OnvifAlarmService;

/**
 * ONVIF 导入必须同时落设备和通道。
 * <p>实时监控的设备树按通道取数，只落设备的话设备在页面上看不见，云台面板也无从显示；
 * 而云台面板的显示与否又取决于通道的 ptzCapability，所以它得跟着设备自报的 PTZ 服务地址走。
 *
 * @author mqttsnet
 */
@ExtendWith(MockitoExtension.class)
class OnvifImportChannelTest {

    private static final String XADDR = "http://192.0.2.64/onvif/device_service";
    private static final String PTZ_XADDR = "http://192.0.2.64/onvif/ptz_service";
    private static final String PROFILE = "Profile_1";
    private static final String DEVICE_ID = "onvif-1001";

    private OnvifSoapClient soapClient;
    private VideoDeviceService videoDeviceService;
    private VideoChannelService videoChannelService;
    private OnvifService service;

    @BeforeEach
    void setUp() {
        soapClient = mock(OnvifSoapClient.class);
        videoDeviceService = mock(VideoDeviceService.class);
        videoChannelService = mock(VideoChannelService.class);
        service = new OnvifService(mock(OnvifDiscoveryService.class), soapClient,
                videoDeviceService, videoChannelService, mock(OnvifAlarmService.class));

        when(soapClient.getStreamUri(XADDR, "admin", "pass", PROFILE))
                .thenReturn(Optional.of("rtsp://192.0.2.64:554/Streaming/Channels/101"));
        when(soapClient.getDeviceInformation(XADDR, "admin", "pass"))
                .thenReturn(Map.of("manufacturer", "ACME", "model", "AC-200"));
        VideoDevice saved = new VideoDevice();
        saved.setDeviceIdentification(DEVICE_ID);
        // 重新导入的用例走更新分支，不碰 save，这里放宽严格度
        lenient().when(videoDeviceService.save(any(VideoDeviceSaveVO.class))).thenReturn(saved);
        when(videoDeviceService.buildActiveStreamDeviceIdentification(eq("ONVIF"), anyString(), any()))
                .thenReturn(DEVICE_ID);
    }

    @Test
    @DisplayName("设备已存在时重新导入走更新，不再 insert 撞唯一键")
    void reimportRefreshesInsteadOfInserting() {
        when(soapClient.getServiceAddresses(XADDR, "admin", "pass"))
                .thenReturn(Map.of("search", "http://192.0.2.64/onvif/search"));
        VideoDeviceResultVO existing = new VideoDeviceResultVO();
        existing.setId(42L);
        existing.setDeviceIdentification(DEVICE_ID);
        when(videoDeviceService.getByDeviceIdentification(DEVICE_ID)).thenReturn(existing);

        String deviceIdentification = service.importDevice(XADDR, "admin", "pass", PROFILE, "zlm-1", "前门枪机");

        assertThat(deviceIdentification).isEqualTo(DEVICE_ID);
        verify(videoDeviceService, never()).save(any(VideoDeviceSaveVO.class));
        ArgumentCaptor<VideoDeviceUpdateVO> captor = ArgumentCaptor.captor();
        verify(videoDeviceService).updateDeviceInfo(captor.capture());
        VideoDeviceUpdateVO updateVO = captor.getValue();
        assertThat(updateVO.getId()).isEqualTo(42L);
        assertThat(updateVO.getProtocolConfig().getOnvif().getSearchServiceUrl())
                .isEqualTo("http://192.0.2.64/onvif/search");
        // 通道照样要同步，否则刷新一次就把通道弄丢了
        verify(videoChannelService).syncChannels(eq(DEVICE_ID), anyList());
        // 在线状态不能塞进实体更新（那条路会丢弃它），必须走带因果时钟的 liveness 写入
        assertThat(updateVO.getOnlineStatus()).isNull();
        verify(videoDeviceService).updateDeviceLiveness(eq(DEVICE_ID), anyString(), eq(Boolean.TRUE), anyLong());
    }

    @Test
    @DisplayName("重新导入不能把用户起的名字冲掉")
    void reimportKeepsUserFacingNames() {
        when(soapClient.getServiceAddresses(XADDR, "admin", "pass")).thenReturn(Map.of());
        VideoDeviceResultVO existing = new VideoDeviceResultVO();
        existing.setId(42L);
        existing.setDeviceIdentification(DEVICE_ID);
        existing.setDeviceName("前门枪机");
        existing.setCustomName("前门枪机");
        when(videoDeviceService.getByDeviceIdentification(DEVICE_ID)).thenReturn(existing);

        // 导入弹窗传的是 profile 名（MainStream），刷新时不该拿它盖掉用户设的名字
        service.importDevice(XADDR, "admin", "pass", PROFILE, "zlm-1", "MainStream");

        ArgumentCaptor<VideoDeviceUpdateVO> captor = ArgumentCaptor.captor();
        verify(videoDeviceService).updateDeviceInfo(captor.capture());
        assertThat(captor.getValue().getDeviceName()).isEqualTo("前门枪机");
        assertThat(captor.getValue().getCustomName()).isEqualTo("前门枪机");

        // 通道名跟着设备名走，否则设备名保住了、通道名还是被冲掉
        ArgumentCaptor<List<VideoChannel>> channels = ArgumentCaptor.captor();
        verify(videoChannelService).syncChannels(eq(DEVICE_ID), channels.capture());
        assertThat(channels.getValue().get(0).getChannelName()).isEqualTo("前门枪机");
    }

    @Test
    @DisplayName("设备不存在时才新建")
    void importCreatesAChannelSoTheDeviceShowsUpInTheLiveTree() {
        when(soapClient.getServiceAddresses(XADDR, "admin", "pass"))
                .thenReturn(Map.of("ptz", PTZ_XADDR, "media", "http://192.0.2.64/onvif/media"));

        service.importDevice(XADDR, "admin", "pass", PROFILE, "zlm-1", "前门枪机");

        ArgumentCaptor<List<VideoChannel>> captor = ArgumentCaptor.captor();
        verify(videoChannelService).syncChannels(eq(DEVICE_ID), captor.capture());
        VideoChannel channel = captor.getValue().get(0);
        assertEquals(DEVICE_ID, channel.getDeviceIdentification());
        // 通道标识沿用设备标识，与拉流侧通道为空时的回落保持一致
        assertEquals(DEVICE_ID, channel.getChannelIdentification());
        assertEquals("前门枪机", channel.getChannelName());
        assertTrue(channel.getOnlineStatus());
        assertNotNull(channel.getChannelType());
    }

    @Test
    void ptzCapabilityFollowsWhetherTheCameraReportedAPtzService() {
        when(soapClient.getServiceAddresses(XADDR, "admin", "pass"))
                .thenReturn(Map.of("ptz", PTZ_XADDR));

        service.importDevice(XADDR, "admin", "pass", PROFILE, "zlm-1", "球机");

        ArgumentCaptor<List<VideoChannel>> captor = ArgumentCaptor.captor();
        verify(videoChannelService).syncChannels(anyString(), captor.capture());
        assertTrue(captor.getValue().get(0).getPtzCapability());
    }

    @Test
    void aFixedCameraWithoutPtzServiceIsNotAdvertisedAsPanTiltCapable() {
        when(soapClient.getServiceAddresses(XADDR, "admin", "pass"))
                .thenReturn(Map.of("media", "http://192.0.2.64/onvif/media"));

        service.importDevice(XADDR, "admin", "pass", PROFILE, "zlm-1", "固定枪机");

        ArgumentCaptor<List<VideoChannel>> captor = ArgumentCaptor.captor();
        verify(videoChannelService).syncChannels(anyString(), captor.capture());
        // 没有云台的设备如果标成 true，前端会显示一个按下去必然报错的面板
        assertFalse(captor.getValue().get(0).getPtzCapability());
    }

    @Test
    void ptzServiceAddressIsPersistedOnTheDeviceForLaterPtzCalls() {
        when(soapClient.getServiceAddresses(XADDR, "admin", "pass"))
                .thenReturn(Map.of("ptz", PTZ_XADDR));

        service.importDevice(XADDR, "admin", "pass", PROFILE, "zlm-1", "球机");

        ArgumentCaptor<VideoDeviceSaveVO> captor = ArgumentCaptor.captor();
        verify(videoDeviceService).save(captor.capture());
        VideoDeviceProtocolConfig config = captor.getValue().getProtocolConfig();
        assertNotNull(config.getOnvif());
        assertEquals(PTZ_XADDR, config.getOnvif().getPtzServiceUrl());
        assertEquals(PROFILE, config.getOnvif().getPtzProfileToken());
    }

    @Test
    void capabilityLookupFailureDoesNotBlockTheImport() {
        when(soapClient.getServiceAddresses(XADDR, "admin", "pass")).thenReturn(Map.of());

        String deviceIdentification = service.importDevice(XADDR, "admin", "pass", PROFILE, "zlm-1", "老设备");

        // 取不到能力集只意味着没有云台，设备本身仍然要能导入并出现在树上
        assertEquals(DEVICE_ID, deviceIdentification);
        verify(videoChannelService).syncChannels(eq(DEVICE_ID), any());
    }
}
