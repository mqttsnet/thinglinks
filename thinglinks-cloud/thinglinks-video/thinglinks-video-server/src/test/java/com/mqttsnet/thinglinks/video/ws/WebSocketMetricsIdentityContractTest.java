package com.mqttsnet.thinglinks.video.ws;

import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.common.ws.WebSocketAuthHandshakeInterceptor;
import com.mqttsnet.thinglinks.common.ws.WebSocketUserProps;
import com.mqttsnet.thinglinks.video.service.media.VideoMediaServerService;
import com.mqttsnet.thinglinks.video.vo.result.media.VideoMediaServerMetricsResultVO;
import com.mqttsnet.thinglinks.video.ws.MediaServerMetricsWebSocketHandler;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.MDC;
import org.springframework.http.HttpHeaders;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketSession;

import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.doThrow;

@ExtendWith(MockitoExtension.class)
class WebSocketMetricsIdentityContractTest {

    private static final String SNAPSHOT =
            "com.mqttsnet.thinglinks.common.ws.WebSocketIdentitySnapshot";

    @Test
    void immutableSnapshotHasExactlyTenantCompanyDeptAndUserWithoutCredentialFields()
            throws Exception {
        Class<?> snapshot = Class.forName(SNAPSHOT);
        assertTrue(snapshot.isRecord());
        assertEquals(Set.of("tenantId", "companyId", "deptId", "userId"),
                java.util.Arrays.stream(snapshot.getRecordComponents())
                        .map(component -> component.getName()).collect(Collectors.toSet()));
        assertFalse(java.util.Arrays.stream(snapshot.getDeclaredFields())
                .map(Field::getName).anyMatch(name -> name.toLowerCase().contains("token")));
        assertNotNull(snapshot.getConstructor(Long.class, Long.class, Long.class, Long.class));
    }

    @Test
    void handshakePreservesLegacyAttributesFreezesSnapshotAndNeverStoresQueryToken()
            throws Exception {
        String snapshotKey = (String) WebSocketUserProps.class
                .getField("LOGIN_IDENTITY_SNAPSHOT").get(null);
        HttpHeaders headers = new HttpHeaders();
        headers.add("X-User-Id", "17");
        headers.add("X-Tenant-Id", "41");
        headers.add("X-Company-Id", "4101");
        headers.add("X-Dept-Id", "0");
        ServerHttpRequest request = mock(ServerHttpRequest.class);
        when(request.getHeaders()).thenReturn(headers);
        when(request.getURI()).thenReturn(URI.create(
                "ws://example.test/anyone/videoSocket/mediaServerMetrics/41/71?Token=metrics-token-sentinel"));
        Map<String, Object> attributes = new LinkedHashMap<>();

        boolean accepted = new WebSocketAuthHandshakeInterceptor().beforeHandshake(
                request, mock(ServerHttpResponse.class), mock(WebSocketHandler.class), attributes);

        assertTrue(accepted);
        assertEquals("17", attributes.get(WebSocketUserProps.LOGIN_USER_ID));
        assertEquals("41", attributes.get(WebSocketUserProps.LOGIN_TENANT_ID));
        Object snapshot = attributes.get(snapshotKey);
        assertNotNull(snapshot);
        assertEquals(41L, snapshot.getClass().getMethod("tenantId").invoke(snapshot));
        assertEquals(4101L, snapshot.getClass().getMethod("companyId").invoke(snapshot));
        assertNull(snapshot.getClass().getMethod("deptId").invoke(snapshot));
        assertEquals(17L, snapshot.getClass().getMethod("userId").invoke(snapshot));
        assertFalse(attributes.toString().contains("metrics-token-sentinel"));
        var safePath = WebSocketAuthHandshakeInterceptor.class
                .getDeclaredMethod("safeRequestPath", ServerHttpRequest.class);
        safePath.setAccessible(true);
        assertEquals("/anyone/videoSocket/mediaServerMetrics/41/71",
                safePath.invoke(null, request));
    }

