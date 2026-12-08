package com.mqttsnet.thinglinks.video.gb28181.session;

import com.mqttsnet.thinglinks.video.entity.media.VideoMediaServer;
import com.mqttsnet.thinglinks.video.gb28181.device.DefaultDeviceAdapter;
import com.mqttsnet.thinglinks.video.gb28181.device.DeviceAdapterFactory;
import com.mqttsnet.thinglinks.video.gb28181.device.HikvisionDeviceAdapter;
import com.mqttsnet.thinglinks.video.media.common.MediaNodeService;
import com.mqttsnet.thinglinks.video.media.common.MediaNodeServiceFactory;
import com.mqttsnet.thinglinks.video.protocol.VendorProtocolAdapter;
import com.mqttsnet.thinglinks.video.protocol.VendorProtocolAdapter.SdpParseResult;
import com.mqttsnet.thinglinks.video.protocol.VendorProtocolAdapterFactory;
import gov.nist.javax.sip.message.SIPResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * SDP/SSRC negotiation contract.
 *
 * <p>All SDP samples under {@code gb28181/task6} are synthetic, documentation-address fixtures;
 * they are not captures from a real device.</p>
 */
@ExtendWith(MockitoExtension.class)
class SsrcNegotiationServiceTest {

    private static final String PLATFORM_SSRC = "1234567890";
    private static final String STREAM_ID = "platform-stream-0001";

    private MediaNodeService mediaNodeService;
    private MediaNodeServiceFactory mediaNodeServiceFactory;
    private VideoMediaServer mediaServer;

    @BeforeEach
    void setUp() {
        mediaNodeService = mock(MediaNodeService.class);
        mediaNodeServiceFactory = mock(MediaNodeServiceFactory.class);
        lenient().when(mediaNodeServiceFactory.getServiceByType("zlm")).thenReturn(mediaNodeService);
        mediaServer = new VideoMediaServer()
                .setMediaIdentification("zlm-synthetic")
                .setType("zlm");
    }

    @Test
    void noSdpKeepsPlatformSsrcWithoutCallingMediaServer() {
        SsrcNegotiationService service = standardService();

        SsrcNegotiationService.InviteAnswer answer = service.negotiate(
                response(null), mediaServer, STREAM_ID, PLATFORM_SSRC, standardProfile());

        assertEquals(PLATFORM_SSRC, answer.effectiveSsrc());
        assertNull(answer.deviceSsrc());
        assertNull(answer.mediaHost());
        assertNull(answer.mediaPort());
        verifyNoInteractions(mediaNodeService);
    }

    @Test
    void sdpWithoutYKeepsPlatformSsrcAndStillParsesMediaEndpoint() throws Exception {
        SsrcNegotiationService service = standardService();

        SsrcNegotiationService.InviteAnswer answer = service.negotiate(
                response(fixture("answer-no-ssrc.sdp")), mediaServer, STREAM_ID, PLATFORM_SSRC, standardProfile());

        assertEquals(PLATFORM_SSRC, answer.effectiveSsrc());
        assertNull(answer.deviceSsrc());
        assertEquals("192.0.2.20", answer.mediaHost());
        assertEquals(8000, answer.mediaPort());
        verifyNoInteractions(mediaNodeService);
    }

    @Test
    void exactSsrcKeepsPlatformValueWithoutCorrection() throws Exception {
        SsrcNegotiationService service = standardService();

        SsrcNegotiationService.InviteAnswer answer = service.negotiate(
                response(fixture("answer-session-connection.sdp")), mediaServer,
                STREAM_ID, PLATFORM_SSRC, standardProfile());

        assertEquals(PLATFORM_SSRC, answer.effectiveSsrc());
        assertEquals(PLATFORM_SSRC, answer.deviceSsrc());
        verifyNoInteractions(mediaNodeService);
    }

    @Test
    void leadingZeroOnlyDifferenceIsNumericallyEquivalent() {
        SsrcNegotiationService service = standardService();
        String sdp = standardSdp("0123456789", null, 6000);

        SsrcNegotiationService.InviteAnswer answer = service.negotiate(
                response(sdp), mediaServer, STREAM_ID, "123456789", standardProfile());

        assertEquals("123456789", answer.effectiveSsrc());
        assertEquals("0123456789", answer.deviceSsrc());
        verifyNoInteractions(mediaNodeService);
    }

    @Test
    void mismatchUsesDeviceSsrcWhenZlmCorrectionSucceedsAndKeepsOriginalStreamId() {
        SsrcNegotiationService service = standardService();
        String deviceSsrc = "3234567890";
        when(mediaNodeService.updateRtpServerSsrc(mediaServer, STREAM_ID, deviceSsrc)).thenReturn(true);

        SsrcNegotiationService.InviteAnswer answer = service.negotiate(
                response(standardSdp(deviceSsrc, null, 6000)), mediaServer,
                STREAM_ID, PLATFORM_SSRC, standardProfile());

        assertEquals(deviceSsrc, answer.effectiveSsrc());
        assertEquals(deviceSsrc, answer.deviceSsrc());
        verify(mediaNodeService).updateRtpServerSsrc(mediaServer, STREAM_ID, deviceSsrc);
    }

