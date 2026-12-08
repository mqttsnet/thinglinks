package com.mqttsnet.thinglinks.video.jt1078.handler;

import com.mqttsnet.thinglinks.video.jt1078.codec.Jt808Header;
import com.mqttsnet.thinglinks.video.jt1078.codec.Jt808Message;
import com.mqttsnet.thinglinks.video.jt1078.codec.Jt808MessageId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Description:
 * 上行分包的重组。
 *
 * <p>消息体长度字段只有 10 位，一包 0x1205 最多装 36 条资源，录像多的终端必然分包。
 * 逐片当整条消息解的话，第二片的续传字节会被当成应答头解出一组合法但错误的值。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-11
 */
class Jt808SubpackageAssemblyTest {

    private static final String SIM = "13800138000";

    private final Jt808SubpackageAssembler assembler = new Jt808SubpackageAssembler();

    @Test
    @DisplayName("不分包的消息原样放行")
    void passesThroughAMessageThatWasNeverSplit() {
        byte[] body = "whole".getBytes(StandardCharsets.US_ASCII);

        assertArrayEquals(body, assembler.accept(message(body, false, 0, 0)).orElseThrow());
    }

    @Test
    @DisplayName("收齐之后才给出完整消息体，顺序按包序号而不是到达顺序")
    void assemblesOnlyWhenEveryFragmentArrivedAndKeepsPacketOrder() {
        assertTrue(assembler.accept(message(bytes("CCC"), true, 3, 3)).isEmpty());
        assertTrue(assembler.accept(message(bytes("A"), true, 3, 1)).isEmpty());

        Optional<byte[]> assembled = assembler.accept(message(bytes("BB"), true, 3, 2));

        assertArrayEquals(bytes("ABBCCC"), assembled.orElseThrow());
        assertEquals(0, assembler.pendingCount(), "收齐后不该留下残包");
    }

    @Test
    @DisplayName("终端重发同一片不会把消息体撑长")
    void toleratesARetransmittedFragment() {
        assertTrue(assembler.accept(message(bytes("A"), true, 2, 1)).isEmpty());
        assertTrue(assembler.accept(message(bytes("A"), true, 2, 1)).isEmpty());

        assertArrayEquals(bytes("AB"), assembler.accept(message(bytes("B"), true, 2, 2)).orElseThrow());
    }

    @Test
    @DisplayName("包序号越界的片直接丢，不占重组位")
    void dropsAFragmentWhoseIndexIsOutOfRange() {
        assertTrue(assembler.accept(message(bytes("X"), true, 2, 0)).isEmpty());
        assertTrue(assembler.accept(message(bytes("X"), true, 2, 3)).isEmpty());

        assertEquals(0, assembler.pendingCount());
    }

    @Test
    @DisplayName("终端改了总包数就按新的一轮重来，不混着拼")
    void restartsWhenTheTerminalChangesTheTotal() {
        assertTrue(assembler.accept(message(bytes("A"), true, 3, 1)).isEmpty());

        assertArrayEquals(bytes("XY"),
                assembler.accept(message(bytes("X"), true, 2, 1))
                        .or(() -> assembler.accept(message(bytes("Y"), true, 2, 2)))
                        .orElseThrow());
    }

    @Test
    @DisplayName("两台车的同号消息各拼各的")
    void keepsFragmentsOfDifferentTerminalsApart() {
        assertTrue(assembler.accept(message(SIM, bytes("A"), 2, 1)).isEmpty());
        assertTrue(assembler.accept(message("13800138001", bytes("P"), 2, 1)).isEmpty());

        assertArrayEquals(bytes("AB"), assembler.accept(message(SIM, bytes("B"), 2, 2)).orElseThrow());
        assertArrayEquals(bytes("PQ"),
                assembler.accept(message("13800138001", bytes("Q"), 2, 2)).orElseThrow());
    }

    @Test
    @DisplayName("放弃一次查询后残包要能清掉")
    void discardsPendingFragmentsOnDemand() {
        assertTrue(assembler.accept(message(bytes("A"), true, 2, 1)).isEmpty());
        assertEquals(1, assembler.pendingCount());

        assembler.discard(SIM, Jt808MessageId.TERMINAL_AV_RESOURCE_LIST);

        assertEquals(0, assembler.pendingCount());
    }

    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.US_ASCII);
    }

    private static Jt808Message message(byte[] body, boolean subpackage, int total, int index) {
        return message(SIM, body, subpackage, total, index);
    }

    private static Jt808Message message(String sim, byte[] body, int total, int index) {
        return message(sim, body, true, total, index);
    }

    private static Jt808Message message(String sim, byte[] body,
                                        boolean subpackage, int total, int index) {
        return Jt808Message.builder()
                .header(Jt808Header.builder()
                        .messageId(Jt808MessageId.TERMINAL_AV_RESOURCE_LIST)
                        .simNumber(sim)
                        .subpackage(subpackage)
                        .totalPackets(total)
                        .packetIndex(index)
                        .build())
                .body(body)
                .build();
    }
}
