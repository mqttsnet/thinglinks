package com.mqttsnet.thinglinks.video.utils.gb28181;

import cn.hutool.core.util.StrUtil;
import com.google.common.net.InetAddresses;

import javax.sip.SipFactory;
import javax.sip.address.SipURI;
import java.net.InetAddress;
import java.util.Iterator;
import java.util.Locale;
import java.util.Objects;

/** Pure, bounded canonicalization for the direct-SIP dialog subset used by talk INVITE/BYE. */
public final class DirectSipUriNormalizer {

    private static final int MAX_PORT = 65_535;

    private DirectSipUriNormalizer() {
    }

    public static String normalize(String value) {
        try {
            if (!(SipFactory.getInstance().createAddressFactory().createURI(value)
                    instanceof SipURI uri)) {
                throw new IllegalArgumentException("direct SIP URI is invalid");
            }
            return normalize(uri, uri.getUser());
        } catch (Exception malformed) {
            throw new IllegalArgumentException("direct SIP URI is invalid", malformed);
        }
    }

    public static String normalize(SipURI uri, String expectedUser) {
        if (uri == null || uri.isSecure() || !visibleAscii(expectedUser, 128)
                || !Objects.equals(expectedUser, uri.getUser()) || hasUnsafeRouting(uri)) {
            throw new IllegalArgumentException("direct SIP URI is invalid");
        }
        String host = normalizeHost(uri.getHost());
        int port = uri.getPort();
        if (port != -1 && (port < 1 || port > MAX_PORT)) {
            throw new IllegalArgumentException("direct SIP URI port is invalid");
        }
        boolean explicitTransport = StrUtil.isNotBlank(uri.getTransportParam());
        if (explicitTransport && !"udp".equalsIgnoreCase(uri.getTransportParam())) {
            throw new IllegalArgumentException("direct SIP URI transport is invalid");
        }
        return render(expectedUser, host, port, port != -1, explicitTransport);
    }

    public static String normalizeHost(String candidate) {
        if (!visibleAscii(candidate, 255)) {
            throw new IllegalArgumentException("direct SIP URI host is invalid");
        }
        String host = stripBrackets(candidate);
        if (InetAddresses.isInetAddress(host)) {
            if (host.indexOf('%') >= 0 || InetAddresses.isMappedIPv4Address(host)) {
                throw new IllegalArgumentException("direct SIP URI host is invalid");
            }
            InetAddress address = InetAddresses.forString(host);
            byte[] bytes = address.getAddress();
            if (address.isAnyLocalAddress() || address.isLoopbackAddress()
                    || address.isLinkLocalAddress() || address.isMulticastAddress()
                    || ipv4Compatible(bytes)) {
                throw new IllegalArgumentException("direct SIP URI host is unsafe");
            }
            return InetAddresses.toAddrString(address);
        }
        if (!host.matches("[A-Za-z0-9](?:[A-Za-z0-9.-]{0,253}[A-Za-z0-9])?")) {
            throw new IllegalArgumentException("direct SIP URI host is invalid");
        }
        return host.toLowerCase(Locale.ROOT);
    }

    public static String render(String user, String host, int port,
                                boolean explicitPort, boolean explicitTransport) {
        String renderedHost = host.indexOf(':') >= 0 ? '[' + host + ']' : host;
        return "sip:" + user + '@' + renderedHost
                + (explicitPort ? ":" + port : "")
                + (explicitTransport ? ";transport=udp" : "");
    }

    private static boolean hasUnsafeRouting(SipURI uri) {
        if (StrUtil.isNotBlank(uri.getUserPassword()) || StrUtil.isNotBlank(uri.getMethodParam())
                || StrUtil.isNotBlank(uri.getMAddrParam()) || uri.getTTLParam() >= 0
                || uri.hasLrParam() || uri.getHeaderNames().hasNext()) return true;
        Iterator<?> parameters = uri.getParameterNames();
        while (parameters.hasNext()) {
            Object name = parameters.next();
            if (!(name instanceof String parameter)
                    || !"transport".equalsIgnoreCase(parameter)) return true;
        }
        return false;
    }

    private static String stripBrackets(String value) {
        return value.length() >= 2 && value.startsWith("[") && value.endsWith("]")
                ? value.substring(1, value.length() - 1) : value;
    }

    private static boolean ipv4Compatible(byte[] bytes) {
        if (bytes.length != 16) return false;
        for (int index = 0; index < 12; index++) if (bytes[index] != 0) return false;
        return true;
    }

    private static boolean visibleAscii(String value, int maximumLength) {
        if (value == null || value.isEmpty() || value.length() > maximumLength) return false;
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            if (character < 0x21 || character > 0x7e) return false;
        }
        return true;
    }

    }
