package com.mqttsnet.thinglinks.video.jt1078;

import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.video.dto.jt1078.Jt1078ConnectionInfo;
import com.mqttsnet.thinglinks.video.jt1078.codec.Jt808Header;
import com.mqttsnet.thinglinks.video.jt1078.codec.Jt808Message;
import com.mqttsnet.thinglinks.video.jt1078.codec.Jt808MessageId;
import com.mqttsnet.thinglinks.video.jt1078.event.publisher.Jt1078EventPublisher;
import com.mqttsnet.thinglinks.video.jt1078.handler.Jt808MessageDispatcher;
import com.mqttsnet.thinglinks.video.jt1078.handler.TerminalAuthHandler;
import com.mqttsnet.thinglinks.video.jt1078.handler.TerminalHeartbeatHandler;
import com.mqttsnet.thinglinks.video.jt1078.media.Jt1078StreamSessionRegistry;
import com.mqttsnet.thinglinks.video.jt1078.server.Jt808ChannelHandler;
import com.mqttsnet.thinglinks.video.jt1078.session.Jt808Session;
import com.mqttsnet.thinglinks.video.jt1078.session.Jt808SessionRegistry;
import com.mqttsnet.thinglinks.video.manager.jt1078.Jt1078ConnectionManager;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceService;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.util.Attribute;
import io.netty.util.AttributeKey;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.junit.jupiter.MockitoExtension;

import java.net.InetSocketAddress;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Description:
 * JT/T 1078 终端连接登记表的生命周期。
 *
 * <p>{@code Jt1078PlayCommander} 起播前查这张表判断「能不能给这台终端下发指令」。
 * 它一度只有读没有写，结果是终端明明在线、心跳也正常，起播却一律返回「终端不在线」。
 * 这组用例把上线写入、心跳续期、断链清理三处写入钉住。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-09
 */
@ExtendWith(MockitoExtension.class)
class Jt1078ConnectionRegistryLifecycleTest {

    private static final String SIM = "13800138000";

    private final Jt1078ConnectionManager connectionManager = mock(Jt1078ConnectionManager.class);
    private final VideoDeviceService deviceService = mock(VideoDeviceService.class);

    @AfterEach
    void clearContext() {
        ContextUtil.remove();
    }

    @Test
    void authenticatedTerminalIsRegisteredWithItsConnectionSource() {
        VideoDeviceResultVO device = new VideoDeviceResultVO();
        device.setDeviceIdentification(SIM);
        device.setDeviceName("粤B12345");
        device.setChannelCount(4);
        when(deviceService.getByDeviceIdentification(SIM)).thenReturn(device);
        TerminalAuthHandler handler = new TerminalAuthHandler(deviceService,
                mock(Jt808SessionRegistry.class), mock(Jt1078EventPublisher.class), connectionManager);

        handler.handle(session(), authMessage());

        ArgumentCaptor<Jt1078ConnectionInfo> captor = ArgumentCaptor.forClass(Jt1078ConnectionInfo.class);
        verify(connectionManager).online(captor.capture());
        Jt1078ConnectionInfo registered = captor.getValue();
        assertEquals(SIM, registered.simNumber());
        assertEquals("粤B12345", registered.plateNumber());
        assertEquals(4, registered.channelCount());
        assertEquals("127.0.0.1", registered.ip());
        assertEquals(5599, registered.port());
    }

    @Test
    void heartbeatRenewsTheRegistrationBeforeItsTtlExpires() {
        // 登记项带 2 小时 TTL，车载终端挂几小时不动是常态：不续期就会「连着但起播说不在线」
        new TerminalHeartbeatHandler(deviceService, connectionManager)
                .handle(session(), message(Jt808MessageId.TERMINAL_HEARTBEAT, new byte[0]));

        verify(connectionManager).refresh(SIM);
    }

    @Test
    void disconnectClearsTheRegistration() {
        Jt808SessionRegistry sessionRegistry = mock(Jt808SessionRegistry.class);
        Jt1078TenantRouter tenantRouter = mock(Jt1078TenantRouter.class);
        Jt808Session session = session();
        session.bindSimNumber(SIM);
        when(sessionRegistry.remove(SIM, session)).thenReturn(true);
        when(tenantRouter.bind(session, SIM)).thenReturn(true);
        Jt808ChannelHandler channelHandler = new Jt808ChannelHandler(
                mock(Jt808MessageDispatcher.class), sessionRegistry, deviceService,
                mock(Jt1078EventPublisher.class), mock(Jt1078StreamSessionRegistry.class),
                tenantRouter, connectionManager);

        channelHandler.channelInactive(context(session));

        verify(connectionManager).offline(SIM);
        // 清理必须在租户绑定之后：登记表是租户维度的 Hash，没有租户就删不到正确的键
        verify(tenantRouter).bind(session, SIM);
    }

    private Jt808Session session() {
        Jt808Session session = new Jt808Session(channel());
        session.bindSimNumber(SIM);
        return session;
    }

    private Channel channel() {
        Channel channel = mock(Channel.class);
        lenient().when(channel.isActive()).thenReturn(true);
        lenient().when(channel.remoteAddress()).thenReturn(new InetSocketAddress("127.0.0.1", 5599));
        return channel;
    }

    @SuppressWarnings("unchecked")
    private ChannelHandlerContext context(Jt808Session session) {
        ChannelHandlerContext ctx = mock(ChannelHandlerContext.class);
        Channel channel = mock(Channel.class);
        Attribute<Jt808Session> attribute = mock(Attribute.class);
        when(attribute.getAndSet(null)).thenReturn(session);
        when(channel.attr(any(AttributeKey.class))).thenReturn((Attribute) attribute);
        when(ctx.channel()).thenReturn(channel);
        return ctx;
    }

    private Jt808Message authMessage() {
        // 2019 版鉴权体：鉴权码长度(1) + 鉴权码，未配 authSecret 时鉴权码回落为手机号
        byte[] code = SIM.getBytes(Jt808Message.CHARSET);
        byte[] body = new byte[1 + code.length];
        body[0] = (byte) code.length;
        System.arraycopy(code, 0, body, 1, code.length);
        return message(Jt808MessageId.TERMINAL_AUTH, body);
    }

    private Jt808Message message(int messageId, byte[] body) {
        return Jt808Message.builder()
                .header(Jt808Header.builder()
                        .messageId(messageId)
                        .simNumber(SIM)
                        .serialNo(1)
                        .build())
                .body(body)
                .build();
    }
}
