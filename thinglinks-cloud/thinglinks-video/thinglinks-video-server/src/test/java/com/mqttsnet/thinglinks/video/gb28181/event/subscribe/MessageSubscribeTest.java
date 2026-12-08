package com.mqttsnet.thinglinks.video.gb28181.event.subscribe;

import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.video.manager.sip.MessageSubscribeManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
class MessageSubscribeTest {

    private static final long TENANT_A = 42L;
    private static final long TENANT_B = 43L;
    private static final String DEVICE_A = "34020000001110000001";
    private static final String DEVICE_B = "34020000001110000002";
    private static final String CMD_TYPE = "DeviceControl";
    private static final String SN = "7";

    @AfterEach
    void clearTenant() {
        ContextUtil.remove();
    }

    @Test
    void sameCommandAndSnRemainIsolatedAcrossTenantsAndDevices() throws Exception {
        MessageSubscribeManager manager = mock(MessageSubscribeManager.class);
        MessageSubscribe subscribe = new MessageSubscribe(manager);

        ContextUtil.setTenantId(TENANT_A);
        CompletableFuture<MessageSubscribe.MsgResult> tenantADeviceA =
                subscribe.subscribe(CMD_TYPE, SN, DEVICE_A, 5_000L);
        ContextUtil.setTenantId(TENANT_B);
        CompletableFuture<MessageSubscribe.MsgResult> tenantBDeviceA =
                subscribe.subscribe(CMD_TYPE, SN, DEVICE_A, 5_000L);
        ContextUtil.setTenantId(TENANT_A);
        CompletableFuture<MessageSubscribe.MsgResult> tenantADeviceB =
                subscribe.subscribe(CMD_TYPE, SN, DEVICE_B, 5_000L);

        assertTrue(subscribe.complete(
                TENANT_A, DEVICE_A, CMD_TYPE, SN, 0, "成功", "OK"));

        assertEquals("OK", tenantADeviceA.get(1, TimeUnit.SECONDS).getData());
        assertFalse(tenantBDeviceA.isDone());
        assertFalse(tenantADeviceB.isDone());
        assertTrue(subscribe.hasSubscribe(TENANT_B, DEVICE_A, CMD_TYPE, SN));
        assertTrue(subscribe.hasSubscribe(TENANT_A, DEVICE_B, CMD_TYPE, SN));

        subscribe.cancel(TENANT_B, DEVICE_A, CMD_TYPE, SN);
        subscribe.cancel(TENANT_A, DEVICE_B, CMD_TYPE, SN);
    }

    @Test
    void duplicateSemanticKeyFailsWithoutCancellingExistingSubscription() {
        MessageSubscribeManager manager = mock(MessageSubscribeManager.class);
        MessageSubscribe subscribe = new MessageSubscribe(manager);
        ContextUtil.setTenantId(TENANT_A);
        CompletableFuture<MessageSubscribe.MsgResult> first =
                subscribe.subscribe(CMD_TYPE, SN, DEVICE_A, 5_000L);

        assertThrows(IllegalStateException.class,
                () -> subscribe.subscribe(CMD_TYPE, SN, DEVICE_A, 5_000L));

        assertFalse(first.isDone());
        assertFalse(first.isCancelled());
        verify(manager, times(1)).writePending(TENANT_A, DEVICE_A, CMD_TYPE, SN);
        subscribe.cancel(TENANT_A, DEVICE_A, CMD_TYPE, SN);
    }

    @Test
    void missingTenantIsRejectedBeforeAnyStateIsRegistered() {
        MessageSubscribeManager manager = mock(MessageSubscribeManager.class);
        MessageSubscribe subscribe = new MessageSubscribe(manager);
        ContextUtil.remove();

        assertThrows(IllegalStateException.class,
                () -> subscribe.subscribe(CMD_TYPE, SN, DEVICE_A, 5_000L));

        assertTrue(subscribe.isEmpty());
        verifyNoInteractions(manager);
    }

    @Test
    void timeoutUsesCapturedTenantAndClearsLocalFutureWithoutThreadContext() throws Exception {
        MessageSubscribeManager manager = mock(MessageSubscribeManager.class);
        MessageSubscribe subscribe = new MessageSubscribe(manager);
        ContextUtil.setTenantId(TENANT_A);
        CompletableFuture<MessageSubscribe.MsgResult> future =
                subscribe.subscribe(CMD_TYPE, SN, DEVICE_A, 25L);
        ContextUtil.remove();

        ExecutionException timeout = assertThrows(ExecutionException.class,
                () -> future.get(1, TimeUnit.SECONDS));

        assertInstanceOf(TimeoutException.class, timeout.getCause());
        verify(manager, org.mockito.Mockito.timeout(1_000)).writeResult(
                TENANT_A, DEVICE_A, CMD_TYPE, SN, -1, "消息超时未回复");
        assertFalse(subscribe.hasSubscribe(TENANT_A, DEVICE_A, CMD_TYPE, SN));
        assertTrue(subscribe.isEmpty());
    }

    @Test
    @SuppressWarnings("unchecked")
    void staleFutureCallbackCannotRemoveAReplacementForTheSameSemanticKey() {
        MessageSubscribeManager manager = mock(MessageSubscribeManager.class);
        MessageSubscribe subscribe = new MessageSubscribe(manager);
        ContextUtil.setTenantId(TENANT_A);
        CompletableFuture<MessageSubscribe.MsgResult> stale =
                subscribe.subscribe(CMD_TYPE, SN, DEVICE_A, 5_000L);
        Map<Object, CompletableFuture<MessageSubscribe.MsgResult>> futures =
                (Map<Object, CompletableFuture<MessageSubscribe.MsgResult>>)
                        ReflectionTestUtils.getField(subscribe, "futures");
        Object key = futures.keySet().iterator().next();
        CompletableFuture<MessageSubscribe.MsgResult> replacement = new CompletableFuture<>();
        futures.put(key, replacement);

        stale.complete(new MessageSubscribe.MsgResult(0, "成功", "OK"));

        assertTrue(subscribe.hasSubscribe(TENANT_A, DEVICE_A, CMD_TYPE, SN));
        assertFalse(replacement.isDone());
        subscribe.cancel(TENANT_A, DEVICE_A, CMD_TYPE, SN);
    }
}
