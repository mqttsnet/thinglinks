package com.mqttsnet.thinglinks.video.facade;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.cloud.config.HttpServiceAutoConfiguration;
import com.mqttsnet.basic.context.ContextConstants;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.http.VideoServerHttpServiceConfiguration;
import com.mqttsnet.thinglinks.video.api.VideoSubscriptionOpenInnerApi;
import com.mqttsnet.thinglinks.video.api.fallback.VideoSubscriptionOpenInnerApiFallback;
import com.mqttsnet.thinglinks.video.facade.impl.RemoteVideoSubscriptionOpenInnerFacadeImpl;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.http.client.autoconfigure.service.HttpServiceClientPropertiesAutoConfiguration;
import org.springframework.boot.restclient.autoconfigure.RestClientAutoConfiguration;
import org.springframework.boot.restclient.autoconfigure.service.HttpServiceClientAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.cloud.client.CommonsClientAutoConfiguration;
import org.springframework.cloud.client.DefaultServiceInstance;
import org.springframework.cloud.client.ServiceInstance;
import org.springframework.cloud.client.circuitbreaker.CircuitBreaker;
import org.springframework.cloud.client.circuitbreaker.CircuitBreakerFactory;
import org.springframework.cloud.client.circuitbreaker.ConfigBuilder;
import org.springframework.cloud.client.circuitbreaker.httpservice.HttpServiceFallback;
import org.springframework.cloud.client.loadbalancer.LoadBalancerAutoConfiguration;
import org.springframework.cloud.client.loadbalancer.LoadBalancerClient;
import org.springframework.cloud.client.loadbalancer.LoadBalancerRequest;
import org.springframework.cloud.client.loadbalancer.LoadBalancerUriTools;
import org.springframework.cloud.client.loadbalancer.Request;
import org.springframework.cloud.client.loadbalancer.reactive.ReactiveLoadBalancer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.stereotype.Service;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.HttpExchange;
import org.springframework.web.service.annotation.PostExchange;
import org.springframework.web.service.registry.ImportHttpServices;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class VideoSubscriptionCloudContractTest {

    private static final String VIDEO_SERVICE_ID = "thinglinks-video-server";

    private final AtomicReference<RecordedRequest> recordedRequest = new AtomicReference<>();

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    RestClientAutoConfiguration.class,
                    HttpServiceClientPropertiesAutoConfiguration.class,
                    HttpServiceClientAutoConfiguration.class,
                    LoadBalancerAutoConfiguration.class,
                    CommonsClientAutoConfiguration.class,
                    HttpServiceAutoConfiguration.class))
            .withUserConfiguration(
                    VideoServerHttpServiceConfiguration.class,
                    LoadBalancerTestConfiguration.class)
            .withPropertyValues("spring.cloud.loadbalancer.retry.enabled=false")
            .withBean("videoSubscriptionOpenInnerRemoteFacade",
                    RemoteVideoSubscriptionOpenInnerFacadeImpl.class);

    private HttpServer server;

    @AfterEach
    void tearDown() {
        ContextUtil.remove();
        if (server != null) {
            server.stop(0);
            server = null;
        }
    }

    @Test
    void httpInterfaceUsesOnlyHttpExchangePostAndNamedRequestParameters() throws Exception {
        HttpExchange typeExchange = VideoSubscriptionOpenInnerApi.class.getAnnotation(HttpExchange.class);
        assertEquals("/inner/videoSubscriptionOpen", typeExchange.value());
        java.lang.reflect.Method renew = VideoSubscriptionOpenInnerApi.class.getMethod(
                "renewDeviceSubscription", String.class, String.class);
        assertEquals("/renew", renew.getAnnotation(PostExchange.class).value());
        assertEquals("deviceIdentification",
                renew.getParameters()[0].getAnnotation(RequestParam.class).name());
        assertEquals("eventType",
                renew.getParameters()[1].getAnnotation(RequestParam.class).name());
        assertEquals(1, VideoSubscriptionOpenInnerApi.class.getDeclaredMethods().length);
    }

    @Test
    void fallbackIsTimeoutAndRemoteFacadeHasExplicitBeanNameAndDelegates() {
        R<Boolean> timeout = new VideoSubscriptionOpenInnerApiFallback()
                .renewDeviceSubscription("device", "Catalog");
        assertFalse(timeout.getIsSuccess());

        VideoSubscriptionOpenInnerApi api = mock(VideoSubscriptionOpenInnerApi.class);
        R<Boolean> expected = R.success(Boolean.TRUE);
        when(api.renewDeviceSubscription("device", "Catalog")).thenReturn(expected);
        RemoteVideoSubscriptionOpenInnerFacadeImpl facade =
                new RemoteVideoSubscriptionOpenInnerFacadeImpl(api);

        assertSame(expected, facade.renewDeviceSubscription("device", "Catalog"));
        verify(api).renewDeviceSubscription("device", "Catalog");
        Service service = RemoteVideoSubscriptionOpenInnerFacadeImpl.class.getAnnotation(Service.class);
        assertEquals("videoSubscriptionOpenInnerRemoteFacade", service.value());
    }

    @Test
    void configurationRegistersVideoServerGroupAndFallback() {
        ImportHttpServices[] imports = VideoServerHttpServiceConfiguration.class
                .getAnnotationsByType(ImportHttpServices.class);
        assertEquals(1, imports.length);
        assertEquals(VIDEO_SERVICE_ID, imports[0].group());
        assertTrue(Arrays.asList(imports[0].types())
                .contains(VideoSubscriptionOpenInnerApi.class));

        HttpServiceFallback[] fallbacks = VideoServerHttpServiceConfiguration.class
                .getAnnotationsByType(HttpServiceFallback.class);
        assertEquals(1, fallbacks.length);
        assertEquals(VIDEO_SERVICE_ID, fallbacks[0].group());
        assertTrue(Arrays.asList(fallbacks[0].service())
                .contains(VideoSubscriptionOpenInnerApi.class));
        assertEquals(VideoSubscriptionOpenInnerApiFallback.class, fallbacks[0].value());
    }

    @Test
    void realContextRoutesRemoteFacadePostThroughLoadBalancerAndForwardsTenantHeader()
            throws IOException {
        startSuccessServer();

        contextRunner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(VideoSubscriptionOpenInnerApi.class);
            assertThat(context.getBeansOfType(VideoSubscriptionOpenInnerFacade.class))
                    .containsOnlyKeys("videoSubscriptionOpenInnerRemoteFacade");
            assertThat(context.getBean("videoSubscriptionOpenInnerRemoteFacade"))
                    .isInstanceOf(RemoteVideoSubscriptionOpenInnerFacadeImpl.class);

            RoutingLoadBalancerClient loadBalancer =
                    context.getBean(RoutingLoadBalancerClient.class);
            loadBalancer.routeTo(server.getAddress().getPort());
            ContextUtil.setTenantId(42L);

            VideoSubscriptionOpenInnerFacade facade = context.getBean(
                    "videoSubscriptionOpenInnerRemoteFacade",
                    VideoSubscriptionOpenInnerFacade.class);
            R<Boolean> response = facade.renewDeviceSubscription(
                    "34020000001110000001", "Catalog");

            assertTrue(response.getIsSuccess());
            assertEquals(Boolean.TRUE, response.getData());
            assertEquals(List.of(VIDEO_SERVICE_ID), loadBalancer.executedServiceIds());

            RecordedRequest request = recordedRequest.get();
            assertThat(request).isNotNull();
            assertEquals("POST", request.method());
            assertEquals("/inner/videoSubscriptionOpen/renew", request.path());
            assertEquals("42", request.tenantId());
            assertEquals(Map.of(
                    "deviceIdentification", "34020000001110000001",
                    "eventType", "Catalog"), request.parameters());
        });
    }

    @Test
    void realProxyUsesHttpServiceFallbackWhenLoadBalancerHasNoInstance() {
        contextRunner.run(context -> {
            assertThat(context).hasNotFailed();
            RoutingLoadBalancerClient loadBalancer =
                    context.getBean(RoutingLoadBalancerClient.class);
            loadBalancer.clearRoute();

            R<Boolean> response = context.getBean(VideoSubscriptionOpenInnerApi.class)
                    .renewDeviceSubscription("device", "Alarm");

            assertEquals(R.TIMEOUT_CODE, response.getCode());
            assertEquals(R.HYSTRIX_ERROR_MESSAGE, response.getMsg());
            assertEquals(List.of(VIDEO_SERVICE_ID), loadBalancer.executedServiceIds());
        });
    }

    @Test
    void realProxyUsesHttpServiceFallbackWhenTransportFails() throws IOException {
        startSuccessServer();
        int closedPort = server.getAddress().getPort();
        server.stop(0);
        server = null;

        contextRunner.run(context -> {
            assertThat(context).hasNotFailed();
            RoutingLoadBalancerClient loadBalancer =
                    context.getBean(RoutingLoadBalancerClient.class);
            loadBalancer.routeTo(closedPort);

            R<Boolean> response = context.getBean(VideoSubscriptionOpenInnerApi.class)
                    .renewDeviceSubscription("device", "MobilePosition");

            assertEquals(R.TIMEOUT_CODE, response.getCode());
            assertEquals(R.HYSTRIX_ERROR_MESSAGE, response.getMsg());
            assertEquals(List.of(VIDEO_SERVICE_ID), loadBalancer.executedServiceIds());
        });
    }

    private void startSuccessServer() throws IOException {
        server = HttpServer.create(
                new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/inner/videoSubscriptionOpen/renew", this::handleSuccess);
        server.start();
    }

    private void handleSuccess(com.sun.net.httpserver.HttpExchange exchange) throws IOException {
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        recordedRequest.set(new RecordedRequest(
                exchange.getRequestMethod(),
                exchange.getRequestURI().getPath(),
                requestParameters(exchange.getRequestURI().getRawQuery(), body),
                exchange.getRequestHeaders().getFirst(ContextConstants.TENANT_ID_HEADER)));
        byte[] response = "{\"code\":0,\"data\":true,\"msg\":\"ok\"}"
                .getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, response.length);
        exchange.getResponseBody().write(response);
        exchange.close();
    }

    private Map<String, String> requestParameters(String rawQuery, String body) {
        Map<String, String> parameters = new LinkedHashMap<>();
        decodeParameters(rawQuery, parameters);
        decodeParameters(body, parameters);
        return parameters;
    }

    private void decodeParameters(String encoded, Map<String, String> parameters) {
        if (encoded == null || encoded.isBlank()) {
            return;
        }
        Arrays.stream(encoded.split("&"))
                .map(parameter -> parameter.split("=", 2))
                .filter(parts -> parts.length == 2)
                .forEach(parts -> parameters.put(
                        URLDecoder.decode(parts[0], StandardCharsets.UTF_8),
                        URLDecoder.decode(parts[1], StandardCharsets.UTF_8)));
    }

    private record RecordedRequest(
            String method,
            String path,
            Map<String, String> parameters,
            String tenantId) {
    }

    @Configuration(proxyBeanMethods = false)
    static class LoadBalancerTestConfiguration {

        @Bean
        RoutingLoadBalancerClient loadBalancerClient() {
            return new RoutingLoadBalancerClient();
        }

        @Bean
        CircuitBreakerFactory<Object, TestConfigBuilder> circuitBreakerFactory() {
            return new PassThroughCircuitBreakerFactory();
        }

        @Bean
        @SuppressWarnings("unchecked")
        ReactiveLoadBalancer.Factory<ServiceInstance> reactiveLoadBalancerFactory() {
            return mock(ReactiveLoadBalancer.Factory.class);
        }
    }

    static final class RoutingLoadBalancerClient implements LoadBalancerClient {

        private final List<String> executedServiceIds = new CopyOnWriteArrayList<>();

        private volatile ServiceInstance route;

        void routeTo(int port) {
            route = new DefaultServiceInstance(
                    "video-test-instance", VIDEO_SERVICE_ID, "127.0.0.1", port, false);
        }

        void clearRoute() {
            route = null;
        }

        List<String> executedServiceIds() {
            return List.copyOf(executedServiceIds);
        }

        @Override
        public <T> T execute(String serviceId, LoadBalancerRequest<T> request) throws IOException {
            executedServiceIds.add(serviceId);
            ServiceInstance selected = route;
            if (selected == null) {
                throw new IOException("No service instance available for " + serviceId);
            }
            return apply(selected, request);
        }

        @Override
        public <T> T execute(String serviceId, ServiceInstance serviceInstance,
                             LoadBalancerRequest<T> request) throws IOException {
            executedServiceIds.add(serviceId);
            return apply(serviceInstance, request);
        }

        private <T> T apply(ServiceInstance serviceInstance,
                            LoadBalancerRequest<T> request) throws IOException {
            try {
                return request.apply(serviceInstance);
            } catch (IOException e) {
                throw e;
            } catch (RuntimeException e) {
                throw e;
            } catch (Exception e) {
                throw new IOException("Load-balanced request failed", e);
            }
        }

        @Override
        public URI reconstructURI(ServiceInstance instance, URI original) {
            return LoadBalancerUriTools.reconstructURI(instance, original);
        }

        @Override
        public ServiceInstance choose(String serviceId) {
            return route;
        }

        @Override
        public <T> ServiceInstance choose(String serviceId, Request<T> request) {
            return route;
        }
    }

    static final class PassThroughCircuitBreakerFactory
            extends CircuitBreakerFactory<Object, TestConfigBuilder> {

        @Override
        public CircuitBreaker create(String id) {
            return new CircuitBreaker() {
                @Override
                public <T> T run(java.util.function.Supplier<T> toRun,
                                 Function<Throwable, T> fallback) {
                    try {
                        return toRun.get();
                    } catch (Throwable failure) {
                        return fallback.apply(failure);
                    }
                }
            };
        }

        @Override
        protected TestConfigBuilder configBuilder(String id) {
            return new TestConfigBuilder();
        }

        @Override
        public void configureDefault(Function<String, Object> defaultConfiguration) {
            // No configuration is required for this deterministic test circuit breaker.
        }
    }

    static final class TestConfigBuilder implements ConfigBuilder<Object> {

        @Override
        public Object build() {
            return new Object();
        }
    }
}
