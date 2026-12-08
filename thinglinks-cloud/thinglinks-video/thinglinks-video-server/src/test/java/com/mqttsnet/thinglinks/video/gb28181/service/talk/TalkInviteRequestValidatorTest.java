package com.mqttsnet.thinglinks.video.gb28181.service.talk;

import com.mqttsnet.thinglinks.video.cache.TenantSipConfig;
import com.mqttsnet.thinglinks.video.gb28181.transmit.request.SIPRequestProcessorParent;
import gov.nist.javax.sip.address.SipUri;
import gov.nist.javax.sip.header.CSeq;
import gov.nist.javax.sip.header.Contact;
import gov.nist.javax.sip.header.From;
import gov.nist.javax.sip.header.Subject;
import gov.nist.javax.sip.header.To;
import gov.nist.javax.sip.header.Via;
import gov.nist.javax.sip.message.SIPRequest;
import gov.nist.javax.sip.parser.StringMsgParser;
import org.junit.jupiter.api.Test;

import javax.sip.SipFactory;
import javax.sip.address.Address;
import javax.sip.address.AddressFactory;
import javax.sip.header.ContactHeader;
import javax.sip.header.HeaderFactory;
import javax.sip.message.Request;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;

import static com.mqttsnet.thinglinks.video.gb28181.service.talk.TalkInviteRequestValidator.ValidationError.INVALID_CALL_ID;
import static com.mqttsnet.thinglinks.video.gb28181.service.talk.TalkInviteRequestValidator.ValidationError.INVALID_CONTACT;
import static com.mqttsnet.thinglinks.video.gb28181.service.talk.TalkInviteRequestValidator.ValidationError.INVALID_CSEQ;
import static com.mqttsnet.thinglinks.video.gb28181.service.talk.TalkInviteRequestValidator.ValidationError.INVALID_FROM;
import static com.mqttsnet.thinglinks.video.gb28181.service.talk.TalkInviteRequestValidator.ValidationError.INVALID_LOCAL_CONFIG;
import static com.mqttsnet.thinglinks.video.gb28181.service.talk.TalkInviteRequestValidator.ValidationError.INVALID_REQUEST_URI;
import static com.mqttsnet.thinglinks.video.gb28181.service.talk.TalkInviteRequestValidator.ValidationError.INVALID_SDP_IDENTITY;
import static com.mqttsnet.thinglinks.video.gb28181.service.talk.TalkInviteRequestValidator.ValidationError.INVALID_SUBJECT;
import static com.mqttsnet.thinglinks.video.gb28181.service.talk.TalkInviteRequestValidator.ValidationError.INVALID_TO;
import static com.mqttsnet.thinglinks.video.gb28181.service.talk.TalkInviteRequestValidator.ValidationError.INVALID_TRANSPORT_PEER;
import static com.mqttsnet.thinglinks.video.gb28181.service.talk.TalkInviteRequestValidator.ValidationError.NOT_INITIAL_INVITE;
import static com.mqttsnet.thinglinks.video.gb28181.service.talk.TalkInviteRequestValidator.ValidationError.UNSUPPORTED_ROUTE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class TalkInviteRequestValidatorTest {

    private static final String DEVICE_ID = "34020000001370000001";
    private static final String CHANNEL_ID = "34020000001370000002";
    private static final String LOCAL_ID = "34020000002000000001";
    private static final String DEVICE_HOST = "198.51.100.27";
    private static final int DEVICE_PORT = 5090;
    private static final String LOCAL_HOST = "198.51.100.8";
    private static final int LOCAL_PORT = 5060;
    private static final String PEER_SSRC = "0200000017";

    private final TalkInviteRequestValidator validator = new TalkInviteRequestValidator();
    private final TalkInviteSdpParser sdpParser = new TalkInviteSdpParser();
    private final ContactConstructionBoundary responder = new ContactConstructionBoundary();

    @Test
    void validatesDirectIpv4InviteAndReturnsOnlyNormalizedBindingValues() throws Exception {
        SIPRequest request = validIpv4Request();

        TalkInviteRequestValidator.ValidatedTalkInviteBinding binding = validate(request);

        assertEquals("talk-call-1@camera", binding.callId());
        assertEquals("device-tag-1", binding.fromTag());
        assertEquals("generated-local-tag", binding.localToTag());
        assertEquals(1L, binding.cseq());
        assertEquals(DEVICE_ID, binding.deviceId());
        assertEquals(CHANNEL_ID, binding.channelId());
        assertEquals(DEVICE_HOST, binding.remoteSipHost());
        assertEquals(DEVICE_PORT, binding.remoteSipPort());
        assertEquals("udp", binding.remoteSipTransport());
        assertEquals(DEVICE_HOST, binding.remoteRtpHost());
        assertEquals(15_062, binding.remoteRtpPort());
        assertEquals(8, binding.payloadType());
        assertEquals(PEER_SSRC, binding.peerSsrc());
        assertEquals(LOCAL_ID, binding.requestUriUser());
        assertEquals(LOCAL_HOST, binding.requestUriHost());
        assertEquals(LOCAL_PORT, binding.requestUriPort());
        assertEquals("3402000000", binding.localSipDomain());
        assertEquals("udp", binding.localSipTransport());
    }

    @Test
    void freezesFourDistinctDialogUriRolesWithoutReplacingFromOrToDomains() throws Exception {
        TalkInviteRequestValidator.ValidatedTalkInviteBinding binding = validate(validIpv4Request());

        assertEquals("sip:" + DEVICE_ID + '@' + DEVICE_HOST + ":5090;transport=udp",
                binding.remoteContactUri());
        assertEquals("sip:" + DEVICE_ID + "@3402000000", binding.remoteFromUri());
        assertEquals("sip:" + LOCAL_ID + "@3402000000", binding.localToUri());
        assertEquals("sip:" + LOCAL_ID + '@' + LOCAL_HOST + ":5060;transport=udp",
                binding.localContactUri());
    }

    @Test
    void freezesResponderFallbackLocalContactWhenRequestUriOmitsItsPort() throws Exception {
        SIPRequest request = parseInvite(DEVICE_HOST, LOCAL_HOST, validIpv4Sdp(true),
                canonicalSubject(), "UDP");
        request.setRequestURI(SipFactory.getInstance().createAddressFactory()
                .createSipURI(LOCAL_ID, LOCAL_HOST));
        attachPacketPeer(request, DEVICE_HOST, DEVICE_PORT);

        TalkInviteRequestValidator.ValidatedTalkInviteBinding binding = validate(request);

        assertEquals("sip:" + LOCAL_ID + '@' + LOCAL_HOST + ":5060",
                binding.localContactUri());
    }

    @Test
    void rejectsUnsafeUriRolesBeforeAnyBindingValueCanEscape() throws Exception {
        SIPRequest unsafeFrom = validIpv4Request();
        ((SipUri) ((From) unsafeFrom.getFromHeader()).getAddress().getURI())
                .setMethodParam("INVITE");
        expectError(INVALID_FROM, () -> validate(unsafeFrom));

        SIPRequest unsafeTo = validIpv4Request();
        ((SipUri) ((To) unsafeTo.getToHeader()).getAddress().getURI()).setLrParam();
        expectError(INVALID_TO, () -> validate(unsafeTo));
    }

    @Test
    void rejectsEveryUnsafeUriClassForEveryFrozenDialogRole() throws Exception {
        for (String role : java.util.List.of("from", "to", "contact", "request")) {
            for (String unsafe : java.util.List.of("sips", "password", "header", "maddr", "ttl", "unknown")) {
                SIPRequest request = validIpv4Request();
                applyUnsafeUriMutation(dialogUri(request, role), unsafe);
                TalkInviteRequestValidator.ValidationError expected = switch (role) {
                    case "from" -> INVALID_FROM;
                    case "to" -> INVALID_TO;
                    case "contact" -> INVALID_CONTACT;
                    case "request" -> INVALID_REQUEST_URI;
                    default -> throw new IllegalStateException("unexpected dialog URI role");
                };
                expectError(expected, () -> validate(request));
            }
        }
    }

    @Test
    void frozenLocalContactEqualsResponderConstructionForAllCanonicalRequestShapes()
            throws Exception {
        SIPRequest ipv4Explicit = validIpv4Request();
        assertFrozenContactEqualsResponder(ipv4Explicit, tenantConfig(LOCAL_HOST));

        String ipv6Device = "2001:db8::27";
        String ipv6Local = "2001:db8::8";
        SIPRequest ipv6Explicit = parseInvite(ipv6Device, ipv6Local, validIpv6Sdp(ipv6Device),
                canonicalSubject(), "UDP");
        attachPacketPeer(ipv6Explicit, ipv6Device, DEVICE_PORT);
        assertFrozenContactEqualsResponder(ipv6Explicit, tenantConfig(ipv6Local), ipv6Device);

        SIPRequest ipv4Fallback = validIpv4Request();
        ipv4Fallback.setRequestURI(SipFactory.getInstance().createAddressFactory()
                .createSipURI(LOCAL_ID, LOCAL_HOST));
        assertFrozenContactEqualsResponder(ipv4Fallback, tenantConfig(LOCAL_HOST));

        SIPRequest ipv6Fallback = parseInvite(ipv6Device, ipv6Local, validIpv6Sdp(ipv6Device),
                canonicalSubject(), "UDP");
        ipv6Fallback.setRequestURI(SipFactory.getInstance().createAddressFactory()
                .createSipURI(LOCAL_ID, ipv6Local));
        attachPacketPeer(ipv6Fallback, ipv6Device, DEVICE_PORT);
        assertFrozenContactEqualsResponder(ipv6Fallback, tenantConfig(ipv6Local), ipv6Device);
    }

    @Test
    void rejectsNonSipMethodAndLrForEachFrozenUriRole() throws Exception {
        for (String role : java.util.List.of("from", "to", "contact", "request")) {
            TalkInviteRequestValidator.ValidationError expected = switch (role) {
                case "from" -> INVALID_FROM;
                case "to" -> INVALID_TO;
                case "contact" -> INVALID_CONTACT;
                case "request" -> INVALID_REQUEST_URI;
                default -> throw new IllegalStateException("unexpected dialog URI role");
            };
            for (String unsafe : java.util.List.of("non-sip", "method", "lr")) {
                SIPRequest request = validIpv4Request();
                if ("non-sip".equals(unsafe)) {
                    replaceWithNonSipUri(request, role);
                } else if ("method".equals(unsafe)) {
                    dialogUri(request, role).setMethodParam("INVITE");
                } else {
                    dialogUri(request, role).setLrParam();
                }
                expectError(expected, () -> validate(request));
            }
        }
    }

    @Test
    void validatesIpv6LiteralWithoutDnsOrZoneResolution() throws Exception {
        String deviceHost = "2001:db8::27";
        String localHost = "2001:db8::8";
        SIPRequest request = parseInvite(deviceHost, localHost, validIpv6Sdp(deviceHost),
                canonicalSubject(), "UDP");
        attachPacketPeer(request, deviceHost, DEVICE_PORT);

        TalkInviteRequestValidator.ValidatedTalkInviteBinding binding = validator.validate(
                request,
                null,
                tenantConfig(localHost),
                DEVICE_ID,
                CHANNEL_ID,
                new TalkInviteRequestValidator.RegisteredDeviceEndpoint(
                        deviceHost, DEVICE_PORT, "UDP"),
                new TalkInviteRequestValidator.TransportPeer(deviceHost, DEVICE_PORT, "udp"),
                sdpParser.parse(validIpv6Sdp(deviceHost)));

        assertEquals(deviceHost, binding.remoteSipHost());
        assertEquals(deviceHost, binding.remoteRtpHost());
        assertEquals(localHost, binding.requestUriHost());
        assertEquals("sip:" + DEVICE_ID + "@[" + deviceHost + "]:5090;transport=udp",
                binding.remoteContactUri());
        assertEquals("sip:" + LOCAL_ID + "@[" + localHost + "]:5060;transport=udp",
                binding.localContactUri());
    }

    @Test
    void rejectsNoncanonicalIpv6BeforeItCouldDivergeFromTheResponderContact() throws Exception {
        String deviceHost = "2001:db8::27";
        String canonicalLocalHost = "2001:db8::8";
        String expandedLocalHost = "2001:0DB8:0:0:0:0:0:8";
        SIPRequest expandedRequest = parseInvite(deviceHost, expandedLocalHost,
                validIpv6Sdp(deviceHost), canonicalSubject(), "UDP");
        attachPacketPeer(expandedRequest, deviceHost, DEVICE_PORT);
        expectError(INVALID_REQUEST_URI, () -> validator.validate(expandedRequest, null,
                tenantConfig(expandedLocalHost), DEVICE_ID, CHANNEL_ID,
                new TalkInviteRequestValidator.RegisteredDeviceEndpoint(deviceHost, DEVICE_PORT, "udp"),
                new TalkInviteRequestValidator.TransportPeer(deviceHost, DEVICE_PORT, "udp"),
                sdpParser.parse(validIpv6Sdp(deviceHost))));

        SIPRequest canonicalRequest = parseInvite(deviceHost, canonicalLocalHost,
                validIpv6Sdp(deviceHost), canonicalSubject(), "UDP");
        attachPacketPeer(canonicalRequest, deviceHost, DEVICE_PORT);
        expectError(INVALID_LOCAL_CONFIG, () -> validator.validate(canonicalRequest, null,
                tenantConfig(expandedLocalHost), DEVICE_ID, CHANNEL_ID,
                new TalkInviteRequestValidator.RegisteredDeviceEndpoint(deviceHost, DEVICE_PORT, "udp"),
                new TalkInviteRequestValidator.TransportPeer(deviceHost, DEVICE_PORT, "udp"),
                sdpParser.parse(validIpv6Sdp(deviceHost))));
    }

    @Test
    void acceptsMissingSubjectButNeverUsesItToLocateTheSession() throws Exception {
        SIPRequest request = parseInvite(DEVICE_HOST, LOCAL_HOST, validIpv4Sdp(false), null, "UDP");
        attachPacketPeer(request, DEVICE_HOST, DEVICE_PORT);

        TalkInviteRequestValidator.ValidatedTalkInviteBinding binding = validate(
                request, sdpParser.parse(validIpv4Sdp(false)));

        assertEquals(DEVICE_ID, binding.deviceId());
        assertEquals(CHANNEL_ID, binding.channelId());
        assertNull(binding.peerSsrc());
    }

    @Test
    void acceptsExplicitTrustedPeerWhenSyntheticNistRequestHasNoPacketMetadata() throws Exception {
        SIPRequest request = validIpv4Request();
        request.setPeerPacketSourceAddress(null);
        request.setPeerPacketSourcePort(0);
        request.setRemoteAddress(null);
        request.setRemotePort(0);

        assertEquals(DEVICE_HOST, validate(request).remoteSipHost());
    }

    @Test
    void acceptsNatViaSentByWhileBindingActualPacketReceivedAndRportToRegistration()
            throws Exception {
        SIPRequest request = validIpv4Request();
        Via via = (Via) request.getTopmostViaHeader();
        via.setHost("10.0.0.27");
        via.setPort(5060);
        // jain-sip-ri 1.3.0-91 stores packet address + Via sent-by port in remote*, while
        // peerPacketSource* remains the actual datagram source tuple.
        request.setRemoteAddress(InetAddress.getByName(DEVICE_HOST));
        request.setRemotePort(5060);

        TalkInviteRequestValidator.ValidatedTalkInviteBinding binding = validate(request);

        assertEquals(DEVICE_HOST, binding.remoteSipHost());
        assertEquals(DEVICE_PORT, binding.remoteSipPort());
    }

    @Test
    void rejectsInDialogInviteAndInvalidToHeader() throws Exception {
        SIPRequest tagged = validIpv4Request();
        ((To) tagged.getToHeader()).setTag("existing-dialog");
        expectError(NOT_INITIAL_INVITE,
                () -> validateWithOriginalToTag(tagged, "existing-dialog"));

        SIPRequest afterTrying = validIpv4Request();
        ((To) afterTrying.getToHeader()).setTag("generated-local-tag");
        TalkInviteRequestValidator.ValidatedTalkInviteBinding binding =
                validateWithOriginalToTag(afterTrying, null);
        assertEquals("generated-local-tag", binding.localToTag());

        SIPRequest blankOriginal = validIpv4Request();
        assertEquals("generated-local-tag",
                validateWithOriginalToTag(blankOriginal, "  ").localToTag());

        SIPRequest missingGeneratedTag = validIpv4Request();
        ((To) missingGeneratedTag.getToHeader()).removeParameter("tag");
        expectError(INVALID_TO,
                () -> validateWithOriginalToTag(missingGeneratedTag, null));

        SIPRequest oversizedGeneratedTag = validIpv4Request();
        ((To) oversizedGeneratedTag.getToHeader()).setTag("t".repeat(129));
        expectError(INVALID_TO,
                () -> validateWithOriginalToTag(oversizedGeneratedTag, null));

        SIPRequest missingTo = validIpv4Request();
        missingTo.removeHeader(To.NAME);
        expectError(INVALID_TO, () -> validate(missingTo));
    }

    @Test
    void rejectsMissingOrOversizedCallId() throws Exception {
        SIPRequest missing = validIpv4Request();
        missing.removeHeader("Call-ID");
        expectError(INVALID_CALL_ID, () -> validate(missing));

        SIPRequest oversized = validIpv4Request();
        oversized.getCallIdHeader().setCallId("a".repeat(257));
        expectError(INVALID_CALL_ID, () -> validate(oversized));

    }

    @Test
    void rejectsNonInviteOrNonPositiveCseq() throws Exception {
        SIPRequest wrongMethod = validIpv4Request();
        ((CSeq) wrongMethod.getCSeqHeader()).setMethod(Request.MESSAGE);
        expectError(INVALID_CSEQ, () -> validate(wrongMethod));

        SIPRequest zero = validIpv4Request();
        ((CSeq) zero.getCSeqHeader()).setSeqNumber(0);
        expectError(INVALID_CSEQ, () -> validate(zero));

        SIPRequest requestMethod = validIpv4Request();
        requestMethod.setMethod(Request.MESSAGE);
        expectError(NOT_INITIAL_INVITE, () -> validate(requestMethod));
    }

    @Test
    void rejectsWrongFromIdentityMissingTagAndUnicodeIdentity() throws Exception {
        SIPRequest wrongUser = validIpv4Request();
        fromUri(wrongUser).setUser("34020000001370009999");
        expectError(INVALID_FROM, () -> validate(wrongUser));

        SIPRequest missingTag = validIpv4Request();
        ((From) missingTag.getFromHeader()).removeParameter("tag");
        expectError(INVALID_FROM, () -> validate(missingTag));

        SIPRequest oversizedTag = validIpv4Request();
        ((From) oversizedTag.getFromHeader()).setTag("t".repeat(129));
        expectError(INVALID_FROM, () -> validate(oversizedTag));

        SIPRequest unicode = validIpv4Request();
        fromUri(unicode).setUser("３４０２００００００１３７００００００１");
        expectError(INVALID_FROM, () -> validate(unicode));
    }

    @Test
    void rejectsRequestUriWithWrongLocalIdentityUnsafeHostOrWrongPort() throws Exception {
        SIPRequest wrongUser = validIpv4Request();
        requestUri(wrongUser).setUser("34020000002000009999");
        expectError(INVALID_REQUEST_URI, () -> validate(wrongUser));

        SIPRequest dns = validIpv4Request();
        requestUri(dns).setHost("sip.example.invalid");
        expectError(INVALID_REQUEST_URI, () -> validate(dns));

        SIPRequest loopback = validIpv4Request();
        requestUri(loopback).setHost("127.0.0.1");
        expectError(INVALID_REQUEST_URI, () -> validate(loopback));

        SIPRequest wrongPort = validIpv4Request();
        requestUri(wrongPort).setPort(5070);
        expectError(INVALID_REQUEST_URI, () -> validate(wrongPort));

        SIPRequest invalidDomainRequest = validIpv4Request();
        TenantSipConfig invalidDomain = tenantConfig(LOCAL_HOST);
        invalidDomain.setDomain("３４０２００００００");
        expectError(INVALID_LOCAL_CONFIG, () -> validator.validate(
                invalidDomainRequest, null, invalidDomain, DEVICE_ID, CHANNEL_ID,
                registeredEndpoint(), trustedPeer(), parseRequestSdp(invalidDomainRequest)));
    }

    @Test
    void rejectsRouteAndRecordRouteBecausePhaseOneSupportsDirectSipOnly() throws Exception {
        AddressFactory addresses = SipFactory.getInstance().createAddressFactory();
        HeaderFactory headers = SipFactory.getInstance().createHeaderFactory();
        Address proxy = addresses.createAddress("<sip:proxy@192.0.2.44:5060;lr>");

        SIPRequest routed = validIpv4Request();
        routed.addHeader(headers.createRouteHeader(proxy));
        expectError(UNSUPPORTED_ROUTE, () -> validate(routed));

        SIPRequest recordRouted = validIpv4Request();
        recordRouted.addHeader(headers.createRecordRouteHeader(proxy));
        expectError(UNSUPPORTED_ROUTE, () -> validate(recordRouted));
    }

    @Test
    void requiresExactlyOneDirectContactWithDeviceIdentity() throws Exception {
        SIPRequest missing = validIpv4Request();
        missing.removeHeader(ContactHeader.NAME);
        expectError(INVALID_CONTACT, () -> validate(missing));

        SIPRequest duplicate = validIpv4Request();
        duplicate.addHeader(contact(DEVICE_ID, DEVICE_HOST, DEVICE_PORT, "udp"));
        expectError(INVALID_CONTACT, () -> validate(duplicate));

        SIPRequest wrongUser = validIpv4Request();
        contactUri(wrongUser).setUser("34020000001370009999");
        expectError(INVALID_CONTACT, () -> validate(wrongUser));
    }

    @Test
    void rejectsContactDnsUnsafeHostWrongPortAndWrongTransport() throws Exception {
        SIPRequest dns = validIpv4Request();
        contactUri(dns).setHost("camera.example.invalid");
        expectError(INVALID_CONTACT, () -> validate(dns));

        SIPRequest multicast = validIpv4Request();
        contactUri(multicast).setHost("239.1.2.3");
        expectError(INVALID_CONTACT, () -> validate(multicast));

        SIPRequest wrongHost = validIpv4Request();
        contactUri(wrongHost).setHost("198.51.100.99");
        expectError(INVALID_CONTACT, () -> validate(wrongHost));

        SIPRequest wrongPort = validIpv4Request();
        contactUri(wrongPort).setPort(5091);
        expectError(INVALID_CONTACT, () -> validate(wrongPort));

        SIPRequest wrongTransport = validIpv4Request();
        contactUri(wrongTransport).setTransportParam("tcp");
        expectError(INVALID_CONTACT, () -> validate(wrongTransport));
    }

    @Test
    void rejectsUnsafeViaAndSpoofedReceivedRportOrTransport() throws Exception {
        SIPRequest unsafeSentBy = validIpv4Request();
        ((Via) unsafeSentBy.getTopmostViaHeader()).setHost("127.0.0.1");
        expectError(INVALID_TRANSPORT_PEER, () -> validate(unsafeSentBy));

        SIPRequest receivedSpoof = validIpv4Request();
        ((Via) receivedSpoof.getTopmostViaHeader()).setReceived("198.51.100.99");
        expectError(INVALID_TRANSPORT_PEER, () -> validate(receivedSpoof));

        SIPRequest portSpoof = validIpv4Request();
        ((Via) portSpoof.getTopmostViaHeader()).setParameter("rport", "5091");
        expectError(INVALID_TRANSPORT_PEER, () -> validate(portSpoof));

        SIPRequest transportSpoof = validIpv4Request();
        ((Via) transportSpoof.getTopmostViaHeader()).setTransport("TCP");
        expectError(INVALID_TRANSPORT_PEER, () -> validate(transportSpoof));
    }

    @Test
    void rejectsMismatchBetweenActualPacketSourceAndCallerProvidedTrustedPeer() throws Exception {
        SIPRequest request = validIpv4Request();
        attachPacketPeer(request, "198.51.100.99", DEVICE_PORT);

        expectError(INVALID_TRANSPORT_PEER, () -> validate(request));

        SIPRequest remoteRequest = validIpv4Request();
        remoteRequest.setRemoteAddress(InetAddress.getByName("198.51.100.99"));
        expectError(INVALID_TRANSPORT_PEER, () -> validate(remoteRequest));

        SIPRequest remotePort = validIpv4Request();
        remotePort.setRemotePort(5091);
        expectError(INVALID_TRANSPORT_PEER, () -> validate(remotePort));
    }

    @Test
    void rejectsRegisteredOrTrustedPeerDnsZoneLoopbackPortAndTransport() throws Exception {
        SIPRequest request = validIpv4Request();
        TalkInviteSdpParser.ParsedTalkInviteSdp sdp = parseRequestSdp(request);

        expectError(INVALID_TRANSPORT_PEER, () -> validator.validate(request, null,
                tenantConfig(LOCAL_HOST),
                DEVICE_ID, CHANNEL_ID,
                new TalkInviteRequestValidator.RegisteredDeviceEndpoint(
                        "camera.example.invalid", DEVICE_PORT, "udp"),
                trustedPeer(), sdp));
        expectError(INVALID_TRANSPORT_PEER, () -> validator.validate(request, null,
                tenantConfig(LOCAL_HOST),
                DEVICE_ID, CHANNEL_ID,
                registeredEndpoint(),
                new TalkInviteRequestValidator.TransportPeer("fe80::1%en0", DEVICE_PORT, "udp"), sdp));
        expectError(INVALID_TRANSPORT_PEER, () -> validator.validate(request, null,
                tenantConfig(LOCAL_HOST),
                DEVICE_ID, CHANNEL_ID,
                registeredEndpoint(),
                new TalkInviteRequestValidator.TransportPeer("127.0.0.1", DEVICE_PORT, "udp"), sdp));
        expectError(INVALID_TRANSPORT_PEER, () -> validator.validate(request, null,
                tenantConfig(LOCAL_HOST),
                DEVICE_ID, CHANNEL_ID,
                registeredEndpoint(),
                new TalkInviteRequestValidator.TransportPeer(DEVICE_HOST, 5091, "udp"), sdp));
        expectError(INVALID_TRANSPORT_PEER, () -> validator.validate(request, null,
                tenantConfig(LOCAL_HOST),
                DEVICE_ID, CHANNEL_ID,
                registeredEndpoint(),
                new TalkInviteRequestValidator.TransportPeer(DEVICE_HOST, DEVICE_PORT, "tcp"), sdp));
    }

    @Test
    void rejectsSdpOriginAndReflectionTargetMismatch() throws Exception {
        SIPRequest request = validIpv4Request();

        TalkInviteSdpParser.ParsedTalkInviteSdp wrongOrigin = sdpParser.parse(
                validIpv4Sdp(true).replace(DEVICE_ID, "34020000001370009999"));
        expectError(INVALID_SDP_IDENTITY, () -> validate(request, wrongOrigin));

        TalkInviteSdpParser.ParsedTalkInviteSdp reflectionTarget = sdpParser.parse(
                validIpv4Sdp(true).replace(DEVICE_HOST, "198.51.100.99"));
        expectError(INVALID_SDP_IDENTITY, () -> validate(request, reflectionTarget));

        TalkInviteSdpParser.ParsedTalkInviteSdp unsafeTarget =
                new TalkInviteSdpParser.ParsedTalkInviteSdp(
                        DEVICE_ID, "127.0.0.1", 15_062, 8,
                        TalkInviteSdpParser.Direction.RECVONLY, PEER_SSRC);
        expectError(INVALID_SDP_IDENTITY, () -> validate(request, unsafeTarget));
    }

    @Test
    void rejectsNonCanonicalSubjectWrongChannelLocalIdentityAndSsrcMismatch() throws Exception {
        assertInvalidSubject(CHANNEL_ID + ":" + PEER_SSRC + "," + LOCAL_ID + ":0,extra:0");
        assertInvalidSubject(CHANNEL_ID + ":" + PEER_SSRC + ":" + LOCAL_ID + ":0");
        assertInvalidSubject("34020000001370009999:" + PEER_SSRC + "," + LOCAL_ID + ":0");
        assertInvalidSubject(CHANNEL_ID + ":" + PEER_SSRC + ",34020000002000009999:0");
        assertInvalidSubject(CHANNEL_ID + ":0200000099," + LOCAL_ID + ":0");
        assertInvalidSubject(CHANNEL_ID + ":1200000017," + LOCAL_ID + ":0");
        assertInvalidSubject(CHANNEL_ID + ":０２００００００１７," + LOCAL_ID + ":0");
        assertInvalidSubject(CHANNEL_ID + ":" + PEER_SSRC + "," + LOCAL_ID + ":０");
        assertInvalidSubject(CHANNEL_ID + ":" + PEER_SSRC + "," + DEVICE_ID + ":0");
    }

    @Test
    void rejectsSubjectControlCharactersAndExcessLengthWithoutEchoingInput() throws Exception {
        assertInvalidSubject(canonicalSubject() + "\r\nX-Evil: true");
        assertInvalidSubject(canonicalSubject() + "\u0000");
        assertInvalidSubject("9".repeat(257));

        TalkInviteRequestValidator.TalkInviteValidationException failure = assertThrows(
                TalkInviteRequestValidator.TalkInviteValidationException.class,
                () -> {
                    SIPRequest request = validIpv4Request();
                    setSubject(request, canonicalSubject() + "\r\nsecret-value");
                    validate(request);
                });
        assertEquals(INVALID_SUBJECT, failure.error());
        assertEquals(INVALID_SUBJECT.reason(), failure.getMessage());
        assertEquals(488, failure.statusCode());
    }

    private TalkInviteRequestValidator.ValidatedTalkInviteBinding validate(SIPRequest request) {
        return validate(request, null, parseRequestSdp(request));
    }

    private TalkInviteRequestValidator.ValidatedTalkInviteBinding validate(
            SIPRequest request, TalkInviteSdpParser.ParsedTalkInviteSdp sdp) {
        return validate(request, null, sdp);
    }

    private TalkInviteRequestValidator.ValidatedTalkInviteBinding validateWithOriginalToTag(
            SIPRequest request, String originalToTag) {
        return validate(request, originalToTag, parseRequestSdp(request));
    }

    private TalkInviteRequestValidator.ValidatedTalkInviteBinding validate(
            SIPRequest request,
            String originalToTag,
            TalkInviteSdpParser.ParsedTalkInviteSdp sdp) {
        return validator.validate(request, originalToTag,
                tenantConfig(LOCAL_HOST), DEVICE_ID, CHANNEL_ID,
                registeredEndpoint(), trustedPeer(), sdp);
    }

    private void assertInvalidSubject(String subject) throws Exception {
        SIPRequest request = validIpv4Request();
        setSubject(request, subject);
        expectError(INVALID_SUBJECT, () -> validate(request));
    }

    private static void setSubject(SIPRequest request, String value) throws Exception {
        Subject subject = new Subject();
        subject.setSubject(value);
        request.setHeader(subject);
    }

    private static SipUri requestUri(SIPRequest request) {
        return (SipUri) request.getRequestURI();
    }

    private static SipUri fromUri(SIPRequest request) {
        return (SipUri) ((From) request.getFromHeader()).getAddress().getURI();
    }

    private static SipUri contactUri(SIPRequest request) {
        return (SipUri) ((Contact) request.getHeader(ContactHeader.NAME)).getAddress().getURI();
    }

    private static ContactHeader contact(String user, String host, int port, String transport)
            throws Exception {
        AddressFactory addresses = SipFactory.getInstance().createAddressFactory();
        HeaderFactory headers = SipFactory.getInstance().createHeaderFactory();
        javax.sip.address.SipURI uri = addresses.createSipURI(user, host);
        uri.setPort(port);
        uri.setTransportParam(transport);
        return headers.createContactHeader(addresses.createAddress(uri));
    }

    private SIPRequest validIpv4Request() throws Exception {
        SIPRequest request = parseInvite(DEVICE_HOST, LOCAL_HOST, validIpv4Sdp(true),
                canonicalSubject(), "UDP");
        attachPacketPeer(request, DEVICE_HOST, DEVICE_PORT);
        return request;
    }

    private SIPRequest parseInvite(String deviceHost,
                                   String localHost,
                                   String sdp,
                                   String subject,
                                   String transport) throws Exception {
        String bracketedDevice = bracketIpv6(deviceHost);
        String bracketedLocal = bracketIpv6(localHost);
        StringBuilder wire = new StringBuilder()
                .append("INVITE sip:").append(LOCAL_ID).append('@').append(bracketedLocal)
                .append(':').append(LOCAL_PORT).append(";transport=udp SIP/2.0\r\n")
                .append("Via: SIP/2.0/").append(transport).append(' ').append(bracketedDevice)
                .append(':').append(DEVICE_PORT)
                .append(";branch=z9hG4bK-talk-1;received=").append(deviceHost)
                .append(";rport=").append(DEVICE_PORT).append("\r\n")
                .append("Max-Forwards: 70\r\n")
                .append("From: <sip:").append(DEVICE_ID).append("@3402000000>;tag=device-tag-1\r\n")
                .append("To: <sip:").append(LOCAL_ID).append("@3402000000>\r\n")
                .append("Call-ID: talk-call-1@camera\r\n")
                .append("CSeq: 1 INVITE\r\n")
                .append("Contact: <sip:").append(DEVICE_ID).append('@').append(bracketedDevice)
                .append(':').append(DEVICE_PORT).append(";transport=udp>\r\n");
        if (subject != null) {
            wire.append("Subject: ").append(subject).append("\r\n");
        }
        byte[] body = sdp.getBytes(StandardCharsets.US_ASCII);
        wire.append("Content-Type: application/sdp\r\n")
                .append("Content-Length: ").append(body.length).append("\r\n\r\n")
                .append(sdp);
        SIPRequest request = (SIPRequest) new StringMsgParser().parseSIPMessage(
                wire.toString().getBytes(StandardCharsets.US_ASCII), true, true, null);
        // InviteRequestProcessor snapshots the absent inbound tag, then responseAck(100) mutates
        // this same request with the local dialog tag before async validation runs.
        ((To) request.getToHeader()).setTag("generated-local-tag");
        return request;
    }

    private static String bracketIpv6(String host) {
        return host.indexOf(':') >= 0 ? '[' + host + ']' : host;
    }

    private static void attachPacketPeer(SIPRequest request, String host, int port) throws Exception {
        InetAddress address = InetAddress.getByName(host);
        request.setRemoteAddress(address);
        request.setRemotePort(port);
        request.setPeerPacketSourceAddress(address);
        request.setPeerPacketSourcePort(port);
    }

    private static SipUri dialogUri(SIPRequest request, String role) {
        return switch (role) {
            case "from" -> (SipUri) ((From) request.getFromHeader()).getAddress().getURI();
            case "to" -> (SipUri) ((To) request.getToHeader()).getAddress().getURI();
            case "contact" -> (SipUri) ((Contact) request.getContactHeader()).getAddress().getURI();
            case "request" -> (SipUri) request.getRequestURI();
            default -> throw new IllegalArgumentException("unknown dialog URI role");
        };
    }

    private static void applyUnsafeUriMutation(SipUri uri, String unsafe) throws Exception {
        switch (unsafe) {
            case "sips" -> uri.setScheme("sips");
            case "password" -> uri.setUserPassword("synthetic-password");
            case "header" -> uri.setHeader("x-synthetic", "1");
            case "maddr" -> uri.setMAddrParam("198.51.100.77");
            case "ttl" -> uri.setTTLParam(1);
            case "unknown" -> uri.setParameter("synthetic", "1");
            default -> throw new IllegalArgumentException("unknown unsafe URI mutation");
        }
    }

    private static void replaceWithNonSipUri(SIPRequest request, String role) throws Exception {
        javax.sip.address.URI generic = SipFactory.getInstance().createAddressFactory()
                .createURI("tel:123456789");
        switch (role) {
            case "from" -> ((From) request.getFromHeader()).getAddress().setURI(generic);
            case "to" -> ((To) request.getToHeader()).getAddress().setURI(generic);
            case "contact" -> ((Contact) request.getContactHeader()).getAddress().setURI(generic);
            case "request" -> request.setRequestURI(generic);
            default -> throw new IllegalArgumentException("unknown dialog URI role");
        }
    }

    private void assertFrozenContactEqualsResponder(SIPRequest request,
                                                     TenantSipConfig config) throws Exception {
        assertFrozenContactEqualsResponder(request, config, DEVICE_HOST);
    }

    private void assertFrozenContactEqualsResponder(SIPRequest request,
                                                     TenantSipConfig config,
                                                     String deviceHost) throws Exception {
        TalkInviteRequestValidator.ValidatedTalkInviteBinding binding = validator.validate(request,
                null, config, DEVICE_ID, CHANNEL_ID,
                new TalkInviteRequestValidator.RegisteredDeviceEndpoint(
                        deviceHost, DEVICE_PORT, "udp"),
                new TalkInviteRequestValidator.TransportPeer(deviceHost, DEVICE_PORT, "udp"),
                sdpParser.parse(new String(request.getRawContent(), StandardCharsets.US_ASCII)));
        assertEquals(binding.localContactUri(), responder.copyResponseContact(request, config).toString());
    }

    private TalkInviteSdpParser.ParsedTalkInviteSdp parseRequestSdp(SIPRequest request) {
        return sdpParser.parse(new String(request.getRawContent(), StandardCharsets.US_ASCII));
    }

    private static String validIpv4Sdp(boolean includeSsrc) {
        return String.join("\r\n",
                "v=0",
                "o=" + DEVICE_ID + " 1 1 IN IP4 " + DEVICE_HOST,
                "s=Play",
                "c=IN IP4 " + DEVICE_HOST,
                "t=0 0",
                "m=audio 15062 RTP/AVP 8",
                "a=recvonly",
                "a=rtpmap:8 PCMA/8000",
                includeSsrc ? "y=" + PEER_SSRC : nullSafeLine(),
                "f=v/////a/1/8/1",
                "").replace("\r\n" + nullSafeLine() + "\r\n", "\r\n");
    }

    private static String validIpv6Sdp(String host) {
        return String.join("\r\n",
                "v=0",
                "o=" + DEVICE_ID + " 1 1 IN IP6 " + host,
                "s=Play",
                "c=IN IP6 " + host,
                "t=0 0",
                "m=audio 15062 RTP/AVP 8",
                "a=recvonly",
                "a=rtpmap:8 PCMA/8000",
                "y=" + PEER_SSRC,
                "f=v/////a/1/8/1",
                "");
    }

    private static String nullSafeLine() {
        return "__ABSENT__";
    }

    private static String canonicalSubject() {
        return CHANNEL_ID + ':' + PEER_SSRC + ',' + LOCAL_ID + ":0";
    }

    private static TenantSipConfig tenantConfig(String localHost) {
        return TenantSipConfig.builder()
                .sipId(LOCAL_ID)
                .domain("3402000000")
                .host(localHost)
                .port(LOCAL_PORT)
                .build();
    }

    private static TalkInviteRequestValidator.RegisteredDeviceEndpoint registeredEndpoint() {
        return new TalkInviteRequestValidator.RegisteredDeviceEndpoint(
                DEVICE_HOST, DEVICE_PORT, "UDP");
    }

    private static TalkInviteRequestValidator.TransportPeer trustedPeer() {
        return new TalkInviteRequestValidator.TransportPeer(
                DEVICE_HOST, DEVICE_PORT, "udp");
    }

    private static void expectError(TalkInviteRequestValidator.ValidationError expected,
                                    ThrowingCall call) {
        TalkInviteRequestValidator.TalkInviteValidationException failure = assertThrows(
                TalkInviteRequestValidator.TalkInviteValidationException.class,
                call::run);
        assertEquals(expected, failure.error());
        assertEquals(expected.reason(), failure.getMessage());
        assertEquals(488, failure.statusCode());
    }

    @FunctionalInterface
    private interface ThrowingCall {
        void run() throws Exception;
    }

    private static final class ContactConstructionBoundary extends SIPRequestProcessorParent {
        private SipUri copyResponseContact(SIPRequest request, TenantSipConfig config) throws Exception {
            return (SipUri) copyContactUri(resolveSdpResponseUri(request, config));
        }
    }
}
