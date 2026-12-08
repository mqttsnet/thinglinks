package com.mqttsnet.thinglinks.video.listener;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 录像归属的取值解析。
 * <p>国标走 SSRC 分配表、代理拉流走代理授权记录，两边存的都是 {@code "设备编号:通道编号"}，
 * 解析口径必须是同一套。半截值绝不能当成设备编号用——那会造出一条指向不存在设备的录像，
 * 比留空更难查。
 */
class RecordOwnerResolutionTest {

    @Test
    void parsesDeviceAndChannel() {
        var owner = MediaRecordMp4EventListener.parseOwner("34020000001320000001:34020000001310000001");
        assertEquals("34020000001320000001", owner.deviceIdentification());
        assertEquals("34020000001310000001", owner.channelIdentification());
        assertNull(owner.planId());
    }

    /** 通道编号里带冒号时按第一个冒号切，设备编号不会被截断。 */
    @Test
    void splitsOnTheFirstColonOnly() {
        var owner = MediaRecordMp4EventListener.parseOwner("dev-1:ch:with:colons");
        assertEquals("dev-1", owner.deviceIdentification());
        assertEquals("ch:with:colons", owner.channelIdentification());
    }

    /** 缺一半、没有冒号、空值一律返回 null，宁可留空也不造半截归属。 */
    @Test
    void refusesMalformedValues() {
        assertNull(MediaRecordMp4EventListener.parseOwner("dev-only"));
        assertNull(MediaRecordMp4EventListener.parseOwner(":ch-only"));
        assertNull(MediaRecordMp4EventListener.parseOwner("dev-1:"));
        assertNull(MediaRecordMp4EventListener.parseOwner("true"));
        assertNull(MediaRecordMp4EventListener.parseOwner(""));
        assertNull(MediaRecordMp4EventListener.parseOwner(null));
    }
}
