package com.mqttsnet.thinglinks.video.jt1078.handler;

import com.mqttsnet.thinglinks.video.jt1078.codec.Jt1078AvResourceCodec;
import com.mqttsnet.thinglinks.video.jt1078.codec.Jt808Header;
import com.mqttsnet.thinglinks.video.jt1078.codec.Jt808Message;
import com.mqttsnet.thinglinks.video.jt1078.codec.Jt808MessageId;
import com.mqttsnet.thinglinks.video.jt1078.session.Jt1078ResourceListAwaiter;
import com.mqttsnet.thinglinks.video.jt1078.session.Jt808Session;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.util.Arrays;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;

/**
 * Description:
 * 0x1205 处理器：分包重组 → 解析 → 按流水号交付给在等的查询。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-11
 */
class TerminalAvResourceListHandlerTest {

    private static final String SIM = "13800138000";

    private final Jt1078ResourceListAwaiter awaiter = new Jt1078ResourceListAwaiter();
    private final TerminalAvResourceListHandler handler =
            new TerminalAvResourceListHandler(new Jt808SubpackageAssembler(), awaiter);

    @Test
    @DisplayName("处理器认领的是 0x1205")
    void handlesTheResourceListMessage() {
        assertEquals(Jt808MessageId.TERMINAL_AV_RESOURCE_LIST, handler.supportedMessageId());
    }

    @Test
    @DisplayName("不分包的应答当场交付")
    void deliversASinglePacketReply() throws Exception {
        CompletableFuture<Jt1078AvResourceCodec.ResourceList> waiting = awaiter.register(SIM, 12);

        handler.handle(session(), message(body(12, 1), false, 0, 0));

        assertEquals(12, waiting.get(1, TimeUnit.SECONDS).replySerialNo());
        assertEquals(1, waiting.get().resources().size());
        assertEquals(0, awaiter.pendingCount());
    }

    @Test
    @DisplayName("分包的应答要收齐才交付,不能拿第一片就解")
    void deliversOnlyAfterEveryFragmentArrived() throws Exception {
        CompletableFuture<Jt1078AvResourceCodec.ResourceList> waiting = awaiter.register(SIM, 30);
        byte[] whole = body(30, 2);
        byte[] first = Arrays.copyOfRange(whole, 0, 20);
        byte[] second = Arrays.copyOfRange(whole, 20, whole.length);

        handler.handle(session(), message(first, true, 2, 1));
        assertFalse(waiting.isDone(), "只收到第一片就交付等于把续传字节当业务数据");

        handler.handle(session(), message(second, true, 2, 2));

        assertEquals(2, waiting.get(1, TimeUnit.SECONDS).resources().size());
    }

    @Test
    @DisplayName("无人等待的应答只丢弃，不影响后续查询")
    void dropsAnUnclaimedReplyWithoutBreakingLaterQueries() throws Exception {
        handler.handle(session(), message(body(77, 1), false, 0, 0));

        CompletableFuture<Jt1078AvResourceCodec.ResourceList> waiting = awaiter.register(SIM, 78);
        handler.handle(session(), message(body(78, 1), false, 0, 0));

        assertEquals(78, waiting.get(1, TimeUnit.SECONDS).replySerialNo());
    }

    @Test
    @DisplayName("报文残缺时不唤醒等待方，让它照常走超时")
    void leavesTheWaiterUntouchedWhenTheBodyIsMalformed() {
        CompletableFuture<Jt1078AvResourceCodec.ResourceList> waiting = awaiter.register(SIM, 3);

        handler.handle(session(), message(new byte[]{0x00, 0x03}, false, 0, 0));

        assertThrows(TimeoutException.class, () -> waiting.get(100, TimeUnit.MILLISECONDS));
        awaiter.cancel(SIM, 3);
    }

    @Test
    @DisplayName("撤销之后到达的应答不再认领")
    void doesNotClaimAfterTheQueryGaveUp() throws ExecutionException, InterruptedException {
        CompletableFuture<Jt1078AvResourceCodec.ResourceList> waiting = awaiter.register(SIM, 21);
        awaiter.cancel(SIM, 21);

        handler.handle(session(), message(body(21, 1), false, 0, 0));

        assertEquals(0, awaiter.pendingCount());
        assertThrows(java.util.concurrent.CancellationException.class, waiting::get);
    }

    private static Jt808Session session() {
        return mock(Jt808Session.class);
    }

    private static byte[] body(int replySerialNo, int itemCount) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write((replySerialNo >> 8) & 0xff);
        out.write(replySerialNo & 0xff);
        out.write(0);
        out.write(0);
        out.write(0);
        out.write(itemCount);
        for (int i = 0; i < itemCount; i++) {
            out.write(i + 1);
            writeBcd(out, "260911080000");
            writeBcd(out, "260911081000");
            out.write(new byte[8], 0, 8);
            out.write(0);
            out.write(1);
            out.write(1);
            out.write(new byte[]{0, 0, 0x04, 0}, 0, 4);
        }
        return out.toByteArray();
    }

    private static void writeBcd(ByteArrayOutputStream out, String digits) {
        for (int i = 0; i < 12; i += 2) {
            out.write(((digits.charAt(i) - '0') << 4) | (digits.charAt(i + 1) - '0'));
        }
    }

    private static Jt808Message message(byte[] body, boolean subpackage, int total, int index) {
        return Jt808Message.builder()
                .header(Jt808Header.builder()
                        .messageId(Jt808MessageId.TERMINAL_AV_RESOURCE_LIST)
                        .simNumber(SIM)
                        .subpackage(subpackage)
                        .totalPackets(total)
                        .packetIndex(index)
                        .build())
                .body(body)
                .build();
    }
}
