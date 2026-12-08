package com.mqttsnet.thinglinks.video.gb28181.service.cascade;

import com.google.common.net.InetAddresses;
import org.springframework.stereotype.Component;

import java.net.InetAddress;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Strict parser for the SDP body carried by an upper platform's GB28181 Play INVITE.
 *
 * <p>The body is untrusted routing input: its connection address ultimately becomes an RTP
 * destination. The parser therefore accepts only the small subset required by the cascade
 * flow and rejects ambiguous duplicates instead of applying SDP precedence rules.</p>
 */
@Component
public class SuperiorInviteSdpParser {

    /** A normal GB28181 SDP is well below 1 KiB; leave headroom without accepting an unbounded body. */
    public static final int MAX_SDP_LENGTH = 16 * 1024;

    private static final int MAX_LINE_LENGTH = 1024;
    private static final int MAX_LINE_COUNT = 128;

    /**
     * Parses and validates one Play offer without doing DNS resolution or network I/O.
     *
     * @param sdp untrusted SDP body
     * @return normalized media destination and negotiated PS payload
     * @throws SdpValidationException when any required value is absent, unsafe or ambiguous
     */
    public ParsedInviteSdp parse(String sdp) {
        String[] lines = validateAndSplit(sdp);
        ParseState state = new ParseState();

        for (String line : lines) {
            if (line.isEmpty()) {
                // validateAndSplit already guarantees only the optional final element is empty.
                continue;
            }
            if (line.length() > MAX_LINE_LENGTH) {
                throw invalid("SDP line exceeds limit");
            }
            if (line.length() < 3 || line.charAt(0) < 'a' || line.charAt(0) > 'z'
                    || line.charAt(1) != '=') {
                throw invalid("SDP contains an invalid line");
            }

            char type = line.charAt(0);
            String value = line.substring(2);
            if (value.isEmpty()) {
                throw invalid("SDP contains an empty field");
            }
            switch (type) {
                case 's' -> state.acceptSessionName(value);
                case 'c' -> state.acceptConnection(value);
                case 'm' -> state.acceptMedia(value);
                case 'y' -> state.acceptSsrc(value);
                case 'a' -> state.acceptAttribute(value);
                default -> {
                    // Standard SDP fields such as v/o/t/b are irrelevant to the RTP destination.
                }
            }
        }

        return state.finish();
    }

    private String[] validateAndSplit(String sdp) {
        if (sdp == null || sdp.isBlank()) {
            throw invalid("SDP must not be blank");
        }
        if (sdp.length() > MAX_SDP_LENGTH) {
            throw invalid("SDP exceeds 16 KiB");
        }
        for (int index = 0; index < sdp.length(); index++) {
            char current = sdp.charAt(index);
            if (current == '\r') {
                if (index + 1 >= sdp.length() || sdp.charAt(index + 1) != '\n') {
                    throw invalid("SDP contains a bare carriage return");
                }
            } else if (current == '\n') {
                if (index == 0 || sdp.charAt(index - 1) != '\r') {
                    throw invalid("SDP contains a bare line feed");
                }
            } else if (current < 0x20 || current == 0x7f) {
                throw invalid("SDP contains a control character");
            }
        }
        String[] lines = sdp.split("\\r\\n", -1);
        int contentLineCount = lines.length
                - (lines[lines.length - 1].isEmpty() ? 1 : 0);
        if (contentLineCount > MAX_LINE_COUNT) {
            throw invalid("SDP contains too many lines");
        }
        for (int index = 0; index < lines.length; index++) {
            if (lines[index].isEmpty() && index != lines.length - 1) {
                throw invalid("SDP contains an empty line");
            }
        }
        return lines;
    }

    /**
     * Transport mode as declared by the peer SDP.
     *
     * <p>{@link #TCP_ACTIVE} means the upper platform connects actively, so this platform must
     * use the local passive-send API. This mirrors the existing {@code SendRtpInfo.tcpActive}
     * contract.</p>
     */
    public enum TransportMode {
        UDP,
        TCP_ACTIVE,
        TCP_PASSIVE;

        public boolean isTcp() {
            return this != UDP;
        }

        public boolean isPeerTcpActive() {
            return this == TCP_ACTIVE;
        }
    }

    /** Validated data needed by the outbound RTP session orchestrator. */
    public record ParsedInviteSdp(String targetIp,
                                  int targetPort,
                                  TransportMode transportMode,
                                  String ssrc,
                                  int psPayloadType) {
    }

    /** A specific exception lets the SIP request layer map malformed input to a client response. */
    public static class SdpValidationException extends IllegalArgumentException {
        public SdpValidationException(String message) {
            super(message);
        }
    }

    private static final class ParseState {
        private String sessionName;
        private ConnectionTarget connection;
        private MediaOffer media;
        private String setup;
        private String ssrc;
        private final Map<Integer, RtpMap> rtpMaps = new HashMap<>();

