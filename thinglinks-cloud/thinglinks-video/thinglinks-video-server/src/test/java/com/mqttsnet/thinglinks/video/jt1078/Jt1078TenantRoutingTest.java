package com.mqttsnet.thinglinks.video.jt1078;

import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.video.cache.Jt1078TenantIndexCacheVO;
import com.mqttsnet.thinglinks.video.jt1078.codec.Jt808Header;
import com.mqttsnet.thinglinks.video.jt1078.codec.Jt808Message;
import com.mqttsnet.thinglinks.video.jt1078.codec.Jt808MessageId;
import com.mqttsnet.thinglinks.video.jt1078.handler.Jt808MessageDispatcher;
import com.mqttsnet.thinglinks.video.jt1078.handler.Jt808MessageHandler;
import com.mqttsnet.thinglinks.video.jt1078.session.Jt808Session;
import com.mqttsnet.thinglinks.video.manager.jt1078.Jt1078TenantIndexManager;
import io.netty.channel.Channel;
import io.netty.util.Attribute;
import io.netty.util.AttributeKey;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Description:
 * JT/T 1078 入站租户路由。
 *
 * <p>车载终端上行只带一个手机号，平台必须先把它翻成租户才能查库。这组用例钉住三件事：
 * 绑得上、用完清干净、查不到时给出的是终端能理解的拒绝。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-09
 */
@ExtendWith(MockitoExtension.class)
class Jt1078TenantRoutingTest {

    private static final String SIM = "13800138000";
    private static final long TENANT_ID = 42L;
    private static final long ORG_ID = 88L;

    private final Jt1078TenantIndexManager indexManager = mock(Jt1078TenantIndexManager.class);
    private final Jt1078TenantRouter router = new Jt1078TenantRouter(indexManager);

    @AfterEach
    void clearContext() {
        ContextUtil.remove();
    }

    @Test
    void handlerSeesTenantResolvedFromSimNumber() {
        indexed();
        AtomicReference<Long> seen = new AtomicReference<>();
        RecordingHandler handler = new RecordingHandler(Jt808MessageId.TERMINAL_REGISTER,
                true, () -> seen.set(ContextUtil.getTenantId()));
        Jt808Session session = session();

        dispatcher(handler).dispatch(session, register());

        assertEquals(TENANT_ID, seen.get(), "处理器执行时必须已经绑好租户，否则查租户表会找不到数据源");
        assertEquals(TENANT_ID, session.getTenantId());
        assertEquals(ORG_ID, session.getCreatedOrgId());
    }

    @Test
    void tenantContextIsClearedAfterDispatch() {
        indexed();
        Jt808Session session = session();

        dispatcher(new RecordingHandler(Jt808MessageId.TERMINAL_REGISTER, true, () -> {
        })).dispatch(session, register());

        // IO 线程是复用的：留着上一条连接的租户，下一个终端就会被读写到别人的库里
        assertNull(ContextUtil.getTenantId());
    }

    @Test
    void tenantContextIsClearedEvenWhenHandlerThrows() {
        indexed();
        Jt808Session session = session();
        RecordingHandler exploding = new RecordingHandler(Jt808MessageId.TERMINAL_REGISTER, true, () -> {
            throw new IllegalStateException("handler boom");
        });

        dispatcher(exploding).dispatch(session, register());

        assertNull(ContextUtil.getTenantId(), "处理器抛异常也必须清理，否则一次业务失败会污染后续所有连接");
    }