    @Test
    void snapshotScopeAndMetricsHandlerUseInstanceOwnedCancellableRegistrations() throws Exception {
        Class<?> snapshot = Class.forName(SNAPSHOT);
        Class<?> scope = Class.forName("com.mqttsnet.thinglinks.common.ws.WebSocketContextScope");
        assertNotNull(scope.getMethod("open", snapshot));
        Field registrations = MediaServerMetricsWebSocketHandler.class
                .getDeclaredField("scheduledTasks");
        assertFalse(Modifier.isStatic(registrations.getModifiers()));
        assertNotNull(MediaServerMetricsWebSocketHandler.class.getDeclaredMethod("destroy"));
    }

    @Test
    void snapshotScopeInstallsCleanIdentityAndExactlyRestoresCallerState() throws Exception {
        Object snapshot = snapshot(41L, 4101L, null, 17L);
        Class<?> scopeType = Class.forName("com.mqttsnet.thinglinks.common.ws.WebSocketContextScope");
        ContextUtil.setTenantId(99L);
        ContextUtil.setCurrentCompanyId(9901L);
        ContextUtil.set("Authorization", "caller-token");
        MDC.put("caller-mdc", "preserve");
        Map<String, String> originalContext = new HashMap<>(ContextUtil.getLocalMap());
        Map<String, String> originalMdc = new HashMap<>(MDC.getCopyOfContextMap());

        AutoCloseable scope = (AutoCloseable) scopeType.getMethod("open", snapshot.getClass())
                .invoke(null, snapshot);
        assertEquals(41L, ContextUtil.getTenantId());
        assertEquals(4101L, ContextUtil.getCurrentCompanyId());
        assertNull(ContextUtil.getCurrentDeptId());
        assertEquals(17L, ContextUtil.getUserId());
        assertFalse(ContextUtil.getLocalMap().containsKey("Authorization"));

        scope.close();
        scope.close();
        assertEquals(originalContext, new HashMap<>(ContextUtil.getLocalMap()));
        assertEquals(originalMdc, MDC.getCopyOfContextMap());
        ContextUtil.remove();
        MDC.clear();
    }

    @Test
    @SuppressWarnings("unchecked")
    void scheduledTickUsesFrozenIdentityRestoresCallerAndDestroyDoesNotInterrupt() throws Exception {
        TaskScheduler scheduler = mock(TaskScheduler.class);
        ScheduledFuture<Object> future = mock(ScheduledFuture.class);
        AtomicReference<Runnable> scheduled = new AtomicReference<>();
        when(scheduler.scheduleAtFixedRate(any(Runnable.class), any(Duration.class)))
                .thenAnswer(invocation -> {
                    scheduled.set(invocation.getArgument(0));
                    return future;
                });
        VideoMediaServerService mediaService = mock(VideoMediaServerService.class);
        when(mediaService.getRealTimeMetrics(71L)).thenAnswer(invocation -> {
            assertEquals(41L, ContextUtil.getTenantId());
            assertEquals(4101L, ContextUtil.getCurrentCompanyId());
            assertNull(ContextUtil.getCurrentDeptId());
            assertEquals(17L, ContextUtil.getUserId());
            assertFalse(ContextUtil.getLocalMap().containsKey("Authorization"));
            return VideoMediaServerMetricsResultVO.builder().currentStreams(1).build();
        });
        MediaServerMetricsWebSocketHandler handler =
                new MediaServerMetricsWebSocketHandler(scheduler, mediaService);
        WebSocketSession session = session("metrics-1", snapshot(41L, 4101L, null, 17L));

        handler.afterConnectionEstablished(session);
        assertNotNull(scheduled.get());
        ContextUtil.setTenantId(99L);
        ContextUtil.setCurrentCompanyId(9901L);
        ContextUtil.set("Authorization", "caller-token");
        MDC.put("caller-mdc", "preserve");
        Map<String, String> originalContext = new HashMap<>(ContextUtil.getLocalMap());
        Map<String, String> originalMdc = new HashMap<>(MDC.getCopyOfContextMap());

        scheduled.get().run();

        verify(session).sendMessage(any(TextMessage.class));
        assertEquals(originalContext, new HashMap<>(ContextUtil.getLocalMap()));
        assertEquals(originalMdc, MDC.getCopyOfContextMap());
        MediaServerMetricsWebSocketHandler.class.getDeclaredMethod("destroy").invoke(handler);
        verify(future).cancel(false);
        ContextUtil.remove();
        MDC.clear();
    }

