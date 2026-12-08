package com.mqttsnet.thinglinks.video.manager.sip;

import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.video.gb28181.event.subscribe.SipSubscribe;
import com.mqttsnet.thinglinks.video.manager.sip.SipSubscribeManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;

import java.lang.reflect.Method;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;

@ExtendWith(MockitoExtension.class)
class SipSubscribeTerminalStateMachineTest {

    @AfterEach
    void clearContext() {
        ContextUtil.remove();
    }

    @Test
    void oppositeKeyCallbacksRunWithoutHoldingEitherRegistrationMonitor() throws Exception {
        SipSubscribeManager manager = mock(SipSubscribeManager.class);
        SipSubscribe subscribe = new SipSubscribe(manager);
        String firstKey = keyForStripe(3, "abba-a-");
        String secondKey = keyForStripe(37, "abba-b-");
        Object firstMonitor = registrationMonitor(subscribe, firstKey);
        Object secondMonitor = registrationMonitor(subscribe, secondKey);
        install(201L, 20101L);
        CompletableFuture<SipSubscribe.EventResult<?>> first = subscribe.subscribe(firstKey, 5_000L);
        CompletableFuture<SipSubscribe.EventResult<?>> second = subscribe.subscribe(secondKey, 5_000L);
        CountDownLatch callbacksEntered = new CountDownLatch(2);

        CompletableFuture<Void> firstCallback = first.thenRun(() -> {
            callbacksEntered.countDown();
            assertFalse(Thread.holdsLock(firstMonitor));
            await(callbacksEntered);
            subscribe.subscribe(secondKey, 5_000L);
        });
        CompletableFuture<Void> secondCallback = second.thenRun(() -> {
            callbacksEntered.countDown();
            assertFalse(Thread.holdsLock(secondMonitor));
            await(callbacksEntered);
            subscribe.subscribe(firstKey, 5_000L);
        });

        Thread firstCompleter = daemon(() -> {
            install(201L, 20101L);
            subscribe.complete(firstKey, response("first"));
            ContextUtil.remove();
        });
        Thread secondCompleter = daemon(() -> {
            install(201L, 20101L);
            subscribe.complete(secondKey, response("second"));
            ContextUtil.remove();
        });
        firstCompleter.start();
        secondCompleter.start();
        firstCompleter.join(2_000L);
        secondCompleter.join(2_000L);

        assertFalse(firstCompleter.isAlive(), "first completion must not deadlock");
        assertFalse(secondCompleter.isAlive(), "second completion must not deadlock");
        assertDoesNotThrow(() -> firstCallback.get(1, TimeUnit.SECONDS));
        assertDoesNotThrow(() -> secondCallback.get(1, TimeUnit.SECONDS));
        subscribe.cancel(firstKey);
        subscribe.cancel(secondKey);
    }

    @Test
    void blockedRedisObservationDoesNotHoldStripeOrBlockACollidingKeyCancel() throws Exception {
        SipSubscribeManager manager = mock(SipSubscribeManager.class);
        CountDownLatch redisEntered = new CountDownLatch(1);
        CountDownLatch releaseRedis = new CountDownLatch(1);
        doAnswer(invocation -> {
            redisEntered.countDown();
            assertTrue(releaseRedis.await(3, TimeUnit.SECONDS));
            return null;
        }).when(manager).writeResult(any(), anyString(), anyString(), anyInt(), anyString(), any());
        SipSubscribe subscribe = new SipSubscribe(manager);
        String firstKey = keyForStripe(11, "blocked-a-");
        String secondKey = keyForStripe(11, "blocked-b-");
        install(211L, 21101L);
        subscribe.subscribe(firstKey, 5_000L);
        CompletableFuture<SipSubscribe.EventResult<?>> colliding = subscribe.subscribe(secondKey, 5_000L);
        Thread completing = daemon(() -> subscribe.complete(firstKey, response("blocked")));
        completing.start();
        assertTrue(redisEntered.await(1, TimeUnit.SECONDS));

        Thread cancelling = daemon(() -> subscribe.cancel(secondKey));
        cancelling.start();
        boolean cancelledWhileRedisBlocked;
        try {
            cancelling.join(500L);
            cancelledWhileRedisBlocked = colliding.isCancelled() && !cancelling.isAlive();
        } finally {
            releaseRedis.countDown();
            completing.join(2_000L);
            cancelling.join(2_000L);
        }
        assertTrue(cancelledWhileRedisBlocked,
                "a slow Redis observation must not retain the colliding registration monitor");
    }

    @Test
    void timeoutAndSipResponseHaveExactlyOneTerminalManagerWinner() throws Exception {
        SipSubscribeManager manager = mock(SipSubscribeManager.class);
        SipSubscribe subscribe = new SipSubscribe(manager);
        String key = keyForStripe(19, "timeout-race-");
        install(221L, 22101L);
        subscribe.subscribe(key, 30L);
        clearInvocations(manager);
        Object monitor = registrationMonitor(subscribe, key);

        synchronized (monitor) {
            Thread.sleep(80L);
            subscribe.complete(key, response("late-response"));
        }
        awaitTerminalInvocation(manager, 2_000L);

        long terminals = mockingDetails(manager).getInvocations().stream()
                .filter(invocation -> List.of("writeResult", "delete")
                        .contains(invocation.getMethod().getName()))
                .count();
        assertEquals(1L, terminals);
        assertFalse(subscribe.hasSubscribe(key));
    }

