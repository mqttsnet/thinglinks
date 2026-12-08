package com.mqttsnet.thinglinks.mqs.bus.protocol.ws;

import java.nio.charset.StandardCharsets;

import cn.hutool.core.codec.Base64;
import cn.hutool.core.util.HexUtil;
import com.mqttsnet.basic.jackson.JsonUtil;
import com.mqttsnet.thinglinks.common.enums.DeviceActionTypeEnum;
import com.mqttsnet.thinglinks.common.mq.KafkaTopicConstant;
import com.mqttsnet.thinglinks.entity.device.CommonDeviceEvent;
import com.mqttsnet.thinglinks.entity.protocol.DeviceProtocolEvent;
import com.mqttsnet.thinglinks.entity.protocol.base.ByServerDisconnectEvent;
import com.mqttsnet.thinglinks.entity.protocol.base.ClientConnectedEvent;
import com.mqttsnet.thinglinks.entity.protocol.base.ClientDisconnectEvent;
import com.mqttsnet.thinglinks.entity.protocol.base.DistErrorEvent;
import com.mqttsnet.thinglinks.entity.protocol.base.DistedEvent;
import com.mqttsnet.thinglinks.entity.protocol.base.KickedEvent;
import com.mqttsnet.thinglinks.entity.protocol.base.PingReqEvent;
import com.mqttsnet.thinglinks.mqs.bus.dispatcher.SourceTopicHolder;
import com.mqttsnet.thinglinks.mqs.bus.protocol.ProtocolKafkaPayloadParser;
import com.mqttsnet.thinglinks.mqs.event.assembler.CommonDeviceEventAssembler;
import com.mqttsnet.thinglinks.product.enumeration.ProtocolTypeEnum;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * WS 接入层 → bus 解析器的<b>字段级契约测试</b>。
 *
 * <p>broker 用 Jackson({@link JsonUtil})序列化事件,bus 用 fastjson2 解析,中间只靠字段名对齐 ──
 * 改个字段名两边都能编译通过,却会在运行期静默丢数据。本测试拿真实事件对象走完
 * "序列化 → 解析"全程,逐字段断言,把这类漂移挡在编译期之后、上线之前。
 *
 * <p>特别关注 {@code Long} 型字段:{@code LampJacksonModule} 给 Long 注册了
 * {@code ToStringSerializer},出去是 JSON 字符串而非数字,解析侧必须能吃下字符串。
 *
 * @author mqttsnet
 */
@DisplayName("WS 事件字段契约(broker 序列化 → bus 解析)")
class WsEventFieldContractTest {

    private static final String TENANT = "1";
    private static final String CLIENT_ID = "dev-001@1";
    private static final String DEVICE_TOPIC = "/v1/devices/dev-001/datas";
    private static final String BODY = "{\"services\":[{\"serviceId\":\"temp\"}]}";

    private static DeviceProtocolEvent roundTrip(Object event, String sourceTopic) {
        String json = JsonUtil.toJson(event);
        assertThat(json).as("序列化结果不能为空,为空说明 Jackson 处理该事件类型失败").isNotBlank();
        return ProtocolKafkaPayloadParser.parse(json, sourceTopic, ProtocolTypeEnum.WEBSOCKET);
    }

    @Test
    @DisplayName("Long 字段被序列化成字符串,解析侧仍能还原为数值")
    void longFieldsSurviveStringSerialization() {
        ClientConnectedEvent event = ClientConnectedEvent.builder()
            .tenantId(TENANT).clientId(CLIENT_ID)
            .event(DeviceActionTypeEnum.CONNECT.getValue())
            .success("success")
            .build();

        String json = JsonUtil.toJson(event);
        // 这是"约定"本身:Long 出去就是带引号的字符串,不是数字
        assertThat(json).contains("\"eventHlc\":\"").contains("\"eventUtc\":\"");

        DeviceProtocolEvent parsed = ProtocolKafkaPayloadParser.parse(
            json, KafkaTopicConstant.WEBSOCKET_CLIENT_CONNECTED, ProtocolTypeEnum.WEBSOCKET);
        assertThat(parsed.getEventHlc()).isNotNull().isPositive();
        assertThat(parsed.getEventUtc()).isNotNull().isPositive();
    }

