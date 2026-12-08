package com.mqttsnet.thinglinks.video.gb28181.platform;

import cn.hutool.crypto.SecureUtil;
import com.mqttsnet.thinglinks.video.cache.TenantSipConfig;
import com.mqttsnet.thinglinks.video.config.gb28181.SipConfig;
import com.mqttsnet.thinglinks.video.dto.gb28181.SendRtpInfo;
import com.mqttsnet.thinglinks.video.entity.platform.VideoPlatform;
import com.mqttsnet.thinglinks.video.gb28181.TenantSipConfigProvider;
import com.mqttsnet.thinglinks.video.gb28181.cmd.SipMessageBuilder;
import com.mqttsnet.thinglinks.video.gb28181.event.subscribe.SipSubscribe;
import com.mqttsnet.thinglinks.video.gb28181.transmit.SIPSender;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.ArgumentCaptor;

import javax.sip.SipFactory;
import javax.sip.header.AuthorizationHeader;
import javax.sip.header.CSeqHeader;
import javax.sip.header.CallIdHeader;
import javax.sip.header.ExpiresHeader;
import javax.sip.header.FromHeader;
import javax.sip.header.WWWAuthenticateHeader;
import javax.sip.message.Message;
import javax.sip.message.Request;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PlatformCascadeCommanderRegisterTest {

    private SIPSender sender;
    private PlatformCascadeCommander commander;
    private VideoPlatform platform;
    private CallIdHeader callId;

    @BeforeAll
    static void configureSipFactory() {
        SipFactory.getInstance().setPathName("gov.nist");
    }

    @BeforeEach
    void setUp() throws Exception {
        SipConfig sipConfig = new SipConfig();
        sipConfig.setPort(5060);
        TenantSipConfigProvider tenantProvider = mock(TenantSipConfigProvider.class);
        lenient().when(tenantProvider.resolve()).thenReturn(TenantSipConfig.builder()
                .sipId("34020000002000000002")
                .domain("3402000000")
                .host("10.0.0.10")
                .port(5060)
                .password("tenant-fallback-password")
                .build());
        sender = mock(SIPSender.class);
        lenient().when(sender.transmitRequestAsync(eq("10.0.0.10"), any(Message.class), eq(null)))
                .thenAnswer(invocation -> new CompletableFuture<SipSubscribe.EventResult<?>>() );
        commander = new PlatformCascadeCommander(sipConfig, tenantProvider,
                new SipMessageBuilder(null), sender);
        platform = VideoPlatform.builder()
                .serverGbId("34020000002000000001")
                .serverGbDomain("3402000000")
                .serverIp("192.0.2.10")
                .serverPort(5060)
                .deviceGbId("34020000002000000002")
                .transport("UDP")
                .sipIp("10.0.0.10")
                .sipPort(5060)
                .registerExpires(3600)
                .username("cascade-user")
                .password("cascade-password")
                .build();
        platform.setId(71L);
        callId = SipFactory.getInstance().createHeaderFactory()
                .createCallIdHeader("register-71@127.0.0.1");
    }

    @Test
    void challengeRetryPreservesDialogIncrementsCseqAndBuildsDigestFromChallenge() throws Exception {
        commander.registerAsync(platform, callId, "stable-from-tag", 1L);

        WWWAuthenticateHeader challenge = SipFactory.getInstance().createHeaderFactory()
                .createWWWAuthenticateHeader("Digest");
        challenge.setRealm("upper-platform-realm");
        challenge.setNonce("challenge-nonce-123");
        challenge.setAlgorithm("MD5");
        challenge.setQop("auth");
        challenge.setOpaque("opaque-from-upper-platform");
        platform.setRegisterExpires(7200);
        commander.registerWithAuthAsync(
                platform, callId, "stable-from-tag", 2L, challenge, 3600);

        ArgumentCaptor<Message> requests = ArgumentCaptor.forClass(Message.class);
        verify(sender, times(2)).transmitRequestAsync(eq("10.0.0.10"), requests.capture(), eq(null));
        List<Message> values = requests.getAllValues();
        Request first = (Request) values.get(0);
        Request second = (Request) values.get(1);

        assertEquals(callId.getCallId(), ((CallIdHeader) first.getHeader(CallIdHeader.NAME)).getCallId());
        assertEquals(callId.getCallId(), ((CallIdHeader) second.getHeader(CallIdHeader.NAME)).getCallId());
        assertEquals("stable-from-tag", ((FromHeader) first.getHeader(FromHeader.NAME)).getTag());
        assertEquals("stable-from-tag", ((FromHeader) second.getHeader(FromHeader.NAME)).getTag());
        assertEquals(1L, ((CSeqHeader) first.getHeader(CSeqHeader.NAME)).getSeqNumber());
        assertEquals(2L, ((CSeqHeader) second.getHeader(CSeqHeader.NAME)).getSeqNumber());
        assertEquals(3600,
                ((ExpiresHeader) second.getHeader(ExpiresHeader.NAME)).getExpires());

        AuthorizationHeader authorization = (AuthorizationHeader) second.getHeader(AuthorizationHeader.NAME);
        assertNotNull(authorization);
        assertEquals("cascade-user", authorization.getUsername());
        assertEquals(challenge.getRealm(), authorization.getRealm());
        assertEquals(challenge.getNonce(), authorization.getNonce());
        assertEquals(challenge.getOpaque(), authorization.getOpaque());
        assertEquals("auth", authorization.getQop());
        assertEquals(1, authorization.getNonceCount());

        String requestUri = second.getRequestURI().toString();
        String ha1 = SecureUtil.md5("cascade-user:upper-platform-realm:cascade-password");
        String ha2 = SecureUtil.md5(Request.REGISTER + ":" + requestUri);
        String expected = SecureUtil.md5(ha1 + ":challenge-nonce-123:00000001:"
                + authorization.getCNonce() + ":auth:" + ha2);
        assertEquals(expected, authorization.getResponse());
    }

    @Test
    void recoveryByeUsesPersistedLocalSipSnapshotInsteadOfCurrentDefaultConfig() throws Exception {
        TenantSipConfigProvider defaultProvider = mock(TenantSipConfigProvider.class);
        lenient().when(defaultProvider.resolve()).thenReturn(TenantSipConfig.builder()
                .domain("3402009999").host("10.0.0.10").port(5060).build());
        SipMessageBuilder builder = mock(SipMessageBuilder.class);
        SIPSender localSender = mock(SIPSender.class);
        Request bye = mock(Request.class);
        when(builder.buildCascadeByeRequest(eq(platform), any(SendRtpInfo.class),
                any(TenantSipConfig.class))).thenReturn(bye);
        PlatformCascadeCommander snapshotCommander = new PlatformCascadeCommander(
                new SipConfig(), defaultProvider, builder, localSender);
        SendRtpInfo session = new SendRtpInfo();
        session.setCallId("call-b");
        session.setLocalSipHost("10.9.0.20");
        session.setLocalSipPort(5090);
        session.setLocalSipDomain("3402001234");
        session.setLocalSipTransport("TCP");
        session.setLocalPlatformDeviceGbId("34020000002000000077");

        org.junit.jupiter.api.Assertions.assertTrue(
                snapshotCommander.byeAcceptedInvite(platform, session));

        ArgumentCaptor<TenantSipConfig> local = ArgumentCaptor.forClass(TenantSipConfig.class);
        verify(builder).buildCascadeByeRequest(eq(platform), eq(session), local.capture());
        assertEquals("10.9.0.20", local.getValue().getEffectiveHost());
        assertEquals(5090, local.getValue().getPort());
        assertEquals("3402001234", local.getValue().getDomain());
        assertEquals("34020000002000000077", local.getValue().getSipId());
        verify(localSender).transmitRequest("10.9.0.20", bye);
        org.mockito.Mockito.verifyNoInteractions(defaultProvider);
    }

    @Test
    void md5SessChallengeWithoutQopStillCarriesCnonceRequiredByItsHa1() throws Exception {
        WWWAuthenticateHeader challenge = SipFactory.getInstance().createHeaderFactory()
                .createWWWAuthenticateHeader("Digest");
        challenge.setRealm("upper-platform-realm");
        challenge.setNonce("md5-sess-nonce");
        challenge.setAlgorithm("MD5-sess");

        commander.registerWithAuthAsync(platform, callId, "stable-from-tag", 2L, challenge);

        ArgumentCaptor<Message> request = ArgumentCaptor.forClass(Message.class);
        verify(sender).transmitRequestAsync(eq("10.0.0.10"), request.capture(), eq(null));
        Request authenticated = (Request) request.getValue();
        AuthorizationHeader authorization =
                (AuthorizationHeader) authenticated.getHeader(AuthorizationHeader.NAME);
        assertNotNull(authorization.getCNonce());
        String uri = authenticated.getRequestURI().toString();
        String baseHa1 = SecureUtil.md5("cascade-user:upper-platform-realm:cascade-password");
        String sessionHa1 = SecureUtil.md5(baseHa1 + ":md5-sess-nonce:" + authorization.getCNonce());
        String ha2 = SecureUtil.md5(Request.REGISTER + ":" + uri);
        assertEquals(SecureUtil.md5(sessionHa1 + ":md5-sess-nonce:" + ha2),
                authorization.getResponse());
    }

    @Test
    void keepaliveReturnsTrueOnlyAfterTheSipRequestWasTransmitted() throws Exception {
        when(sender.getNewCallIdHeader("10.0.0.10", "UDP")).thenReturn(callId);

        assertTrue(commander.keepalive(platform));

        verify(sender).transmitRequest(eq("10.0.0.10"), any(Request.class));
    }

    @Test
    void keepaliveReturnsFalseWhenSipTransmissionFails() throws Exception {
        when(sender.getNewCallIdHeader("10.0.0.10", "UDP")).thenReturn(callId);
        doThrow(new IllegalStateException("secret keepalive transport failure"))
                .when(sender).transmitRequest(eq("10.0.0.10"), any(Request.class));

        assertFalse(commander.keepalive(platform));
    }
}
