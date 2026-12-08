package com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl.message.control;

import com.mqttsnet.thinglinks.video.enumeration.gb28181.SipMessageTypeEnum;
import com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl.message.MessageHandlerAbstract;
import com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl.message.MessageRequestProcessor;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * 根元素 {@code Control} 的分派入口。
 *
 * <p>{@code MESSAGE_HANDLER_MAP} 必须注册 {@code Control} 根元素：否则上级平台下发的 {@code <Control>}
 * 会落到兜底分支被回 415，日志只留一行「MESSAGE 无对应根元素处理器」，级联的设备控制方向完全走不通。</p>
 *
 * <p>本类只负责按 {@code CmdType} 二次分派，具体命令由 {@code control/cmd} 下的子处理器注册。</p>
 */
@Component
public class ControlMessageHandler extends MessageHandlerAbstract implements InitializingBean {

    private final String messageType = SipMessageTypeEnum.CONTROL.getValue();

    @Autowired
    private MessageRequestProcessor messageRequestProcessor;

    @Override
    public void afterPropertiesSet() {
        messageRequestProcessor.addHandler(messageType, this);
    }
}
