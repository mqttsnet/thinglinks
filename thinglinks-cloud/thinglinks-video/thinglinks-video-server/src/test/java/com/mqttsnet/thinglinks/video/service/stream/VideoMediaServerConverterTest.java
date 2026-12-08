package com.mqttsnet.thinglinks.video.service.stream;

import com.mqttsnet.thinglinks.video.dto.media.VideoMediaServerResultDTO;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class VideoMediaServerConverterTest {

    @Test
    void copiesTheDedicatedSendRtpPortRange() {
        VideoMediaServerResultDTO source = new VideoMediaServerResultDTO();
        source.setRtpPortRange("30000,30500");
        source.setSendRtpPortRange("31000,31500");

        var converted = VideoMediaServerConverter.toEntity(source);

        assertEquals("30000,30500", converted.getRtpPortRange());
        assertEquals("31000,31500", converted.getSendRtpPortRange());
    }
}
