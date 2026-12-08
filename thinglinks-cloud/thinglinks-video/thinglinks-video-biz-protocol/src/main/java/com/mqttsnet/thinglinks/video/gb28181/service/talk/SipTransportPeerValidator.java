package com.mqttsnet.thinglinks.video.gb28181.service.talk;

import cn.hutool.core.util.StrUtil;
import com.google.common.net.InetAddresses;
import com.mqttsnet.thinglinks.video.dto.common.RemoteAddressInfo;
import com.mqttsnet.thinglinks.video.utils.gb28181.SipUtils;
import gov.nist.javax.sip.message.SIPRequest;

import javax.sip.header.ViaHeader;
import java.net.InetAddress;
import java.util.Iterator;
import java.util.Locale;

/** Shared direct-UDP transport-boundary validation for device-originated SIP requests. */
final class SipTransportPeerValidator {

    private static final int DEFAULT_SIP_PORT = 5060;
    private static final int MAX_PORT = 65_535;

    private SipTransportPeerValidator() {
    }

    static ValidatedPeer validate(SIPRequest request, Endpoint expected,
                                  TransportPeer trustedPeer) {
        ValidatedPeer registered = normalize(expected);
        ValidatedPeer trusted = normalize(trustedPeer);
        if (!registered.equals(trusted) || request == null) throw invalid();

        ViaHeader via = exactlyOneVia(request);
        normalizeIpLiteral(via.getHost());
        int viaPort = defaultSipPort(via.getPort());
        String viaTransport = normalizeTransport(via.getTransport());
        if (viaPort < 1 || viaPort > MAX_PORT
                || !registered.transport().equals(viaTransport)) throw invalid();

        requireOptionalNistRemoteMetadata(
                request.getRemoteAddress(), request.getRemotePort(), registered.host(), viaPort);
        requireOptionalPacketSource(request.getPeerPacketSourceAddress(),
                request.getPeerPacketSourcePort(), registered);

        boolean receivedPresent = StrUtil.isNotBlank(via.getReceived());
        boolean numericRportPresent = via.getRPort() >= 1 && via.getRPort() <= MAX_PORT;
        if (receivedPresent != numericRportPresent) throw invalid();
        if (receivedPresent) {
            if (!registered.host().equals(normalizeIpLiteral(via.getReceived()))
                    || registered.port() != via.getRPort()) throw invalid();
        } else if (via.getRPort() == 0 || via.getRPort() > MAX_PORT) {
            throw invalid();
        }

        if (receivedPresent || request.getPeerPacketSourceAddress() != null) {
            final RemoteAddressInfo derived;
            try {
                derived = SipUtils.getRemoteAddressFromRequest(request, false);
            } catch (RuntimeException malformed) {
                throw invalid();
            }
            if (!registered.host().equals(normalizeIpLiteral(derived.getHost()))
                    || registered.port() != derived.getPort()) throw invalid();
        }
        return trusted;
    }

    private static ViaHeader exactlyOneVia(SIPRequest request) {
        Iterator<?> headers = request.getHeaders(ViaHeader.NAME);
        if (!headers.hasNext()) throw invalid();
        Object first = headers.next();
        if (!(first instanceof ViaHeader via) || headers.hasNext()) throw invalid();
        return via;
    }

    private static void requireOptionalNistRemoteMetadata(InetAddress address, int port,
                                                           String expectedHost,
                                                           int viaSentByPort) {
        if ((address == null && port > 0)
                || (address != null && (port < 1 || port > MAX_PORT))) throw invalid();
        if (address != null && (!expectedHost.equals(normalizeIpLiteral(address.getHostAddress()))
                || viaSentByPort != port)) throw invalid();
    }

    private static void requireOptionalPacketSource(InetAddress address, int port,
                                                     ValidatedPeer expected) {
        if ((address == null && port > 0)
                || (address != null && (port < 1 || port > MAX_PORT))) throw invalid();
        if (address != null && (!expected.host().equals(normalizeIpLiteral(address.getHostAddress()))
                || expected.port() != port)) throw invalid();
    }

    private static ValidatedPeer normalize(Endpoint endpoint) {
        if (endpoint == null || endpoint.port() < 1 || endpoint.port() > MAX_PORT) throw invalid();
        return new ValidatedPeer(normalizeIpLiteral(endpoint.host()), endpoint.port(),
                normalizeTransport(endpoint.transport()));
    }

    private static ValidatedPeer normalize(TransportPeer peer) {
        if (peer == null || peer.port() < 1 || peer.port() > MAX_PORT) throw invalid();
        return new ValidatedPeer(normalizeIpLiteral(peer.host()), peer.port(),
                normalizeTransport(peer.transport()));
    }

    private static String normalizeTransport(String transport) {
        if (!visibleAscii(transport, 8)) throw invalid();
        String normalized = transport.toLowerCase(Locale.ROOT);
        if (!"udp".equals(normalized)) throw invalid();
        return normalized;
    }

    private static String normalizeIpLiteral(String candidate) {
        if (!StrUtil.isNotBlank(candidate)) throw invalid();
        String literal = candidate;
        if (literal.length() >= 2 && literal.startsWith("[") && literal.endsWith("]")) {
            literal = literal.substring(1, literal.length() - 1);
        }
        if (literal.indexOf('%') >= 0 || !InetAddresses.isInetAddress(literal)
                || InetAddresses.isMappedIPv4Address(literal)) throw invalid();
        InetAddress address;
        try {
            address = InetAddresses.forString(literal);
        } catch (IllegalArgumentException malformed) {
            throw invalid();
        }
        byte[] bytes = address.getAddress();
        if (address.isAnyLocalAddress() || address.isLoopbackAddress()
                || address.isLinkLocalAddress() || address.isMulticastAddress()
                || isUnsafeIpv4(bytes) || isIpv4Compatible(bytes)) throw invalid();
        return InetAddresses.toAddrString(address);
    }

    private static boolean isUnsafeIpv4(byte[] bytes) {
        if (bytes.length != 4) return false;
        int first = Byte.toUnsignedInt(bytes[0]);
        int second = Byte.toUnsignedInt(bytes[1]);
        return first == 0 || first == 127 || (first == 169 && second == 254) || first >= 224;
    }

    private static boolean isIpv4Compatible(byte[] bytes) {
        if (bytes.length != 16) return false;
        for (int index = 0; index < 12; index++) if (bytes[index] != 0) return false;
        return true;
    }

    private static int defaultSipPort(int port) {
        return port == -1 ? DEFAULT_SIP_PORT : port;
    }

    private static boolean visibleAscii(String value, int max) {
        if (value == null || value.isEmpty() || value.length() > max) return false;
        for (int index = 0; index < value.length(); index++) {
            char c = value.charAt(index);
            if (c < 0x21 || c > 0x7e) return false;
        }
        return true;
    }

        private static InvalidTransportPeerException invalid() {
        return new InvalidTransportPeerException();
    }

    record Endpoint(String host, int port, String transport) {
    }

    record TransportPeer(String host, int port, String transport) {
    }

    record ValidatedPeer(String host, int port, String transport) {
    }

    static final class InvalidTransportPeerException extends IllegalArgumentException {
        private InvalidTransportPeerException() {
            super("invalid SIP transport peer");
        }
    }
}
