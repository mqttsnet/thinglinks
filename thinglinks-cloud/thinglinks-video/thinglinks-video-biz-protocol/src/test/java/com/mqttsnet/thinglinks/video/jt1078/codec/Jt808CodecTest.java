package com.mqttsnet.thinglinks.video.jt1078.codec;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.HexFormat;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Description:
 * JT/T 808 编解码的字节级测试。
 *
 * <p>字节序、转义顺序、BCD 补位这三处出错时，报文往往仍能被部分终端接受，
 * 表现为「大部分设备正常、个别设备连不上」，很难从日志定位。
 * 因此这里用手工推算的黄金报文把字节序列钉死。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-07
 */
class Jt808CodecTest {

    private static final HexFormat HEX = HexFormat.of();

    /**
     * 手工推算的 2019 版终端心跳报文。
     *
     * <pre>
     * 7e                          起始标识位
     * 00 02                       消息 ID = 0x0002 终端心跳
     * 40 00                       消息体属性：bit14 版本标识 = 1，消息体长度 = 0
     * 01                          协议版本号 = 1
     * 00000000013800138000        终端手机号 BCD[10]，即 13800138000 左补 0
     * 00 01                       消息流水号 = 1
     * e8                          校验码：上述 17 字节逐字节异或
     * 7e                          结束标识位
     * </pre>
     */
    private static final String HEARTBEAT_2019 =
            "7e000240000100000000013800138000" + "0001" + "e8" + "7e";

    @Nested
    @DisplayName("校验码")
    class Checksum {

        @Test
        @DisplayName("黄金报文的校验码为 0xe8")
        void goldenChecksum() {
            byte[] frame = HEX.parseHex(HEARTBEAT_2019);
            // 去掉首尾标识位与校验码本身，对剩余 17 字节做异或。
            byte actual = Jt808Codec.checksum(frame, 1, frame.length - 3);
            assertEquals((byte) 0xe8, actual);
        }

        @Test
        @DisplayName("空范围的校验码为 0")
        void emptyRange() {
            assertEquals((byte) 0, Jt808Codec.checksum(new byte[]{1, 2, 3}, 1, 0));
        }
    }

    @Nested
    @DisplayName("转义")
    class Escape {

        @Test
        @DisplayName("0x7e 转义为 0x7d 0x02，0x7d 转义为 0x7d 0x01")
        void escapeBothBytes() {
            byte[] raw = {0x30, 0x7e, 0x31, 0x7d, 0x32};
            assertArrayEquals(
                    new byte[]{0x30, 0x7d, 0x02, 0x31, 0x7d, 0x01, 0x32},
                    Jt808Codec.escape(raw));
        }

        @Test
        @DisplayName("无需转义时内容不变")
        void noEscapeNeeded() {
            byte[] raw = {0x01, 0x02, 0x03};
            assertArrayEquals(raw, Jt808Codec.escape(raw));
        }

        @Test
        @DisplayName("转义与反转义可往返")
        void roundTrip() {
            byte[] raw = {0x7e, 0x7d, 0x7e, 0x00, (byte) 0xff, 0x7d};
            assertArrayEquals(raw, Jt808Codec.unescape(Jt808Codec.escape(raw)));
        }

        @Test
        @DisplayName("非法转义序列直接抛异常而不是静默保留")
        void illegalEscapeSequence() {
            // 0x7d 后跟 0x03 不是合法转义，静默容忍会让后续按错误长度切分。
            Jt808DecodeException e = assertThrows(Jt808DecodeException.class,
                    () -> Jt808Codec.unescape(new byte[]{0x7d, 0x03}));
            assertTrue(e.getMessage().contains("非法转义"));
        }

        @Test
        @DisplayName("末尾被截断的转义序列抛异常")
        void truncatedEscape() {
            assertThrows(Jt808DecodeException.class,
                    () -> Jt808Codec.unescape(new byte[]{0x01, 0x7d}));
        }
    }

    @Nested
    @DisplayName("BCD 编解码")
    class Bcd {

