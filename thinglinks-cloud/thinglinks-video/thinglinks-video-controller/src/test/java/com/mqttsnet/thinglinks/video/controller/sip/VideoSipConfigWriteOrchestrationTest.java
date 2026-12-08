package com.mqttsnet.thinglinks.video.controller.sip;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.interfaces.echo.EchoService;
import com.mqttsnet.thinglinks.video.config.gb28181.SipConfig;
import com.mqttsnet.thinglinks.video.controller.sip.VideoSipConfigController;
import com.mqttsnet.thinglinks.video.entity.device.VideoSipConfig;
import com.mqttsnet.thinglinks.video.gb28181.SipLayer;
import com.mqttsnet.thinglinks.video.manager.sip.SipServerInfoManager;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceService;
import com.mqttsnet.thinglinks.video.service.device.VideoSipConfigService;
import com.mqttsnet.thinglinks.video.service.sip.VideoSipConfigWriteOrchestrator;
import com.mqttsnet.thinglinks.video.vo.save.device.VideoSipConfigSaveVO;
import com.mqttsnet.thinglinks.video.vo.update.device.VideoSipConfigUpdateVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("Public SIP configuration writes are owned by the centralized write orchestrator")
class VideoSipConfigWriteOrchestrationTest {

    private static final long CONFIG = 7001L;
    private static final String SIP_X = "34010200492000000001";
    private static final String SIP_Y = "34010200492000000002";

    private VideoSipConfigWriteOrchestrator orchestrator;
    private VideoSipConfigService tenantService;
    private VideoDeviceService deviceService;
    private VideoSipConfigController controller;

    @BeforeEach
    void setUp() throws Exception {
        orchestrator = mock(VideoSipConfigWriteOrchestrator.class);
        tenantService = mock(VideoSipConfigService.class);
        deviceService = mock(VideoDeviceService.class);
        controller = new VideoSipConfigController(
                mock(EchoService.class), mock(SipConfig.class), mock(SipLayer.class),
                deviceService, orchestrator, mock(SipServerInfoManager.class));
        injectSuperService(controller, tenantService);
    }

    @Test
    @DisplayName("public save returns orchestrator result and framework performs no second save")
    void publicSaveDoesNotFallThroughToFrameworkDefaultWrite() {
        VideoSipConfigSaveVO request = VideoSipConfigSaveVO.builder()
                .configName("central-claim-test")
                .sipId(SIP_Y)
                .sipDomain(SIP_Y.substring(0, 10))
                .build();
        VideoSipConfig created = config(CONFIG, SIP_Y);
        when(orchestrator.create(request)).thenReturn(created);
        when(deviceService.getByDeviceIdentification(SIP_Y)).thenReturn(null);

        R<VideoSipConfig> result = controller.save(request);

        assertSame(created, result.getData());
        assertFalse(Boolean.TRUE.equals(result.getDefExec()),
                "handler result must suppress SaveController's default write");
        verify(orchestrator).create(request);
        verify(tenantService, never()).save(any());
    }

    @Test
    @DisplayName("public update returns orchestrator result and framework performs no second update")
    void publicUpdateDoesNotFallThroughToFrameworkDefaultWrite() {
        VideoSipConfigUpdateVO request = VideoSipConfigUpdateVO.builder()
                .id(CONFIG)
                .sipId(SIP_Y)
                .build();
        VideoSipConfig updated = config(CONFIG, SIP_Y);
        when(orchestrator.update(request)).thenReturn(updated);
        when(deviceService.getByDeviceIdentification(SIP_Y)).thenReturn(null);

        R<VideoSipConfig> result = controller.update(request);

        assertSame(updated, result.getData());
        assertFalse(Boolean.TRUE.equals(result.getDefExec()),
                "handler result must suppress UpdateController's default write");
        verify(orchestrator).update(request);
        verify(tenantService, never()).updateById(any());
    }

    @Test
    @DisplayName("public delete invokes real saga once and framework performs no second delete")
    void publicDeleteDoesNotFallThroughToFrameworkDefaultWrite() {
        List<Long> ids = List.of(CONFIG);
        when(orchestrator.delete(ids)).thenReturn(true);

        R<Boolean> result = controller.delete(ids);

        assertSame(Boolean.TRUE, result.getData());
        assertFalse(Boolean.TRUE.equals(result.getDefExec()),
                "handler result must suppress DeleteController's default write");
        verify(orchestrator).delete(ids);
        verify(tenantService, never()).removeByIds(anyList());
    }

    private static VideoSipConfig config(long id, String sipId) {
        VideoSipConfig config = new VideoSipConfig();
        config.setId(id);
        config.setSipId(sipId);
        return config;
    }

    private static void injectSuperService(VideoSipConfigController controller,
                                           VideoSipConfigService service) throws Exception {
        Class<?> type = controller.getClass();
        while (type != null) {
            try {
                Field field = type.getDeclaredField("superService");
                field.setAccessible(true);
                field.set(controller, service);
                return;
            } catch (NoSuchFieldException ignored) {
                type = type.getSuperclass();
            }
        }
        throw new AssertionError("controller no longer exposes framework superService field");
    }
}
