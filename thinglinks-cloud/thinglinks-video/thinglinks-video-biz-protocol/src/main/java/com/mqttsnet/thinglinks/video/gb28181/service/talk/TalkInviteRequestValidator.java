package com.mqttsnet.thinglinks.video.gb28181.service.talk;

import cn.hutool.core.util.StrUtil;
import com.google.common.net.InetAddresses;
import com.mqttsnet.thinglinks.video.cache.TenantSipConfig;
import com.mqttsnet.thinglinks.video.gb28181.service.talk.TalkInviteSdpParser.ParsedTalkInviteSdp;
import com.mqttsnet.thinglinks.video.utils.gb28181.DirectSipUriNormalizer;
import gov.nist.javax.sip.message.SIPRequest;
import org.springframework.stereotype.Component;

import javax.sip.address.SipURI;
import javax.sip.header.CSeqHeader;
import javax.sip.header.CallIdHeader;
import javax.sip.header.ContactHeader;
import javax.sip.header.FromHeader;
import javax.sip.header.Header;
import javax.sip.header.RecordRouteHeader;
import javax.sip.header.RouteHeader;
import javax.sip.header.SubjectHeader;
import javax.sip.header.ToHeader;
import javax.sip.message.Request;
import javax.sip.message.Response;
import java.net.InetAddress;
import java.util.Iterator;
import java.util.Locale;
import java.util.Objects;

/**
 * Pure fail-closed validation for a device-initiated GB28181 talk INVITE.
 *
 * <p>This validator intentionally implements the phase-one RFC 3261 direct-UAC boundary (Sections
 * 8.1.1.8 and 20.30): no Route/Record-Route proxy path is accepted, and the Contact, registered
 * device endpoint, actual packet peer and SDP RTP address must all bind to the same IP literal. It
 * performs no DNS or other I/O and does not locate or mutate an audio session.</p>
 *
 * <p>A caller-provided {@link TransportPeer} is mandatory because a synthetically parsed NIST
 * {@link SIPRequest} does not necessarily carry packet-source metadata. When NIST metadata is
 * present it is cross-checked; it is never preferred over or substituted for the trusted peer
 * supplied by the transport boundary.</p>
 */
@Component
public class TalkInviteRequestValidator {

    private static final int DEFAULT_SIP_PORT = 5060;
    private static final int MAX_ID_LENGTH = 32;
    private static final int MAX_CALL_ID_LENGTH = 256;
    private static final int MAX_TAG_LENGTH = 128;
    private static final int MAX_SUBJECT_LENGTH = 256;
    private static final int MIN_RTP_PORT = 1024;
    private static final int MAX_PORT = 65_535;