        @Test
        @DisplayName("手机号编为 BCD[10] 时左侧补 0")
        void encodePhoneNumber() {
            assertEquals("00000000013800138000",
                    HEX.formatHex(Jt808Codec.toBcd("13800138000", 10)));
        }

        @Test
        @DisplayName("2013 版用 BCD[6]")
        void encode2013() {
            assertEquals("000013800138", HEX.formatHex(Jt808Codec.toBcd("13800138", 6)));
        }

        @Test
        @DisplayName("解码去掉左侧补位的 0")
        void decodeStripsPadding() {
            byte[] bcd = HEX.parseHex("00000000013800138000");
            assertEquals("13800138000", Jt808Codec.fromBcd(bcd, 0, 10));
        }

        @Test
        @DisplayName("编解码往返一致")
        void roundTrip() {
            String sim = "13800138000";
            assertEquals(sim, Jt808Codec.fromBcd(Jt808Codec.toBcd(sim, 10), 0, 10));
        }

        @Test
        @DisplayName("以 0 开头的号码往返后会丢掉前导 0，这是 BCD 补位的固有限制")
        void leadingZeroIsNotRoundTrippable() {
            // BCD 用左补 0 填满固定长度，因此无法区分「补位的 0」与「号码本身的 0」。
            // 解码时若保留前导 0，反而会把补位的 0 一起带出来，与库里的号码对不上。
            // 取舍是去掉前导 0：现网车载终端号不以 0 开头，真出现时应在接入前规范化。
            assertEquals("13800138000",
                    Jt808Codec.fromBcd(Jt808Codec.toBcd("013800138000", 10), 0, 10));
        }

        @Test
        @DisplayName("全 0 解出空串，便于上层空值校验直接命中")
        void allZeroYieldsEmpty() {
            assertEquals("", Jt808Codec.fromBcd(new byte[10], 0, 10));
        }

        @Test
        @DisplayName("含非数字字符时拒绝编码")
        void rejectNonDigit() {
            assertThrows(IllegalArgumentException.class, () -> Jt808Codec.toBcd("1380013800a", 10));
        }

        @Test
        @DisplayName("超出容量时拒绝编码")
        void rejectOverflow() {
            assertThrows(IllegalArgumentException.class, () -> Jt808Codec.toBcd("1".repeat(21), 10));
        }
    }

    @Nested
    @DisplayName("报文编解码")
    class Frame {

        @Test
        @DisplayName("编码心跳得到黄金报文")
        void encodeHeartbeat() {
            Jt808Header header = Jt808Header.builder()
                    .messageId(Jt808MessageId.TERMINAL_HEARTBEAT)
                    .simNumber("13800138000")
                    .serialNo(1)
                    .build();
            byte[] frame = Jt808MessageEncoder.encode(
                    Jt808Message.builder().header(header).build());
            assertEquals(HEARTBEAT_2019, HEX.formatHex(frame));
        }

        @Test
        @DisplayName("解码黄金报文还原全部头字段")
        void decodeHeartbeat() {
            Jt808Message msg = Jt808MessageDecoder.decodeFrame(HEX.parseHex(HEARTBEAT_2019));
            assertEquals(Jt808MessageId.TERMINAL_HEARTBEAT, msg.messageId());
            assertEquals("13800138000", msg.simNumber());
            assertEquals(1, msg.getHeader().getSerialNo());
            assertTrue(msg.getHeader().isVersion2019());
            assertFalse(msg.getHeader().isSubpackage());
            assertEquals(0, msg.getBody().length);
        }

        @Test
        @DisplayName("2019 版消息头 17 字节，2013 版 12 字节")
        void headerLengthByVersion() {
            assertEquals(17, Jt808Header.builder().version2019(true).build().headerLength());
            assertEquals(12, Jt808Header.builder().version2019(false).build().headerLength());
            assertEquals(21, Jt808Header.builder().version2019(true).subpackage(true).build().headerLength());
        }

