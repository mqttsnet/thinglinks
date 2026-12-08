package com.mqttsnet.thinglinks.video.gb28181;

import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.video.dto.gb28181.cascade.CascadeRecordQuery;
import com.mqttsnet.thinglinks.video.entity.platform.VideoPlatform;
import com.mqttsnet.thinglinks.video.gb28181.platform.PlatformRegisterService;
import com.mqttsnet.thinglinks.video.gb28181.service.cascade.CascadeRecordInfoAuthorizationService;
import com.mqttsnet.thinglinks.video.gb28181.service.cascade.SuperiorChannelAuthorizationService;
import com.mqttsnet.thinglinks.video.service.platform.VideoPlatformService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CascadeRecordInfoAuthorizationServiceTest {

    @AfterEach
    void clear() {
        ContextUtil.remove();
    }

    @Test
    void blankCurrentVersionUsesLegacy2016DefaultButRealDriftIsDenied() {
        ContextUtil.setTenantId(41L);
        ContextUtil.setCurrentCompanyId(410L);
        VideoPlatformService platforms = mock(VideoPlatformService.class);
        PlatformRegisterService registrations = mock(PlatformRegisterService.class);
        SuperiorChannelAuthorizationService channels = mock(SuperiorChannelAuthorizationService.class);
        CascadeRecordInfoAuthorizationService service =
                new CascadeRecordInfoAuthorizationService(platforms, registrations, channels);
        VideoPlatform platform = platform();
        when(platforms.getByServerGbId("upper")).thenReturn(platform);
        when(registrations.isRegisteredPeer(7L, "198.51.100.27")).thenReturn(true);
        when(channels.requireUnique(platform, "exposed")).thenReturn(
                new SuperiorChannelAuthorizationService.AuthorizedChannel(
                        "exposed", "device", "channel", 71L, 81L));
        CascadeRecordQuery mapping = mapping();

        platform.setGbVersion(null);
        assertDoesNotThrow(() -> service.requireCurrent(mapping));
        platform.setGbVersion(" ");
        assertDoesNotThrow(() -> service.requireCurrent(mapping));
        platform.setGbVersion("2022");
        assertThrows(CascadeRecordInfoAuthorizationService.AuthorizationException.class,
                () -> service.requireCurrent(mapping));
        platform.setGbVersion("2016");
        when(channels.requireUnique(platform, "exposed")).thenReturn(
                new SuperiorChannelAuthorizationService.AuthorizedChannel(
                        "exposed", "device", "channel", 72L, 81L));
        assertThrows(CascadeRecordInfoAuthorizationService.AuthorizationException.class,
                () -> service.requireCurrent(mapping));
    }

    private VideoPlatform platform() {
        VideoPlatform platform = VideoPlatform.builder().enable(true).serverGbId("upper")
                .serverIp("198.51.100.27").serverPort(5090).deviceGbId("local")
                .transport(null).createdOrgId(410L).deleted(0).build();
        platform.setId(7L);
        return platform;
    }

    private CascadeRecordQuery mapping() {
        return CascadeRecordQuery.builder().queryId("query").tenantId(41L).createdOrgId(410L)
                .downstreamSn("1").upstreamPlatformId(7L).upstreamPlatformGbId("upper")
                .initialRegisteredPeerIp("198.51.100.27").upstreamSn("2")
                .exposedChannelId("exposed").downstreamDeviceId("device")
                .downstreamChannelId("channel").relationId(71L).relationDeviceChannelId(81L)
                .localSipId("local").localSipHost("198.51.100.8").localSipPort(5070)
                .localSipDomain("3402000000").localSipTransport("UDP")
                .upstreamGbVersion("2016").upstreamServerIp("198.51.100.27")
                .upstreamServerPort(5090).upstreamTransport("UDP")
                .createdAtEpochMillis(1L).expiresAtEpochMillis(2L).build();
    }
}