    /**
     * Validates one already-parsed SDP offer and its containing SIP request.
     *
     * @param request inbound NIST SIP request; packet metadata is optional but verified if present
     * @param originalToTag To-tag captured before the mandatory 100 Trying response mutates request
     * @param tenantConfig authoritative local SIP identity
     * @param expectedDeviceId device selected by the waiting talk session
     * @param expectedChannelId channel selected by the waiting talk session
     * @param registeredEndpoint endpoint persisted by the successful device registration
     * @param transportPeer trusted packet source supplied by the transport boundary
     * @param sdp strict result produced by {@link TalkInviteSdpParser}
     * @return only normalized immutable values suitable for a later resource binding
     * @throws TalkInviteValidationException with SIP 488 and a stable error when validation fails
     */
    public ValidatedTalkInviteBinding validate(SIPRequest request,
                                                String originalToTag,
                                                TenantSipConfig tenantConfig,
                                                String expectedDeviceId,
                                                String expectedChannelId,
                                                RegisteredDeviceEndpoint registeredEndpoint,
                                                TransportPeer transportPeer,
                                                ParsedTalkInviteSdp sdp) {
        requireIdentity(expectedDeviceId, ValidationError.INVALID_EXPECTED_IDENTITY);
        requireIdentity(expectedChannelId, ValidationError.INVALID_EXPECTED_IDENTITY);
        if (tenantConfig == null) {
            throw invalid(ValidationError.INVALID_LOCAL_CONFIG);
        }
        String localSipId = requireIdentity(
                tenantConfig.getSipId(), ValidationError.INVALID_LOCAL_CONFIG);
        String localSipDomain = requireIdentity(
                tenantConfig.getDomain(), ValidationError.INVALID_LOCAL_CONFIG);

        if (request == null || !Request.INVITE.equals(request.getMethod())) {
            throw invalid(ValidationError.NOT_INITIAL_INVITE);
        }
        SipTransportPeerValidator.ValidatedPeer peer;
        try {
            peer = SipTransportPeerValidator.validate(request,
                    registeredEndpoint == null ? null : new SipTransportPeerValidator.Endpoint(
                            registeredEndpoint.host(), registeredEndpoint.port(),
                            registeredEndpoint.transport()),
                    transportPeer == null ? null : new SipTransportPeerValidator.TransportPeer(
                            transportPeer.host(), transportPeer.port(), transportPeer.transport()));
        } catch (SipTransportPeerValidator.InvalidTransportPeerException invalidPeer) {
            throw invalid(ValidationError.INVALID_TRANSPORT_PEER);
        }

        ToHeader to = requireExactlyOne(request, ToHeader.NAME, ToHeader.class,
                ValidationError.INVALID_TO);
        // SIPRequestProcessorParent.responseAck(100) adds the local To-tag to this same request.
        // Only the pre-response snapshot can distinguish an initial INVITE from a re-INVITE.
        if (StrUtil.isNotBlank(originalToTag)) {
            throw invalid(ValidationError.NOT_INITIAL_INVITE);
        }
        String localToUri = requireDialogUri(to, localSipId, ValidationError.INVALID_TO);
        String localToTag = to.getTag();
        if (!isBoundedVisibleAscii(localToTag, MAX_TAG_LENGTH)) {
            throw invalid(ValidationError.INVALID_TO);
        }

        String callId = requireCallId(request);
        long cseq = requireCseq(request);
        ValidatedFrom from = requireFrom(request, expectedDeviceId);
        LocalRequestTarget localTarget = requireLocalRequestTarget(
                request, tenantConfig, localSipId, peer.transport());

        if (request.hasHeader(RouteHeader.NAME) || request.hasHeader(RecordRouteHeader.NAME)) {
            throw invalid(ValidationError.UNSUPPORTED_ROUTE);
        }

        RemoteSipTarget contact = requireDirectContact(request, expectedDeviceId, peer);
        ValidatedSdpTarget rtp = requireSdpBinding(sdp, expectedDeviceId, peer.host());
        String peerSsrc = validateOptionalSubject(
                request, expectedChannelId, localSipId, rtp.peerSsrc());

        return new ValidatedTalkInviteBinding(
                callId,
                from.tag(),
                localToTag,
                contact.uri(),
                from.uri(),
                localToUri,
                localTarget.localContactUri(),
                cseq,
                expectedDeviceId,
                expectedChannelId,
                contact.host(),
                contact.port(),
                contact.transport(),
                rtp.host(),
                rtp.port(),
                rtp.payloadType(),
                peerSsrc,
                localSipId,
                localTarget.host(),
                localTarget.port(),
                localSipDomain,
                peer.transport());
    }

    private static String requireCallId(SIPRequest request) {
        CallIdHeader header = requireExactlyOne(request, CallIdHeader.NAME, CallIdHeader.class,
                ValidationError.INVALID_CALL_ID);
        String value = header.getCallId();
        if (!isBoundedVisibleAscii(value, MAX_CALL_ID_LENGTH)) {
            throw invalid(ValidationError.INVALID_CALL_ID);
        }
        return value;
    }

    private static long requireCseq(SIPRequest request) {
        CSeqHeader header = requireExactlyOne(request, CSeqHeader.NAME, CSeqHeader.class,
                ValidationError.INVALID_CSEQ);
        if (header.getSeqNumber() <= 0 || !Request.INVITE.equals(header.getMethod())) {
            throw invalid(ValidationError.INVALID_CSEQ);
        }
        return header.getSeqNumber();
    }

    private static ValidatedFrom requireFrom(SIPRequest request, String expectedDeviceId) {
        FromHeader header = requireExactlyOne(request, FromHeader.NAME, FromHeader.class,
                ValidationError.INVALID_FROM);
        String uri = requireDialogUri(header, expectedDeviceId, ValidationError.INVALID_FROM);
        if (!isBoundedVisibleAscii(header.getTag(), MAX_TAG_LENGTH)) {
            throw invalid(ValidationError.INVALID_FROM);
        }
        return new ValidatedFrom(header.getTag(), uri);
    }

