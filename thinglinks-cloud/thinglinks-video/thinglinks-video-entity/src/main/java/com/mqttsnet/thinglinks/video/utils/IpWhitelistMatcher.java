package com.mqttsnet.thinglinks.video.utils;

import cn.hutool.core.util.StrUtil;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;

/**
 * 来源 IP 白名单匹配：条目支持单个 IP 与 CIDR 网段，IPv4 / IPv6 都可以。
 * <p>
 * 条目之间用逗号、分号、空白或换行分隔，便于用户在文本域里一行一条地维护。
 * <p>
 * <b>留空表示不启用</b>。这条语义不能改：白名单是后加的字段，存量配置全是空值，
 * 若把空值当成"谁都不许注册"，升级当天所有设备会一起掉线。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-03
 */
public final class IpWhitelistMatcher {

    private IpWhitelistMatcher() {
    }

    /**
     * 判断来源地址是否被白名单放行。
     *
     * @param whitelist 白名单原文；为空表示未启用，一律放行
     * @param remoteIp  来源地址字面量
     * @return 放行返回 true
     */
    public static boolean allows(String whitelist, String remoteIp) {
        List<String> entries = parse(whitelist);
        if (entries.isEmpty()) {
            return true;
        }
        byte[] remote = toAddressBytes(remoteIp);
        if (remote == null) {
            // 白名单已启用却拿不到可解析的来源地址，按拒绝处理，不给绕过的口子
            return false;
        }
        for (String entry : entries) {
            if (matches(entry, remote)) {
                return true;
            }
        }
        return false;
    }

    /** 拆出白名单条目；顺带去掉空条目 */
    public static List<String> parse(String whitelist) {
        if (StrUtil.isBlank(whitelist)) {
            return List.of();
        }
        List<String> entries = new ArrayList<>();
        for (String raw : whitelist.split("[,;\\s]+")) {
            String entry = raw.trim();
            if (!entry.isEmpty()) {
                entries.add(entry);
            }
        }
        return entries;
    }

    /** 返回无法解析的条目，供保存前校验用；全部合法时返回空列表 */
    public static List<String> invalidEntries(String whitelist) {
        List<String> invalid = new ArrayList<>();
        for (String entry : parse(whitelist)) {
            if (!isValidEntry(entry)) {
                invalid.add(entry);
            }
        }
        return invalid;
    }

    private static boolean isValidEntry(String entry) {
        int slash = entry.indexOf('/');
        if (slash < 0) {
            return toAddressBytes(entry) != null;
        }
        byte[] network = toAddressBytes(entry.substring(0, slash));
        if (network == null) {
            return false;
        }
        Integer prefix = parsePrefix(entry.substring(slash + 1));
        return prefix != null && prefix <= network.length * 8;
    }

    private static boolean matches(String entry, byte[] remote) {
        int slash = entry.indexOf('/');
        if (slash < 0) {
            byte[] single = toAddressBytes(entry);
            return single != null && java.util.Arrays.equals(single, remote);
        }
        byte[] network = toAddressBytes(entry.substring(0, slash));
        Integer prefix = parsePrefix(entry.substring(slash + 1));
        if (network == null || prefix == null
                || network.length != remote.length
                || prefix > network.length * 8) {
            // 网段与来源不是同一地址族（IPv4 网段 vs IPv6 来源）时直接跳过，不是放行
            return false;
        }
        int fullBytes = prefix / 8;
        for (int i = 0; i < fullBytes; i++) {
            if (network[i] != remote[i]) {
                return false;
            }
        }
        int remainingBits = prefix % 8;
        if (remainingBits == 0) {
            return true;
        }
        int mask = 0xFF << (8 - remainingBits);
        return (network[fullBytes] & mask) == (remote[fullBytes] & mask);
    }

    private static Integer parsePrefix(String value) {
        try {
            int prefix = Integer.parseInt(value.trim());
            return prefix < 0 ? null : prefix;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    /**
     * 解析 IP 字面量。
     * <p>
     * IPv4 自己解析，不走 {@link InetAddress#getByName}：像 {@code 999.1.1.1} 这种不是合法字面量的串
     * 会被它当主机名去做 DNS 解析，泛解析的 DNS 下还会解析成功，等于把任意域名放进了白名单。
     * 含冒号的串 DNS 不可能解析，交给 getByName 处理 IPv6（含 {@code %zone}）是安全的。
     */
    private static byte[] toAddressBytes(String value) {
        if (StrUtil.isBlank(value)) {
            return null;
        }
        String literal = value.trim();
        if (literal.indexOf(':') >= 0) {
            try {
                return InetAddress.getByName(literal).getAddress();
            } catch (UnknownHostException | SecurityException ignored) {
                return null;
            }
        }
        return parseIpv4(literal);
    }

    private static byte[] parseIpv4(String literal) {
        String[] parts = literal.split("\\.", -1);
        if (parts.length != 4) {
            return null;
        }
        byte[] address = new byte[4];
        for (int i = 0; i < 4; i++) {
            String part = parts[i];
            if (part.isEmpty() || part.length() > 3) {
                return null;
            }
            int octet = 0;
            for (int j = 0; j < part.length(); j++) {
                char c = part.charAt(j);
                if (c < '0' || c > '9') {
                    return null;
                }
                octet = octet * 10 + (c - '0');
            }
            if (octet > 255) {
                return null;
            }
            address[i] = (byte) octet;
        }
        return address;
    }
}