    @Test
    void missingIdentitySnapshotClosesBeforeSchedulingOrQuery() throws Exception {
        TaskScheduler scheduler = mock(TaskScheduler.class);
        VideoMediaServerService mediaService = mock(VideoMediaServerService.class);
        MediaServerMetricsWebSocketHandler handler =
                new MediaServerMetricsWebSocketHandler(scheduler, mediaService);
        WebSocketSession session = session("metrics-missing", null);

        handler.afterConnectionEstablished(session);

        verify(session).close(any(CloseStatus.class));
        verify(scheduler, never()).scheduleAtFixedRate(any(Runnable.class), any(Duration.class));
        verify(mediaService, never()).getRealTimeMetrics(any());
    }

    @Test
    void zeroCompanyStillFreezesSnapshotSoBuiltInSuperAdminCanConnect() throws Exception {
        String snapshotKey = (String) WebSocketUserProps.class
                .getField("LOGIN_IDENTITY_SNAPSHOT").get(null);
        HttpHeaders headers = new HttpHeaders();
        headers.add("X-User-Id", "17");
        headers.add("X-Tenant-Id", "41");
        headers.add("X-Company-Id", "0");
        ServerHttpRequest request = mock(ServerHttpRequest.class);
        when(request.getHeaders()).thenReturn(headers);
        when(request.getURI()).thenReturn(URI.create(
                "ws://example.test/anyone/videoSocket/mediaServerMetrics/41/71"));
        Map<String, Object> attributes = new LinkedHashMap<>();

        new WebSocketAuthHandshakeInterceptor().beforeHandshake(
                request, mock(ServerHttpResponse.class), mock(WebSocketHandler.class), attributes);

        Object snapshot = attributes.get(snapshotKey);
        assertNotNull(snapshot, "组织标识为 0 的内置超管必须仍被视为完整身份");
        assertEquals(0L, snapshot.getClass().getMethod("companyId").invoke(snapshot));
        assertEquals(41L, snapshot.getClass().getMethod("tenantId").invoke(snapshot));
        assertEquals(17L, snapshot.getClass().getMethod("userId").invoke(snapshot));
    }

    @Test
    void absentCompanyHeaderStillFreezesSnapshot() throws Exception {
        String snapshotKey = (String) WebSocketUserProps.class
                .getField("LOGIN_IDENTITY_SNAPSHOT").get(null);
        HttpHeaders headers = new HttpHeaders();
        headers.add("X-User-Id", "17");
        headers.add("X-Tenant-Id", "41");
        ServerHttpRequest request = mock(ServerHttpRequest.class);
        when(request.getHeaders()).thenReturn(headers);
        when(request.getURI()).thenReturn(URI.create(
                "ws://example.test/anyone/videoSocket/mediaServerMetrics/41/71"));
        Map<String, Object> attributes = new LinkedHashMap<>();

        new WebSocketAuthHandshakeInterceptor().beforeHandshake(
                request, mock(ServerHttpResponse.class), mock(WebSocketHandler.class), attributes);

        Object snapshot = attributes.get(snapshotKey);
        assertNotNull(snapshot, "组织标识缺席不构成身份不完整");
        assertNull(snapshot.getClass().getMethod("companyId").invoke(snapshot));
    }

    @Test
    void snapshotScopeExactlyRestoresCallerWhenWorkThrows() throws Exception {
        Object snapshot = snapshot(41L, 4101L, 4102L, 17L);
        Class<?> scopeType = Class.forName("com.mqttsnet.thinglinks.common.ws.WebSocketContextScope");
        ContextUtil.setTenantId(99L);
        ContextUtil.setCurrentCompanyId(9901L);
        ContextUtil.set("Authorization", "caller-token");
        MDC.put("caller-mdc", "preserve");
        Map<String, String> originalContext = new HashMap<>(ContextUtil.getLocalMap());
        Map<String, String> originalMdc = new HashMap<>(MDC.getCopyOfContextMap());

        assertThrows(IllegalStateException.class, () -> {
            try (AutoCloseable ignored = (AutoCloseable) scopeType
                    .getMethod("open", snapshot.getClass()).invoke(null, snapshot)) {
                assertEquals(41L, ContextUtil.getTenantId());
                assertEquals(4101L, ContextUtil.getCurrentCompanyId());
                assertEquals(4102L, ContextUtil.getCurrentDeptId());
                assertEquals(17L, ContextUtil.getUserId());
                throw new IllegalStateException("synthetic failure");
            }
        });

        assertEquals(originalContext, new HashMap<>(ContextUtil.getLocalMap()));
        assertEquals(originalMdc, MDC.getCopyOfContextMap());
        ContextUtil.remove();
        MDC.clear();
    }