    @Test
    @DisplayName("CONNECT:身份 / 链路字段全部落位")
    void connectEventFields() {
        ClientConnectedEvent event = ClientConnectedEvent.builder()
            .tenantId(TENANT).clientId(CLIENT_ID)
            .event(DeviceActionTypeEnum.CONNECT.getValue())
            .success("success")
            .version("13").userId("dev-001").address("gw.local")
            .channelId("ws-session-1")
            .build();

        DeviceProtocolEvent parsed = roundTrip(event, KafkaTopicConstant.WEBSOCKET_CLIENT_CONNECTED);

        assertThat(parsed.getProtocolType()).isEqualTo(ProtocolTypeEnum.WEBSOCKET.getValue());
        assertThat(parsed.getEventType()).isEqualTo(DeviceActionTypeEnum.CONNECT.getValue());
        assertThat(parsed.getTenantId()).isEqualTo(TENANT);
        assertThat(parsed.getClientId()).isEqualTo(CLIENT_ID);
        assertThat(parsed.getUserId()).isEqualTo("dev-001");
        assertThat(parsed.getAddress()).isEqualTo("gw.local");
        // channelId 属协议扩展位,不提升到顶层
        assertThat(parsed.getExtension()).containsEntry("channelId", "ws-session-1");
        assertThat(parsed.getRawMessage()).isNotBlank();
    }

    @Test
    @DisplayName("PUBLISH:topic / payload / 编码元数据全部落位,Base64 可还原原始报文")
    void publishEventFields() {
        byte[] raw = BODY.getBytes(StandardCharsets.UTF_8);
        DistedEvent event = DistedEvent.builder()
            .tenantId(TENANT).clientId(CLIENT_ID)
            .event(DeviceActionTypeEnum.PUBLISH.getValue())
            .success("success")
            .messageId(123456789012345678L)
            .topic(DEVICE_TOPIC)
            .qos(0)
            .payload(Base64.encode(raw))
            .payloadHex(HexUtil.encodeHexStr(raw))
            .encoding(StandardCharsets.UTF_8.name())
            .originalSize(raw.length)
            .build();

        DeviceProtocolEvent parsed = roundTrip(event, KafkaTopicConstant.WEBSOCKET_DISTRIBUTION_COMPLETED);

        assertThat(parsed.getEventType()).isEqualTo(DeviceActionTypeEnum.PUBLISH.getValue());
        assertThat(parsed.getTopic()).isEqualTo(DEVICE_TOPIC);
        assertThat(parsed.getQos()).isZero();
        assertThat(parsed.getEncoding()).isEqualTo("UTF-8");
        assertThat(parsed.getOriginalSize()).isEqualTo(raw.length);
        assertThat(parsed.getPayloadHex()).isEqualTo(HexUtil.encodeHexStr(raw));
        // 下游 InboundScriptTransformer#decodeBody 就是这么解的,必须能还原成原始报文
        assertThat(new String(Base64.decode(parsed.getPayload()), StandardCharsets.UTF_8)).isEqualTo(BODY);
    }

    @Test
    @DisplayName("PING:心跳时间兜底到 eventUtc,DevicePingProcessor 据此续命")
    void pingEventFields() {
        PingReqEvent event = PingReqEvent.builder()
            .tenantId(TENANT).clientId(CLIENT_ID)
            .event(DeviceActionTypeEnum.PING.getValue())
            .success("success")
            .version("13").address("gw.local").channelId("ws-session-1")
            .build();

        DeviceProtocolEvent parsed = roundTrip(event, KafkaTopicConstant.WEBSOCKET_PING_REQUEST);

        assertThat(parsed.getEventType()).isEqualTo(DeviceActionTypeEnum.PING.getValue());
        // WS 不带 heartbeatTime,处理器回落到 eventUtc;这里保证回落值确实存在
        assertThat(parsed.getEventUtc()).isNotNull().isPositive();
        assertThat(parsed.getEventHlc()).isNotNull().isPositive();
    }

