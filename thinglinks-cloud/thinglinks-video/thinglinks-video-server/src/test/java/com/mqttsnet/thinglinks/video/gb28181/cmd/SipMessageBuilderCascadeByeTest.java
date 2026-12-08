package com.mqttsnet.thinglinks.video.gb28181.cmd;

import com.mqttsnet.thinglinks.video.cache.TenantSipConfig;
import com.mqttsnet.thinglinks.video.dto.gb28181.SendRtpInfo;
import com.mqttsnet.thinglinks.video.entity.platform.VideoPlatform;
import org.junit.jupiter.api.Test;

import javax.sip.address.SipURI;
import javax.sip.header.FromHeader;
import javax.sip.header.CallIdHeader;
import javax.sip.header.CSeqHeader;
import javax.sip.header.ToHeader;
import javax.sip.header.ViaHeader;
import javax.sip.message.Request;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SipMessageBuilderCascadeByeTest {

    @Test
    void acceptedInviteFailureBuildsReverseDialogByeWithTheOriginalCallId() throws Exception {
        VideoPlatform platform = VideoPlatform.builder()
                .serverGbId("34020000002000000999")
                .serverIp("198.51.100.27")
                .serverPort(5060)
                .deviceGbId("34020000002000000001")
                .transport("UDP")
                .build();
        SendRtpInfo session = new SendRtpInfo();
        session.setCallId("cascade-call-1");
        session.setFromTag("remote-invite-tag");
        session.setToTag("local-200-tag");
        session.setRemoteSipHost("198.51.100.27");
        session.setRemoteSipPort(5090);
        session.setRemoteSipTransport("udp");
        session.setLocalPlatformDeviceGbId("34020000002000000077");
        TenantSipConfig local = TenantSipConfig.builder()
                .sipId(platform.getDeviceGbId())
                .domain("3402000000")
                .host("198.51.100.8")
                .port(5070)
                .build();

        Request bye = new SipMessageBuilder(null).buildCascadeByeRequest(platform, session, local);

        assertEquals(Request.BYE, bye.getMethod());
        assertEquals("cascade-call-1", ((CallIdHeader) bye.getHeader(CallIdHeader.NAME)).getCallId());
        assertEquals(1L, ((CSeqHeader) bye.getHeader(CSeqHeader.NAME)).getSeqNumber());
        FromHeader from = (FromHeader) bye.getHeader(FromHeader.NAME);
        ToHeader to = (ToHeader) bye.getHeader(ToHeader.NAME);
        assertEquals("34020000002000000077", ((SipURI) from.getAddress().getURI()).getUser());
        assertEquals("local-200-tag", from.getTag());
        assertEquals("34020000002000000999", ((SipURI) to.getAddress().getURI()).getUser());
        assertEquals("remote-invite-tag", to.getTag());
        assertEquals("34020000002000000999", ((SipURI) bye.getRequestURI()).getUser());
        assertEquals("198.51.100.27", ((SipURI) bye.getRequestURI()).getHost());
        assertEquals(5090, ((SipURI) bye.getRequestURI()).getPort(),
                "same-dialog BYE must use the validated INVITE Contact, not platform.serverPort");
    }

    @Test
    void recoveredTcpByeUsesPersistedIdentityAndTransportForIpv6() throws Exception {
        VideoPlatform changedPlatform = VideoPlatform.builder()
                .serverGbId("34020000002000000999")
                .deviceGbId("34020000002000000088")
                .build();
        SendRtpInfo session = new SendRtpInfo();
        session.setCallId("cascade-call-tcp");
        session.setFromTag("remote-invite-tag");
        session.setToTag("local-200-tag");
        session.setRemoteSipHost("2001:db8::27");
        session.setRemoteSipPort(5090);
        session.setRemoteSipTransport("tcp");
        session.setLocalPlatformDeviceGbId("34020000002000000077");
        TenantSipConfig local = TenantSipConfig.builder()
                .sipId(session.getLocalPlatformDeviceGbId())
                .domain("3402001234")
                .host("2001:db8::8")
                .port(5070)
                .build();

        Request bye = new SipMessageBuilder(null)
                .buildCascadeByeRequest(changedPlatform, session, local);

        SipURI requestUri = (SipURI) bye.getRequestURI();
        assertEquals("2001:db8::27", requestUri.getHost().replace("[", "").replace("]", ""));
        assertEquals("tcp", requestUri.getTransportParam().toLowerCase(java.util.Locale.ROOT));
        assertEquals("34020000002000000077", ((SipURI) ((FromHeader)
                bye.getHeader(FromHeader.NAME)).getAddress().getURI()).getUser());
        assertEquals("tcp", ((ViaHeader) bye.getHeader(ViaHeader.NAME))
                .getTransport().toLowerCase(java.util.Locale.ROOT));
    }
}
