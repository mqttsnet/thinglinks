package com.mqttsnet.thinglinks.mqs.bus.protocol.ws;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import com.mqttsnet.thinglinks.entity.ws.protocol.WsCommandProtocolEncoder;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * WS 下行子协议的<b>报文契约测试</b>(平台 → 设备)。
 *
 * <p>下行报文是对外契约:字段名一改,所有已上线设备的解析就崩。而编码器用的是自己 new 的
 * {@code ObjectMapper}(不是 {@code JsonUtil}),配置与上行链路不同,更需要独立钉住。
 *
 * <p>重点验两件事:字段名(type/topic/payload/messageId/ts)与 <b>null 字段必须缺席</b> ──
 * {@code WsProtocolMessage} 上的 {@code @JsonInclude(NON_NULL)} 来自 Jackson 2 包名的注解,
 * 而编码器是 Jackson 3 的 mapper,这条注解是否仍被识别只能靠运行验证。
 *
 * @author mqttsnet
 */
@DisplayName("WS 下行子协议报文契约(平台 → 设备)")
class WsDownlinkProtocolContractTest {

    private static final String TOPIC = "/v1/devices/dev-001/command";
    private static final String PAYLOAD = "{\"cmd\":\"reboot\"}";

    @Test
    @DisplayName("DOWN:字段名与取值符合子协议规约")
    void encodeDownFields() {
        JSONObject json = JSON.parseObject(WsCommandProtocolEncoder.encodeDown(TOPIC, PAYLOAD, "msg-1"));

        assertThat(json.getString("type")).isEqualTo("DOWN");
        assertThat(json.getString("topic")).isEqualTo(TOPIC);
        assertThat(json.getString("payload")).isEqualTo(PAYLOAD);
        assertThat(json.getString("messageId")).isEqualTo("msg-1");
        assertThat(json.getLong("ts")).isNotNull().isPositive();
    }

    @Test
    @DisplayName("null 字段不下发 ── NON_NULL 在 Jackson 3 mapper 上仍然生效")
    void nullFieldsAreOmitted() {
        String json = WsCommandProtocolEncoder.encodeDown(TOPIC, PAYLOAD, "msg-1");

        // qos / code 本次没设值,不能出现在报文里(出现 null 会让严格解析的设备端报错)
        assertThat(json).doesNotContain("qos").doesNotContain("code").doesNotContain("null");
    }

    @Test
    @DisplayName("不带 messageId 的重载会自动补一个,设备 ack 才有东西可带回")
    void encodeDownGeneratesMessageId() {
        JSONObject json = JSON.parseObject(WsCommandProtocolEncoder.encodeDown(TOPIC, PAYLOAD));

        assertThat(json.getString("messageId")).isNotBlank();
    }

    @Test
    @DisplayName("PONG:心跳应答报文 ── 接入端点收到 PING 后按此回包")
    void encodePongFields() {
        JSONObject json = JSON.parseObject(WsCommandProtocolEncoder.encodePong());

        assertThat(json.getString("type")).isEqualTo("PONG");
        assertThat(json.getLong("ts")).isNotNull().isPositive();
        // PONG 不带 topic / payload
        assertThat(json.containsKey("topic")).isFalse();
        assertThat(json.containsKey("payload")).isFalse();
    }

    @Test
    @DisplayName("KICK:重复接入顶号时下发给旧连接")
    void encodeKickFields() {
        JSONObject json = JSON.parseObject(WsCommandProtocolEncoder.encodeKick());

        assertThat(json.getString("type")).isEqualTo("KICK");
        assertThat(json.getString("messageId")).isNotBlank();
        assertThat(json.getLong("ts")).isNotNull().isPositive();
    }

    @Test
    @DisplayName("payload 支持对象:JSON 对象原样嵌套,不被转义成字符串")
    void encodeDownKeepsObjectPayloadStructured() {
        JSONObject payload = new JSONObject();
        payload.put("cmd", "reboot");
        payload.put("delay", 5);

        JSONObject json = JSON.parseObject(WsCommandProtocolEncoder.encodeDown(TOPIC, payload, "msg-2"));

        assertThat(json.getJSONObject("payload")).isNotNull();
        assertThat(json.getJSONObject("payload").getString("cmd")).isEqualTo("reboot");
        assertThat(json.getJSONObject("payload").getIntValue("delay")).isEqualTo(5);
    }
}