    private static LocalRequestTarget requireLocalRequestTarget(SIPRequest request,
                                                                 TenantSipConfig tenantConfig,
                                                                 String localSipId,
                                                                 String peerTransport) {
        if (!(request.getRequestURI() instanceof SipURI uri)
                || uri.isSecure()
                || !Objects.equals(localSipId, uri.getUser())
                || hasUnsafeRoutingParameters(uri)) {
            throw invalid(ValidationError.INVALID_REQUEST_URI);
        }
        String requestHost = normalizeIpLiteral(uri.getHost(), ValidationError.INVALID_REQUEST_URI);
        String configuredHost = normalizeIpLiteral(
                tenantConfig.getEffectiveHost(), ValidationError.INVALID_LOCAL_CONFIG);
        String normalizedRequestUri = normalizeSipUri(
                uri, localSipId, ValidationError.INVALID_REQUEST_URI);
        if (!normalizedRequestUri.equals(uri.toString())) {
            throw invalid(ValidationError.INVALID_REQUEST_URI);
        }
        if (!isCanonicalIpLiteralSpelling(tenantConfig.getEffectiveHost(), configuredHost)) {
            throw invalid(ValidationError.INVALID_LOCAL_CONFIG);
        }
        int requestPort = defaultSipPort(uri.getPort());
        int configuredPort = defaultSipPort(tenantConfig.getPort());
        String uriTransport = defaultTransport(
                uri.getTransportParam(), ValidationError.INVALID_REQUEST_URI);
        if (!requestHost.equals(configuredHost)
                || requestPort != configuredPort
                || requestPort < 1 || requestPort > MAX_PORT
                || !peerTransport.equals(uriTransport)) {
            throw invalid(ValidationError.INVALID_REQUEST_URI);
        }
        boolean explicitPort = uri.getPort() != -1;
        return new LocalRequestTarget(requestHost, requestPort,
                explicitPort ? normalizedRequestUri
                        : renderSipUri(localSipId, configuredHost, configuredPort, true, false));
    }

    private static RemoteSipTarget requireDirectContact(SIPRequest request,
                                                         String expectedDeviceId,
                                                         SipTransportPeerValidator.ValidatedPeer registered) {
        ContactHeader contact = requireExactlyOne(request, ContactHeader.NAME, ContactHeader.class,
                ValidationError.INVALID_CONTACT);
        if (contact.isWildCard() || contact.getAddress() == null
                || !(contact.getAddress().getURI() instanceof SipURI uri)
                || uri.isSecure()
                || !Objects.equals(expectedDeviceId, uri.getUser())
                || hasUnsafeRoutingParameters(uri)) {
            throw invalid(ValidationError.INVALID_CONTACT);
        }
        String host = normalizeIpLiteral(uri.getHost(), ValidationError.INVALID_CONTACT);
        int port = defaultSipPort(uri.getPort());
        String transport = defaultTransport(
                uri.getTransportParam(), ValidationError.INVALID_CONTACT);
        if (!registered.host().equals(host)
                || registered.port() != port
                || !registered.transport().equals(transport)) {
            throw invalid(ValidationError.INVALID_CONTACT);
        }
        return new RemoteSipTarget(host, port, transport,
                normalizeSipUri(uri, expectedDeviceId, ValidationError.INVALID_CONTACT));
    }

    private static String requireDialogUri(javax.sip.header.HeaderAddress header,
                                           String expectedUser,
                                           ValidationError error) {
        if (header == null || header.getAddress() == null
                || !(header.getAddress().getURI() instanceof SipURI uri)) {
            throw invalid(error);
        }
        return normalizeSipUri(uri, expectedUser, error);
    }

    private static String normalizeSipUri(SipURI uri, String expectedUser, ValidationError error) {
        try {
            return DirectSipUriNormalizer.normalize(uri, expectedUser);
        } catch (IllegalArgumentException malformed) {
            throw invalid(error);
        }
    }

