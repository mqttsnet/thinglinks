package com.mqttsnet.thinglinks.bridge.dispatcher;

import com.mqttsnet.basic.databridge.model.ConnectorType;
import com.mqttsnet.basic.databridge.model.SendResult;
import com.mqttsnet.basic.databridge.registry.ConnectorRegistry;
import com.mqttsnet.basic.databridge.spi.Sink;
import com.mqttsnet.basic.groovy.executor.EngineExecutor;
import com.mqttsnet.basic.groovy.loader.ScriptLoader;
import com.mqttsnet.thinglinks.bridge.policy.BridgeRetryPolicyResolver;
import com.mqttsnet.thinglinks.cache.helper.RuleCacheDataHelper;
import com.mqttsnet.thinglinks.cache.vo.bridge.DataBridgeCacheVO;
import com.mqttsnet.thinglinks.cache.vo.bridge.DataSourceCacheVO;
import com.mqttsnet.thinglinks.common.event.bridge.BridgeMessageEnvelope;
import com.mqttsnet.thinglinks.service.bridge.DataSourceService;
import com.mqttsnet.thinglinks.service.script.RuleGroovyScriptService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("桥接转发限流")
class SinkDispatcherRateLimitTest {

    private static final long DATA_SOURCE_ID = 10L;

    @Mock
    private ConnectorRegistry connectorRegistry;
    @Mock
    private DataSourceService dataSourceService;
    @Mock
    private ApplicationEventPublisher eventPublisher;
    @Mock
    private RuleGroovyScriptService ruleGroovyScriptService;
    @Mock
    private ScriptLoader scriptLoader;
    @Mock
    private EngineExecutor engineExecutor;
    @Mock
    private RuleCacheDataHelper ruleCacheDataHelper;
    @Mock
    private Sink sink;

    private final DataSourceCacheVO dataSource = new DataSourceCacheVO();
    private SinkDispatcher dispatcher;

    @BeforeEach
    void setUp() {
        dataSource.setId(DATA_SOURCE_ID);
        dataSource.setEnable(true);
        dataSource.setSourceType(ConnectorType.WEBHOOK.name());
        when(ruleCacheDataHelper.getDataSource(eq(DATA_SOURCE_ID), any())).thenReturn(Optional.of(dataSource));
        when(connectorRegistry.getSink(ConnectorType.WEBHOOK)).thenReturn(sink);
        when(sink.send(any(), any())).thenReturn(SendResult.success("1", 1L));
        dispatcher = new SinkDispatcher(connectorRegistry, dataSourceService, new BridgeRetryPolicyResolver(),
                eventPublisher, ruleGroovyScriptService, scriptLoader, engineExecutor, ruleCacheDataHelper);
    }

    @Test
    @DisplayName("服务刚启动时一批设备同时上报，上限以内全部转发")
    void firstBurstAfterStartupIsForwarded() {
        dataSource.setDefaultRateLimitQps(50);

        dispatch(40);

        verify(sink, times(40)).send(any(), any());
    }

    @Test
    @DisplayName("修改数据源的默认限流后立即生效")
    void changedDataSourceLimitTakesEffect() {
        dataSource.setDefaultRateLimitQps(1);
        dispatch(1);
        dataSource.setDefaultRateLimitQps(1_000);

        dispatch(200);

        verify(sink, times(201)).send(any(), any());
    }

    @Test
    @DisplayName("上限为 0 时不限流")
    void zeroMeansUnlimited() {
        dataSource.setDefaultRateLimitQps(0);

        dispatch(500);

        verify(sink, times(500)).send(any(), any());
    }

    private void dispatch(int count) {
        DataBridgeCacheVO rule = new DataBridgeCacheVO();
        rule.setId(1L);
        rule.setDataSourceId(DATA_SOURCE_ID);
        for (int i = 0; i < count; i++) {
            dispatcher.dispatch(rule, BridgeMessageEnvelope.builder()
                    .traceId("trace-" + i)
                    .tenantId("1")
                    .deviceIdentification("device-" + i)
                    .rawMessage("{}")
                    .build());
        }
    }
}
