package com.mqttsnet.thinglinks.video.jt1078.handler;

import com.mqttsnet.thinglinks.video.jt1078.codec.Jt808Message;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Description:
 * 上行分包消息的重组。
 *
 * <p>JT/T 808 的消息体长度字段只有 10 位，单包最多 1023 字节，超了终端就拆成多包发。
 * 解码器逐包上抛，处理器拿到的是片段：第一片带着业务头，后面几片是裸的续传字节。
 * 谁按整条消息去解第二片，谁就会把续传字节当成业务头解出一堆合法但错误的值。
 *
 * <p>这里<b>只服务于需要它的处理器</b>，不放进调度器：现有的注册、鉴权、心跳等消息
 * 都不会分包，给公共路径加一份状态得不偿失，也会把风险摊到别的协议上。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-11
 */
@Slf4j
@Component
public class Jt808SubpackageAssembler {

    /** 单条重组消息的字节上限，超了直接丢弃：一条 0x1205 塞满也就几十 KB。 */
    static final int MAX_ASSEMBLED_BYTES = 1024 * 1024;

    /** 同时在途的重组任务上限，防止残包一直占着内存。 */
    static final int MAX_PENDING = 256;

    private final Map<String, Pending> pending = new ConcurrentHashMap<>();

    /**
     * 收一片，够齐了就给出完整消息体。
     *
     * @param message 上行消息
     * @return 完整消息体；还没收齐时为空
     */
    public Optional<byte[]> accept(Jt808Message message) {
        if (message == null || message.getBody() == null) {
            return Optional.empty();
        }
        if (!message.getHeader().isSubpackage()) {
            return Optional.of(message.getBody());
        }
        int total = message.getHeader().getTotalPackets();
        int index = message.getHeader().getPacketIndex();
        if (total <= 0 || index <= 0 || index > total) {
            log.warn("[JT808] 分包序号越界，已丢弃该片: sim={}, id=0x{}, 第{}/{}片",
                    message.simNumber(), String.format("%04x", message.messageId()), index, total);
            return Optional.empty();
        }
        String key = message.simNumber() + "#" + message.messageId();
        if (!pending.containsKey(key) && pending.size() >= MAX_PENDING) {
            log.warn("[JT808] 在途分包过多，拒收新的重组任务: sim={}, id=0x{}",
                    message.simNumber(), String.format("%04x", message.messageId()));
            return Optional.empty();
        }
        Pending task = pending.compute(key, (ignored, current) ->
                current != null && current.total == total ? current : new Pending(total));
        return task.put(index, message.getBody(), key, message);
    }

    /**
     * 丢掉某条消息还没收齐的片段。终端断链或本轮查询已经放弃时调用。
     *
     * @param simNumber 终端手机号
     * @param messageId 消息 ID
     */
    public void discard(String simNumber, int messageId) {
        pending.remove(simNumber + "#" + messageId);
    }

    /** 在途的重组任务数，供用例断言残包确实被清掉了。 */
    int pendingCount() {
        return pending.size();
    }

    private final class Pending {

        private final int total;
        private final byte[][] slots;
        private int filled;
        private int bytes;

        private Pending(int total) {
            this.total = total;
            this.slots = new byte[total][];
        }

        private synchronized Optional<byte[]> put(int index, byte[] fragment,
                                                  String key, Jt808Message message) {
            if (slots[index - 1] == null) {
                filled++;
                bytes += fragment.length;
            } else {
                // 终端重发同一片是常态（平台没回补传请求它也会重来），按最后一次为准
                bytes += fragment.length - slots[index - 1].length;
            }
            slots[index - 1] = fragment;
            if (bytes > MAX_ASSEMBLED_BYTES) {
                log.warn("[JT808] 重组消息超出上限，已丢弃: sim={}, id=0x{}, 已收={}字节",
                        message.simNumber(), String.format("%04x", message.messageId()), bytes);
                pending.remove(key);
                return Optional.empty();
            }
            if (filled < total) {
                return Optional.empty();
            }
            byte[] assembled = new byte[bytes];
            int at = 0;
            for (byte[] slot : slots) {
                System.arraycopy(slot, 0, assembled, at, slot.length);
                at += slot.length;
            }
            pending.remove(key);
            log.info("[JT808] 分包消息已重组: sim={}, id=0x{}, {}片 共{}字节",
                    message.simNumber(), String.format("%04x", message.messageId()), total, bytes);
            return Optional.of(assembled);
        }
    }
}
