package com.mqttsnet.thinglinks.mqs.bus.dispatcher;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.bus.adapter.ProtocolEdgeAdapter;
import com.mqttsnet.thinglinks.bus.hook.DeviceEventCallback;
import com.mqttsnet.thinglinks.bus.hook.DeviceEventDropException;
import com.mqttsnet.thinglinks.bus.hook.DeviceEventInterceptor;
import com.mqttsnet.thinglinks.bus.route.RouteEntry;
import com.mqttsnet.thinglinks.bus.stage.DeviceEventStage;
import com.mqttsnet.thinglinks.bus.stage.StageContext;
import com.mqttsnet.thinglinks.common.enums.DeviceActionTypeEnum;
import com.mqttsnet.thinglinks.dto.bus.DeviceEventOutcome;
import com.mqttsnet.thinglinks.entity.protocol.DeviceProtocolEvent;
import com.mqttsnet.thinglinks.enumeration.bus.DispatchGroupEnum;
import com.mqttsnet.thinglinks.enumeration.bus.MatchModeEnum;
import com.mqttsnet.thinglinks.enumeration.bus.PipelineStatusEnum;
import com.mqttsnet.thinglinks.enumeration.bus.StagePhaseEnum;
import com.mqttsnet.thinglinks.enumeration.bus.StageStatusEnum;
import com.mqttsnet.thinglinks.mqs.bus.core.route.TopicRouteResolver;
import com.mqttsnet.thinglinks.mqs.bus.core.stage.DeviceEventStageRegistry;
import com.mqttsnet.thinglinks.product.enumeration.ProtocolTypeEnum;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 协作对象一律使用记录式测试替身，不依赖 mock 框架。
 *
 * <p>这些协作面都只有一两个方法，替身把调用记录成字段后由断言直接检查，
 * 比 {@code verify} 配 ArgumentMatchers 更容易看出到底断言了什么。
 */
@DisplayName("MQS Bus 管道调度器")
class BusPipelineDispatcherTest {

    private final RecordingAsyncStageRunner asyncStageRunner = new RecordingAsyncStageRunner();
    private final RecordingCallback callback = new RecordingCallback();

    @AfterEach
    void tearDown() {
        ContextUtil.remove();
    }

    @Test
    @DisplayName("验证设备数据路由按 PRE/CORE 同步执行，并将 POST 阶段异步提交")
    void dispatchRunsPreCoreAndSubmitsPostForDeviceDataRoute() {
        List<String> calls = new ArrayList<>();
        DeviceProtocolEvent event = event(DeviceActionTypeEnum.PUBLISH.getValue());
        BusPipelineDispatcher dispatcher = dispatcher(List.of(
            stage("pre", StagePhaseEnum.PRE, calls, false),
            stage("core", StagePhaseEnum.CORE, calls, false),
            stage("post", StagePhaseEnum.POST, calls, false)), List.of(), event);

        DeviceEventOutcome outcome = dispatcher.dispatch("source.topic", "{}");

        assertThat(outcome.getStatus()).isEqualTo(PipelineStatusEnum.SUCCESS);
        assertThat(calls).containsExactly("pre", "core");
        assertThat(outcome.getStages()).hasSize(2);
        assertThat(outcome.getStages()).extracting(s -> s.getStatus())
            .containsExactly(StageStatusEnum.SUCCESS, StageStatusEnum.SUCCESS);

        assertThat(asyncStageRunner.invocations).hasSize(1);
        RecordingAsyncStageRunner.Invocation async = asyncStageRunner.invocations.get(0);
        assertThat(async.stages()).extracting(DeviceEventStage::getName).containsExactly("post");
        assertThat(async.event()).isSameAs(event);
        assertThat(async.context()).isNotNull();

        assertThat(callback.invocations).hasSize(1);
        assertThat(callback.invocations.get(0).event()).isSameAs(event);
        assertThat(callback.invocations.get(0).outcome()).isSameAs(outcome);
    }

    @Test
    @DisplayName("验证 topic 无路由时返回 NO_ROUTE 且不进入后续阶段")
    void dispatchReturnsNoRouteWhenTopicCannotResolve() {
        BusPipelineDispatcher dispatcher = newDispatcher(new StubRouteResolver(null),
            new DeviceEventStageRegistry(List.of()), List.of());

        DeviceEventOutcome outcome = dispatcher.dispatch("missing.topic", "{}");

        assertThat(outcome.getStatus()).isEqualTo(PipelineStatusEnum.NO_ROUTE);
        assertThat(outcome.getFailureReason()).contains("missing.topic");
        assertThat(asyncStageRunner.invocations).isEmpty();
        assertThat(callback.invocations).isEmpty();
    }

