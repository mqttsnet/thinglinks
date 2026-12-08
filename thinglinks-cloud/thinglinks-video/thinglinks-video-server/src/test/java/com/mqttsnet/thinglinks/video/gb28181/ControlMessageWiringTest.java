package com.mqttsnet.thinglinks.video.gb28181;

import com.mqttsnet.thinglinks.video.enumeration.gb28181.SipMessageTypeEnum;
import com.mqttsnet.thinglinks.video.gb28181.service.cascade.SuperiorChannelAuthorizationService;
import com.mqttsnet.thinglinks.video.gb28181.service.cascade.SuperiorPlatformRequestAuthenticator;
import com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl.message.MessageRequestProcessor;
import com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl.message.control.ControlMessageHandler;
import com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl.message.control.cmd.DeviceControlFromSuperiorMessageHandler;
import com.mqttsnet.thinglinks.video.service.device.DeviceControlService;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/**
 * {@code Control} 根元素的接线。
 *
 * <p>本仓反复出现的失败模式是「类写好了但没人调」：处理器存在、却从没注册进分派表，
 * 表现是报文照旧被兜底分支回 415，而代码看上去是完整的。
 * 这两条断言就是钉住注册这一步。</p>
 *
 * @author mqttsnet
 */
class ControlMessageWiringTest {

    @Test
    void controlRootHandlerRegistersItself() {
        MessageRequestProcessor processor = mock(MessageRequestProcessor.class);
        ControlMessageHandler handler = new ControlMessageHandler();
        ReflectionTestUtils.setField(handler, "messageRequestProcessor", processor);

        handler.afterPropertiesSet();

        // 键必须正好是国标报文里的根元素名，写错一个字母就等于没注册
        verify(processor).addHandler("Control", handler);
        assertEquals("Control", SipMessageTypeEnum.CONTROL.getValue());
    }

    @Test
    void deviceControlCmdHandlerRegistersUnderControlRoot() {
        ControlMessageHandler root = mock(ControlMessageHandler.class);
        DeviceControlFromSuperiorMessageHandler handler = new DeviceControlFromSuperiorMessageHandler(
                root,
                mock(SuperiorPlatformRequestAuthenticator.class),
                mock(SuperiorChannelAuthorizationService.class),
                mock(DeviceControlService.class));

        handler.afterPropertiesSet();

        verify(root).addHandler("DeviceControl", handler);
    }

    @Test
    void controlRootIsDistinctFromOtherMessageTypes() {
        // Control / Query / Response / Notify 四个根元素各占一个键，撞了就会互相覆盖
        assertSame(SipMessageTypeEnum.CONTROL, SipMessageTypeEnum.valueOf("CONTROL"));
        assertEquals(4, SipMessageTypeEnum.values().length,
                "新增根元素类型时请确认它也注册进了 MessageRequestProcessor");
    }
}
