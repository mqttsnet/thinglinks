package com.mqttsnet.thinglinks.video.gb28181;

import com.mqttsnet.thinglinks.video.dto.device.config.Gb28181DeviceConfig;
import com.mqttsnet.thinglinks.video.dto.device.config.VideoDeviceProtocolConfig;
import com.mqttsnet.thinglinks.video.enumeration.gb28181.GbProtocolVersionEnum;
import com.mqttsnet.thinglinks.video.gb28181.protocol.Gb2016ProtocolAdapter;
import com.mqttsnet.thinglinks.video.gb28181.protocol.Gb2022ProtocolAdapter;
import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolAdapter;
import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolAdapterFactory;
import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolVersionResolver;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

class GbProtocolVersionResolverTest {

    private Gb2016ProtocolAdapter gb2016;
    private Gb2022ProtocolAdapter gb2022;
    private GbProtocolVersionResolver resolver;

    @BeforeEach
    void setUp() {
        gb2016 = new Gb2016ProtocolAdapter();
        gb2022 = new Gb2022ProtocolAdapter();
        GbProtocolAdapterFactory factory = new GbProtocolAdapterFactory(List.of(gb2016, gb2022));
        resolver = new GbProtocolVersionResolver(factory);
    }

    @Test
    void nullDeviceUsesDefaultVersion() {
        assertEquals(GbProtocolVersionEnum.DEFAULT, resolver.resolveVersion(null));
    }

    @Test
    void nullProtocolConfigUsesDefaultVersion() {
        assertEquals(GbProtocolVersionEnum.DEFAULT, resolver.resolveVersion(new VideoDeviceResultVO()));
    }

    @Test
    void nullGb28181ConfigUsesDefaultVersion() {
        VideoDeviceResultVO device = new VideoDeviceResultVO()
                .setProtocolConfig(new VideoDeviceProtocolConfig());

        assertEquals(GbProtocolVersionEnum.DEFAULT, resolver.resolveVersion(device));
    }

    @Test
    void nullVersionUsesDefaultVersion() {
        assertEquals(GbProtocolVersionEnum.DEFAULT, resolver.resolveVersion(deviceWithVersion(null)));
    }

    @Test
    void blankVersionUsesDefaultVersion() {
        assertEquals(GbProtocolVersionEnum.DEFAULT, resolver.resolveVersion(deviceWithVersion("  ")));
    }

    @Test
    void unknownVersionUsesDefaultVersion() {
        assertEquals(GbProtocolVersionEnum.DEFAULT, resolver.resolveVersion(deviceWithVersion("2099")));
    }

    @Test
    void explicit2016VersionIsPreserved() {
        assertEquals(GbProtocolVersionEnum.GB2016, resolver.resolveVersion(deviceWithVersion("2016")));
    }

    @Test
    void explicit2022VersionIsPreserved() {
        assertEquals(GbProtocolVersionEnum.GB2022, resolver.resolveVersion(deviceWithVersion("2022")));
    }

    @Test
    void resolveAdapterReturnsTheFactoryInstanceForTheDeviceVersion() {
        assertSame(gb2022, resolver.resolveAdapter(deviceWithVersion("2022")));
        assertSame(gb2016, resolver.resolveAdapter(null));
    }

    private VideoDeviceResultVO deviceWithVersion(String version) {
        Gb28181DeviceConfig gb28181 = Gb28181DeviceConfig.builder()
                .gbVersion(version)
                .build();
        VideoDeviceProtocolConfig protocolConfig = VideoDeviceProtocolConfig.builder()
                .gb28181(gb28181)
                .build();
        return new VideoDeviceResultVO().setProtocolConfig(protocolConfig);
    }
}
