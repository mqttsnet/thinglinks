package com.mqttsnet.thinglinks.video.jt1078;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.mqttsnet.thinglinks.video.config.gb28181.SipConfig;
import com.mqttsnet.thinglinks.video.dto.gb28181.SendRtpInfo;
import com.mqttsnet.thinglinks.video.entity.media.VideoMediaServer;
import com.mqttsnet.thinglinks.video.media.common.MediaApiResult;
import com.mqttsnet.thinglinks.video.dto.media.VideoMediaServerResultDTO;
import com.mqttsnet.thinglinks.video.jt1078.config.Jt1078Config;
import com.mqttsnet.thinglinks.video.jt1078.media.Jt1078TalkDownlinkService;
import com.mqttsnet.thinglinks.video.media.common.MediaNodeService;
import com.mqttsnet.thinglinks.video.media.common.MediaNodeServiceFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Description:
 * 接收地址取成回环、而节点不在本机时的告警。
 *
 * <p>这个组合一定收不到音频，但链路上一个错都不会有：指令下发成功、节点应答成功，
 * 用户只看到「对讲没声音」。所以必须自己喊出来。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-11
 */
class Jt1078TalkUnreachableWarningTest {

    private ListAppender<ILoggingEvent> appender;
    private Logger logger;

    @BeforeEach
    void captureLogs() {
        logger = (Logger) LoggerFactory.getLogger(Jt1078TalkDownlinkService.class);
        appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        logger.setLevel(Level.WARN);
    }

    @AfterEach
    void releaseLogs() {
        logger.detachAppender(appender);
    }

    @Test
    @DisplayName("节点的回调地址不是回环，却让它发回环：明确告警")
    void warnsWhenTheNodeReachesUsOnANonLoopbackAddress() {
        // hookHost 入库的是完整回调前缀，日志里要给出能直接填进配置的那个主机名
        attach(node("127.0.0.1", "http://10.168.171.116:18760/video/anyTenant/zlmHook/index/hook"),
                "127.0.0.1");

        assertTrue(warned(), "这一路必然没有声音，不能只留一条 info");
        assertTrue(warnedText().contains("10.168.171.116"), "要把判断依据写进日志");
        assertFalse(warnedText().contains("zlmHook"), "别把整条回调 URL 糊到日志里");
        assertTrue(warnedText().contains("talk-receive-host"), "要告诉运维改哪个配置");
    }

    @Test
    @DisplayName("节点压根不在本机，却让它发回环：同样告警")
    void warnsWhenTheNodeItselfIsRemote() {
        attach(node("10.0.0.9", null), "127.0.0.1");

        assertTrue(warned());
        assertTrue(warnedText().contains("10.0.0.9"));
    }

    @Test
    @DisplayName("节点与本服务同机裸进程：回环是对的，不打扰")
    void staysQuietWhenEverythingIsLocal() {
        attach(node("127.0.0.1", "127.0.0.1"), "127.0.0.1");

        assertFalse(warned());
    }

    @Test
    @DisplayName("接收地址本来就不是回环：没什么可说的")
    void staysQuietForANonLoopbackReceiveAddress() {
        attach(node("10.0.0.9", "10.0.0.9"), "10.168.171.116");

        assertFalse(warned());
    }

    @Test
    @DisplayName("节点与本服务地址都是回环，但 ZLM 的回调前缀不是：照样告警")
    void warnsFromTheGlobalHookPrefixWhenTheNodeLooksLocal() {
        // 端口映射的容器化部署就是这个形状：平台从 127.0.0.1 访问节点，
        // 节点却要从宿主机地址回调平台——地址上看"都在本机"，实际不是
        attach(node("127.0.0.1", null), "127.0.0.1",
                "http://10.168.171.116:18760/video/anyTenant/zlmHook/index/hook");

        assertTrue(warned());
        assertTrue(warnedText().contains("10.168.171.116"));
    }

    @Test
    @DisplayName("回调前缀也是回环：平台确实无从判断，不打扰")
    void staysQuietWhenEvenTheHookPrefixIsLoopback() {
        attach(node("127.0.0.1", null), "127.0.0.1", "http://127.0.0.1:18760/video/hook");

        assertFalse(warned());
    }

    private void attach(VideoMediaServerResultDTO mediaServer, String receiveHost) {
        attach(mediaServer, receiveHost, "");
    }

    private void attach(VideoMediaServerResultDTO mediaServer, String receiveHost,
                        String hookDomainPrefix) {
        MediaNodeService node = mock(MediaNodeService.class);
        MediaApiResult ok = new MediaApiResult();
        ok.setCode(0);
        when(node.startSendRtp(any(VideoMediaServer.class), any(SendRtpInfo.class)))
                .thenReturn(ok);
        MediaNodeServiceFactory factory = mock(MediaNodeServiceFactory.class);
        when(factory.getServiceByType(any())).thenReturn(node);

        Jt1078TalkDownlinkService service =
                new Jt1078TalkDownlinkService(new Jt1078Config(), new SipConfig(), factory);
        ReflectionTestUtils.setField(service, "hookDomainPrefix", hookDomainPrefix);
        service.attachSource(mediaServer, "talk", "13800138000_1", receiveHost, 40000, "seed");
    }

    private static VideoMediaServerResultDTO node(String host, String hookHost) {
        VideoMediaServerResultDTO dto = new VideoMediaServerResultDTO();
        dto.setMediaIdentification("zlm-a@1");
        dto.setType("zlm");
        dto.setHost(host);
        dto.setHookHost(hookHost);
        return dto;
    }

    private boolean warned() {
        return appender.list.stream().anyMatch(event -> event.getLevel() == Level.WARN);
    }

    private String warnedText() {
        return appender.list.stream()
                .filter(event -> event.getLevel() == Level.WARN)
                .map(ILoggingEvent::getFormattedMessage)
                .findFirst()
                .orElse("");
    }
}
