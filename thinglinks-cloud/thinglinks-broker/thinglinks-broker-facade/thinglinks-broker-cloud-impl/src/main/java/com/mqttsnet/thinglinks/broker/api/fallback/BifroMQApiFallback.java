package com.mqttsnet.thinglinks.broker.api.fallback;

import com.mqttsnet.thinglinks.broker.api.BifroMQApi;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.HttpClientErrorException;

import java.util.Map;

/**
 * BifroMQApi 降级实现。
 *
 * <p>实例由熔断器反射创建，不是 Spring Bean，因此不能声明任何依赖。
 *
 * <p>{@code getSessionInfo} 额外声明了一个 Throwable 前置的重载：熔断器解析降级方法时
 * 会优先匹配它，从而能拿到原始异常。BifroMQ 返回 404 表示会话确实不存在（设备离线），
 * 与"broker 不可达"是两种结果，必须原样透出 404，否则调用方无法区分离线和不可达。
 *
 * <p>这里保留 HTTP 状态码，是因为本类处在传输适配层，404/503 就是 BifroMQ 的表达方式。
 * 翻译成业务语义只做一次，在 {@code MqttBrokerServiceImpl}：404 →
 * {@code BusinessExceptionCode.BROKER_SESSION_NOT_FOUND}，其余非 2xx →
 * {@code BusinessExceptionCode.BROKER_UNREACHABLE}。业务层一律按业务编码判定，
 * 不要再去看 HTTP 状态码。
 *
 * @author mqttsnet
 */
@Slf4j
public class BifroMQApiFallback implements BifroMQApi {

    private static final String MESSAGE = "BifroMQ 不可达，请求未送达";

    @Override
    public ResponseEntity<String> publishMessage(Long reqId, String tenantId, String topic, String qos,
                                                 String expirySeconds, String clientType, byte[] payload) {
        return unavailable("publishMessage");
    }

    @Override
    public ResponseEntity<String> retainMessage(Long reqId, String tenantId, String topic, String qos,
                                                String expirySeconds, String clientType,
                                                Map<String, String> clientMetadata, String payload) {
        return unavailable("retainMessage");
    }

    @Override
    public ResponseEntity<String> getSessionInfo(Long reqId, String tenantId, String userId, String clientId) {
        return unavailable("getSessionInfo");
    }

    /**
     * 熔断器优先匹配的重载：把 broker 明确返回的 404 透传出去，其余按不可达处理。
     */
    public ResponseEntity<String> getSessionInfo(Throwable cause, Long reqId, String tenantId,
                                                 String userId, String clientId) {
        if (cause instanceof HttpClientErrorException.NotFound) {
            log.info("[BifroMQApi.getSessionInfo] broker 返回 404，会话不存在。tenantId={}, clientId={}",
                    tenantId, clientId);
            return ResponseEntity.status(HttpStatus.NOT_FOUND).build();
        }
        return unavailable("getSessionInfo");
    }

    @Override
    public ResponseEntity<String> expireSession(Long reqId, String tenantId, String expirySeconds) {
        return unavailable("expireSession");
    }

    @Override
    public ResponseEntity<String> killClientConnection(Long reqId, String tenantId, String userId, String clientId,
                                                       String clientType, Map<String, String> clientMetadata) {
        return unavailable("killClientConnection");
    }

    @Override
    public ResponseEntity<String> addTopicSubscription(Long reqId, String tenantId, String userId, String clientId,
                                                       String topicFilter, String subQos) {
        return unavailable("addTopicSubscription");
    }

    @Override
    public ResponseEntity<String> removeTopicSubscription(Long reqId, String tenantId, String userId, String clientId,
                                                          String topicFilter) {
        return unavailable("removeTopicSubscription");
    }

    private static ResponseEntity<String> unavailable(String method) {
        log.warn("[BifroMQApi.{}] 降级：{}", method, MESSAGE);
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(MESSAGE);
    }
}
