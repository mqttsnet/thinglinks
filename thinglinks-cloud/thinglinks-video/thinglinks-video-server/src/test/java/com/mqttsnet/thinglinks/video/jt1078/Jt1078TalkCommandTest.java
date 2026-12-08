package com.mqttsnet.thinglinks.video.jt1078;

import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.video.jt1078.cmd.Jt1078PlayCommander;
import com.mqttsnet.thinglinks.video.jt1078.codec.Jt1078AvCommands;
import com.mqttsnet.thinglinks.video.jt1078.sdk.Jt1078GatewayAdapter;
import com.mqttsnet.thinglinks.video.manager.jt1078.Jt1078ConnectionManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Description:
 * JT/T 1078 车内监听与双向对讲的指令下发。
 *
 * <p>两者都复用 0x9101，只有数据类型不同：监听=3（单向，终端送上来），对讲=2（双向）。
 * 对讲的下行半程——平台把坐席声音写回终端——尚未实现，所以能力位如实报 false；
 * 这里只钉住指令本身发得对，以及离线终端不会被无声吞掉。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-10
 */
@ExtendWith(MockitoExtension.class)
class Jt1078TalkCommandTest {

    private static final String SIM = "13800138000";
    private static final String MEDIA_IP = "127.0.0.1";
    private static final int MEDIA_PORT = 5062;

    @Test
    void listenUsesTheListenDataType() {
        Jt1078GatewayAdapter adapter = mock(Jt1078GatewayAdapter.class);

        commander(adapter, true).startListen(SIM, 1, MEDIA_IP, MEDIA_PORT);

        verify(adapter).sendListenRequest(SIM, 1, MEDIA_IP, MEDIA_PORT);
    }

    @Test
    void talkUsesTheTalkDataType() {
        Jt1078GatewayAdapter adapter = mock(Jt1078GatewayAdapter.class);

        commander(adapter, true).startTalk(SIM, 1, MEDIA_IP, MEDIA_PORT);

        verify(adapter).sendTalkRequest(SIM, 1, MEDIA_IP, MEDIA_PORT);
    }

    @Test
    void stoppingTalkReusesTheRealPlayCloseControlAndDoesNotRequireTheTerminalOnline() {
        Jt1078GatewayAdapter adapter = mock(Jt1078GatewayAdapter.class);
        Jt1078ConnectionManager connectionManager = mock(Jt1078ConnectionManager.class);

        new Jt1078PlayCommander(adapter, connectionManager).stopTalk(SIM, 1);

        // 0x9102 的 controlType=0 就是关闭传输，对讲与实时共用这条
        verify(adapter).sendRealPlayControl(SIM, 1, 0);
        // 停止刻意不查在线：终端掉线后仍要能把平台侧的会话收干净，查在线只会把清理路径也堵死
        verifyNoInteractions(connectionManager);
    }

    @Test
    void offlineTerminalIsRejectedBeforeSending() {
        Jt1078GatewayAdapter adapter = mock(Jt1078GatewayAdapter.class);
        Jt1078PlayCommander commander = commander(adapter, false);

        // 不挡下来的话，指令写进一条不存在的会话里，调用方看到的是「成功」
        assertThrows(BizException.class, () -> commander.startListen(SIM, 1, MEDIA_IP, MEDIA_PORT));
        assertThrows(BizException.class, () -> commander.startTalk(SIM, 1, MEDIA_IP, MEDIA_PORT));

        verifyNoInteractions(adapter);
    }

    @Test
    void listenAndTalkAreDistinguishedOnlyByTheDataTypeByte() {
        byte[] listen = Jt1078AvCommands.liveRequest(MEDIA_IP, MEDIA_PORT, 1,
                Jt1078AvCommands.DATA_TYPE_LISTEN, Jt1078AvCommands.STREAM_TYPE_MAIN);
        byte[] talk = Jt1078AvCommands.liveRequest(MEDIA_IP, MEDIA_PORT, 1,
                Jt1078AvCommands.DATA_TYPE_TALK, Jt1078AvCommands.STREAM_TYPE_MAIN);

        assertEquals(listen.length, talk.length);
        // 数据类型是倒数第二个字节：整条报文只差这一个字节，写错就是「点监听结果开了对讲」
        int dataTypeAt = listen.length - 2;
        assertEquals(Jt1078AvCommands.DATA_TYPE_LISTEN, listen[dataTypeAt]);
        assertEquals(Jt1078AvCommands.DATA_TYPE_TALK, talk[dataTypeAt]);
    }

    private Jt1078PlayCommander commander(Jt1078GatewayAdapter adapter, boolean online) {
        Jt1078ConnectionManager connectionManager = mock(Jt1078ConnectionManager.class);
        when(connectionManager.isOnline(SIM)).thenReturn(online);
        return new Jt1078PlayCommander(adapter, connectionManager);
    }
}
