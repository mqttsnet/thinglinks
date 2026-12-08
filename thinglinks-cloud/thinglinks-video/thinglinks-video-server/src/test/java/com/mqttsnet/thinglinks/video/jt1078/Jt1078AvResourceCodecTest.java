package com.mqttsnet.thinglinks.video.jt1078;

import com.mqttsnet.thinglinks.video.jt1078.codec.Jt1078AvResource;
import com.mqttsnet.thinglinks.video.jt1078.codec.Jt1078AvResourceCodec;
import com.mqttsnet.thinglinks.video.jt1078.codec.Jt808DecodeException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Description:
 * 0x1205 音视频资源列表的解析。
 *
 * <p>这条报文全是定长字段，错一个字节不会报错，只会解出另一组合法的值，
 * 所以这里逐字段钉死。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-11
 */
class Jt1078AvResourceCodecTest {

    @Test
    @DisplayName("逐字段解出一条资源")
    void parsesEveryFieldOfOneResource() {
        byte[] body = body(7, 3,
                item(2, "260911083000", "260911084530", 0x0000000000000001L, 0, 1, 1, 1048576));

        Jt1078AvResourceCodec.ResourceList result = Jt1078AvResourceCodec.parse(body);

        assertEquals(7, result.replySerialNo());
        assertEquals(3, result.declaredTotal());
        assertEquals(1, result.resources().size());
        Jt1078AvResource resource = result.resources().get(0);
        assertEquals(2, resource.channelNo());
        assertEquals(LocalDateTime.of(2026, 9, 11, 8, 30, 0), resource.startTime());
        assertEquals(LocalDateTime.of(2026, 9, 11, 8, 45, 30), resource.endTime());
        assertEquals(1L, resource.alarmFlag());
        assertEquals(0, resource.dataType());
        assertEquals(1, resource.streamType());
        assertEquals(1, resource.storageType());
        assertEquals(1048576L, resource.fileSizeBytes());
    }

    @Test
    @DisplayName("时间里的前导 0 必须原样保留")
    void keepsLeadingZeroesInsideTheFixedWidthTimestamp() {
        // Jt808Codec.fromBcd 会剥掉左侧补位的 0，用它解这个字段会把 09 月 01 日
        // 解成另一个日期——依然是合法时间，错得不报错
        byte[] body = body(1, 1,
                item(1, "260901000500", "260901001000", 0L, 0, 0, 0, 1024));

        Jt1078AvResource resource = Jt1078AvResourceCodec.parse(body).resources().get(0);

        assertEquals(LocalDateTime.of(2026, 9, 1, 0, 5, 0), resource.startTime());
        assertEquals(LocalDateTime.of(2026, 9, 1, 0, 10, 0), resource.endTime());
    }

    @Test
    @DisplayName("多条资源按报文顺序解出")
    void parsesEveryResourceInTheList() {
        byte[] body = body(9, 2,
                item(1, "260911080000", "260911081000", 0L, 0, 1, 1, 10),
                item(3, "260911090000", "260911091500", 0L, 2, 2, 1, 20));

        List<Jt1078AvResource> resources = Jt1078AvResourceCodec.parse(body).resources();

        assertEquals(2, resources.size());
        assertEquals(1, resources.get(0).channelNo());
        assertEquals(3, resources.get(1).channelNo());
        assertEquals(20L, resources.get(1).fileSizeBytes());
    }

    @Test
    @DisplayName("自报总数与实收条数不一致时照常交付已成形的项")
    void deliversWhatArrivedEvenWhenTheDeclaredTotalDisagrees() {
        byte[] body = body(4, 99, item(1, "260911080000", "260911081000", 0L, 0, 0, 0, 1));

        Jt1078AvResourceCodec.ResourceList result = Jt1078AvResourceCodec.parse(body);

        assertEquals(99, result.declaredTotal());
        assertEquals(1, result.resources().size());
    }

    @Test
    @DisplayName("尾部不是整项时只丢那半条，不丢整份列表")
    void keepsWholeItemsWhenTheTailIsTruncated() {
        byte[] complete = body(5, 2, item(1, "260911080000", "260911081000", 0L, 0, 0, 0, 1));
        byte[] truncated = new byte[complete.length + 9];
        System.arraycopy(complete, 0, truncated, 0, complete.length);

        assertEquals(1, Jt1078AvResourceCodec.parse(truncated).resources().size());
    }

    @Test
    @DisplayName("时间字段不是合法 BCD 时跳过该项而不是整份报错")
    void skipsAnItemWhoseTimestampIsNotValidBcd() {
        byte[] body = body(6, 2,
                item(1, "260911080000", "260911081000", 0L, 0, 0, 0, 1),
                item(2, "261399080000", "260911081000", 0L, 0, 0, 0, 1));

        List<Jt1078AvResource> resources = Jt1078AvResourceCodec.parse(body).resources();

        assertEquals(1, resources.size());
        assertEquals(1, resources.get(0).channelNo());
    }

    @Test
    @DisplayName("空列表是合法应答：终端就是没有录像")
    void acceptsAnEmptyListAsAValidAnswer() {
        Jt1078AvResourceCodec.ResourceList result = Jt1078AvResourceCodec.parse(body(11, 0));

        assertEquals(11, result.replySerialNo());
        assertTrue(result.resources().isEmpty());
    }

    @Test
    @DisplayName("连应答头都不完整就明确报错，不猜")
    void rejectsABodyTooShortToCarryTheReplyHeader() {
        assertThrows(Jt808DecodeException.class, () -> Jt1078AvResourceCodec.parse(new byte[5]));
        assertThrows(Jt808DecodeException.class, () -> Jt1078AvResourceCodec.parse(null));
    }

    private static byte[] body(int replySerialNo, long declaredTotal, byte[]... items) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write((replySerialNo >> 8) & 0xff);
        out.write(replySerialNo & 0xff);
        out.write((int) ((declaredTotal >> 24) & 0xff));
        out.write((int) ((declaredTotal >> 16) & 0xff));
        out.write((int) ((declaredTotal >> 8) & 0xff));
        out.write((int) (declaredTotal & 0xff));
        for (byte[] item : items) {
            out.write(item, 0, item.length);
        }
        return out.toByteArray();
    }

    private static byte[] item(int channelNo, String start, String end, long alarmFlag,
                               int dataType, int streamType, int storageType, long fileSize) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(Jt1078AvResource.ITEM_LENGTH);
        out.write(channelNo);
        writeBcd(out, start);
        writeBcd(out, end);
        for (int i = 7; i >= 0; i--) {
            out.write((int) ((alarmFlag >> (i * 8)) & 0xff));
        }
        out.write(dataType);
        out.write(streamType);
        out.write(storageType);
        out.write((int) ((fileSize >> 24) & 0xff));
        out.write((int) ((fileSize >> 16) & 0xff));
        out.write((int) ((fileSize >> 8) & 0xff));
        out.write((int) (fileSize & 0xff));
        return out.toByteArray();
    }

    /** 按字面量写 BCD，不做任何补位或裁剪——报文里就是定长的十二位数字。 */
    private static void writeBcd(ByteArrayOutputStream out, String digits) {
        for (int i = 0; i < 12; i += 2) {
            out.write(((digits.charAt(i) - '0') << 4) | (digits.charAt(i + 1) - '0'));
        }
    }
}