    @Test
    void unindexedSimIsRejectedWithTerminalNotFoundAndHandlerNeverRuns() {
        when(indexManager.resolve(SIM)).thenReturn(Optional.empty());
        AtomicInteger invocations = new AtomicInteger();
        RecordingHandler handler = new RecordingHandler(Jt808MessageId.TERMINAL_REGISTER,
                true, invocations::incrementAndGet);
        Channel channel = channel();
        Jt808Session session = new Jt808Session(channel);
        AtomicReference<Object> sent = captureWrite(channel);

        dispatcher(handler).dispatch(session, register());

        assertEquals(0, invocations.get(), "租户都定不下来，处理器一执行就是一次无数据源的查询");
        Jt808Message reply = (Jt808Message) sent.get();
        assertNotNull(reply);
        assertEquals(Jt808MessageId.PLATFORM_REGISTER_REPLY, reply.messageId());
        // 应答体: 应答流水号(2) + 结果(1)，0x04 = 数据库中无该终端
        assertEquals(0x04, reply.getBody()[2] & 0xff);
    }

    @Test
    void unindexedSimOnBusinessMessageIsRejectedAndDisconnected() {
        when(indexManager.resolve(SIM)).thenReturn(Optional.empty());
        Channel channel = channel();
        Jt808Session session = new Jt808Session(channel);
        session.markAuthenticated();

        dispatcher(new RecordingHandler(Jt808MessageId.TERMINAL_HEARTBEAT, false, () -> {
        })).dispatch(session, heartbeat());

        // 租户查不出来就没有一条业务路径走得通，留着连接只会让终端不停重发
        verify(channel).close();
    }

    @Test
    void repeatedMessagesOnOneSessionResolveTheIndexOnlyOnce() {
        indexed();
        Jt808Session session = session();
        Jt808MessageDispatcher dispatcher = dispatcher(
                new RecordingHandler(Jt808MessageId.TERMINAL_REGISTER, true, () -> {
                }));

        dispatcher.dispatch(session, register());
        dispatcher.dispatch(session, register());

        // 心跳是高频消息，每条都反查一次索引等于给 Redis 加一份与心跳同频的负载
        verify(indexManager, times(1)).resolve(SIM);
    }

    private void indexed() {
        when(indexManager.resolve(SIM)).thenReturn(Optional.of(Jt1078TenantIndexCacheVO.builder()
                .simNumber(SIM)
                .tenantId(TENANT_ID)
                .createdOrgId(ORG_ID)
                .build()));
    }

    private Jt808MessageDispatcher dispatcher(Jt808MessageHandler handler) {
        return new Jt808MessageDispatcher(List.of(handler), router);
    }

    private Jt808Session session() {
        return new Jt808Session(channel());
    }

    @SuppressWarnings("unchecked")
    private Channel channel() {
        Channel channel = mock(Channel.class);
        lenient().when(channel.isActive()).thenReturn(true);
        Attribute<Jt808Session> attribute = mock(Attribute.class);
        lenient().when(channel.attr(any(AttributeKey.class))).thenReturn((Attribute) attribute);
        return channel;
    }

    private AtomicReference<Object> captureWrite(Channel channel) {
        AtomicReference<Object> sent = new AtomicReference<>();
        when(channel.writeAndFlush(any())).thenAnswer(invocation -> {
            sent.set(invocation.getArgument(0));
            return null;
        });
        return sent;
    }

    private Jt808Message register() {
        return message(Jt808MessageId.TERMINAL_REGISTER);
    }

    private Jt808Message heartbeat() {
        return message(Jt808MessageId.TERMINAL_HEARTBEAT);
    }

    private Jt808Message message(int messageId) {
        return Jt808Message.builder()
                .header(Jt808Header.builder()
                        .messageId(messageId)
                        .simNumber(SIM)
                        .serialNo(1)
                        .build())
                .body(new byte[0])
                .build();
    }

    /** 记录调用时机的桩处理器：用它才能断言"处理器跑起来的那一刻租户已经绑好了"。 */
    private record RecordingHandler(int messageId, boolean allowBeforeAuth, Runnable onHandle)
            implements Jt808MessageHandler {

        @Override
        public int supportedMessageId() {
            return messageId;
        }

        @Override
        public boolean allowBeforeAuthentication() {
            return allowBeforeAuth;
        }

        @Override
        public void handle(Jt808Session session, Jt808Message message) {
            onHandle.run();
        }
    }
}
