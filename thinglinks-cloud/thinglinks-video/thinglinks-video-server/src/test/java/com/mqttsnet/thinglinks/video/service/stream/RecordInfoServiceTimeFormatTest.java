package com.mqttsnet.thinglinks.video.service.stream;

import com.mqttsnet.thinglinks.video.cache.TenantSipConfig;
import com.mqttsnet.thinglinks.video.gb28181.SipLayer;
import com.mqttsnet.thinglinks.video.gb28181.TenantSipConfigProvider;
import com.mqttsnet.thinglinks.video.gb28181.cmd.QueryCommander;
import com.mqttsnet.thinglinks.video.gb28181.cmd.SipMessageBuilder;
import com.mqttsnet.thinglinks.video.gb28181.event.publisher.PlaybackEventPublisher;
import com.mqttsnet.thinglinks.video.gb28181.event.publisher.SipCommandEventPublisher;
import com.mqttsnet.thinglinks.video.gb28181.protocol.Gb2016ProtocolAdapter;
import com.mqttsnet.thinglinks.video.gb28181.protocol.Gb2022ProtocolAdapter;
import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolAdapter;
import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolAdapterFactory;
import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolVersionResolver;
import com.mqttsnet.thinglinks.video.gb28181.transmit.SIPSender;
import com.mqttsnet.thinglinks.video.manager.device.CatalogSyncManager;
import com.mqttsnet.thinglinks.video.service.device.VideoChannelService;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceService;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoChannelResultVO;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.mockito.junit.jupiter.MockitoExtension;
import org.w3c.dom.Document;

import javax.sip.SipFactory;
import javax.sip.message.Message;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.time.LocalDateTime;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Verifies the encoded RecordInfo XML produced by the real service, commander and adapters. */
@ExtendWith(MockitoExtension.class)
class RecordInfoServiceTimeFormatTest {

    private static final String DEVICE = "34020000001320000099";
    private static final String CHANNEL = "34020000001310000099";
    private static final String PLATFORM_HOST = "192.0.2.10";

    @ParameterizedTest
    @MethodSource("queryTimes")
    void recordInfoXmlAlwaysCarriesWholeSeconds(GbProtocolAdapter adapter,
                                                LocalDateTime start, LocalDateTime end,
                                                String expectedStart, String expectedEnd) throws Exception {
        VideoDeviceService deviceService = mock(VideoDeviceService.class);
        VideoChannelService channelService = mock(VideoChannelService.class);
        VideoDeviceResultVO device = new VideoDeviceResultVO()
                .setDeviceIdentification(DEVICE).setAccessProtocol("GB28181")
                .setOnlineStatus(true).setHost("192.0.2.20").setPort(15099).setTransport("UDP");
        when(deviceService.getByDeviceIdentification(DEVICE)).thenReturn(device);
        when(channelService.getByChannelIdentification(CHANNEL)).thenReturn(new VideoChannelResultVO()
                .setDeviceIdentification(DEVICE).setChannelIdentification(CHANNEL)
                .setAccessProtocol("GB28181").setOnlineStatus(true));

        GbProtocolVersionResolver versions = mock(GbProtocolVersionResolver.class);
        when(versions.resolveAdapter(device)).thenReturn(adapter);
        TenantSipConfigProvider configProvider = mock(TenantSipConfigProvider.class);
        when(configProvider.resolve()).thenReturn(TenantSipConfig.builder()
                .sipId("34020000002000000001").domain("3402000000")
                .host(PLATFORM_HOST).port(5060).build());
        SipFactory.getInstance().setPathName("gov.nist");
        SIPSender sender = mock(SIPSender.class);
        when(sender.getNewCallIdHeader(PLATFORM_HOST, "UDP")).thenReturn(
                SipFactory.getInstance().createHeaderFactory().createCallIdHeader("record-info-time@test"));
        QueryCommander commander = new QueryCommander(new SipMessageBuilder(mock(SipLayer.class)),
                sender, configProvider, mock(GbProtocolAdapterFactory.class),
                mock(SipCommandEventPublisher.class), versions, mock(CatalogSyncManager.class));
        RecordInfoService service = new RecordInfoService(
                new PlaybackRequestGuard(deviceService, channelService), commander,
                mock(PlaybackEventPublisher.class), versions);

        service.queryRecordInfo(DEVICE, CHANNEL, start, end, "all");

        ArgumentCaptor<Message> sent = ArgumentCaptor.forClass(Message.class);
        verify(sender).transmitRequest(eq(PLATFORM_HOST), sent.capture());
        DocumentBuilderFactory xml = DocumentBuilderFactory.newInstance();
        xml.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        Document document = xml.newDocumentBuilder().parse(
                new ByteArrayInputStream(sent.getValue().getRawContent()));
        assertEquals("RecordInfo", text(document, "CmdType"));
        assertEquals(CHANNEL, text(document, "DeviceID"));
        assertEquals(expectedStart, text(document, "StartTime"));
        assertEquals(expectedEnd, text(document, "EndTime"));
    }

    private static Stream<Arguments> queryTimes() {
        return Stream.of(new Gb2016ProtocolAdapter(), new Gb2022ProtocolAdapter()).flatMap(adapter -> Stream.of(
                Arguments.of(adapter,
                        LocalDateTime.of(2026, 9, 22, 22, 30),
                        LocalDateTime.of(2026, 9, 22, 22, 35),
                        "2026-09-22T22:30:00", "2026-09-22T22:35:00"),
                Arguments.of(adapter,
                        LocalDateTime.of(2026, 9, 22, 22, 30, 17),
                        LocalDateTime.of(2026, 9, 22, 22, 35, 42),
                        "2026-09-22T22:30:17", "2026-09-22T22:35:42"),
                Arguments.of(adapter,
                        LocalDateTime.of(2026, 9, 22, 22, 30, 17, 987_654_321),
                        LocalDateTime.of(2026, 9, 22, 22, 35, 42, 123_456_789),
                        "2026-09-22T22:30:17", "2026-09-22T22:35:42")));
    }

    private static String text(Document document, String element) {
        return document.getElementsByTagName(element).item(0).getTextContent();
    }
}