    private static String normalizeSipUriHost(String candidate, ValidationError error) {
        if (!StrUtil.isNotBlank(candidate) || !isBoundedVisibleAscii(candidate, 255)) {
            throw invalid(error);
        }
        String host = candidate;
        if (host.length() >= 2 && host.startsWith("[") && host.endsWith("]")) {
            host = host.substring(1, host.length() - 1);
        }
        if (InetAddresses.isInetAddress(host)) {
            return normalizeIpLiteral(host, error);
        }
        if (!host.matches("[A-Za-z0-9](?:[A-Za-z0-9.-]{0,253}[A-Za-z0-9])?")) {
            throw invalid(error);
        }
        return host.toLowerCase(Locale.ROOT);
    }

    private static String renderSipUri(String user, String host, int port,
                                       boolean explicitPort, boolean explicitTransport) {
        return DirectSipUriNormalizer.render(user, host, port, explicitPort, explicitTransport);
    }

    private static ValidatedSdpTarget requireSdpBinding(ParsedTalkInviteSdp sdp,
                                                         String expectedDeviceId,
                                                         String registeredHost) {
        if (sdp == null
                || !Objects.equals(expectedDeviceId, sdp.originUser())
                || sdp.targetPort() < MIN_RTP_PORT || sdp.targetPort() > MAX_PORT
                || sdp.payloadType() != 8
                || (sdp.direction() != TalkInviteSdpParser.Direction.RECVONLY
                && sdp.direction() != TalkInviteSdpParser.Direction.SENDRECV)) {
            throw invalid(ValidationError.INVALID_SDP_IDENTITY);
        }
        String host = normalizeIpLiteral(sdp.targetHost(), ValidationError.INVALID_SDP_IDENTITY);
        if (!registeredHost.equals(host)) {
            throw invalid(ValidationError.INVALID_SDP_IDENTITY);
        }
        String ssrc = sdp.ssrc();
        if (ssrc != null && !isRealtimeSsrc(ssrc)) {
            throw invalid(ValidationError.INVALID_SDP_IDENTITY);
        }
        return new ValidatedSdpTarget(host, sdp.targetPort(), sdp.payloadType(), ssrc);
    }

    /**
     * T1 compatibility boundary: there is no real-device evidence for alternate talk Subject
     * shapes. Missing is allowed; present accepts only the canonical shape already emitted by
     * this repository: channelId:&lt;10-digit real-time SSRC&gt;,localSipId:0. Subject is supporting
     * evidence only and is never used to locate a session.
     */
    private static String validateOptionalSubject(SIPRequest request,
                                                  String expectedChannelId,
                                                  String localSipId,
                                                  String sdpSsrc) {
        int count = headerCount(request, SubjectHeader.NAME);
        if (count == 0) {
            return sdpSsrc;
        }
        if (count != 1) {
            throw invalid(ValidationError.INVALID_SUBJECT);
        }
        Header raw = (Header) request.getHeader(SubjectHeader.NAME);
        if (!(raw instanceof SubjectHeader subjectHeader)) {
            throw invalid(ValidationError.INVALID_SUBJECT);
        }
        String value = subjectHeader.getSubject();
        if (!isBoundedPrintableAscii(value, MAX_SUBJECT_LENGTH)) {
            throw invalid(ValidationError.INVALID_SUBJECT);
        }

        int firstColon = value.indexOf(':');
        int comma = value.indexOf(',');
        int secondColon = value.indexOf(':', comma + 1);
        if (firstColon <= 0
                || comma <= firstColon + 1
                || secondColon <= comma + 1
                || secondColon >= value.length() - 1
                || value.indexOf(':', secondColon + 1) >= 0
                || value.indexOf(',', comma + 1) >= 0) {
            throw invalid(ValidationError.INVALID_SUBJECT);
        }

        String channel = value.substring(0, firstColon);
        String subjectSsrc = value.substring(firstColon + 1, comma);
        String local = value.substring(comma + 1, secondColon);
        String localSsrc = value.substring(secondColon + 1);
        if (!expectedChannelId.equals(channel)
                || !isRealtimeSsrc(subjectSsrc)
                || !localSipId.equals(local)
                || !"0".equals(localSsrc)
                || (sdpSsrc != null && !sdpSsrc.equals(subjectSsrc))) {
            throw invalid(ValidationError.INVALID_SUBJECT);
        }
        return subjectSsrc;
    }