    @Test
    void mismatchKeepsPlatformSsrcWhenZlmRejectsCorrection() {
        SsrcNegotiationService service = standardService();
        String deviceSsrc = "4234567890";
        when(mediaNodeService.updateRtpServerSsrc(mediaServer, STREAM_ID, deviceSsrc)).thenReturn(false);

        SsrcNegotiationService.InviteAnswer answer = service.negotiate(
                response(standardSdp(deviceSsrc, null, 6000)), mediaServer,
                STREAM_ID, PLATFORM_SSRC, standardProfile());

        assertEquals(PLATFORM_SSRC, answer.effectiveSsrc());
        assertEquals(deviceSsrc, answer.deviceSsrc());
    }

    @Test
    void mismatchKeepsPlatformSsrcWhenZlmCorrectionThrows() {
        SsrcNegotiationService service = standardService();
        String deviceSsrc = "5234567890";
        doThrow(new IllegalStateException("synthetic ZLM failure"))
                .when(mediaNodeService).updateRtpServerSsrc(mediaServer, STREAM_ID, deviceSsrc);

        SsrcNegotiationService.InviteAnswer answer = assertDoesNotThrow(() -> service.negotiate(
                response(standardSdp(deviceSsrc, null, 6000)), mediaServer,
                STREAM_ID, PLATFORM_SSRC, standardProfile()));

        assertEquals(PLATFORM_SSRC, answer.effectiveSsrc());
        assertEquals(deviceSsrc, answer.deviceSsrc());
    }

    @Test
    void malformedSdpDoesNotAbortSuccessfulInvite() {
        SsrcNegotiationService service = standardService();

        SsrcNegotiationService.InviteAnswer answer = assertDoesNotThrow(() -> service.negotiate(
                response("not-an-sdp\r\ny=broken-ssrc\r\n"), mediaServer,
                STREAM_ID, PLATFORM_SSRC, standardProfile()));

        assertEquals(PLATFORM_SSRC, answer.effectiveSsrc());
        assertNull(answer.deviceSsrc());
    }

    @Test
    void mediaLevelConnectionTakesPriorityOverSessionConnection() throws Exception {
        SsrcNegotiationService.ParsedAnswer answer = standardService().parse(
                response(fixture("answer-media-connection.sdp")), standardProfile());

        assertEquals("2234567890", answer.deviceSsrc());
        assertEquals("198.51.100.30", answer.mediaHost());
        assertEquals(7000, answer.mediaPort());
    }

    @Test
    void sessionConnectionIsUsedWhenMediaConnectionIsAbsent() throws Exception {
        SsrcNegotiationService.ParsedAnswer answer = standardService().parse(
                response(fixture("answer-session-connection.sdp")), standardProfile());

        assertEquals("192.0.2.20", answer.mediaHost());
        assertEquals(6000, answer.mediaPort());
    }

    @Test
    void manufacturerSelectsCustomDeviceProfileWhenUserAgentDoesNotMatch() throws Exception {
        VendorProtocolAdapter custom = adapter("hikvision", "2022",
                ignored -> new SdpParseResult("203.0.113.40", 9000, "6234567890", "PS", true));
        SsrcNegotiationService service = customService(custom);
        SsrcNegotiationService.DeviceSdpProfile profile = new SsrcNegotiationService.DeviceSdpProfile(
                "海康威视", "Synthetic Generic Camera", "2022");

        SsrcNegotiationService.ParsedAnswer answer = service.parse(
                response(fixture("answer-session-connection.sdp")), profile);

        assertEquals("6234567890", answer.deviceSsrc());
        assertEquals("203.0.113.40", answer.mediaHost());
        assertEquals(9000, answer.mediaPort());
    }

    @Test
    void userAgentSelectsCustomDeviceProfileWhenManufacturerDoesNotMatch() throws Exception {
        VendorProtocolAdapter custom = adapter("hikvision", "2022",
                ignored -> new SdpParseResult("203.0.113.41", 9001, "6334567890", "PS", true));
        SsrcNegotiationService service = customService(custom);
        SsrcNegotiationService.DeviceSdpProfile profile = new SsrcNegotiationService.DeviceSdpProfile(
                "Synthetic Manufacturer", "Hikvision Synthetic Camera", "2022");

        SsrcNegotiationService.ParsedAnswer answer = service.parse(
                response(fixture("answer-session-connection.sdp")), profile);

        assertEquals("6334567890", answer.deviceSsrc());
        assertEquals("203.0.113.41", answer.mediaHost());
        assertEquals(9001, answer.mediaPort());
    }