    @Test
    @DisplayName("DISCONNECT:按 topic 解析为 DISCONNECT")
    void disconnectEventFields() {
        ClientDisconnectEvent event = ClientDisconnectEvent.builder()
            .tenantId(TENANT).clientId(CLIENT_ID)
            .event(DeviceActionTypeEnum.DISCONNECT.getValue())
            .success("success")
            .channelId("ws-session-1").version("13").address("gw.local")
            .build();

        DeviceProtocolEvent parsed = roundTrip(event, KafkaTopicConstant.WEBSOCKET_CLIENT_DISCONNECTED);

        assertThat(parsed.getEventType()).isEqualTo(DeviceActionTypeEnum.DISCONNECT.getValue());
        assertThat(parsed.getClientId()).isEqualTo(CLIENT_ID);
    }

    @Test
    @DisplayName("KICKED:按 topic 解析为 KICKED")
    void kickedEventFields() {
        KickedEvent event = KickedEvent.builder()
            .tenantId(TENANT).clientId(CLIENT_ID)
            .event(DeviceActionTypeEnum.KICKED.getValue())
            .success("success")
            .address("gw.local").kickReason("DUPLICATE_CONN")
            .build();

        DeviceProtocolEvent parsed = roundTrip(event, KafkaTopicConstant.WEBSOCKET_DEVICE_KICKED);

        assertThat(parsed.getEventType()).isEqualTo(DeviceActionTypeEnum.KICKED.getValue());
    }

    @Test
    @DisplayName("DISPATCH_ERROR:按 topic 解析,success 标记为 fail")
    void distErrorEventFields() {
        DistErrorEvent event = DistErrorEvent.builder()
            .tenantId(TENANT).clientId(CLIENT_ID)
            .event(DeviceActionTypeEnum.ERROR.getValue())
            .success("fail")
            .errorMessage("connection reset")
            .build();

        String json = JsonUtil.toJson(event);
        assertThat(json).contains("\"success\":\"fail\"");

        DeviceProtocolEvent parsed = ProtocolKafkaPayloadParser.parse(
            json, KafkaTopicConstant.WEBSOCKET_DISTRIBUTION_ERROR, ProtocolTypeEnum.WEBSOCKET);
        assertThat(parsed.getEventType()).isEqualTo(DeviceActionTypeEnum.DISPATCH_ERROR.getValue());
    }

    @Test
    @DisplayName("HEART_TIMEOUT:与 CLOSE 共用一个 topic,adapter 必须按报文动作区分开")
    void heartTimeoutIsNotFlattenedToClose() {
        ByServerDisconnectEvent event = ByServerDisconnectEvent.builder()
            .tenantId(TENANT).clientId(CLIENT_ID)
            .event(DeviceActionTypeEnum.HEART_TIMEOUT.getValue())
            .success("success")
            .address("gw.local").reason("heartbeat timeout")
            .build();

        // 只按 topic 查表 → 会被压成 CLOSE
        DeviceProtocolEvent byTopicOnly = roundTrip(event, KafkaTopicConstant.WEBSOCKET_SERVER_DISCONNECTED);
        assertThat(byTopicOnly.getEventType()).isEqualTo(DeviceActionTypeEnum.CLOSE.getValue());
        // 动作值随报文带到了扩展位,adapter 靠它纠偏
        assertThat(byTopicOnly.getExtension())
            .containsEntry("event", DeviceActionTypeEnum.HEART_TIMEOUT.getValue());

        // 走完整 adapter:纠偏后必须还原成 HEART_TIMEOUT
        assertThat(viaLifecycleAdapter(event, KafkaTopicConstant.WEBSOCKET_SERVER_DISCONNECTED).getEventType())
            .isEqualTo(DeviceActionTypeEnum.HEART_TIMEOUT.getValue());
    }