    @Test
    void invalidServerIdClosesBeforeSchedulingOrQuery() throws Exception {
        TaskScheduler scheduler = mock(TaskScheduler.class);
        VideoMediaServerService mediaService = mock(VideoMediaServerService.class);
        MediaServerMetricsWebSocketHandler handler =
                new MediaServerMetricsWebSocketHandler(scheduler, mediaService);
        WebSocketSession session = session(
                "metrics-invalid", snapshot(41L, 4101L, null, 17L), "41", "0",
                new AtomicBoolean(true));

        handler.afterConnectionEstablished(session);

        verify(session).close(any(CloseStatus.class));
        verify(scheduler, never()).scheduleAtFixedRate(any(Runnable.class), any(Duration.class));
        verify(mediaService, never()).getRealTimeMetrics(any());
    }

    @Test
    void closeBeforeFutureAttachmentCancelsWithoutInterruptAndLeavesNoRegistration()
            throws Exception {
        TaskScheduler scheduler = mock(TaskScheduler.class);
        ScheduledFuture<Object> future = mock(ScheduledFuture.class);
        VideoMediaServerService mediaService = mock(VideoMediaServerService.class);
        MediaServerMetricsWebSocketHandler handler =
                new MediaServerMetricsWebSocketHandler(scheduler, mediaService);
        AtomicBoolean open = new AtomicBoolean(true);
        WebSocketSession session = session(
                "metrics-close-early", snapshot(41L, 4101L, null, 17L), "41", "71", open);
        when(scheduler.scheduleAtFixedRate(any(Runnable.class), any(Duration.class)))
                .thenAnswer(invocation -> {
                    open.set(false);
                    handler.afterConnectionClosed(session, CloseStatus.NORMAL);
                    return future;
                });

        handler.afterConnectionEstablished(session);

        verify(future).cancel(false);
        assertTrue(scheduledTasks(handler).isEmpty());
    }

    @Test
    void closeDuringFetchPreventsSendAndCancelsWithoutInterrupt() throws Exception {
        TaskScheduler scheduler = mock(TaskScheduler.class);
        ScheduledFuture<Object> future = mock(ScheduledFuture.class);
        AtomicReference<Runnable> scheduled = new AtomicReference<>();
        when(scheduler.scheduleAtFixedRate(any(Runnable.class), any(Duration.class)))
                .thenAnswer(invocation -> {
                    scheduled.set(invocation.getArgument(0));
                    return future;
                });
        AtomicBoolean open = new AtomicBoolean(true);
        VideoMediaServerService mediaService = mock(VideoMediaServerService.class);
        when(mediaService.getRealTimeMetrics(71L)).thenAnswer(invocation -> {
            open.set(false);
            return VideoMediaServerMetricsResultVO.builder().currentStreams(1).build();
        });
        MediaServerMetricsWebSocketHandler handler =
                new MediaServerMetricsWebSocketHandler(scheduler, mediaService);
        WebSocketSession session = session(
                "metrics-close-fetch", snapshot(41L, 4101L, null, 17L), "41", "71", open);

        handler.afterConnectionEstablished(session);
        scheduled.get().run();

        verify(session, never()).sendMessage(any(TextMessage.class));
        verify(future).cancel(false);
        assertTrue(scheduledTasks(handler).isEmpty());
    }

