package com.mqttsnet.thinglinks.video.jt1078.media;

import com.mqttsnet.thinglinks.video.jt1078.codec.Jt1078Packet;
import lombok.extern.slf4j.Slf4j;

import java.io.ByteArrayOutputStream;
import java.util.Optional;

/**
 * Description:
 * 把 JT/T 1078 分包重组成完整帧。
 *
 * <p>一个装配器只服务一条流（一个终端的一个通道），不做并发保护——
 * 每条 TCP 连接由固定的 Netty EventLoop 线程处理，天然串行。
 * 把装配器做成共享的并发结构反而会引入不必要的锁竞争。
 *
 * <p>分包丢失是常态而非异常：车载终端走的是移动网络。
 * 因此中途丢包时直接丢弃当前这一帧、等待下一个关键帧，
 * 而不是尝试用不完整的数据拼出一帧——不完整的帧送进解码器只会产生花屏，
 * 比丢帧更糟。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-07
 */
@Slf4j
public class Jt1078FrameAssembler {

    /**
     * 单帧字节上限。超过即认为分包标记错乱，丢弃重来。
     * 1080P 的 I 帧通常在数百 KB，取 4MB 留足余量。
     */
    private static final int MAX_FRAME_BYTES = 4 * 1024 * 1024;

    private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();

    private boolean assembling;
    private int expectedSequenceNo;
    private int dataType;
    private int payloadType;
    private long timestamp;
    private String simNumber;
    private int channelNo;

    /**
     * 送入一个分包。
     *
     * @param packet 分包
     * @return 该包使一帧完整时返回该帧，否则为空
     */
    public Optional<Jt1078Frame> offer(Jt1078Packet packet) {
        if (packet.isAtomic()) {
            reset();
            return Optional.of(toFrame(packet, packet.getPayload()));
        }
        switch (packet.getFragmentFlag()) {
            case Jt1078Packet.FRAGMENT_FIRST -> {
                startNewFrame(packet);
                return Optional.empty();
            }
            case Jt1078Packet.FRAGMENT_MIDDLE, Jt1078Packet.FRAGMENT_LAST -> {
                if (!assembling) {
                    // 没收到首包就来了后续分片，多半是刚接入或中途丢包，等下一帧。
                    log.debug("[JT1078] 缺少首包，丢弃分片: sim={}, ch={}, seq={}",
                            packet.getSimNumber(), packet.getChannelNo(), packet.getSequenceNo());
                    return Optional.empty();
                }
                if (packet.getSequenceNo() != expectedSequenceNo) {
                    log.debug("[JT1078] 分包序号不连续，丢弃当前帧: sim={}, ch={}, 期望={}, 实际={}",
                            packet.getSimNumber(), packet.getChannelNo(),
                            expectedSequenceNo, packet.getSequenceNo());
                    reset();
                    return Optional.empty();
                }
                append(packet);
                if (buffer.size() > MAX_FRAME_BYTES) {
                    log.warn("[JT1078] 单帧超出上限，丢弃: sim={}, ch={}, size={}",
                            packet.getSimNumber(), packet.getChannelNo(), buffer.size());
                    reset();
                    return Optional.empty();
                }
                if (packet.getFragmentFlag() == Jt1078Packet.FRAGMENT_LAST) {
                    byte[] data = buffer.toByteArray();
                    reset();
                    return Optional.of(new Jt1078Frame(simNumber, channelNo, dataType,
                            payloadType, timestamp, data));
                }
                expectedSequenceNo = nextSequenceNo(packet.getSequenceNo());
                return Optional.empty();
            }
            default -> {
                log.debug("[JT1078] 未知分包标记 {}，忽略", packet.getFragmentFlag());
                return Optional.empty();
            }
        }
    }

    private void startNewFrame(Jt1078Packet packet) {
        reset();
        assembling = true;
        simNumber = packet.getSimNumber();
        channelNo = packet.getChannelNo();
        dataType = packet.getDataType();
        payloadType = packet.getPayloadType();
        timestamp = packet.getTimestamp();
        append(packet);
        expectedSequenceNo = nextSequenceNo(packet.getSequenceNo());
    }

    private void append(Jt1078Packet packet) {
        byte[] payload = packet.getPayload();
        buffer.write(payload, 0, payload.length);
    }

    private Jt1078Frame toFrame(Jt1078Packet packet, byte[] data) {
        return new Jt1078Frame(packet.getSimNumber(), packet.getChannelNo(),
                packet.getDataType(), packet.getPayloadType(), packet.getTimestamp(), data);
    }

    /**
     * 包序号是 WORD，到 65535 后回绕到 0。
     */
    private static int nextSequenceNo(int current) {
        return (current + 1) & 0xffff;
    }

    private void reset() {
        buffer.reset();
        assembling = false;
        expectedSequenceNo = 0;
    }
}