        @Test
        @DisplayName("2013 版报文可往返")
        void roundTrip2013() {
            Jt808Header header = Jt808Header.builder()
                    .messageId(Jt808MessageId.TERMINAL_AUTH)
                    .version2019(false)
                    .simNumber("13800138")
                    .serialNo(7)
                    .build();
            byte[] body = "auth-code".getBytes(Jt808Message.CHARSET);
            byte[] frame = Jt808MessageEncoder.encode(
                    Jt808Message.builder().header(header).body(body).build());

            Jt808Message decoded = Jt808MessageDecoder.decodeFrame(frame);
            assertFalse(decoded.getHeader().isVersion2019());
            assertEquals("13800138", decoded.simNumber());
            assertEquals(7, decoded.getHeader().getSerialNo());
            assertArrayEquals(body, decoded.getBody());
        }

        @Test
        @DisplayName("消息体含 0x7e 时仍可往返")
        void roundTripWithEscapedBody() {
            Jt808Header header = Jt808Header.builder()
                    .messageId(Jt808MessageId.TERMINAL_LOCATION_REPORT)
                    .simNumber("13800138000")
                    .serialNo(2)
                    .build();
            byte[] body = {0x7e, 0x7d, 0x00, 0x7e};
            byte[] frame = Jt808MessageEncoder.encode(
                    Jt808Message.builder().header(header).body(body).build());
            assertArrayEquals(body, Jt808MessageDecoder.decodeFrame(frame).getBody());
        }

        @Test
        @DisplayName("分包字段可往返")
        void roundTripSubpackage() {
            Jt808Header header = Jt808Header.builder()
                    .messageId(Jt808MessageId.TERMINAL_AV_RESOURCE_LIST)
                    .simNumber("13800138000")
                    .serialNo(3)
                    .subpackage(true)
                    .totalPackets(5)
                    .packetIndex(2)
                    .build();
            byte[] frame = Jt808MessageEncoder.encode(
                    Jt808Message.builder().header(header).body(new byte[]{1, 2}).build());

            Jt808Header decoded = Jt808MessageDecoder.decodeFrame(frame).getHeader();
            assertTrue(decoded.isSubpackage());
            assertEquals(5, decoded.getTotalPackets());
            assertEquals(2, decoded.getPacketIndex());
        }

        @Test
        @DisplayName("校验码被篡改时拒绝解码")
        void rejectBadChecksum() {
            byte[] frame = HEX.parseHex(HEARTBEAT_2019);
            frame[frame.length - 2] ^= 0x01;
            Jt808DecodeException e = assertThrows(Jt808DecodeException.class,
                    () -> Jt808MessageDecoder.decodeFrame(frame));
            assertTrue(e.getMessage().contains("校验码不符"));
        }

        @Test
        @DisplayName("消息体长度字段超出实际内容时拒绝解码")
        void rejectBodyLengthOverflow() {
            // 把消息体属性的长度位改成 10，但实际没有消息体。
            Jt808Header header = Jt808Header.builder()
                    .messageId(Jt808MessageId.TERMINAL_HEARTBEAT)
                    .simNumber("13800138000")
                    .serialNo(1)
                    .build();
            byte[] frame = Jt808MessageEncoder.encode(
                    Jt808Message.builder().header(header).build());
            byte[] raw = Jt808Codec.unescape(
                    java.util.Arrays.copyOfRange(frame, 1, frame.length - 1));
            raw[3] = 0x0a;
            raw[raw.length - 1] = Jt808Codec.checksum(raw, 0, raw.length - 1);
            byte[] tampered = Jt808Codec.escape(raw);
            byte[] rebuilt = new byte[tampered.length + 2];
            rebuilt[0] = Jt808Codec.FLAG;
            System.arraycopy(tampered, 0, rebuilt, 1, tampered.length);
            rebuilt[rebuilt.length - 1] = Jt808Codec.FLAG;

            Jt808DecodeException e = assertThrows(Jt808DecodeException.class,
                    () -> Jt808MessageDecoder.decodeFrame(rebuilt));
            assertTrue(e.getMessage().contains("超出实际可读"));
        }
    }
}
