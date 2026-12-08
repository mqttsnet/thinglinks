package com.mqttsnet.thinglinks.video.gb28181.service.talk;

import com.google.common.net.InetAddresses;
import org.springframework.stereotype.Component;

import java.net.InetAddress;
import java.util.Locale;
import java.util.Set;

/**
 * Fail-closed parser for the SDP offer in a device-initiated GB28181 Broadcast INVITE.
 *
 * <p>The connection address becomes an RTP destination, so this parser accepts only the
 * phase-one UDP/PCMA profile. It performs no DNS or other network access. The peer {@code y=}
 * value is returned only as peer metadata and must never be reused as the platform SSRC.</p>
 */
@Component
public class TalkInviteSdpParser {

    public static final int MAX_SDP_LENGTH = 16 * 1024;

    private static final int MAX_LINE_LENGTH = 1024;
    private static final int MAX_LINE_COUNT = 64;
    private static final int MIN_MEDIA_PORT = 1024;
    private static final int MAX_MEDIA_PORT = 65_535;
    private static final int MAX_IGNORED_VALUE_LENGTH = 512;
    private static final int MAX_EXTENSION_NAME_LENGTH = 32;
    private static final int MAX_EXTENSION_VALUE_LENGTH = 256;

    private static final Set<String> CRITICAL_ATTRIBUTES = Set.of(
            "setup", "connection", "ice-ufrag", "ice-pwd", "ice-options", "candidate",
            "end-of-candidates", "remote-candidates", "crypto", "fingerprint", "tls-id",
            "rtcp", "rtcp-mux", "rtcp-rsize", "source-filter", "ssrc", "ssrc-group",
            "mid", "group", "bundle-only", "extmap", "extmap-allow-mixed", "rid", "simulcast",
            "key-mgmt", "identity", "identity-info", "sctp-port", "sctpmap", "fmtp",
            "recvonly", "sendrecv", "sendonly", "inactive", "rtpmap", "ptime", "maxptime"
    );

    /** Parses the strict Broadcast audio offer subset used by the first talk implementation. */
    public ParsedTalkInviteSdp parse(String sdp) {
        String[] lines = validateAndSplit(sdp);
        ParseState state = new ParseState();
        for (String line : lines) {
            if (line.length() > MAX_LINE_LENGTH) {
                throw invalid("SDP line exceeds limit");
            }
            if (line.length() < 3 || line.charAt(1) != '='
                    || line.charAt(0) < 'a' || line.charAt(0) > 'z') {
                throw invalid("SDP contains an invalid field");
            }
            String value = line.substring(2);
            if (value.isEmpty()) {
                throw invalid("SDP contains an empty field");
            }
            switch (line.charAt(0)) {
                case 'v' -> state.acceptVersion(value);
                case 'o' -> state.acceptOrigin(value);
                case 's' -> state.acceptSessionName(value);
                case 'c' -> state.acceptConnection(value);
                case 't' -> state.acceptTime(value);
                case 'm' -> state.acceptMedia(value);
                case 'a' -> state.acceptAttribute(value);
                case 'y' -> state.acceptSsrc(value);
                case 'f' -> state.acceptMediaDescription(value);
                case 'i', 'u', 'e', 'p' -> validateIgnoredField(value);
                case 'b' -> validateBandwidth(value);
                default -> throw invalid("SDP contains an unsupported field");
            }
        }
        return state.finish();
    }

    private static String[] validateAndSplit(String sdp) {
        if (sdp == null || sdp.isEmpty()) {
            throw invalid("SDP must not be empty");
        }
        if (sdp.length() > MAX_SDP_LENGTH) {
            throw invalid("SDP exceeds 16 KiB");
        }
        if (!sdp.endsWith("\r\n")) {
            throw invalid("SDP must end with CRLF");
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
            } else if (current < 0x20 || current > 0x7e) {
                throw invalid("SDP must contain printable ASCII only");
            }
        }