    private static String normalizeTransport(String transport, ValidationError error) {
        if (transport == null || !isBoundedVisibleAscii(transport, 8)) {
            throw invalid(error);
        }
        String normalized = transport.toLowerCase(Locale.ROOT);
        // The phase-one TalkInviteSdpParser accepts UDP/PCMA only.
        if (!"udp".equals(normalized)) {
            throw invalid(error);
        }
        return normalized;
    }

    private static String defaultTransport(String transport, ValidationError error) {
        if (!StrUtil.isNotBlank(transport)) {
            return "udp";
        }
        return normalizeTransport(transport, error);
    }

    private static String normalizeIpLiteral(String candidate, ValidationError error) {
        if (!StrUtil.isNotBlank(candidate)) {
            throw invalid(error);
        }
        String literal = candidate;
        if (literal.length() >= 2 && literal.charAt(0) == '['
                && literal.charAt(literal.length() - 1) == ']') {
            literal = literal.substring(1, literal.length() - 1);
        }
        if (literal.indexOf('%') >= 0 || !InetAddresses.isInetAddress(literal)
                || InetAddresses.isMappedIPv4Address(literal)) {
            throw invalid(error);
        }
        final InetAddress address;
        try {
            address = InetAddresses.forString(literal);
        } catch (IllegalArgumentException malformed) {
            throw invalid(error);
        }
        byte[] bytes = address.getAddress();
        if (isUnsafeAddress(address, bytes) || isIpv4CompatibleAddress(bytes)) {
            throw invalid(error);
        }
        return InetAddresses.toAddrString(address);
    }

    private static boolean isCanonicalIpLiteralSpelling(String candidate, String canonical) {
        if (!StrUtil.isNotBlank(candidate)) return false;
        String value = candidate;
        if (value.length() >= 2 && value.charAt(0) == '['
                && value.charAt(value.length() - 1) == ']') {
            value = value.substring(1, value.length() - 1);
        }
        return canonical.equals(value);
    }

    private static boolean isUnsafeAddress(InetAddress address, byte[] bytes) {
        if (address.isAnyLocalAddress() || address.isLoopbackAddress()
                || address.isLinkLocalAddress() || address.isMulticastAddress()) {
            return true;
        }
        if (bytes.length == 4) {
            int first = Byte.toUnsignedInt(bytes[0]);
            int second = Byte.toUnsignedInt(bytes[1]);
            return first == 0 || first == 127 || (first == 169 && second == 254) || first >= 224;
        }
        return false;
    }

    private static boolean isIpv4CompatibleAddress(byte[] bytes) {
        if (bytes.length != 16) {
            return false;
        }
        for (int index = 0; index < 12; index++) {
            if (bytes[index] != 0) {
                return false;
            }
        }
        return true;
    }

    private static boolean hasUnsafeRoutingParameters(SipURI uri) {
        if (StrUtil.isNotBlank(uri.getUserPassword())
                || StrUtil.isNotBlank(uri.getMethodParam())
                || StrUtil.isNotBlank(uri.getMAddrParam())
                || uri.getTTLParam() >= 0
                || uri.hasLrParam()
                || uri.getHeaderNames().hasNext()) {
            return true;
        }
        Iterator<?> parameters = uri.getParameterNames();
        while (parameters.hasNext()) {
            Object name = parameters.next();
            if (!(name instanceof String parameter)
                    || !"transport".equalsIgnoreCase(parameter)) {
                return true;
            }
        }
        return false;
    }

    private static <T extends Header> T requireExactlyOne(SIPRequest request,
                                                           String name,
                                                           Class<T> type,
                                                           ValidationError error) {
        if (headerCount(request, name) != 1) {
            throw invalid(error);
        }
        Header header = (Header) request.getHeader(name);
        if (!type.isInstance(header)) {
            throw invalid(error);
        }
        return type.cast(header);
    }

    private static int headerCount(SIPRequest request, String name) {
        int count = 0;
        Iterator<?> headers = request.getHeaders(name);
        while (headers.hasNext()) {
            headers.next();
            count++;
            if (count > 1) {
                return count;
            }
        }
        return count;
    }

    private static String requireIdentity(String value, ValidationError error) {
        if (value == null || value.isEmpty() || value.length() > MAX_ID_LENGTH
                || !isAsciiDecimal(value)) {
            throw invalid(error);
        }
        return value;
    }

    private static boolean isRealtimeSsrc(String value) {
        return value != null && value.length() == 10 && value.charAt(0) == '0'
                && isAsciiDecimal(value);
    }