    @Test
    @DisplayName("验证拦截器在协议归一化前丢弃事件时不会调用适配器")
    void dispatchDropsWhenInterceptorRejectsBeforeCanonicalize() {
        RecordingAdapter adapter = RecordingAdapter.returning(event(DeviceActionTypeEnum.PUBLISH.getValue()));
        DeviceEventInterceptor dropper = new DeviceEventInterceptor() {
            @Override
            public void beforeCanonicalize(String sourceTopic, Object rawSource) {
                throw new DeviceEventDropException("blocked");
            }
        };
        BusPipelineDispatcher dispatcher = newDispatcher(routeTo(adapter),
            new DeviceEventStageRegistry(List.of()), List.of(dropper));

        DeviceEventOutcome outcome = dispatcher.dispatch("source.topic", "{}");

        assertThat(outcome.getStatus()).isEqualTo(PipelineStatusEnum.DROPPED);
        assertThat(outcome.getFailureReason()).isEqualTo("blocked");
        assertThat(adapter.canonicalizeCalls).isEmpty();
        assertThat(asyncStageRunner.invocations).isEmpty();
    }

    @Test
    @DisplayName("验证协议适配失败时记录归一化失败并返回 FAILED")
    void dispatchReturnsFailedWhenAdapterCannotCanonicalize() {
        RecordingAdapter adapter = RecordingAdapter.failing(new IllegalArgumentException("bad payload"));
        BusPipelineDispatcher dispatcher = newDispatcher(routeTo(adapter),
            new DeviceEventStageRegistry(List.of()), List.of());

        DeviceEventOutcome outcome = dispatcher.dispatch("source.topic", "{}");

        assertThat(outcome.getStatus()).isEqualTo(PipelineStatusEnum.FAILED);
        assertThat(outcome.getFailureReason()).isEqualTo("bad payload");
        assertThat(adapter.canonicalizeCalls).containsExactly("{}");
        assertThat(asyncStageRunner.invocations).isEmpty();
    }

    @Test
    @DisplayName("验证 CORE 阶段失败后不触发有业务副作用的 POST 阶段")
    void dispatchSkipsPostWhenCoreStageFails() {
        List<String> calls = new ArrayList<>();
        DeviceProtocolEvent event = event(DeviceActionTypeEnum.PUBLISH.getValue());
        BusPipelineDispatcher dispatcher = dispatcher(List.of(
            stage("pre", StagePhaseEnum.PRE, calls, false),
            stage("core", StagePhaseEnum.CORE, calls, true),
            stage("post", StagePhaseEnum.POST, calls, false)), List.of(), event);

        DeviceEventOutcome outcome = dispatcher.dispatch("source.topic", "{}");

        assertThat(outcome.getStatus()).isEqualTo(PipelineStatusEnum.FAILED);
        assertThat(outcome.firstFailedStage()).contains("core");
        assertThat(calls).containsExactly("pre", "core");
        assertThat(asyncStageRunner.invocations).isEmpty();
    }

    @Test
    @DisplayName("验证 PRE 阶段失败后不执行 CORE，也不触发 POST 阶段")
    void dispatchSkipsCoreAndPostWhenPreStageFails() {
        List<String> calls = new ArrayList<>();
        DeviceProtocolEvent event = event(DeviceActionTypeEnum.PUBLISH.getValue());
        BusPipelineDispatcher dispatcher = dispatcher(List.of(
            stage("pre", StagePhaseEnum.PRE, calls, true),
            stage("core", StagePhaseEnum.CORE, calls, false),
            stage("post", StagePhaseEnum.POST, calls, false)), List.of(), event);

        DeviceEventOutcome outcome = dispatcher.dispatch("source.topic", "{}");

        assertThat(outcome.getStatus()).isEqualTo(PipelineStatusEnum.FAILED);
        assertThat(outcome.firstFailedStage()).contains("pre");
        assertThat(calls).containsExactly("pre");
        assertThat(asyncStageRunner.invocations).isEmpty();
    }

    private BusPipelineDispatcher dispatcher(List<DeviceEventStage> stages,
                                             List<DeviceEventInterceptor> interceptors,
                                             DeviceProtocolEvent event) {
        return newDispatcher(routeTo(RecordingAdapter.returning(event)),
            new DeviceEventStageRegistry(stages), interceptors);
    }