        String content = sdp.substring(0, sdp.length() - 2);
        String[] lines = content.split("\\r\\n", -1);
        if (lines.length > MAX_LINE_COUNT) {
            throw invalid("SDP contains too many lines");
        }
        for (String line : lines) {
            if (line.isEmpty()) {
                throw invalid("SDP contains an empty line");
            }
        }
        return lines;
    }

    public enum Direction {
        RECVONLY("recvonly"),
        SENDRECV("sendrecv");

        private final String token;

        Direction(String token) {
            this.token = token;
        }

        public String token() {
            return token;
        }
    }

    /** Validated peer routing values. {@code ssrc} is the optional peer-provided {@code y=}. */
    public record ParsedTalkInviteSdp(String originUser,
                                      String targetHost,
                                      int targetPort,
                                      int payloadType,
                                      Direction direction,
                                      String ssrc) {
    }

    public static class SdpValidationException extends IllegalArgumentException {
        public SdpValidationException(String message) {
            super(message);
        }
    }

    private static final class ParseState {
        private boolean versionSeen;
        private String originUser;
        private boolean sessionNameSeen;
        private String targetHost;
        private boolean timeSeen;
        private Integer targetPort;
        private Direction sessionDirection;
        private Direction mediaDirection;
        private boolean rtpMapSeen;
        private boolean ptimeSeen;
        private boolean maxPtimeSeen;
        private String ssrc;
        private boolean ssrcSeen;
        private boolean mediaDescriptionSeen;

        private void acceptVersion(String value) {
            requireNotSeen(versionSeen, "version");
            versionSeen = true;
            if (!"0".equals(value)) {
                throw invalid("Only v=0 is accepted");
            }
        }

        private void acceptOrigin(String value) {
            if (originUser != null) {
                throw invalid("SDP contains duplicate origin fields");
            }
            String[] tokens = splitStrict(value, "origin");
            if (tokens.length != 6 || !isBoundedAsciiDecimal(tokens[0], 32)
                    || !isBoundedAsciiDecimal(tokens[1], 20)
                    || !isBoundedAsciiDecimal(tokens[2], 20)
                    || !"IN".equals(tokens[3])) {
                throw invalid("SDP origin is malformed");
            }
            validateIpLiteralSyntax(tokens[4], tokens[5]);
            originUser = tokens[0];
        }

        private void acceptSessionName(String value) {
            requireNotSeen(sessionNameSeen, "session name");
            sessionNameSeen = true;
            if (!"Play".equals(value)) {
                throw invalid("Broadcast audio INVITE must use s=Play");
            }
        }

        private void acceptConnection(String value) {
            if (targetHost != null) {
                throw invalid("SDP contains duplicate connection fields");
            }
            String[] tokens = splitStrict(value, "connection");
            if (tokens.length != 3 || !"IN".equals(tokens[0])) {
                throw invalid("SDP connection is malformed");
            }
            targetHost = parseIpLiteral(tokens[1], tokens[2]);
        }

        private void acceptTime(String value) {
            requireNotSeen(timeSeen, "time");
            timeSeen = true;
            if (!"0 0".equals(value)) {
                throw invalid("Broadcast audio INVITE must use t=0 0");
            }
        }

        private void acceptMedia(String value) {
            if (targetPort != null) {
                throw invalid("SDP must contain exactly one media section");
            }
            String[] tokens = splitStrict(value, "media");
            if (tokens.length != 4 || !"audio".equals(tokens[0])
                    || !"RTP/AVP".equals(tokens[2]) || !"8".equals(tokens[3])) {
                throw invalid("Only m=audio <port> RTP/AVP 8 is accepted");
            }
            int port = parseAsciiInt(tokens[1], "media port");
            if (port < MIN_MEDIA_PORT || port > MAX_MEDIA_PORT) {
                throw invalid("Media port must be between 1024 and 65535");
            }
            targetPort = port;
        }

        private void acceptAttribute(String value) {
            if ("recvonly".equals(value) || "sendrecv".equals(value)
                    || "sendonly".equals(value) || "inactive".equals(value)) {
                acceptDirection(value);
                return;
            }
            if (value.startsWith("rtpmap:")) {
                acceptRtpMap(value.substring("rtpmap:".length()));
                return;
            }
            if (value.startsWith("ptime:")) {
                requireMediaScope("ptime");
                requireNotSeen(ptimeSeen, "ptime");
                parsePositiveInt(value.substring("ptime:".length()), "ptime");
                ptimeSeen = true;
                return;
            }
            if (value.startsWith("maxptime:")) {
                requireMediaScope("maxptime");
                requireNotSeen(maxPtimeSeen, "maxptime");
                parsePositiveInt(value.substring("maxptime:".length()), "maxptime");
                maxPtimeSeen = true;
                return;
            }

            String name = attributeName(value).toLowerCase(Locale.ROOT);
            if (isCriticalAttribute(name)) {
                throw invalid("SDP attribute may change media routing, transport or security");
            }
            validateIgnoredExtension(value);
        }

        private void acceptSsrc(String value) {
            requireNotSeen(ssrcSeen, "SSRC");
            ssrcSeen = true;
            if (value.length() != 10 || value.charAt(0) != '0' || !isAsciiDecimal(value)) {
                throw invalid("Peer SSRC must be a 10-digit real-time GB28181 value");
            }
            ssrc = value;
        }

        private void acceptMediaDescription(String value) {
            requireNotSeen(mediaDescriptionSeen, "media description");
            mediaDescriptionSeen = true;
            if (!"v/////a/1/8/1".equals(value)) {
                throw invalid("Unsupported GB28181 audio media description");
            }
        }

        private ParsedTalkInviteSdp finish() {
            if (!versionSeen || originUser == null || !sessionNameSeen || targetHost == null
                    || !timeSeen || targetPort == null) {
                throw invalid("SDP is missing a required Broadcast audio field");
            }
            Direction effectiveDirection = mediaDirection != null
                    ? mediaDirection
                    : sessionDirection != null ? sessionDirection : Direction.SENDRECV;
            return new ParsedTalkInviteSdp(originUser, targetHost, targetPort, 8,
                    effectiveDirection, ssrc);
        }

        private void acceptDirection(String value) {
            if ("sendonly".equals(value) || "inactive".equals(value)) {
                throw invalid("Talk offer direction must allow the platform to send audio");
            }
            Direction parsed = "recvonly".equals(value) ? Direction.RECVONLY : Direction.SENDRECV;
            if (targetPort == null) {
                if (sessionDirection != null) {
                    throw invalid("SDP contains duplicate session direction attributes");
                }
                sessionDirection = parsed;
            } else {
                if (mediaDirection != null) {
                    throw invalid("SDP contains duplicate media direction attributes");
                }
                mediaDirection = parsed;
            }
        }

        private void acceptRtpMap(String value) {
            requireMediaScope("rtpmap");
            requireNotSeen(rtpMapSeen, "PCMA mapping");
            String[] mapping = splitStrict(value, "rtpmap");
            if (mapping.length != 2 || !"8".equals(mapping[0])) {
                throw invalid("Talk rtpmap must describe payload type 8");
            }
            String[] encoding = mapping[1].split("/", -1);
            if ((encoding.length != 2 && encoding.length != 3)
                    || !"PCMA".equalsIgnoreCase(encoding[0])
                    || !"8000".equals(encoding[1])
                    || (encoding.length == 3 && !"1".equals(encoding[2]))) {
                throw invalid("Talk payload type 8 must be PCMA/8000 mono");
            }
            rtpMapSeen = true;
        }

        private void requireMediaScope(String attribute) {
            if (targetPort == null) {
                throw invalid("SDP " + attribute + " must be media-level");
            }
        }
    }

    private static String parseIpLiteral(String family, String candidate) {
        validateIpLiteralSyntax(family, candidate);
        if (InetAddresses.isMappedIPv4Address(candidate)) {
            throw invalid("SDP connection must not use an IPv4-mapped IPv6 address");
        }
        InetAddress address = InetAddresses.forString(candidate);
        byte[] bytes = address.getAddress();
        if (isUnsafeAddress(address, bytes)) {
            throw invalid("SDP address must be a usable unicast address");
        }
        return InetAddresses.toAddrString(address);
    }

    private static void validateIpLiteralSyntax(String family, String candidate) {
        if (!("IP4".equals(family) || "IP6".equals(family))
                || candidate.indexOf('%') >= 0 || !InetAddresses.isInetAddress(candidate)
                || ("IP4".equals(family) && candidate.indexOf(':') >= 0)
                || ("IP6".equals(family) && candidate.indexOf(':') < 0)) {
            throw invalid("SDP address must be an IP4/IP6 literal matching its family");
        }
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
        if (bytes.length == 16) {
            boolean firstTwelveZero = true;
            for (int index = 0; index < 12; index++) {
                firstTwelveZero &= bytes[index] == 0;
            }
            return firstTwelveZero;
        }
        return true;
    }

    private static void validateIgnoredField(String value) {
        if (value.length() > MAX_IGNORED_VALUE_LENGTH) {
            throw invalid("Ignored SDP field exceeds value limit");
        }
    }

    private static void validateBandwidth(String value) {
        int colon = value.indexOf(':');
        if (colon <= 0 || colon == value.length() - 1
                || !isAttributeName(value.substring(0, colon), 32)
                || !isAsciiDecimal(value.substring(colon + 1))) {
            throw invalid("SDP bandwidth must be <type>:<decimal>");
        }
        try {
            Long.parseLong(value.substring(colon + 1));
        } catch (NumberFormatException ignored) {
            throw invalid("SDP bandwidth decimal is out of range");
        }
    }

    private static void validateIgnoredExtension(String value) {
        int colon = value.indexOf(':');
        String name = colon < 0 ? value : value.substring(0, colon);
        String extensionValue = colon < 0 ? null : value.substring(colon + 1);
        if (!isAttributeName(name, MAX_EXTENSION_NAME_LENGTH)) {
            throw invalid("SDP contains an unsupported attribute");
        }
        if (extensionValue != null && (extensionValue.isEmpty()
                || extensionValue.length() > MAX_EXTENSION_VALUE_LENGTH
                || !isSafeExtensionValue(extensionValue))) {
            throw invalid("SDP vendor extension value is malformed");
        }
    }

    private static boolean isCriticalAttribute(String name) {
        return CRITICAL_ATTRIBUTES.contains(name)
                || name.startsWith("ice-")
                || name.startsWith("rtcp")
                || name.startsWith("ssrc")
                || name.startsWith("extmap");
    }

    private static String attributeName(String value) {
        int colon = value.indexOf(':');
        return colon < 0 ? value : value.substring(0, colon);
    }

    private static boolean isAttributeName(String value, int maxLength) {
        if (value.isEmpty() || value.length() > maxLength) {
            return false;
        }
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            if (!((character >= 'A' && character <= 'Z')
                    || (character >= 'a' && character <= 'z')
                    || (character >= '0' && character <= '9')
                    || character == '-')) {
                return false;
            }
        }
        return isAsciiAlphaNumeric(value.charAt(0))
                && isAsciiAlphaNumeric(value.charAt(value.length() - 1));
    }

    private static boolean isSafeExtensionValue(String value) {
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            if (character == ' ') {
                if (index == 0 || index == value.length() - 1 || value.charAt(index - 1) == ' ') {
                    return false;
                }
                continue;
            }
            if (!((character >= 'A' && character <= 'Z')
                    || (character >= 'a' && character <= 'z')
                    || (character >= '0' && character <= '9')
                    || "-._~!$&'()*+,;=/?::@%".indexOf(character) >= 0)) {
                return false;
            }
        }
        return true;
    }

    private static boolean isAsciiAlphaNumeric(char character) {
        return (character >= 'A' && character <= 'Z')
                || (character >= 'a' && character <= 'z')
                || (character >= '0' && character <= '9');
    }

    private static String[] splitStrict(String value, String field) {
        if (!value.equals(value.trim()) || value.indexOf('\t') >= 0 || value.contains("  ")) {
            throw invalid("SDP " + field + " contains invalid whitespace");
        }
        return value.split(" ", -1);
    }

    private static int parseAsciiInt(String value, String field) {
        if (!isAsciiDecimal(value)) {
            throw invalid("SDP " + field + " must be ASCII decimal");
        }
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException ignored) {
            throw invalid("SDP " + field + " is out of range");
        }
    }

    private static int parsePositiveInt(String value, String field) {
        int parsed = parseAsciiInt(value, field);
        if (parsed <= 0) {
            throw invalid("SDP " + field + " must be positive");
        }
        return parsed;
    }

    private static boolean isBoundedAsciiDecimal(String value, int maxLength) {
        return !value.isEmpty() && value.length() <= maxLength && isAsciiDecimal(value);
    }

    private static boolean isAsciiDecimal(String value) {
        if (value.isEmpty()) {
            return false;
        }
        for (int index = 0; index < value.length(); index++) {
            char digit = value.charAt(index);
            if (digit < '0' || digit > '9') {
                return false;
            }
        }
        return true;
    }

    private static void requireNotSeen(boolean seen, String field) {
        if (seen) {
            throw invalid("SDP contains duplicate " + field + " fields");
        }
    }

    private static SdpValidationException invalid(String message) {
        return new SdpValidationException(message);
    }
}
