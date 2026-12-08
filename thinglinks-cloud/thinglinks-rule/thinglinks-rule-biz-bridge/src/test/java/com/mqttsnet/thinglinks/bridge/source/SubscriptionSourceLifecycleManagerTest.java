package com.mqttsnet.thinglinks.bridge.source;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.databridge.model.ConnectorConfig;
import com.mqttsnet.basic.databridge.model.ConnectorType;
import com.mqttsnet.basic.databridge.model.SourceMessage;
import com.mqttsnet.basic.databridge.registry.ConnectorRegistry;
import com.mqttsnet.basic.databridge.spi.Source;
import com.mqttsnet.basic.kafka.producer.KafkaProducerService;
import com.mqttsnet.thinglinks.entity.bridge.DataSource;
import com.mqttsnet.thinglinks.entity.bridge.SubscriptionSource;
import com.mqttsnet.thinglinks.service.bridge.DataSourceService;
import com.mqttsnet.thinglinks.service.bridge.SubscriptionSourceService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.support.SendResult;

@DisplayName("订阅源生命周期管理器")
class SubscriptionSourceLifecycleManagerTest {

    private final SubscriptionSourceService subscriptionSourceService =
        mock(SubscriptionSourceService.class);
    private final DataSourceService dataSourceService = mock(DataSourceService.class);
    private final KafkaProducerService kafkaProducerService = mock(KafkaProducerService.class);
    private final Source kafkaSource = mock(Source.class);

    @AfterEach
    void tearDown() {
        ContextUtil.remove();
    }

    @Test
    @DisplayName("内部 Kafka 发送失败时向 Source 传播异常且不推进观测位点")
    void propagatesKafkaForwardFailureWithoutPersistingOffset() {
        AtomicReference<Consumer<SourceMessage>> callback = new AtomicReference<>();
        SubscriptionSourceLifecycleManager manager = manager(callback);
        SubscriptionSource source = subscriptionSource();
        CompletableFuture<SendResult<String, String>> failed = new CompletableFuture<>();
        failed.completeExceptionally(new IllegalStateException("broker unavailable"));
        when(kafkaProducerService.thingLinksKafkaTemplateSendMsg(
            anyString(), anyString(), anyString())).thenReturn(failed);

        manager.startOne(source);

        assertThatThrownBy(() -> callback.get().accept(sourceMessage()))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("source-1")
            .hasRootCauseMessage("broker unavailable");
        verify(subscriptionSourceService, never()).updateById(any());
        org.assertj.core.api.Assertions.assertThat(ContextUtil.getTenantIdStr()).isEmpty();
    }

    @Test
    @DisplayName("内部 Kafka broker 确认后才推进观测位点")
    void persistsOffsetOnlyAfterKafkaBrokerAcknowledges() {
        AtomicReference<Consumer<SourceMessage>> callback = new AtomicReference<>();
        SubscriptionSourceLifecycleManager manager = manager(callback);
        SubscriptionSource source = subscriptionSource();
        when(kafkaProducerService.thingLinksKafkaTemplateSendMsg(
            anyString(), anyString(), anyString()))
            .thenReturn(CompletableFuture.completedFuture(mock(SendResult.class)));

        manager.startOne(source);
        callback.get().accept(sourceMessage());

        verify(subscriptionSourceService).updateById(
            org.mockito.ArgumentMatchers.argThat((SubscriptionSource update) ->
                update != null
                    && Long.valueOf(100L).equals(update.getId())
                    && "external-topic-0-7".equals(update.getLastConsumeOffset())));
        org.assertj.core.api.Assertions.assertThat(ContextUtil.getTenantIdStr()).isEmpty();
    }

    @Test
    @DisplayName("目标 topic 模板按平台占位符渲染,一条订阅源服务全部设备")
    void rendersTargetTopicTemplateWithPlatformPlaceholders() {
        AtomicReference<Consumer<SourceMessage>> callback = new AtomicReference<>();
        SubscriptionSourceLifecycleManager manager = manager(callback);
        SubscriptionSource source = subscriptionSource();
        source.setTargetTopicTemplate("/v1/devices/${device_identification}/datas");
        AtomicReference<String> sent = new AtomicReference<>();
        when(kafkaProducerService.thingLinksKafkaTemplateSendMsg(
            anyString(), anyString(), anyString()))
            .thenAnswer(invocation -> {
                sent.set(invocation.getArgument(2));
                return CompletableFuture.completedFuture(mock(SendResult.class));
            });

        manager.startOne(source);
        callback.get().accept(sourceMessage());

        org.assertj.core.api.Assertions.assertThat(sent.get())
            .contains("\"topic\":\"/v1/devices/device-1/datas\"");
    }

    @Test
    @DisplayName("未配模板时回退 Source 路由键")
    void fallsBackToRoutingKeyWhenTemplateAbsent() {
        AtomicReference<Consumer<SourceMessage>> callback = new AtomicReference<>();
        SubscriptionSourceLifecycleManager manager = manager(callback);
        AtomicReference<String> sent = new AtomicReference<>();
        when(kafkaProducerService.thingLinksKafkaTemplateSendMsg(
            anyString(), anyString(), anyString()))
            .thenAnswer(invocation -> {
                sent.set(invocation.getArgument(2));
                return CompletableFuture.completedFuture(mock(SendResult.class));
            });

        manager.startOne(subscriptionSource());
        callback.get().accept(sourceMessage());

        org.assertj.core.api.Assertions.assertThat(sent.get())
            .contains("\"topic\":\"external-key\"");
    }

    private SubscriptionSourceLifecycleManager manager(
        AtomicReference<Consumer<SourceMessage>> callback) {
        when(kafkaSource.supports()).thenReturn(ConnectorType.KAFKA);
        org.mockito.Mockito.doAnswer(invocation -> {
            callback.set(invocation.getArgument(1));
            return null;
        }).when(kafkaSource).start(any(ConnectorConfig.class), any());

        DataSource dataSource = DataSource.builder()
            .sourceType(ConnectorType.KAFKA.name())
            .enable(true)
            .build();
        dataSource.setId(10L);
        when(dataSourceService.getById(10L)).thenReturn(dataSource);

        ConnectorRegistry registry = new ConnectorRegistry(
            List.of(), List.of(kafkaSource), List.of());
        return new SubscriptionSourceLifecycleManager(
            subscriptionSourceService, dataSourceService, registry, kafkaProducerService);
    }

    private SubscriptionSource subscriptionSource() {
        SubscriptionSource source = SubscriptionSource.builder()
            .sourceCode("source-1")
            .dataSourceId(10L)
            .enable(true)
            .mappingJson("""
                [
                  {"sourceField":"tenant","targetField":"tenantId"},
                  {"sourceField":"device","targetField":"deviceIdentification"}
                ]
                """)
            .build();
        source.setId(100L);
        return source;
    }

    private SourceMessage sourceMessage() {
        return SourceMessage.builder()
            .body("{\"tenant\":\"1\",\"device\":\"device-1\"}"
                .getBytes(StandardCharsets.UTF_8))
            .routingKey("external-key")
            .sourceMessageId("external-topic-0-7")
            .build();
    }
}
