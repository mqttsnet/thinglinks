package com.mqttsnet.thinglinks.video.gb28181;

import com.mqttsnet.thinglinks.video.dto.platform.VideoPlatformInfo;
import com.mqttsnet.thinglinks.video.entity.platform.VideoPlatform;
import com.mqttsnet.thinglinks.video.gb28181.platform.PlatformRegisterService;
import com.mqttsnet.thinglinks.video.gb28181.service.cascade.SuperiorChannelAuthorizationService;
import com.mqttsnet.thinglinks.video.gb28181.service.cascade.SuperiorPlatformRequestAuthenticator;
import com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl.message.control.ControlMessageHandler;
import com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl.message.control.cmd.DeviceControlFromSuperiorMessageHandler;
import com.mqttsnet.thinglinks.video.service.device.DeviceControlService;
import com.mqttsnet.thinglinks.video.service.platform.VideoPlatformService;
import gov.nist.javax.sip.message.SIPRequest;
import org.dom4j.Document;
import org.dom4j.DocumentHelper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import javax.sip.RequestEvent;
import javax.sip.address.SipURI;
import javax.sip.message.Response;
import java.net.InetAddress;

import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 上级平台下发设备控制。
 *
 * <p>根元素 {@code Control} 必须有处理器：否则上级下发的控制一律被回 415，级联的设备控制方向完全走不通。</p>
 *
 * <p>这里最要紧的不是「能转发」而是「不该转发的一定不转发」：
 * 报文里的 {@code DeviceID} 是对上级暴露的编号，跳过通道授权就等于
 * 任何一个注册上来的上级平台都能控制我方全部摄像机。</p>
 *
 * @author mqttsnet
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class DeviceControlFromSuperiorMessageHandlerTest {

    private static final String EXPOSED_ID = "34020000001320000009";
    private static final String DEVICE_ID = "34020000001110000001";
    private static final String CHANNEL_ID = "34020000001320000001";
    private static final Long PLATFORM_ID = 7L;

    private VideoPlatformService platforms;
    private PlatformRegisterService registrations;
    private SuperiorChannelAuthorizationService channels;
    private DeviceControlService deviceControls;
    private DeviceControlFromSuperiorMessageHandler handler;
    private SIPRequest request;
    private RequestEvent event;
    private VideoPlatformInfo routed;

    @BeforeEach
    void setUp() throws Exception {
        platforms = mock(VideoPlatformService.class);
        registrations = mock(PlatformRegisterService.class);
        channels = mock(SuperiorChannelAuthorizationService.class);
        deviceControls = mock(DeviceControlService.class);

        handler = spy(new DeviceControlFromSuperiorMessageHandler(
                mock(ControlMessageHandler.class),
                new SuperiorPlatformRequestAuthenticator(platforms, registrations),
                channels, deviceControls));
        lenient().doReturn(null).when(handler).responseAck(org.mockito.ArgumentMatchers.any(), anyInt());
        lenient().doReturn(null).when(handler).responseAck(org.mockito.ArgumentMatchers.any(), anyInt(), anyString());

        request = mock(SIPRequest.class);
        SipURI uri = mock(SipURI.class);
        when(uri.getUser()).thenReturn("local-platform");
        when(request.getRequestURI()).thenReturn(uri);
        when(request.getPeerPacketSourceAddress()).thenReturn(InetAddress.getByName("198.51.100.27"));
        event = mock(RequestEvent.class);
        when(event.getRequest()).thenReturn(request);

        routed = new VideoPlatformInfo();
        routed.setId(PLATFORM_ID);
        routed.setServerGBId("34020000002000000001");

        VideoPlatform platform = new VideoPlatform();
        platform.setId(PLATFORM_ID);
        platform.setEnable(Boolean.TRUE);
        platform.setDeviceGbId("local-platform");
        when(platforms.getByServerGbId("34020000002000000001")).thenReturn(platform);
        when(registrations.isRegisteredPeer(PLATFORM_ID, "198.51.100.27")).thenReturn(true);
        when(channels.requireUnique(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.eq(EXPOSED_ID)))
                .thenReturn(new SuperiorChannelAuthorizationService.AuthorizedChannel(
                        EXPOSED_ID, DEVICE_ID, CHANNEL_ID));
    }

    private org.dom4j.Element control(String childTag, String value) {
        Document doc = DocumentHelper.createDocument();
        org.dom4j.Element root = doc.addElement("Control");
        root.addElement("CmdType").setText("DeviceControl");
        root.addElement("SN").setText("1");
        root.addElement("DeviceID").setText(EXPOSED_ID);
        if (childTag != null) {
            root.addElement(childTag).setText(value == null ? "" : value);
        }
        return root;
    }

    @ParameterizedTest(name = "{0} 被转发到内部设备与通道")
    @CsvSource({
            "PTZCmd,     A50F01001000BF",
            "TeleBoot,   Boot",
            "RecordCmd,  Record",
            "GuardCmd,   SetGuard",
            "IFameCmd,   Send",
    })
    void forwardsAuthorizedControlToInternalChannel(String tag, String value) throws Exception {
        handler.handForPlatform(event, routed, control(tag, value));

        // 关键：转发用的是换算后的内部编号，不是上级报文里的暴露编号
        verify(deviceControls).deviceControl(DEVICE_ID, CHANNEL_ID, tag, value);
        verify(handler).responseAck(request, Response.OK);
    }

    @Test
    void unregisteredPlatformIsRejectedWithoutForwarding() throws Exception {
        when(registrations.isRegisteredPeer(PLATFORM_ID, "198.51.100.27")).thenReturn(false);

        handler.handForPlatform(event, routed, control("PTZCmd", "A50F01001000BF"));

        verifyNoInteractions(deviceControls);
        verify(handler).responseAck(request, Response.FORBIDDEN, "DeviceControl authorization denied");
    }

    @Test
    void channelNotAssignedToThisPlatformIsRejectedWithoutForwarding() throws Exception {
        // 这条是本类最要紧的断言：通道没分配给该平台时绝不能转发，
        // 否则任何注册上来的上级都能控制我方全部摄像机。
        when(channels.requireUnique(org.mockito.ArgumentMatchers.any(), anyString()))
                .thenThrow(new SuperiorChannelAuthorizationService.AuthorizationException(
                        "channel is not uniquely assigned to this platform"));

        handler.handForPlatform(event, routed, control("PTZCmd", "A50F01001000BF"));

        verifyNoInteractions(deviceControls);
        verify(handler).responseAck(request, Response.FORBIDDEN, "DeviceControl authorization denied");
    }

    @Test
    void unknownControlTagIsRejectedInsteadOfBeingPassedThrough() throws Exception {
        // 只认白名单里的控制标签。按「取第一个未知子元素」推断的话，
        // 上级就能借这条链路把任意 XML 片段透传进下级设备。
        handler.handForPlatform(event, routed, control("SomeVendorCmd", "whatever"));

        verifyNoInteractions(deviceControls);
        verify(handler).responseAck(request, Response.BAD_REQUEST,
                "DeviceControl carries no forwardable command");
    }

    @Test
    void missingDeviceIdIsRejected() throws Exception {
        Document doc = DocumentHelper.createDocument();
        org.dom4j.Element root = doc.addElement("Control");
        root.addElement("CmdType").setText("DeviceControl");
        root.addElement("PTZCmd").setText("A50F01001000BF");

        handler.handForPlatform(event, routed, root);

        verifyNoInteractions(deviceControls);
        verify(handler).responseAck(request, Response.BAD_REQUEST, "DeviceControl requires DeviceID");
    }

    @Test
    void downstreamFailureBecomesServiceUnavailable() throws Exception {
        org.mockito.Mockito.doThrow(new IllegalStateException("device offline"))
                .when(deviceControls).deviceControl(anyString(), anyString(), anyString(), anyString());

        handler.handForPlatform(event, routed, control("PTZCmd", "A50F01001000BF"));

        verify(handler).responseAck(request, Response.SERVICE_UNAVAILABLE, "DeviceControl forwarding failed");
    }

    @Test
    void deviceOriginControlIsForbidden() throws Exception {
        handler.handForDevice(event, null, control("PTZCmd", "A50F01001000BF"));

        verifyNoInteractions(deviceControls);
        verify(handler).responseAck(request, Response.FORBIDDEN,
                "device-origin DeviceControl is unsupported");
    }

    @Test
    void authorizationRunsBeforeAnyForwarding() throws Exception {
        when(platforms.getByServerGbId(anyString())).thenReturn(null);

        handler.handForPlatform(event, routed, control("PTZCmd", "A50F01001000BF"));

        verify(deviceControls, never()).deviceControl(anyString(), anyString(), anyString(), anyString());
    }
}