    @Test
    void duplicateSessionIdReplacementSurvivesStaleCloseAndOldRunnable() throws Exception {
        TaskScheduler scheduler = mock(TaskScheduler.class);
        ScheduledFuture<Object> oldFuture = mock(ScheduledFuture.class);
        ScheduledFuture<Object> newFuture = mock(ScheduledFuture.class);
        List<Runnable> runnables = new ArrayList<>();
        AtomicInteger sequence = new AtomicInteger();
        when(scheduler.scheduleAtFixedRate(any(Runnable.class), any(Duration.class)))
                .thenAnswer(invocation -> {
                    runnables.add(invocation.getArgument(0));
                    return sequence.getAndIncrement() == 0 ? oldFuture : newFuture;
                });
        VideoMediaServerService mediaService = mock(VideoMediaServerService.class);
        when(mediaService.getRealTimeMetrics(72L)).thenAnswer(invocation -> {
            assertEquals(42L, ContextUtil.getTenantId());
            assertEquals(4201L, ContextUtil.getCurrentCompanyId());
            assertEquals(27L, ContextUtil.getUserId());
            return VideoMediaServerMetricsResultVO.builder().currentStreams(2).build();
        });
        MediaServerMetricsWebSocketHandler handler =
                new MediaServerMetricsWebSocketHandler(scheduler, mediaService);
        WebSocketSession oldSession = session(
                "metrics-reused", snapshot(41L, 4101L, null, 17L), "41", "71",
                new AtomicBoolean(true));
        WebSocketSession newSession = session(
                "metrics-reused", snapshot(42L, 4201L, null, 27L), "42", "72",
                new AtomicBoolean(true));

        handler.afterConnectionEstablished(oldSession);
        handler.afterConnectionEstablished(newSession);
        verify(oldFuture).cancel(false);

        handler.afterConnectionClosed(oldSession, CloseStatus.NORMAL);
        runnables.get(0).run();
        verify(newFuture, never()).cancel(false);
        verify(mediaService, never()).getRealTimeMetrics(71L);

        runnables.get(1).run();
        verify(newSession).sendMessage(any(TextMessage.class));
        handler.afterConnectionClosed(newSession, CloseStatus.NORMAL);
        verify(newFuture).cancel(false);
    }

    @Test
    void twoOrganizationsRemainIsolatedAndFailuresRestoreCallerContext() throws Exception {
        TaskScheduler scheduler = mock(TaskScheduler.class);
        ScheduledFuture<Object> firstFuture = mock(ScheduledFuture.class);
        ScheduledFuture<Object> secondFuture = mock(ScheduledFuture.class);
        List<Runnable> runnables = new ArrayList<>();
        AtomicInteger sequence = new AtomicInteger();
        when(scheduler.scheduleAtFixedRate(any(Runnable.class), any(Duration.class)))
                .thenAnswer(invocation -> {
                    runnables.add(invocation.getArgument(0));
                    return sequence.getAndIncrement() == 0 ? firstFuture : secondFuture;
                });
        VideoMediaServerService mediaService = mock(VideoMediaServerService.class);
        when(mediaService.getRealTimeMetrics(71L)).thenAnswer(invocation -> {
            assertEquals(41L, ContextUtil.getTenantId());
            assertEquals(4101L, ContextUtil.getCurrentCompanyId());
            assertEquals(17L, ContextUtil.getUserId());
            assertFalse(ContextUtil.getLocalMap().containsKey("Authorization"));
            throw new IllegalStateException("metrics-service-sentinel");
        });
        when(mediaService.getRealTimeMetrics(72L)).thenAnswer(invocation -> {
            assertEquals(42L, ContextUtil.getTenantId());
            assertEquals(4201L, ContextUtil.getCurrentCompanyId());
            assertEquals(27L, ContextUtil.getUserId());
            assertFalse(ContextUtil.getLocalMap().containsKey("Authorization"));
            return VideoMediaServerMetricsResultVO.builder().currentStreams(2).build();
        });
        MediaServerMetricsWebSocketHandler handler =
                new MediaServerMetricsWebSocketHandler(scheduler, mediaService);
        WebSocketSession firstSession = session(
                "metrics-org-a", snapshot(41L, 4101L, null, 17L), "41", "71",
                new AtomicBoolean(true));
        WebSocketSession secondSession = session(
                "metrics-org-b", snapshot(42L, 4201L, null, 27L), "42", "72",
                new AtomicBoolean(true));
        doThrow(new IOException("metrics-send-sentinel"))
                .when(secondSession).sendMessage(any(TextMessage.class));
        handler.afterConnectionEstablished(firstSession);
        handler.afterConnectionEstablished(secondSession);

        ContextUtil.setTenantId(99L);
        ContextUtil.setCurrentCompanyId(9901L);
        ContextUtil.set("Authorization", "caller-token");
        MDC.put("caller-mdc", "preserve");
        Map<String, String> originalContext = new HashMap<>(ContextUtil.getLocalMap());
        Map<String, String> originalMdc = new HashMap<>(MDC.getCopyOfContextMap());

        runnables.get(0).run();
        assertEquals(originalContext, new HashMap<>(ContextUtil.getLocalMap()));
        assertEquals(originalMdc, MDC.getCopyOfContextMap());
        runnables.get(1).run();
        assertEquals(originalContext, new HashMap<>(ContextUtil.getLocalMap()));
        assertEquals(originalMdc, MDC.getCopyOfContextMap());
        verify(firstSession, never()).sendMessage(any(TextMessage.class));
        verify(secondSession).sendMessage(any(TextMessage.class));

        handler.destroy();
        verify(firstFuture).cancel(false);
        verify(secondFuture).cancel(false);
        ContextUtil.remove();
        MDC.clear();
    }