    @Test
    void externalCompleteCancelAndExceptionCleanRegistrationAndRedisState() throws Exception {
        SipSubscribeManager manager = mock(SipSubscribeManager.class);
        SipSubscribe subscribe = new SipSubscribe(manager);
        install(231L, 23101L);

        CompletableFuture<SipSubscribe.EventResult<?>> completed =
                subscribe.subscribe("external-complete1", 5_000L);
        clearInvocations(manager);
        assertTrue(completed.complete(response("external")));
        assertFalse(subscribe.hasSubscribe("external-complete1"));
        assertEquals(1L, terminalInvocationCount(manager));

        CompletableFuture<SipSubscribe.EventResult<?>> cancelled =
                subscribe.subscribe("external-cancel1", 5_000L);
        clearInvocations(manager);
        assertTrue(cancelled.cancel(false));
        assertFalse(subscribe.hasSubscribe("external-cancel1"));
        assertEquals(1L, terminalInvocationCount(manager));

        CompletableFuture<SipSubscribe.EventResult<?>> failed =
                subscribe.subscribe("external-failure1", 5_000L);
        clearInvocations(manager);
        assertTrue(failed.completeExceptionally(new IllegalStateException("synthetic-secret")));
        assertFalse(subscribe.hasSubscribe("external-failure1"));
        assertEquals(1L, terminalInvocationCount(manager));
    }

    @Test
    void completeAsyncUsesTheSameTerminalCasAndObtrudeCannotBypassIt() throws Exception {
        SipSubscribeManager manager = mock(SipSubscribeManager.class);
        SipSubscribe subscribe = new SipSubscribe(manager);
        install(241L, 24101L);

        CompletableFuture<SipSubscribe.EventResult<?>> async =
                subscribe.subscribe("external-async1", 5_000L);
        clearInvocations(manager);
        assertEquals("async", async.completeAsync(() -> response("async")).get(
                2, TimeUnit.SECONDS).callId);
        awaitTerminalInvocation(manager, 2_000L);
        assertFalse(subscribe.hasSubscribe("external-async1"));
        assertEquals(1L, terminalInvocationCount(manager));

        CompletableFuture<SipSubscribe.EventResult<?>> obtrude =
                subscribe.subscribe("external-obtrude1", 5_000L);
        clearInvocations(manager);
        assertThrows(UnsupportedOperationException.class,
                () -> obtrude.obtrudeValue(response("forbidden")));
        assertThrows(UnsupportedOperationException.class,
                () -> obtrude.obtrudeException(new IllegalStateException("forbidden")));
        assertTrue(subscribe.hasSubscribe("external-obtrude1"));
        assertTrue(obtrude.cancel(false));
        assertFalse(subscribe.hasSubscribe("external-obtrude1"));
        assertEquals(1L, terminalInvocationCount(manager));
    }

    private long terminalInvocationCount(Object manager) {
        return mockingDetails(manager).getInvocations().stream()
                .filter(invocation -> List.of("writeResult", "delete")
                        .contains(invocation.getMethod().getName()))
                .count();
    }

    private void awaitTerminalInvocation(Object manager, long timeoutMillis) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMillis;
        while (System.currentTimeMillis() < deadline) {
            if (terminalInvocationCount(manager) > 0) {
                return;
            }
            Thread.sleep(10L);
        }
    }

    private Object registrationMonitor(SipSubscribe subscribe, String key) throws Exception {
        Method method = SipSubscribe.class.getDeclaredMethod("registrationLock", String.class);
        method.setAccessible(true);
        return method.invoke(subscribe, key);
    }

    private String keyForStripe(int stripe, String prefix) {
        for (int i = 0; i < 100_000; i++) {
            String candidate = prefix + i;
            if (Math.floorMod(candidate.hashCode(), 64) == stripe) {
                return candidate;
            }
        }
        throw new AssertionError("unable to find key for stripe " + stripe);
    }

    private Thread daemon(Runnable action) {
        Thread thread = new Thread(action);
        thread.setDaemon(true);
        return thread;
    }

    private void await(CountDownLatch latch) {
        try {
            assertTrue(latch.await(2, TimeUnit.SECONDS));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("callback interrupted", interrupted);
        }
    }

    private SipSubscribe.EventResult<Object> response(String callId) {
        SipSubscribe.EventResult<Object> result = new SipSubscribe.EventResult<>();
        result.type = SipSubscribe.EventResultType.response;
        result.statusCode = 200;
        result.msg = "OK";
        result.callId = callId;
        return result;
    }

    private void install(long tenantId, long organizationId) {
        ContextUtil.remove();
        ContextUtil.setTenantId(tenantId);
        ContextUtil.setCurrentCompanyId(organizationId);
        ContextUtil.setCurrentDeptId(organizationId);
    }
}