    @Test
    @DisplayName("adapter 纠偏不越界:报文动作与 topic 一致时结果不变")
    void adapterKeepsTopicResolvedActionWhenConsistent() {
        ClientConnectedEvent connected = ClientConnectedEvent.builder()
            .tenantId(TENANT).clientId(CLIENT_ID)
            .event(DeviceActionTypeEnum.CONNECT.getValue())
            .success("success")
            .build();
        assertThat(viaLifecycleAdapter(connected, KafkaTopicConstant.WEBSOCKET_CLIENT_CONNECTED).getEventType())
            .isEqualTo(DeviceActionTypeEnum.CONNECT.getValue());

        PingReqEvent ping = PingReqEvent.builder()
            .tenantId(TENANT).clientId(CLIENT_ID)
            .event(DeviceActionTypeEnum.PING.getValue())
            .success("success")
            .build();
        assertThat(viaLifecycleAdapter(ping, KafkaTopicConstant.WEBSOCKET_PING_REQUEST).getEventType())
            .isEqualTo(DeviceActionTypeEnum.PING.getValue());
    }

    @Test
    @DisplayName("PUBLISH 事件经 assembler 装配成领域事件,字段逐个透传")
    void publishAssemblesIntoDomainEvent() {
        byte[] raw = BODY.getBytes(StandardCharsets.UTF_8);
        DistedEvent event = DistedEvent.builder()
            .tenantId(TENANT).clientId(CLIENT_ID)
            .event(DeviceActionTypeEnum.PUBLISH.getValue())
            .success("success")
            .topic(DEVICE_TOPIC).qos(0)
            .payload(Base64.encode(raw))
            .payloadHex(HexUtil.encodeHexStr(raw))
            .encoding(StandardCharsets.UTF_8.name())
            .originalSize(raw.length)
            .build();

        DeviceProtocolEvent parsed = roundTrip(event, KafkaTopicConstant.WEBSOCKET_DISTRIBUTION_COMPLETED);
        CommonDeviceEvent domain = new CommonDeviceEventAssembler().assemble(parsed).orElseThrow();

        // 注意口径不对称:领域事件里 protocolType 落成字符串(构造时取 getValue),actionType 保持枚举。
        // InboundScriptTransformer#resolveChannel 拿的就是这个字符串,写成枚举比较会一直不相等。
        assertThat(domain.getProtocolType()).isEqualTo(ProtocolTypeEnum.WEBSOCKET.getValue());
        assertThat(domain.getActionType()).isEqualTo(DeviceActionTypeEnum.PUBLISH);
        assertThat(domain.getTenantId()).isEqualTo(TENANT);
        assertThat(domain.getClientId()).isEqualTo(CLIENT_ID);
        assertThat(domain.getTopic()).isEqualTo(DEVICE_TOPIC);
        assertThat(domain.getQos()).isZero();
        assertThat(domain.getEncoding()).isEqualTo("UTF-8");
        assertThat(domain.getOriginalSize()).isEqualTo(raw.length);
        // ts 取 eventUtc(权威业务时间);DevicePingProcessor 的心跳兜底也读它
        assertThat(domain.getTs()).isEqualTo(parsed.getEventUtc()).isNotNull();
        assertThat(domain.getEventHlc()).isEqualTo(parsed.getEventHlc()).isNotNull();
        assertThat(new String(Base64.decode(domain.getPayload()), StandardCharsets.UTF_8)).isEqualTo(BODY);
    }

    @Test
    @DisplayName("assembler 的丢弃条件:租户缺失会整条丢掉,所以接入层必须保证租户非空")
    void assemblerDropsEventWithoutTenant() {
        DistedEvent event = DistedEvent.builder()
            .clientId(CLIENT_ID)
            .event(DeviceActionTypeEnum.PUBLISH.getValue())
            .topic(DEVICE_TOPIC)
            .build();

        DeviceProtocolEvent parsed = roundTrip(event, KafkaTopicConstant.WEBSOCKET_DISTRIBUTION_COMPLETED);
        assertThat(parsed.getTenantId()).isNull();
        assertThat(new CommonDeviceEventAssembler().assemble(parsed)).isEmpty();
    }

    /**
     * 走真正的生命周期 adapter(含 topic 查表 + 报文动作纠偏),而不是只调通用解析器。
     */
    private static DeviceProtocolEvent viaLifecycleAdapter(Object event, String sourceTopic) {
        SourceTopicHolder.set(sourceTopic);
        try {
            return new WsLifecycleEdgeAdapter().canonicalize(JsonUtil.toJson(event));
        } finally {
            SourceTopicHolder.clear();
        }
    }
}
