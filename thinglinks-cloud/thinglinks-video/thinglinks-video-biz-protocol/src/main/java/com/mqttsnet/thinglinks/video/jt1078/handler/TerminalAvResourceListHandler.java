package com.mqttsnet.thinglinks.video.jt1078.handler;

import com.mqttsnet.thinglinks.video.jt1078.codec.Jt1078AvResourceCodec;
import com.mqttsnet.thinglinks.video.jt1078.codec.Jt808DecodeException;
import com.mqttsnet.thinglinks.video.jt1078.codec.Jt808Message;
import com.mqttsnet.thinglinks.video.jt1078.codec.Jt808MessageId;
import com.mqttsnet.thinglinks.video.jt1078.session.Jt1078ResourceListAwaiter;
import com.mqttsnet.thinglinks.video.jt1078.session.Jt808Session;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * Description:
 * 终端上传音视频资源列表 0x1205 的处理器。
 *
 * <p>它是 0x9205 的应答。一包最多装 36 条资源（消息体长度只有 10 位），
 * 录像多一点的终端必然分包，所以先重组再解析。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-11
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TerminalAvResourceListHandler implements Jt808MessageHandler {

    private final Jt808SubpackageAssembler subpackageAssembler;
    private final Jt1078ResourceListAwaiter resourceListAwaiter;

    @Override
    public int supportedMessageId() {
        return Jt808MessageId.TERMINAL_AV_RESOURCE_LIST;
    }

    @Override
    public void handle(Jt808Session session, Jt808Message message) {
        Optional<byte[]> assembled = subpackageAssembler.accept(message);
        if (assembled.isEmpty()) {
            return;
        }
        final Jt1078AvResourceCodec.ResourceList result;
        try {
            result = Jt1078AvResourceCodec.parse(assembled.get());
        } catch (Jt808DecodeException malformed) {
            log.warn("[JT1078] 音视频资源列表无法解析: sim={}, 原因={}",
                    message.simNumber(), malformed.getMessage());
            return;
        }
        if (!resourceListAwaiter.complete(message.simNumber(), result)) {
            // 查询方已经超时走了，或者终端主动上报了一份没人要的列表。
            // 不是错误，但必须留痕：否则"查不到录像"会被误判成终端没回。
            log.info("[JT1078] 收到无人等待的音视频资源列表，已丢弃: sim={}, 应答流水号={}, 条数={}",
                    message.simNumber(), result.replySerialNo(), result.resources().size());
            return;
        }
        log.info("[JT1078] 音视频资源列表已交付: sim={}, 应答流水号={}, 条数={}",
                message.simNumber(), result.replySerialNo(), result.resources().size());
    }
}