        private void acceptSessionName(String value) {
            if (sessionName != null) {
                throw invalid("SDP contains duplicate session names");
            }
            sessionName = value;
        }

        private void acceptConnection(String value) {
            if (connection != null) {
                throw invalid("SDP contains duplicate connection fields");
            }
            connection = parseConnection(value);
        }

        private void acceptMedia(String value) {
            if (media != null) {
                throw invalid("SDP must contain exactly one media section");
            }
            media = parseMedia(value);
        }

        private void acceptSsrc(String value) {
            if (ssrc != null) {
                throw invalid("SDP contains duplicate SSRC fields");
            }
            if (value.length() != 10 || !isAsciiDecimal(value)) {
                throw invalid("GB28181 SSRC must be exactly 10 ASCII decimal digits");
            }
            ssrc = value;
        }

        private void acceptAttribute(String value) {
            if (value.startsWith("setup:")) {
                if (setup != null) {
                    throw invalid("SDP contains duplicate TCP setup attributes");
                }
                setup = value.substring("setup:".length());
                return;
            }
            if (value.startsWith("rtpmap:")) {
                RtpMapEntry entry = parseRtpMap(value.substring("rtpmap:".length()));
                if (rtpMaps.putIfAbsent(entry.payloadType(), entry.mapping()) != null) {
                    throw invalid("SDP contains duplicate rtpmap payloads");
                }
            }
        }

        private ParsedInviteSdp finish() {
            if (!"Play".equals(sessionName)) {
                throw invalid("Only s=Play is accepted");
            }
            if (connection == null) {
                throw invalid("SDP must contain exactly one connection field");
            }
            if (media == null) {
                throw invalid("SDP must contain exactly one video media section");
            }
            if (ssrc == null) {
                throw invalid("SDP must contain one GB28181 SSRC");
            }

            TransportMode transportMode = resolveTransport(media.protocol(), setup);
            for (Integer mappedPayload : rtpMaps.keySet()) {
                if (!media.payloadTypes().contains(mappedPayload)) {
                    throw invalid("rtpmap payload is not offered by m=video");
                }
            }

            Integer psPayload = null;
            for (Map.Entry<Integer, RtpMap> entry : rtpMaps.entrySet()) {
                RtpMap mapping = entry.getValue();
                if ("PS".equalsIgnoreCase(mapping.encoding()) && mapping.clockRate() == 90_000) {
                    if (psPayload != null) {
                        throw invalid("SDP offers more than one PS payload");
                    }
                    psPayload = entry.getKey();
                }
            }
            if (psPayload == null) {
                throw invalid("SDP does not offer PS/90000");
            }

            return new ParsedInviteSdp(connection.normalizedIp(), media.port(), transportMode,
                    ssrc, psPayload);
        }
    }

    private static ConnectionTarget parseConnection(String value) {
        String[] tokens = splitSpaceSeparated(value);
        if (tokens.length != 3 || !"IN".equalsIgnoreCase(tokens[0])) {
            throw invalid("Connection field must be IN IP4/IP6 literal");
        }
        boolean ip4 = "IP4".equalsIgnoreCase(tokens[1]);
        boolean ip6 = "IP6".equalsIgnoreCase(tokens[1]);
        if (!ip4 && !ip6) {
            throw invalid("Connection address family must be IP4 or IP6");
        }
        String candidate = tokens[2];
        if (candidate.indexOf('%') >= 0
                || !InetAddresses.isInetAddress(candidate)
                || (ip4 && candidate.indexOf(':') >= 0)
                || (ip6 && candidate.indexOf(':') < 0)) {
            throw invalid("Connection address must match its declared IP family");
        }

        InetAddress parsed;
        try {
            parsed = InetAddresses.forString(candidate);
        } catch (IllegalArgumentException parseFailure) {
            throw invalid("Connection address is not a valid IP literal");
        }
        byte[] address = parsed.getAddress();
        boolean ipv4Mapped = isIpv4Mapped(address);
        if (!ipv4Mapped && isIpv4Compatible(address)) {
            throw invalid("IPv4-compatible IPv6 addresses are not accepted");
        }
        if (ipv4Mapped) {
            address = new byte[]{address[12], address[13], address[14], address[15]};
        }
        if (isUnsafeAddress(parsed, address)) {
            throw invalid("Connection address is not a routable unicast target");
        }
        String normalized = address.length == 4
                ? toIpv4String(address)
                : InetAddresses.toAddrString(parsed);
        return new ConnectionTarget(normalized);
    }

