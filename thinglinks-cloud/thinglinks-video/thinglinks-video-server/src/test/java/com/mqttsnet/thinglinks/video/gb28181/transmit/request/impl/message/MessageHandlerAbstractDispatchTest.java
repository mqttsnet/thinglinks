package com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl.message;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.mqttsnet.thinglinks.video.dto.platform.VideoPlatformInfo;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import org.dom4j.DocumentException;
import org.dom4j.DocumentHelper;
import org.dom4j.Element;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * 二级分发（按 CmdType）未命中时的可观测性契约。
 *
 * <p>这个分支原本静默返回：上层只留下一行 {@code [SIP IN]}，之后什么都没有。
 * 设备明明回了 Catalog/DeviceInfo，平台却毫无反应，排查时无从下手。
 */
@ExtendWith(MockitoExtension.class)
class MessageHandlerAbstractDispatchTest {

    private static final class Dispatcher extends MessageHandlerAbstract {
    }

    @Test
    void unhandledDeviceCmdTypeIsLoggedWithTheRegisteredKeys() throws DocumentException {
        Dispatcher dispatcher = new Dispatcher();
        IMessageHandler registered = mock(IMessageHandler.class);
        dispatcher.addHandler("Catalog", registered);

        Element body = element("DeviceInfo");
        String logs = captureLogs(() -> dispatcher.handForDevice(
                null, new VideoDeviceResultVO(), body));

        assertTrue(logs.contains("无对应 CmdType 处理器"), logs);
        assertTrue(logs.contains("cmdType=DeviceInfo"), logs);
        assertTrue(logs.contains("Catalog"), "日志要带上已注册的 key，才能一眼看出是漏注册还是发错了: " + logs);
        verifyNoInteractions(registered);
    }

    @Test
    void unhandledPlatformCmdTypeIsLoggedToo() throws DocumentException {
        Dispatcher dispatcher = new Dispatcher();
        IMessageHandler registered = mock(IMessageHandler.class);
        dispatcher.addHandler("Catalog", registered);

        Element body = element("RecordInfo");
        String logs = captureLogs(() -> dispatcher.handForPlatform(
                null, new VideoPlatformInfo(), body));

        assertTrue(logs.contains("无对应 CmdType 处理器(上级平台)"), logs);
        assertTrue(logs.contains("cmdType=RecordInfo"), logs);
        verifyNoInteractions(registered);
    }

    private static Element element(String cmdType) throws DocumentException {
        return DocumentHelper.parseText(
                "<Response><CmdType>" + cmdType + "</CmdType><SN>1</SN></Response>").getRootElement();
    }

    private static String captureLogs(Runnable action) {
        Logger logger = (Logger) LoggerFactory.getLogger(MessageHandlerAbstract.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            action.run();
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }
        return appender.list.stream()
                .map(ILoggingEvent::getFormattedMessage)
                .reduce("", (left, right) -> left + "\n" + right);
    }
}
