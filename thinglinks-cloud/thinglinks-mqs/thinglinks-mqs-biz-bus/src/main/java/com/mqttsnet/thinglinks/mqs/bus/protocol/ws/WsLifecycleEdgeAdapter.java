package com.mqttsnet.thinglinks.mqs.bus.protocol.ws;

import java.util.Map;
import java.util.Optional;

import com.mqttsnet.thinglinks.bus.route.TopicRoute;
import com.mqttsnet.thinglinks.common.enums.DeviceActionTypeEnum;
import com.mqttsnet.thinglinks.common.mq.KafkaTopicConstant;
import com.mqttsnet.thinglinks.constants.bus.BusKafkaJsonField;
import com.mqttsnet.thinglinks.entity.protocol.DeviceProtocolEvent;
import com.mqttsnet.thinglinks.enumeration.bus.DispatchGroupEnum;
import com.mqttsnet.thinglinks.enumeration.bus.MatchModeEnum;
import com.mqttsnet.thinglinks.mqs.bus.protocol.AbstractKafkaEdgeAdapter;
import com.mqttsnet.thinglinks.product.enumeration.ProtocolTypeEnum;
import org.springframework.stereotype.Component;

/**
 * WebSocket 生命周期 adapter,CONNECT/DISCONNECT/CLOSE/KICKED/HEART_TIMEOUT/PING,走全套管道。
 *
 * <p>比通用解析多一步:{@code websocket.server.disconnect.topic} 一个 topic 承载两种动作 ──
 * 服务端主动关(CLOSE)与应用层心跳超时(HEART_TIMEOUT)。只按 topic 查表会把后者也记成 CLOSE,
 * 连接状态虽然都是 OFFLINE,但 device_action 审计还原不出真实动因。
 * 故此处以接入层报文里的动作为准,查表结果退为兜底。
 *
 * @author mqttsnet
 * @since 2026-05-10
 */
@Component
@TopicRoute(
    value = {
        KafkaTopicConstant.WEBSOCKET_CLIENT_CONNECTED,
        KafkaTopicConstant.WEBSOCKET_CLIENT_DISCONNECTED,
        KafkaTopicConstant.WEBSOCKET_SERVER_DISCONNECTED,
        KafkaTopicConstant.WEBSOCKET_DEVICE_KICKED,
        KafkaTopicConstant.WEBSOCKET_PING_REQUEST
    },
    mode = MatchModeEnum.EXACT,
    group = DispatchGroupEnum.DEVICE_LIFECYCLE
)
public class WsLifecycleEdgeAdapter extends AbstractKafkaEdgeAdapter {

    @Override
    public ProtocolTypeEnum supports() {
        return ProtocolTypeEnum.WEBSOCKET;
    }

    /**
     * 通用解析后,用报文自带的动作纠正 eventType。
     * <p>动作已由通用解析器收进 {@code extension}(见 {@link BusKafkaJsonField#EVENT}),此处直接取,不重复解析 JSON。
     * 取不到或不是已知动作时保持查表结果不变。
     */
    @Override
    protected DeviceProtocolEvent doCanonicalize(Object rawSource) {
        DeviceProtocolEvent event = super.doCanonicalize(rawSource);
        declaredAction(event).ifPresent(action -> event.setEventType(action.getValue()));
        return event;
    }

    private Optional<DeviceActionTypeEnum> declaredAction(DeviceProtocolEvent event) {
        Map<String, Object> extension = event.getExtension();
        if (extension == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(extension.get(BusKafkaJsonField.EVENT))
            .map(String::valueOf)
            .flatMap(DeviceActionTypeEnum::fromValue);
    }
}