    @Test
    void gbVersionSelectsMatchingVendorParser() throws Exception {
        VendorProtocolAdapter gb2016 = adapter("hikvision", "2016",
                ignored -> new SdpParseResult("203.0.113.42", 9002, "6434567890", "PS", true));
        VendorProtocolAdapter gb2022 = adapter("hikvision", "2022",
                ignored -> new SdpParseResult("203.0.113.43", 9003, "6534567890", "PS", true));
        SsrcNegotiationService service = customService(gb2016, gb2022);
        SsrcNegotiationService.DeviceSdpProfile profile = new SsrcNegotiationService.DeviceSdpProfile(
                "Hikvision", "Synthetic Generic Camera", "2022");

        SsrcNegotiationService.ParsedAnswer answer = service.parse(
                response(fixture("answer-session-connection.sdp")), profile);

        assertEquals("6534567890", answer.deviceSsrc());
        assertEquals("203.0.113.43", answer.mediaHost());
        assertEquals(9003, answer.mediaPort());
    }

    @Test
    void nullCustomParserResultFallsBackToStandardParser() throws Exception {
        assertCustomFallback(ignored -> null);
    }

    @Test
    void invalidCustomParserResultFallsBackToStandardParser() throws Exception {
        assertCustomFallback(ignored -> new SdpParseResult("203.0.113.50", 9001, "7234567890", "PS", false));
    }

    @Test
    void throwingCustomParserFallsBackToStandardParser() throws Exception {
        assertCustomFallback(ignored -> {
            throw new IllegalArgumentException("synthetic custom parser failure");
        });
    }

    private void assertCustomFallback(Function<String, SdpParseResult> parser) throws Exception {
        SsrcNegotiationService service = customService(adapter("hikvision", "2022", parser));
        SsrcNegotiationService.DeviceSdpProfile profile = new SsrcNegotiationService.DeviceSdpProfile(
                "Hikvision", "Synthetic UA", "2022");

        SsrcNegotiationService.ParsedAnswer answer = assertDoesNotThrow(() -> service.parse(
                response(fixture("answer-session-connection.sdp")), profile));

        assertEquals(PLATFORM_SSRC, answer.deviceSsrc());
        assertEquals("192.0.2.20", answer.mediaHost());
        assertEquals(6000, answer.mediaPort());
    }

    private SsrcNegotiationService standardService() {
        return new SsrcNegotiationService(
                new DeviceAdapterFactory(List.of(new DefaultDeviceAdapter())),
                new VendorProtocolAdapterFactory(List.of()),
                mediaNodeServiceFactory);
    }

    private SsrcNegotiationService customService(VendorProtocolAdapter... adapters) {
        return new SsrcNegotiationService(
                new DeviceAdapterFactory(List.of(new HikvisionDeviceAdapter(), new DefaultDeviceAdapter())),
                new VendorProtocolAdapterFactory(List.of(adapters)),
                mediaNodeServiceFactory);
    }

    private VendorProtocolAdapter adapter(String manufacturer, String version,
                                           Function<String, SdpParseResult> parser) {
        return new VendorProtocolAdapter() {
            @Override
            public String getManufacturer() {
                return manufacturer;
            }

            @Override
            public String getProtocolVersion() {
                return version;
            }

            @Override
            public SdpParseResult parseSdpResponse(String sdpContent) {
                return parser.apply(sdpContent);
            }
        };
    }

    private SsrcNegotiationService.DeviceSdpProfile standardProfile() {
        return new SsrcNegotiationService.DeviceSdpProfile("synthetic", "Synthetic Camera", "2016");
    }

    private SIPResponse response(String sdp) {
        SIPResponse response = mock(SIPResponse.class);
        when(response.getRawContent()).thenReturn(sdp == null ? null : sdp.getBytes(StandardCharsets.UTF_8));
        return response;
    }

    private String fixture(String name) throws IOException {
        String path = "/gb28181/task6/" + name;
        try (InputStream input = getClass().getResourceAsStream(path)) {
            if (input == null) {
                throw new IOException("missing synthetic fixture: " + path);
            }
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private String standardSdp(String ssrc, String mediaHost, int mediaPort) {
        String mediaConnection = mediaHost == null ? "" : "c=IN IP4 " + mediaHost + "\r\n";
        return "v=0\r\n"
                + "o=synthetic 0 0 IN IP4 192.0.2.10\r\n"
                + "s=Play\r\n"
                + "c=IN IP4 192.0.2.20\r\n"
                + "t=0 0\r\n"
                + "m=video " + mediaPort + " RTP/AVP 96\r\n"
                + mediaConnection
                + "a=rtpmap:96 PS/90000\r\n"
                + "y=" + ssrc + "\r\n";
    }
}