    private static MediaOffer parseMedia(String value) {
        String[] tokens = splitSpaceSeparated(value);
        if (tokens.length < 4 || !"video".equalsIgnoreCase(tokens[0])) {
            throw invalid("SDP must contain exactly one m=video offer");
        }
        int port = parseAsciiInt(tokens[1], "media port");
        if (port < 1 || port > 65_535) {
            throw invalid("Media port must be between 1 and 65535");
        }
        String protocol;
        if ("RTP/AVP".equalsIgnoreCase(tokens[2])) {
            protocol = "RTP/AVP";
        } else if ("TCP/RTP/AVP".equalsIgnoreCase(tokens[2])) {
            protocol = "TCP/RTP/AVP";
        } else {
            throw invalid("Unsupported media transport");
        }

        Set<Integer> payloadTypes = new HashSet<>();
        for (int index = 3; index < tokens.length; index++) {
            int payload = parseAsciiInt(tokens[index], "RTP payload type");
            if (payload < 0 || payload > 127 || !payloadTypes.add(payload)) {
                throw invalid("RTP payload type must be unique and between 0 and 127");
            }
        }
        return new MediaOffer(port, protocol, Set.copyOf(payloadTypes));
    }

    private static RtpMapEntry parseRtpMap(String value) {
        String[] parts = splitSpaceSeparated(value);
        if (parts.length != 2) {
            throw invalid("Malformed rtpmap attribute");
        }
        int payload = parseAsciiInt(parts[0], "rtpmap payload type");
        if (payload < 0 || payload > 127) {
            throw invalid("rtpmap payload type must be between 0 and 127");
        }
        String[] encoding = parts[1].split("/", -1);
        if (encoding.length != 2 || encoding[0].isEmpty()) {
            throw invalid("Malformed rtpmap encoding");
        }
        int clockRate = parseAsciiInt(encoding[1], "rtpmap clock rate");
        if (clockRate <= 0) {
            throw invalid("rtpmap clock rate must be positive");
        }
        return new RtpMapEntry(payload, new RtpMap(encoding[0], clockRate));
    }

    private static TransportMode resolveTransport(String protocol, String setup) {
        if ("RTP/AVP".equals(protocol)) {
            if (setup != null) {
                throw invalid("UDP offer must not contain TCP setup");
            }
            return TransportMode.UDP;
        }
        if ("active".equals(setup)) {
            return TransportMode.TCP_ACTIVE;
        }
        if ("passive".equals(setup)) {
            return TransportMode.TCP_PASSIVE;
        }
        throw invalid("TCP offer requires one setup:active or setup:passive attribute");
    }

    private static String[] splitSpaceSeparated(String value) {
        if (!value.equals(value.trim()) || value.indexOf('\t') >= 0) {
            throw invalid("SDP field contains invalid whitespace");
        }
        return value.split(" +");
    }

    private static int parseAsciiInt(String value, String field) {
        if (value.isEmpty() || !isAsciiDecimal(value)) {
            throw invalid(field + " must be ASCII decimal");
        }
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException ignored) {
            throw invalid(field + " is out of range");
        }
    }

    private static boolean isAsciiDecimal(String value) {
        for (int index = 0; index < value.length(); index++) {
            char digit = value.charAt(index);
            if (digit < '0' || digit > '9') {
                return false;
            }
        }
        return true;
    }

    private static boolean isUnsafeAddress(InetAddress parsed, byte[] effectiveAddress) {
        if (effectiveAddress.length == 4) {
            int first = Byte.toUnsignedInt(effectiveAddress[0]);
            int second = Byte.toUnsignedInt(effectiveAddress[1]);
            return first == 0
                    || first == 127
                    || (first == 169 && second == 254)
                    || (first >= 224 && first <= 239)
                    || (first == 255
                    && Byte.toUnsignedInt(effectiveAddress[1]) == 255
                    && Byte.toUnsignedInt(effectiveAddress[2]) == 255
                    && Byte.toUnsignedInt(effectiveAddress[3]) == 255);
        }
        return parsed.isAnyLocalAddress()
                || parsed.isLoopbackAddress()
                || parsed.isMulticastAddress()
                || parsed.isLinkLocalAddress();
    }

    private static boolean isIpv4Mapped(byte[] address) {
        if (address.length != 16 || address[10] != (byte) 0xff || address[11] != (byte) 0xff) {
            return false;
        }
        for (int index = 0; index < 10; index++) {
            if (address[index] != 0) {
                return false;
            }
        }
        return true;
    }

    private static boolean isIpv4Compatible(byte[] address) {
        if (address.length != 16) {
            return false;
        }
        for (int index = 0; index < 12; index++) {
            if (address[index] != 0) {
                return false;
            }
        }
        return true;
    }

    private static String toIpv4String(byte[] address) {
        return Byte.toUnsignedInt(address[0]) + "."
                + Byte.toUnsignedInt(address[1]) + "."
                + Byte.toUnsignedInt(address[2]) + "."
                + Byte.toUnsignedInt(address[3]);
    }

    private static SdpValidationException invalid(String message) {
        return new SdpValidationException(message);
    }

    private record ConnectionTarget(String normalizedIp) {
    }

    private record MediaOffer(int port, String protocol, Set<Integer> payloadTypes) {
    }

    private record RtpMapEntry(int payloadType, RtpMap mapping) {
    }

    private record RtpMap(String encoding, int clockRate) {
    }
}