    private BusPipelineDispatcher newDispatcher(StubRouteResolver routeResolver,
                                                DeviceEventStageRegistry stageRegistry,
                                                List<DeviceEventInterceptor> interceptors) {
        SyncStageRunner syncStageRunner = new SyncStageRunner(List.of(), List.of(),
            new SimpleMeterRegistry());
        return new BusPipelineDispatcher(
            routeResolver,
            stageRegistry,
            syncStageRunner,
            asyncStageRunner,
            interceptors,
            List.of(),
            List.of(callback),
            new SimpleMeterRegistry());
    }

    private static StubRouteResolver routeTo(ProtocolEdgeAdapter adapter) {
        return new StubRouteResolver(RouteEntry.of("source.topic", MatchModeEnum.EXACT,
            DispatchGroupEnum.DEVICE_DATA, adapter, 0));
    }

    private static DeviceProtocolEvent event(String actionType) {
        return DeviceProtocolEvent.builder()
            .protocolType(ProtocolTypeEnum.MQTT.getValue())
            .eventType(actionType)
            .tenantId("1")
            .traceId("trace-1")
            .clientId("client-1")
            .build();
    }

    private static DeviceEventStage stage(String name, StagePhaseEnum phase, List<String> calls, boolean fails) {
        return new DeviceEventStage() {
            @Override
            public String getName() {
                return name;
            }

            @Override
            public StagePhaseEnum getPhase() {
                return phase;
            }

            @Override
            public int getOrder() {
                return 0;
            }

            @Override
            public void execute(DeviceProtocolEvent event, StageContext context) {
                calls.add(name);
                if (fails) {
                    throw new IllegalStateException("stage failed");
                }
            }
        };
    }

    /**
     * 固定返回一条路由或无路由。{@code TopicRouteResolver} 是具体类，
     * 这里只覆写 resolve，不触发它依赖 Spring 上下文的 init。
     */
    private static final class StubRouteResolver extends TopicRouteResolver {
        private final RouteEntry entry;

        private StubRouteResolver(RouteEntry entry) {
            super(null);
            this.entry = entry;
        }

        @Override
        public Optional<RouteEntry> resolve(String topic) {
            return Optional.ofNullable(entry);
        }
    }

    /**
     * 记录异步提交的入参，不真正起线程。
     */
    private static final class RecordingAsyncStageRunner extends AsyncStageRunner {
        private final List<Invocation> invocations = new ArrayList<>();

        private RecordingAsyncStageRunner() {
            super(null, List.of(), List.of(), new SimpleMeterRegistry());
        }

        @Override
        public void fireAndForget(List<DeviceEventStage> stages, DeviceProtocolEvent event, StageContext context) {
            invocations.add(new Invocation(List.copyOf(stages), event, context));
        }

        private record Invocation(List<DeviceEventStage> stages, DeviceProtocolEvent event, StageContext context) {
        }
    }

    private static final class RecordingCallback implements DeviceEventCallback {
        private final List<Invocation> invocations = new ArrayList<>();

        @Override
        public void onComplete(DeviceProtocolEvent event, DeviceEventOutcome outcome) {
            invocations.add(new Invocation(event, outcome));
        }

        private record Invocation(DeviceProtocolEvent event, DeviceEventOutcome outcome) {
        }
    }

    /**
     * 记录 canonicalize 的入参，按需返回归一化结果或抛出异常。
     */
    private static final class RecordingAdapter implements ProtocolEdgeAdapter {
        private final List<Object> canonicalizeCalls = new ArrayList<>();
        private final DeviceProtocolEvent result;
        private final RuntimeException failure;

        private RecordingAdapter(DeviceProtocolEvent result, RuntimeException failure) {
            this.result = result;
            this.failure = failure;
        }

        private static RecordingAdapter returning(DeviceProtocolEvent result) {
            return new RecordingAdapter(result, null);
        }

        private static RecordingAdapter failing(RuntimeException failure) {
            return new RecordingAdapter(null, failure);
        }

        @Override
        public ProtocolTypeEnum supports() {
            return ProtocolTypeEnum.MQTT;
        }

        @Override
        public DeviceProtocolEvent canonicalize(Object rawSource) {
            canonicalizeCalls.add(rawSource);
            if (failure != null) {
                throw failure;
            }
            return result;
        }
    }
}