    private static boolean isAsciiDecimal(String value) {
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            if (character < '0' || character > '9') {
                return false;
            }
        }
        return true;
    }

    private static boolean isBoundedVisibleAscii(String value, int maximumLength) {
        if (value == null || value.isEmpty() || value.length() > maximumLength) {
            return false;
        }
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            if (character < 0x21 || character > 0x7e) {
                return false;
            }
        }
        return true;
    }

    private static boolean isBoundedPrintableAscii(String value, int maximumLength) {
        if (value == null || value.isEmpty() || value.length() > maximumLength) {
            return false;
        }
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            if (character < 0x20 || character > 0x7e) {
                return false;
            }
        }
        return true;
    }

    private static int defaultSipPort(Integer port) {
        return port == null || port == -1 ? DEFAULT_SIP_PORT : port;
    }

    private static int defaultSipPort(int port) {
        return port == -1 ? DEFAULT_SIP_PORT : port;
    }

        private static TalkInviteValidationException invalid(ValidationError error) {
        return new TalkInviteValidationException(error);
    }

    /** Persisted registration endpoint supplied by the caller without any DNS resolution. */
    public record RegisteredDeviceEndpoint(String host, int port, String transport) {
    }

    /** Trusted packet source captured by the SIP transport boundary. */
    public record TransportPeer(String host, int port, String transport) {
    }

    /**
     * Immutable values which a later orchestrator may copy into its resource binding.
     * No raw SIP header, SDP body, Contact value or Subject value escapes this boundary.
     */
    public record ValidatedTalkInviteBinding(String callId,
                                             String fromTag,
                                             String localToTag,
                                             String remoteContactUri,
                                             String remoteFromUri,
                                             String localToUri,
                                             String localContactUri,
                                             long cseq,
                                             String deviceId,
                                             String channelId,
                                             String remoteSipHost,
                                             int remoteSipPort,
                                             String remoteSipTransport,
                                             String remoteRtpHost,
                                             int remoteRtpPort,
                                             int payloadType,
                                             String peerSsrc,
                                             String requestUriUser,
                                             String requestUriHost,
                                             int requestUriPort,
                                             String localSipDomain,
                                             String localSipTransport) {
    }

    /** Stable failure categories; callers must not expose or log raw untrusted header values. */
    public enum ValidationError {
        INVALID_EXPECTED_IDENTITY("talk INVITE expected identity is invalid"),
        INVALID_LOCAL_CONFIG("talk INVITE local SIP identity is invalid"),
        NOT_INITIAL_INVITE("talk INVITE must be an initial INVITE"),
        INVALID_TO("talk INVITE To header is invalid"),
        INVALID_CALL_ID("talk INVITE Call-ID is invalid"),
        INVALID_CSEQ("talk INVITE CSeq is invalid"),
        INVALID_FROM("talk INVITE From identity is invalid"),
        INVALID_REQUEST_URI("talk INVITE Request-URI is invalid"),
        UNSUPPORTED_ROUTE("talk INVITE proxy routes are not supported"),
        INVALID_TRANSPORT_PEER("talk INVITE transport peer is invalid"),
        INVALID_CONTACT("talk INVITE Contact is invalid"),
        INVALID_SDP_IDENTITY("talk INVITE SDP identity is invalid"),
        INVALID_SUBJECT("talk INVITE Subject is invalid");

        private final String reason;

        ValidationError(String reason) {
            this.reason = reason;
        }

        public String reason() {
            return reason;
        }
    }

    /** SIP-layer rejection with a stable reason and no untrusted input in its message. */
    public static final class TalkInviteValidationException extends IllegalArgumentException {
        private final ValidationError error;

        private TalkInviteValidationException(ValidationError error) {
            super(error.reason());
            this.error = error;
        }

        public ValidationError error() {
            return error;
        }

        public int statusCode() {
            return Response.NOT_ACCEPTABLE_HERE;
        }
    }

    private record RemoteSipTarget(String host, int port, String transport, String uri) {
    }

    private record LocalRequestTarget(String host, int port, String localContactUri) {
    }

    private record ValidatedFrom(String tag, String uri) {
    }

    private record ValidatedSdpTarget(String host, int port, int payloadType, String peerSsrc) {
    }
}
