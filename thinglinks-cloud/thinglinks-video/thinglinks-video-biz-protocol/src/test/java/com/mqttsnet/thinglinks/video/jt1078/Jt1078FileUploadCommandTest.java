package com.mqttsnet.thinglinks.video.jt1078;

import com.mqttsnet.thinglinks.video.jt1078.codec.Jt1078AvCommands;
import com.mqttsnet.thinglinks.video.jt1078.codec.Jt808Message;
import com.mqttsnet.thinglinks.video.jt1078.codec.Jt808MessageId;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * JT/T 1078 文件上传（0x9206 / 0x9207）。
 *
 * <p>体里连着四段「单字节长度 + 内容」（FTP 地址、用户名、口令、路径）。
 * 这种结构错一个字节，后面全部错位——而错位的结果不是解析失败，
 * 是终端把「口令的前几个字节」当成了路径，照样执行、照样回成功。
 * 所以这里逐字段断言偏移量。</p>
 *
 * @author mqttsnet
 */
class Jt1078FileUploadCommandTest {

    @Test
    void fileUploadBodyLaysOutEveryFieldAtTheRightOffset() {
        byte[] body = Jt1078AvCommands.fileUploadRequest(
                "10.0.0.8", 21, "ftpuser", "pw", "/rec/2026", 3,
                "260911080000", "260911081000", null,
                (byte) 2, (byte) 1, (byte) 1, (byte) 0x04);

        int at = 0;
        at = assertSegment(body, at, "10.0.0.8", "FTP 地址");
        int port = ((body[at] & 0xff) << 8) | (body[at + 1] & 0xff);
        assertEquals(21, port, "FTP 端口");
        at += 2;
        at = assertSegment(body, at, "ftpuser", "用户名");
        at = assertSegment(body, at, "pw", "口令");
        at = assertSegment(body, at, "/rec/2026", "上传路径");

        assertEquals(3, body[at] & 0xff, "逻辑通道号");
        at += 1;
        at += 6;  // 开始时间 BCD[6]
        at += 6;  // 结束时间 BCD[6]

        byte[] alarm = new byte[8];
        System.arraycopy(body, at, alarm, 0, 8);
        assertArrayEquals(new byte[8], alarm, "报警标志留空时应为 8 个 0，而不是省略");
        at += 8;

        assertEquals(2, body[at] & 0xff, "资源类型");
        assertEquals(1, body[at + 1] & 0xff, "码流类型");
        assertEquals(1, body[at + 2] & 0xff, "存储位置");
        assertEquals(0x04, body[at + 3] & 0xff, "任务执行条件");
        assertEquals(at + 4, body.length, "体尾部不应有多余字节");
    }

    @Test
    void alarmFlagMustBeEightBytesWhenGiven() {
        // 给了长度不对的报警标志就必须当场拒绝：写进去会让后面四个字段整体错位，
        // 而终端不会报错，只会按错位后的值执行。
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> Jt1078AvCommands.fileUploadRequest("h", 21, "u", "p", "/x", 1,
                        "260911080000", "260911081000", new byte[4],
                        (byte) 0, (byte) 0, (byte) 0, (byte) 0));
        assertTrue(ex.getMessage().contains("8 字节"), ex.getMessage());
    }

    @Test
    void oversizedSegmentIsRejectedInsteadOfTruncated() {
        // 长度前缀是单字节，超过 255 会被截断成另一个地址或另一份凭据。
        String tooLong = "x".repeat(256);

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> Jt1078AvCommands.fileUploadRequest(tooLong, 21, "u", "p", "/x", 1,
                        "260911080000", "260911081000", null,
                        (byte) 0, (byte) 0, (byte) 0, (byte) 0));
        assertTrue(ex.getMessage().contains("超过 255 字节"), ex.getMessage());
    }

    @Test
    void uploadControlBodyIsSerialNoThenControl() {
        byte[] body = Jt1078AvCommands.fileUploadControl(0x1234, (byte) 2);

        assertEquals(3, body.length);
        assertEquals(0x12, body[0] & 0xff);
        assertEquals(0x34, body[1] & 0xff);
        assertEquals(2, body[2] & 0xff, "2 = 取消");
    }

    @Test
    void messageIdsAreRegistered() {
        assertEquals(0x9206, Jt808MessageId.PLATFORM_FILE_UPLOAD);
        assertEquals(0x9207, Jt808MessageId.PLATFORM_FILE_UPLOAD_CONTROL);
        assertEquals(0x1206, Jt808MessageId.TERMINAL_FILE_UPLOAD_COMPLETE);
    }

    /**
     * 断言一段「单字节长度 + GBK 内容」，返回下一段的起始偏移。
     */
    private int assertSegment(byte[] body, int at, String expected, String name) {
        byte[] raw = expected.getBytes(Jt808Message.CHARSET);
        assertEquals(raw.length, body[at] & 0xff, name + " 的长度前缀");
        byte[] actual = new byte[raw.length];
        System.arraycopy(body, at + 1, actual, 0, raw.length);
        assertArrayEquals(raw, actual, name + " 的内容");
        return at + 1 + raw.length;
    }
}
