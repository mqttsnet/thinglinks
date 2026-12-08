package com.mqttsnet.thinglinks.video.jt1078.codec;

import lombok.extern.slf4j.Slf4j;

import java.time.DateTimeException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Description:
 * 终端上传音视频资源列表 0x1205 的解析。
 *
 * <p>报文形状：应答流水号 WORD + 资源总数 DWORD + N 个 28 字节的资源项。
 * 应答流水号指向平台先前那条 0x9205 的流水号，是把应答认回请求的唯一依据。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-11
 */
@Slf4j
public final class Jt1078AvResourceCodec {

    /** 应答流水号 WORD + 资源总数 DWORD。 */
    private static final int HEADER_LENGTH = 6;

    private Jt1078AvResourceCodec() {
    }

    /**
     * 一次应答的解析结果。
     *
     * @param replySerialNo   应答流水号，对应平台那条 0x9205
     * @param declaredTotal   终端自报的资源总数
     * @param resources       实际解出的资源项
     */
    public record ResourceList(int replySerialNo, long declaredTotal, List<Jt1078AvResource> resources) {
    }

    /**
     * 解析 0x1205 的消息体。
     *
     * @param body 完整消息体；分包的应答必须先重组再进来
     * @return 解析结果
     * @throws Jt808DecodeException 消息体连应答头都不完整
     */
    public static ResourceList parse(byte[] body) {
        if (body == null || body.length < HEADER_LENGTH) {
            throw new Jt808DecodeException("音视频资源列表应答长度不足: len="
                    + (body == null ? 0 : body.length));
        }
        int replySerialNo = ((body[0] & 0xff) << 8) | (body[1] & 0xff);
        long declaredTotal = ((long) (body[2] & 0xff) << 24) | ((body[3] & 0xff) << 16)
                | ((body[4] & 0xff) << 8) | (body[5] & 0xff);

        int payload = body.length - HEADER_LENGTH;
        int count = payload / Jt1078AvResource.ITEM_LENGTH;
        if (payload % Jt1078AvResource.ITEM_LENGTH != 0) {
            // 尾巴不是整项：多半是分包没重组齐，或终端多写了字节。已经成形的项照收，
            // 静默丢掉更糟——用户看到的是"少了几段录像"，而不是"这条应答有问题"。
            log.warn("[JT1078] 音视频资源列表尾部不是整项，按已成形的项解析: 流水号={}, 余={}字节",
                    replySerialNo, payload % Jt1078AvResource.ITEM_LENGTH);
        }
        List<Jt1078AvResource> resources = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            int at = HEADER_LENGTH + i * Jt1078AvResource.ITEM_LENGTH;
            Jt1078AvResource resource = parseItem(body, at, replySerialNo);
            if (resource != null) {
                resources.add(resource);
            }
        }
        if (declaredTotal != resources.size()) {
            // 终端自报的总数与实际条数对不上是常见现象（分包丢了、或它按"总数"报了全量）。
            // 不当错误处理，但要留痕，否则"少了几段"永远查不出是哪一层丢的。
            log.info("[JT1078] 音视频资源自报总数与实收条数不一致: 流水号={}, 自报={}, 实收={}",
                    replySerialNo, declaredTotal, resources.size());
        }
        return new ResourceList(replySerialNo, declaredTotal, resources);
    }

    private static Jt1078AvResource parseItem(byte[] body, int at, int replySerialNo) {
        int channelNo = body[at] & 0xff;
        LocalDateTime startTime = parseTime(body, at + 1);
        LocalDateTime endTime = parseTime(body, at + 7);
        if (startTime == null || endTime == null) {
            log.warn("[JT1078] 音视频资源项时间不可解析，已跳过: 流水号={}, 通道={}",
                    replySerialNo, channelNo);
            return null;
        }
        long alarmFlag = 0L;
        for (int i = 0; i < 8; i++) {
            alarmFlag = (alarmFlag << 8) | (body[at + 13 + i] & 0xff);
        }
        int dataType = body[at + 21] & 0xff;
        int streamType = body[at + 22] & 0xff;
        int storageType = body[at + 23] & 0xff;
        long fileSize = ((long) (body[at + 24] & 0xff) << 24) | ((body[at + 25] & 0xff) << 16)
                | ((body[at + 26] & 0xff) << 8) | (body[at + 27] & 0xff);
        return new Jt1078AvResource(channelNo, startTime, endTime, alarmFlag,
                dataType, streamType, storageType, fileSize);
    }

    /**
     * 解 BCD[6] 的 yyMMddHHmmss。
     *
     * <p>不能走 {@code Jt808Codec.fromBcd}：那个会剥掉左侧补位的 0，
     * 而这里每一位都是定长字段的一部分——2026 年 09 月 01 日会被剥成另一个日期，
     * 解出来还是个合法时间，错得不报错。
     */
    private static LocalDateTime parseTime(byte[] body, int at) {
        int[] parts = new int[6];
        for (int i = 0; i < 6; i++) {
            int high = (body[at + i] >> 4) & 0x0f;
            int low = body[at + i] & 0x0f;
            if (high > 9 || low > 9) {
                return null;
            }
            parts[i] = high * 10 + low;
        }
        try {
            return LocalDateTime.of(2000 + parts[0], parts[1], parts[2],
                    parts[3], parts[4], parts[5]);
        } catch (DateTimeException invalid) {
            return null;
        }
    }
}
