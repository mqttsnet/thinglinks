package com.mqttsnet.thinglinks.video.utils;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IpWhitelistMatcherTest {

    /** 白名单是后加的字段，存量配置都是空的；空值必须当"未启用"，否则升级当天全网设备掉线。 */
    @Test
    void blankWhitelistAllowsEverything() {
        assertTrue(IpWhitelistMatcher.allows(null, "203.0.113.7"));
        assertTrue(IpWhitelistMatcher.allows("", "203.0.113.7"));
        assertTrue(IpWhitelistMatcher.allows("   \n  ", "203.0.113.7"));
    }

    @Test
    void singleAddressMatchesExactlyAndRejectsOthers() {
        assertTrue(IpWhitelistMatcher.allows("192.168.1.10", "192.168.1.10"));
        assertFalse(IpWhitelistMatcher.allows("192.168.1.10", "192.168.1.11"));
    }

    @Test
    void cidrCoversItsRangeOnly() {
        assertTrue(IpWhitelistMatcher.allows("192.168.1.0/24", "192.168.1.254"));
        assertFalse(IpWhitelistMatcher.allows("192.168.1.0/24", "192.168.2.1"));
        // 非 8 的倍数的掩码位要按位比，不能只比整字节
        assertTrue(IpWhitelistMatcher.allows("10.0.0.0/12", "10.15.255.255"));
        assertFalse(IpWhitelistMatcher.allows("10.0.0.0/12", "10.16.0.1"));
    }

    @Test
    void entriesAreSeparatedByCommaSemicolonOrNewline() {
        String whitelist = "192.168.1.10,\n10.0.0.0/8 ; 172.16.0.5";
        assertTrue(IpWhitelistMatcher.allows(whitelist, "10.1.2.3"));
        assertTrue(IpWhitelistMatcher.allows(whitelist, "172.16.0.5"));
        assertFalse(IpWhitelistMatcher.allows(whitelist, "203.0.113.7"));
    }

    @Test
    void ipv6SingleAndCidrBothWork() {
        assertTrue(IpWhitelistMatcher.allows("2001:db8::1", "2001:db8:0:0:0:0:0:1"));
        assertTrue(IpWhitelistMatcher.allows("2001:db8::/32", "2001:db8:abcd::9"));
        assertFalse(IpWhitelistMatcher.allows("2001:db8::/32", "2001:dead::9"));
    }

    /** 地址族不同不能算命中，也不能因为长度不一致就放行 */
    @Test
    void crossFamilyEntryDoesNotMatch() {
        assertFalse(IpWhitelistMatcher.allows("192.168.1.0/24", "2001:db8::1"));
        assertFalse(IpWhitelistMatcher.allows("2001:db8::/32", "192.168.1.1"));
    }

    /** 白名单已启用却拿不到来源地址时按拒绝处理，不留绕过口子 */
    @Test
    void unresolvableRemoteIsRejectedWhenWhitelistEnabled() {
        assertFalse(IpWhitelistMatcher.allows("192.168.1.10", null));
        assertFalse(IpWhitelistMatcher.allows("192.168.1.10", "not-an-ip"));
    }

    /** 主机名不能进白名单：放进去会让 InetAddress 触发 DNS 解析 */
    @Test
    void hostnamesAreRejectedInsteadOfResolved() {
        assertEquals(List.of("example.com"), IpWhitelistMatcher.invalidEntries("example.com"));
        assertFalse(IpWhitelistMatcher.allows("example.com", "93.184.216.34"));
    }

    @Test
    void invalidEntriesAreReportedForSaveTimeValidation() {
        assertEquals(List.of(), IpWhitelistMatcher.invalidEntries("192.168.1.0/24, 10.0.0.1"));
        assertEquals(List.of("192.168.1.0/33"),
                IpWhitelistMatcher.invalidEntries("192.168.1.0/24, 192.168.1.0/33"));
        assertEquals(List.of("999.1.1.1"), IpWhitelistMatcher.invalidEntries("999.1.1.1"));
    }
}