    @Test
    void destroyCancelsEveryTaskOnceWithoutInterruptAndClearsRegistrations() throws Exception {
        TaskScheduler scheduler = mock(TaskScheduler.class);
        ScheduledFuture<Object> firstFuture = mock(ScheduledFuture.class);
        ScheduledFuture<Object> secondFuture = mock(ScheduledFuture.class);
        AtomicInteger sequence = new AtomicInteger();
        when(scheduler.scheduleAtFixedRate(any(Runnable.class), any(Duration.class)))
                .thenAnswer(invocation -> sequence.getAndIncrement() == 0
                        ? firstFuture : secondFuture);
        MediaServerMetricsWebSocketHandler handler = new MediaServerMetricsWebSocketHandler(
                scheduler, mock(VideoMediaServerService.class));
        handler.afterConnectionEstablished(session(
                "metrics-destroy-a", snapshot(41L, 4101L, null, 17L)));
        handler.afterConnectionEstablished(session(
                "metrics-destroy-b", snapshot(41L, 4101L, null, 17L)));

        handler.destroy();
        handler.destroy();

        verify(firstFuture, times(1)).cancel(false);
        verify(secondFuture, times(1)).cancel(false);
        assertTrue(scheduledTasks(handler).isEmpty());
    }

    private Object snapshot(Long tenantId, Long companyId, Long deptId, Long userId)
            throws Exception {
        Class<?> type = Class.forName(SNAPSHOT);
        Constructor<?> constructor = type.getConstructor(
                Long.class, Long.class, Long.class, Long.class);
        return constructor.newInstance(tenantId, companyId, deptId, userId);
    }

    private WebSocketSession session(String id, Object snapshot) throws Exception {
        return session(id, snapshot, "41", "71", new AtomicBoolean(true));
    }

    private WebSocketSession session(String id, Object snapshot, String tenantId, String serverId,
                                     AtomicBoolean open) throws Exception {
        WebSocketSession session = mock(WebSocketSession.class);
        Map<String, Object> attributes = new LinkedHashMap<>();
        attributes.put(WebSocketUserProps.LOGIN_USER_ID, "17");
        attributes.put(WebSocketUserProps.LOGIN_TENANT_ID, tenantId);
        if (snapshot != null) {
            String key = (String) WebSocketUserProps.class
                    .getField("LOGIN_IDENTITY_SNAPSHOT").get(null);
            attributes.put(key, snapshot);
        }
        lenient().when(session.getId()).thenReturn(id);
        when(session.getUri()).thenReturn(URI.create(
                "ws://example.test/anyone/videoSocket/mediaServerMetrics/"
                        + tenantId + "/" + serverId));
        when(session.getAttributes()).thenReturn(attributes);
        lenient().when(session.isOpen()).thenAnswer(invocation -> open.get());
        return session;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> scheduledTasks(MediaServerMetricsWebSocketHandler handler)
            throws Exception {
        Field field = MediaServerMetricsWebSocketHandler.class.getDeclaredField("scheduledTasks");
        field.setAccessible(true);
        return (Map<String, Object>) field.get(handler);
    }
}
