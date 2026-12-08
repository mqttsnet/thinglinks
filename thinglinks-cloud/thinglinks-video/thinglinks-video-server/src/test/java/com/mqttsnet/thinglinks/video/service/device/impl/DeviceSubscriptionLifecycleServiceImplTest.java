package com.mqttsnet.thinglinks.video.service.device.impl;

import com.mqttsnet.basic.cache.lock.DistributedLock;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.thinglinks.video.dto.device.config.Gb28181DeviceConfig;
import com.mqttsnet.thinglinks.video.dto.device.config.VideoDeviceProtocolConfig;
import com.mqttsnet.thinglinks.video.dto.gb28181.subscribe.DeviceSubscribeDialog;
import com.mqttsnet.thinglinks.video.dto.gb28181.subscribe.DeviceSubscribeEventType;
import com.mqttsnet.thinglinks.video.gb28181.cmd.SubscribeCommander;
import com.mqttsnet.thinglinks.video.gb28181.event.subscribe.SipSubscribe;
import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolAdapter;
import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolVersionResolver;
import com.mqttsnet.thinglinks.video.manager.sip.DeviceSubscribeManager;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceService;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import gov.nist.javax.sip.message.SIPResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import javax.sip.ResponseEvent;
import javax.sip.header.CSeqHeader;
import javax.sip.header.CallIdHeader;
import javax.sip.header.FromHeader;
import javax.sip.header.ToHeader;
import javax.sip.message.Request;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(OutputCaptureExtension.class)
class DeviceSubscriptionLifecycleServiceImplTest {

    private static final long TENANT_ID = 42L;
    private static final String DEVICE_ID = "34020000001110000001";
    private static final Instant NOW = Instant.parse("2026-08-29T12:00:00Z");

    private DeviceSubscribeManager manager;
    private VideoDeviceService deviceService;
    private SubscribeCommander commander;
    private GbProtocolVersionResolver versionResolver;
    private DistributedLock distributedLock;
    private GbProtocolAdapter adapter;
    private DeviceSubscriptionLifecycleServiceImpl service;

    @BeforeEach
    void setUp() {
        ContextUtil.setTenantId(String.valueOf(TENANT_ID));
        manager = mock(DeviceSubscribeManager.class);
        deviceService = mock(VideoDeviceService.class);
        commander = mock(SubscribeCommander.class);
        versionResolver = mock(GbProtocolVersionResolver.class);
        distributedLock = mock(DistributedLock.class);
        adapter = mock(GbProtocolAdapter.class);
        service = new DeviceSubscriptionLifecycleServiceImpl(
                manager, deviceService, commander, versionResolver, distributedLock,
                Clock.fixed(NOW, ZoneOffset.UTC));

        when(distributedLock.lock(anyString(), anyLong(), anyInt(), anyLong())).thenReturn(true);
        when(distributedLock.releaseLock(anyString())).thenReturn(true);
        when(deviceService.getByDeviceIdentification(DEVICE_ID)).thenReturn(onlineDevice(null));
        when(versionResolver.resolveAdapter(any(VideoDeviceResultVO.class))).thenReturn(adapter);
    }

    @AfterEach
    void tearDown() {
        ContextUtil.remove();
    }

    @Test
    void subscribeRequiresPositiveTenantBeforeCacheOrSipWork() {
        ContextUtil.remove();

        assertThrows(RuntimeException.class,
                () -> service.subscribeIfAbsent(DEVICE_ID, DeviceSubscribeEventType.CATALOG));

        verify(manager, never()).get(anyLong(), anyString(), any());
        verify(commander, never()).subscribe(anyString(), anyString(), anyInt(), anyString(),
                any(GbProtocolAdapter.class), any(), anyInt(), anyInt(), any());
    }

    @Test
    void subscribeUsesTenantDeviceEventLockWithSipSafeLeaseAndReleasesIt() {
        when(manager.get(TENANT_ID, DEVICE_ID, DeviceSubscribeEventType.CATALOG))
                .thenReturn(Optional.of(dialog(DeviceSubscribeEventType.CATALOG, 0, NOW.plusSeconds(1800))));
        ArgumentCaptor<String> key = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Long> lease = ArgumentCaptor.forClass(Long.class);

        assertFalse(service.subscribeIfAbsent(DEVICE_ID, DeviceSubscribeEventType.CATALOG));

        verify(distributedLock).lock(key.capture(), lease.capture(), anyInt(), anyLong());
        assertTrue(key.getValue().contains(TENANT_ID + ":" + DEVICE_ID + ":Catalog"));
        assertTrue(lease.getValue() >= 30_000L);
        verify(distributedLock).releaseLock(key.getValue());
    }

    @Test
    void lockAcquisitionFailureReturnsFalseWithoutReadingCacheOrSending() {
        when(distributedLock.lock(anyString(), anyLong(), anyInt(), anyLong())).thenReturn(false);

        assertFalse(service.subscribeIfAbsent(DEVICE_ID, DeviceSubscribeEventType.CATALOG));

        verify(manager, never()).get(anyLong(), anyString(), any());
        verify(commander, never()).subscribe(anyString(), anyString(), anyInt(), anyString(),
                any(GbProtocolAdapter.class), any(), anyInt(), anyInt(), any());
    }

    @Test
    void releaseFailureIsBestEffortAndDoesNotReplaceBusinessResult() {
        when(manager.get(TENANT_ID, DEVICE_ID, DeviceSubscribeEventType.CATALOG))
                .thenReturn(Optional.of(dialog(DeviceSubscribeEventType.CATALOG, 0, NOW.plusSeconds(1800))));
        doThrow(new IllegalStateException("synthetic release failure"))
                .when(distributedLock).releaseLock(anyString());

        assertDoesNotThrow(() -> assertFalse(
                service.subscribeIfAbsent(DEVICE_ID, DeviceSubscribeEventType.CATALOG)));
    }

    @Test
    void cacheReadFailureFailsClosedWithoutSending() {
        when(manager.get(TENANT_ID, DEVICE_ID, DeviceSubscribeEventType.CATALOG))
                .thenThrow(new IllegalStateException("redis unavailable"));

        assertThrows(IllegalStateException.class,
                () -> service.subscribeIfAbsent(DEVICE_ID, DeviceSubscribeEventType.CATALOG));

        verify(commander, never()).subscribe(anyString(), anyString(), anyInt(), anyString(),
                any(GbProtocolAdapter.class), any(), anyInt(), anyInt(), any());
    }

    @Test
    void subscribeIfAbsentDoesNotSendWhenDialogAlreadyExists() {
        DeviceSubscribeDialog existing = dialog(DeviceSubscribeEventType.CATALOG, 0, NOW.plusSeconds(1800));
        when(manager.get(TENANT_ID, DEVICE_ID, DeviceSubscribeEventType.CATALOG))
                .thenReturn(Optional.of(existing));

        assertFalse(service.subscribeIfAbsent(DEVICE_ID, DeviceSubscribeEventType.CATALOG));

        verify(commander, never()).subscribe(anyString(), anyString(), anyInt(), anyString(),
                any(GbProtocolAdapter.class), any(), anyInt(), anyInt(), any());
        verify(manager, never()).put(anyLong(), any());
    }

    @Test
    void firstSubscribePutFailureKeepsPendingAndSuppressesSecondCallId() {
        when(manager.get(TENANT_ID, DEVICE_ID, DeviceSubscribeEventType.CATALOG))
                .thenReturn(Optional.empty());
        when(manager.hasPending(TENANT_ID, DEVICE_ID, DeviceSubscribeEventType.CATALOG))
                .thenReturn(false, true);
        SipSubscribe.EventResult<?> success = response(
                200, "ghost-call", "ghost-from", null, 1L);
        when(commander.subscribe(anyString(), anyString(), anyInt(), anyString(),
                same(adapter), eq(DeviceSubscribeEventType.CATALOG), anyInt(), eq(3600), isNull()))
                .thenReturn(CompletableFuture.completedFuture(success));
        doThrow(new IllegalStateException("dialog cache write failed"))
                .when(manager).put(eq(TENANT_ID), any(DeviceSubscribeDialog.class));

        assertThrows(IllegalStateException.class,
                () -> service.subscribeIfAbsent(DEVICE_ID, DeviceSubscribeEventType.CATALOG));
        assertFalse(service.subscribeIfAbsent(DEVICE_ID, DeviceSubscribeEventType.CATALOG));

        verify(manager).putPending(TENANT_ID, DEVICE_ID, DeviceSubscribeEventType.CATALOG, 3600);
        verify(manager, never()).removePending(TENANT_ID, DEVICE_ID, DeviceSubscribeEventType.CATALOG);
        verify(commander, times(1)).subscribe(anyString(), anyString(), anyInt(), anyString(),
                same(adapter), eq(DeviceSubscribeEventType.CATALOG), anyInt(), eq(3600), isNull());
    }

    @Test
    void firstSubscribeAsyncTimeoutKeepsPendingAndSuppressesRetry() {
        when(manager.get(TENANT_ID, DEVICE_ID, DeviceSubscribeEventType.CATALOG))
                .thenReturn(Optional.empty());
        when(manager.hasPending(TENANT_ID, DEVICE_ID, DeviceSubscribeEventType.CATALOG))
                .thenReturn(false, true);
        when(commander.subscribe(anyString(), anyString(), anyInt(), anyString(),
                same(adapter), eq(DeviceSubscribeEventType.CATALOG), anyInt(), eq(3600), isNull()))
                .thenReturn(CompletableFuture.failedFuture(
                        new TimeoutException("response lost after send")));

        assertThrows(RuntimeException.class,
                () -> service.subscribeIfAbsent(DEVICE_ID, DeviceSubscribeEventType.CATALOG));
        assertFalse(service.subscribeIfAbsent(DEVICE_ID, DeviceSubscribeEventType.CATALOG));

        verify(manager, never()).removePending(
                TENANT_ID, DEVICE_ID, DeviceSubscribeEventType.CATALOG);
        verify(commander, times(1)).subscribe(anyString(), anyString(), anyInt(), anyString(),
                same(adapter), eq(DeviceSubscribeEventType.CATALOG), anyInt(), eq(3600), isNull());
    }

    @Test
    void firstSubscribeSipTimeoutResultKeepsPendingAndSuppressesRetry() {
        when(manager.get(TENANT_ID, DEVICE_ID, DeviceSubscribeEventType.CATALOG))
                .thenReturn(Optional.empty());
        when(manager.hasPending(TENANT_ID, DEVICE_ID, DeviceSubscribeEventType.CATALOG))
                .thenReturn(false, true);
        when(commander.subscribe(anyString(), anyString(), anyInt(), anyString(),
                same(adapter), eq(DeviceSubscribeEventType.CATALOG), anyInt(), eq(3600), isNull()))
                .thenReturn(CompletableFuture.completedFuture(nonResponseResult()));

        assertThrows(RuntimeException.class,
                () -> service.subscribeIfAbsent(DEVICE_ID, DeviceSubscribeEventType.CATALOG));
        assertFalse(service.subscribeIfAbsent(DEVICE_ID, DeviceSubscribeEventType.CATALOG));

        verify(manager, never()).removePending(
                TENANT_ID, DEVICE_ID, DeviceSubscribeEventType.CATALOG);
        verify(commander, times(1)).subscribe(anyString(), anyString(), anyInt(), anyString(),
                same(adapter), eq(DeviceSubscribeEventType.CATALOG), anyInt(), eq(3600), isNull());
    }

    @Test
    void firstSubscribeMalformedTwoHundredKeepsPendingAndSuppressesRetry() {
        when(manager.get(TENANT_ID, DEVICE_ID, DeviceSubscribeEventType.CATALOG))
                .thenReturn(Optional.empty());
        when(manager.hasPending(TENANT_ID, DEVICE_ID, DeviceSubscribeEventType.CATALOG))
                .thenReturn(false, true);
        SipSubscribe.EventResult<?> malformedSuccess = response(
                200, "possibly-accepted-call", "possibly-accepted-from", null, 2L);
        when(commander.subscribe(anyString(), anyString(), anyInt(), anyString(),
                same(adapter), eq(DeviceSubscribeEventType.CATALOG), anyInt(), eq(3600), isNull()))
                .thenReturn(CompletableFuture.completedFuture(malformedSuccess));

        assertThrows(RuntimeException.class,
                () -> service.subscribeIfAbsent(DEVICE_ID, DeviceSubscribeEventType.CATALOG));
        assertFalse(service.subscribeIfAbsent(DEVICE_ID, DeviceSubscribeEventType.CATALOG));

        verify(manager, never()).removePending(
                TENANT_ID, DEVICE_ID, DeviceSubscribeEventType.CATALOG);
        verify(commander, times(1)).subscribe(anyString(), anyString(), anyInt(), anyString(),
                same(adapter), eq(DeviceSubscribeEventType.CATALOG), anyInt(), eq(3600), isNull());
    }

    @Test
    void firstSubscribeSynchronousSendFailureClearsPending() {
        when(manager.get(TENANT_ID, DEVICE_ID, DeviceSubscribeEventType.CATALOG))
                .thenReturn(Optional.empty());
        when(commander.subscribe(anyString(), anyString(), anyInt(), anyString(),
                same(adapter), eq(DeviceSubscribeEventType.CATALOG), anyInt(), eq(3600), isNull()))
                .thenThrow(new IllegalStateException("request was not sent"));

        assertThrows(IllegalStateException.class,
                () -> service.subscribeIfAbsent(DEVICE_ID, DeviceSubscribeEventType.CATALOG));

        verify(manager).removePending(TENANT_ID, DEVICE_ID, DeviceSubscribeEventType.CATALOG);
    }

    @Test
    void firstSubscribeOrdersCacheReadSipAwaitDialogWriteAndLockRelease() {
        when(manager.get(TENANT_ID, DEVICE_ID, DeviceSubscribeEventType.ALARM))
                .thenReturn(Optional.empty());
        when(manager.hasPending(TENANT_ID, DEVICE_ID, DeviceSubscribeEventType.ALARM))
                .thenReturn(false);
        SipSubscribe.EventResult<?> success = response(
                200, "ordered-call", "ordered-from", null, 1L);
        when(commander.subscribe(anyString(), anyString(), anyInt(), anyString(),
                same(adapter), eq(DeviceSubscribeEventType.ALARM), anyInt(), eq(3600), isNull()))
                .thenReturn(CompletableFuture.completedFuture(success));

        assertTrue(service.subscribeIfAbsent(DEVICE_ID, DeviceSubscribeEventType.ALARM));

        InOrder order = inOrder(distributedLock, manager, commander);
        order.verify(distributedLock).lock(anyString(), anyLong(), anyInt(), anyLong());
        order.verify(manager).get(TENANT_ID, DEVICE_ID, DeviceSubscribeEventType.ALARM);
        order.verify(manager).hasPending(TENANT_ID, DEVICE_ID, DeviceSubscribeEventType.ALARM);
        order.verify(manager).putPending(TENANT_ID, DEVICE_ID, DeviceSubscribeEventType.ALARM, 3600);
        order.verify(commander).subscribe(anyString(), anyString(), anyInt(), anyString(),
                same(adapter), eq(DeviceSubscribeEventType.ALARM), anyInt(), eq(3600), isNull());
        order.verify(manager).put(eq(TENANT_ID), any(DeviceSubscribeDialog.class));
        order.verify(manager).removePending(TENANT_ID, DEVICE_ID, DeviceSubscribeEventType.ALARM);
        order.verify(distributedLock).releaseLock(anyString());
    }

    @Test
    void firstSubscribeStoresDialogOnlyAfterStrictTwoHundredResponse() {
        when(manager.get(TENANT_ID, DEVICE_ID, DeviceSubscribeEventType.ALARM))
                .thenReturn(Optional.empty());
        SipSubscribe.EventResult<?> success = response(200, "call-1", "from-1", "to-1", 1L);
        when(commander.subscribe(eq(DEVICE_ID), eq("192.0.2.60"), eq(5060), eq("UDP"),
                same(adapter), eq(DeviceSubscribeEventType.ALARM), eq(0), eq(3600), isNull()))
                .thenReturn(CompletableFuture.completedFuture(success));

        assertTrue(service.subscribeIfAbsent(DEVICE_ID, DeviceSubscribeEventType.ALARM));

        ArgumentCaptor<DeviceSubscribeDialog> saved = ArgumentCaptor.forClass(DeviceSubscribeDialog.class);
        verify(manager).put(eq(TENANT_ID), saved.capture());
        assertEquals(DEVICE_ID, saved.getValue().getDeviceIdentification());
        assertEquals("Alarm", saved.getValue().getEventType());
        assertEquals("call-1", saved.getValue().getCallId());
        assertEquals("from-1", saved.getValue().getFromTag());
        assertEquals("to-1", saved.getValue().getToTag());
        assertEquals(1L, saved.getValue().getCseq());
        assertEquals(3600, saved.getValue().getExpires());
        assertEquals(NOW.toString(), saved.getValue().getSubscribedAt());
        assertEquals(NOW.plusSeconds(3600).toString(), saved.getValue().getExpiresAt());
        assertEquals(0, saved.getValue().getFailureCount());
    }

    @Test
    void firstSubscribeAcceptsMissingResponseToTagAndDefaultsPortTransportAndMobileInterval() {
        VideoDeviceResultVO device = onlineDevice(VideoDeviceProtocolConfig.builder()
                .gb28181(Gb28181DeviceConfig.builder()
                        .mobilePositionSubmissionInterval(17)
                        .build())
                .build());
        device.setPort(null);
        device.setTransport(null);
        when(deviceService.getByDeviceIdentification(DEVICE_ID)).thenReturn(device);
        when(manager.get(TENANT_ID, DEVICE_ID, DeviceSubscribeEventType.MOBILE_POSITION))
                .thenReturn(Optional.empty());
        SipSubscribe.EventResult<?> success = response(
                200, "call-mobile", "from-mobile", null, 1L);
        when(commander.subscribe(eq(DEVICE_ID), eq("192.0.2.60"), eq(5060), eq("UDP"),
                same(adapter), eq(DeviceSubscribeEventType.MOBILE_POSITION), eq(17), eq(3600), isNull()))
                .thenReturn(CompletableFuture.completedFuture(success));

        assertTrue(service.subscribeIfAbsent(DEVICE_ID, DeviceSubscribeEventType.MOBILE_POSITION));

        ArgumentCaptor<DeviceSubscribeDialog> saved = ArgumentCaptor.forClass(DeviceSubscribeDialog.class);
        verify(manager).put(eq(TENANT_ID), saved.capture());
        assertEquals(null, saved.getValue().getToTag());
        assertEquals(17, saved.getValue().getInterval());
    }

    @Test
    void firstSubscribeRejectsUnauthorizedAndMalformedOrMismatchedResponsesWithoutCaching() {
        when(manager.get(TENANT_ID, DEVICE_ID, DeviceSubscribeEventType.CATALOG))
                .thenReturn(Optional.empty());
        SipSubscribe.EventResult<?> unauthorized = response(
                401, "call-401", "from-401", null, 1L);
        SipSubscribe.EventResult<?> malformed = nonResponseResult();
        SipSubscribe.EventResult<?> mismatched = response(
                200, "wrong-call", "from-1", null, 2L);
        when(commander.subscribe(anyString(), anyString(), anyInt(), anyString(),
                any(GbProtocolAdapter.class), any(), anyInt(), anyInt(), isNull()))
                .thenReturn(CompletableFuture.completedFuture(unauthorized))
                .thenReturn(CompletableFuture.completedFuture(malformed))
                .thenReturn(CompletableFuture.completedFuture(mismatched));

        assertThrows(RuntimeException.class,
                () -> service.subscribeIfAbsent(DEVICE_ID, DeviceSubscribeEventType.CATALOG));
        assertThrows(RuntimeException.class,
                () -> service.subscribeIfAbsent(DEVICE_ID, DeviceSubscribeEventType.CATALOG));
        assertThrows(RuntimeException.class,
                () -> service.subscribeIfAbsent(DEVICE_ID, DeviceSubscribeEventType.CATALOG));

        verify(manager, never()).put(anyLong(), any());
    }

    @Test
    void subscribeRequiresExistingOnlineGb28181Device() {
        when(manager.get(TENANT_ID, DEVICE_ID, DeviceSubscribeEventType.ALARM)).thenReturn(Optional.empty());
        when(deviceService.getByDeviceIdentification(DEVICE_ID))
                .thenReturn(null)
                .thenReturn(onlineDevice(null).setOnlineStatus(false))
                .thenReturn(onlineDevice(null).setAccessProtocol("RTSP"));

        assertThrows(RuntimeException.class,
                () -> service.subscribeIfAbsent(DEVICE_ID, DeviceSubscribeEventType.ALARM));
        assertThrows(RuntimeException.class,
                () -> service.subscribeIfAbsent(DEVICE_ID, DeviceSubscribeEventType.ALARM));
        assertThrows(RuntimeException.class,
                () -> service.subscribeIfAbsent(DEVICE_ID, DeviceSubscribeEventType.ALARM));

        verify(commander, never()).subscribe(anyString(), anyString(), anyInt(), anyString(),
                any(GbProtocolAdapter.class), any(), anyInt(), anyInt(), any());
    }

    @Test
    void blankLegacyAccessProtocolIsAcceptedButBlankHostFailsClosed() {
        when(manager.get(TENANT_ID, DEVICE_ID, DeviceSubscribeEventType.CATALOG))
                .thenReturn(Optional.empty());
        VideoDeviceResultVO legacy = onlineDevice(null).setAccessProtocol(null);
        VideoDeviceResultVO missingHost = onlineDevice(null).setAccessProtocol(null).setHost(null);
        when(deviceService.getByDeviceIdentification(DEVICE_ID))
                .thenReturn(legacy)
                .thenReturn(missingHost);
        SipSubscribe.EventResult<?> success = response(
                200, "legacy-call", "legacy-from", null, 1L);
        when(commander.subscribe(anyString(), anyString(), anyInt(), anyString(),
                same(adapter), eq(DeviceSubscribeEventType.CATALOG), anyInt(), eq(3600), isNull()))
                .thenReturn(CompletableFuture.completedFuture(success));

        assertTrue(service.subscribeIfAbsent(DEVICE_ID, DeviceSubscribeEventType.CATALOG));
        assertThrows(RuntimeException.class,
                () -> service.subscribeIfAbsent(DEVICE_ID, DeviceSubscribeEventType.CATALOG));

        verify(commander, org.mockito.Mockito.times(1)).subscribe(anyString(), anyString(), anyInt(), anyString(),
                same(adapter), eq(DeviceSubscribeEventType.CATALOG), anyInt(), eq(3600), isNull());
    }

    @Test
    void renewBeforeHalfCycleReturnsFalseWithoutSending() {
        DeviceSubscribeDialog existing = dialog(DeviceSubscribeEventType.CATALOG, 0, NOW.plusSeconds(1801));
        when(manager.get(TENANT_ID, DEVICE_ID, DeviceSubscribeEventType.CATALOG))
                .thenReturn(Optional.of(existing));

        assertFalse(service.renewIfDue(DEVICE_ID, DeviceSubscribeEventType.CATALOG));

        verify(commander, never()).subscribe(anyString(), anyString(), anyInt(), anyString(),
                any(GbProtocolAdapter.class), any(), anyInt(), anyInt(), any());
    }

    @Test
    void renewAtHalfCycleReusesDialogAndRefreshesItsState() {
        DeviceSubscribeDialog existing = dialog(DeviceSubscribeEventType.CATALOG, 2, NOW.plusSeconds(1800));
        when(manager.get(TENANT_ID, DEVICE_ID, DeviceSubscribeEventType.CATALOG))
                .thenReturn(Optional.of(existing));
        SipSubscribe.EventResult<?> success = response(
                200, existing.getCallId(), existing.getFromTag(), existing.getToTag(), 8L);
        when(commander.subscribe(eq(DEVICE_ID), eq("192.0.2.60"), eq(5060), eq("UDP"),
                same(adapter), eq(DeviceSubscribeEventType.CATALOG), eq(0), eq(3600), same(existing)))
                .thenReturn(CompletableFuture.completedFuture(success));

        assertTrue(service.renewIfDue(DEVICE_ID, DeviceSubscribeEventType.CATALOG));

        ArgumentCaptor<DeviceSubscribeDialog> saved = ArgumentCaptor.forClass(DeviceSubscribeDialog.class);
        verify(manager, times(2)).put(eq(TENANT_ID), saved.capture());
        assertTrue(renewalUncertain(saved.getAllValues().get(0)));
        DeviceSubscribeDialog finalDialog = saved.getAllValues().get(1);
        assertEquals(8L, finalDialog.getCseq());
        assertEquals(0, finalDialog.getFailureCount());
        assertFalse(renewalUncertain(finalDialog));
        assertEquals(NOW.toString(), finalDialog.getSubscribedAt());
        assertEquals(NOW.plusSeconds(3600).toString(), finalDialog.getExpiresAt());
    }

    @Test
    void threePost2xxFinalWriteFailuresNeverDeleteAndFourthRenewalUsesNextCseq() {
        DeviceSubscribeDialog initial = dialog(DeviceSubscribeEventType.CATALOG, 0, NOW);
        AtomicReference<DeviceSubscribeDialog> cached = new AtomicReference<>(initial);
        AtomicInteger finalWritesToFail = new AtomicInteger(3);
        when(manager.get(TENANT_ID, DEVICE_ID, DeviceSubscribeEventType.CATALOG))
                .thenAnswer(invocation -> Optional.of(cached.get()));
        doAnswer(invocation -> {
            DeviceSubscribeDialog value = invocation.getArgument(1);
            boolean refreshedSuccess = NOW.toString().equals(value.getSubscribedAt())
                    && value.getFailureCount() == 0;
            if (refreshedSuccess && finalWritesToFail.getAndDecrement() > 0) {
                throw new IllegalStateException("post-2xx cache write failed");
            }
            cached.set(value);
            return null;
        }).when(manager).put(eq(TENANT_ID), any(DeviceSubscribeDialog.class));
        SipSubscribe.EventResult<?> firstResponse = response(
                200, initial.getCallId(), initial.getFromTag(), initial.getToTag(), 8L);
        SipSubscribe.EventResult<?> secondResponse = response(
                200, initial.getCallId(), initial.getFromTag(), initial.getToTag(), 9L);
        SipSubscribe.EventResult<?> thirdResponse = response(
                200, initial.getCallId(), initial.getFromTag(), initial.getToTag(), 10L);
        SipSubscribe.EventResult<?> fourthResponse = response(
                200, initial.getCallId(), initial.getFromTag(), initial.getToTag(), 11L);
        when(commander.subscribe(anyString(), anyString(), anyInt(), anyString(),
                same(adapter), eq(DeviceSubscribeEventType.CATALOG), anyInt(), eq(3600), any()))
                .thenReturn(CompletableFuture.completedFuture(firstResponse))
                .thenReturn(CompletableFuture.completedFuture(secondResponse))
                .thenReturn(CompletableFuture.completedFuture(thirdResponse))
                .thenReturn(CompletableFuture.completedFuture(fourthResponse));

        assertThrows(IllegalStateException.class,
                () -> service.renewIfDue(DEVICE_ID, DeviceSubscribeEventType.CATALOG));
        assertThrows(IllegalStateException.class,
                () -> service.renewIfDue(DEVICE_ID, DeviceSubscribeEventType.CATALOG));
        assertThrows(IllegalStateException.class,
                () -> service.renewIfDue(DEVICE_ID, DeviceSubscribeEventType.CATALOG));
        assertEquals(10L, cached.get().getCseq());
        assertEquals(3, cached.get().getFailureCount());
        assertTrue(renewalUncertain(cached.get()));
        assertTrue(service.renewIfDue(DEVICE_ID, DeviceSubscribeEventType.CATALOG));
        assertEquals(11L, cached.get().getCseq());
        assertFalse(renewalUncertain(cached.get()));

        ArgumentCaptor<DeviceSubscribeDialog> sentDialogs = ArgumentCaptor.forClass(DeviceSubscribeDialog.class);
        verify(commander, times(4)).subscribe(anyString(), anyString(), anyInt(), anyString(),
                same(adapter), eq(DeviceSubscribeEventType.CATALOG), anyInt(), eq(3600),
                sentDialogs.capture());
        assertEquals(7L, sentDialogs.getAllValues().get(0).getCseq());
        assertEquals(8L, sentDialogs.getAllValues().get(1).getCseq());
        assertEquals(9L, sentDialogs.getAllValues().get(2).getCseq());
        assertEquals(10L, sentDialogs.getAllValues().get(3).getCseq());
        verify(manager, never()).remove(anyLong(), anyString(), any());
    }

    @Test
    void threeFutureTimeoutsNeverDeleteAndFourthRenewalUsesNextCseq() {
        DeviceSubscribeDialog initial = dialog(DeviceSubscribeEventType.CATALOG, 0, NOW);
        AtomicReference<DeviceSubscribeDialog> cached = cacheDialog(
                DeviceSubscribeEventType.CATALOG, initial);
        when(commander.subscribe(anyString(), anyString(), anyInt(), anyString(),
                same(adapter), eq(DeviceSubscribeEventType.CATALOG), anyInt(), eq(3600), any()))
                .thenReturn(CompletableFuture.failedFuture(new TimeoutException("timeout-1")))
                .thenReturn(CompletableFuture.failedFuture(new TimeoutException("timeout-2")))
                .thenReturn(CompletableFuture.failedFuture(new TimeoutException("timeout-3")))
                .thenReturn(CompletableFuture.completedFuture(response(
                        200, initial.getCallId(), initial.getFromTag(), initial.getToTag(), 11L)));

        for (int attempt = 0; attempt < 3; attempt++) {
            assertThrows(RuntimeException.class,
                    () -> service.renewIfDue(DEVICE_ID, DeviceSubscribeEventType.CATALOG));
        }

        assertEquals(10L, cached.get().getCseq());
        assertEquals(3, cached.get().getFailureCount());
        assertTrue(renewalUncertain(cached.get()));
        assertTrue(service.renewIfDue(DEVICE_ID, DeviceSubscribeEventType.CATALOG));
        assertEquals(11L, cached.get().getCseq());
        verify(manager, never()).remove(anyLong(), anyString(), any());
    }

    @Test
    void threeMalformed2xxResponsesNeverDeleteAndFourthRenewalUsesNextCseq() {
        DeviceSubscribeDialog initial = dialog(DeviceSubscribeEventType.ALARM, 0, NOW);
        AtomicReference<DeviceSubscribeDialog> cached = cacheDialog(
                DeviceSubscribeEventType.ALARM, initial);
        SipSubscribe.EventResult<?> firstMalformed = response(
                200, "", initial.getFromTag(), initial.getToTag(), 8L);
        SipSubscribe.EventResult<?> secondMalformed = response(
                200, "", initial.getFromTag(), initial.getToTag(), 9L);
        SipSubscribe.EventResult<?> thirdMalformed = response(
                200, "", initial.getFromTag(), initial.getToTag(), 10L);
        SipSubscribe.EventResult<?> fourthResponse = response(
                200, initial.getCallId(), initial.getFromTag(), initial.getToTag(), 11L);
        when(commander.subscribe(anyString(), anyString(), anyInt(), anyString(),
                same(adapter), eq(DeviceSubscribeEventType.ALARM), anyInt(), eq(3600), any()))
                .thenReturn(CompletableFuture.completedFuture(firstMalformed))
                .thenReturn(CompletableFuture.completedFuture(secondMalformed))
                .thenReturn(CompletableFuture.completedFuture(thirdMalformed))
                .thenReturn(CompletableFuture.completedFuture(fourthResponse));

        for (int attempt = 0; attempt < 3; attempt++) {
            assertThrows(RuntimeException.class,
                    () -> service.renewIfDue(DEVICE_ID, DeviceSubscribeEventType.ALARM));
        }

        assertEquals(10L, cached.get().getCseq());
        assertEquals(3, cached.get().getFailureCount());
        assertTrue(renewalUncertain(cached.get()));
        assertTrue(service.renewIfDue(DEVICE_ID, DeviceSubscribeEventType.ALARM));
        assertEquals(11L, cached.get().getCseq());
        verify(manager, never()).remove(anyLong(), anyString(), any());
    }

    @Test
    void threeExplicitNon2xxResponsesStillDeleteDialog() {
        DeviceSubscribeDialog initial = dialog(DeviceSubscribeEventType.CATALOG, 0, NOW);
        AtomicReference<DeviceSubscribeDialog> cached = cacheDialog(
                DeviceSubscribeEventType.CATALOG, initial);
        SipSubscribe.EventResult<?> firstRejection = response(
                403, initial.getCallId(), initial.getFromTag(), initial.getToTag(), 8L);
        SipSubscribe.EventResult<?> secondRejection = response(
                403, initial.getCallId(), initial.getFromTag(), initial.getToTag(), 9L);
        SipSubscribe.EventResult<?> thirdRejection = response(
                403, initial.getCallId(), initial.getFromTag(), initial.getToTag(), 10L);
        when(commander.subscribe(anyString(), anyString(), anyInt(), anyString(),
                same(adapter), eq(DeviceSubscribeEventType.CATALOG), anyInt(), eq(3600), any()))
                .thenReturn(CompletableFuture.completedFuture(firstRejection))
                .thenReturn(CompletableFuture.completedFuture(secondRejection))
                .thenReturn(CompletableFuture.completedFuture(thirdRejection));

        assertThrows(RuntimeException.class,
                () -> service.renewIfDue(DEVICE_ID, DeviceSubscribeEventType.CATALOG));
        assertEquals(1, cached.get().getFailureCount());
        assertFalse(renewalUncertain(cached.get()));
        assertThrows(RuntimeException.class,
                () -> service.renewIfDue(DEVICE_ID, DeviceSubscribeEventType.CATALOG));
        assertEquals(2, cached.get().getFailureCount());
        assertThrows(RuntimeException.class,
                () -> service.renewIfDue(DEVICE_ID, DeviceSubscribeEventType.CATALOG));

        verify(manager).remove(TENANT_ID, DEVICE_ID, DeviceSubscribeEventType.CATALOG);
    }

    @Test
    void definiteFailureStreakRestartsAtOneAfterAnUncertainAttempt() {
        DeviceSubscribeDialog initial = dialog(DeviceSubscribeEventType.ALARM, 2, NOW);
        AtomicReference<DeviceSubscribeDialog> cached = cacheDialog(
                DeviceSubscribeEventType.ALARM, initial);
        when(commander.subscribe(anyString(), anyString(), anyInt(), anyString(),
                same(adapter), eq(DeviceSubscribeEventType.ALARM), anyInt(), eq(3600), any()))
                .thenReturn(CompletableFuture.failedFuture(new TimeoutException("uncertain")))
                .thenReturn(CompletableFuture.completedFuture(response(
                        404, initial.getCallId(), initial.getFromTag(), initial.getToTag(), 9L)))
                .thenReturn(CompletableFuture.completedFuture(response(
                        404, initial.getCallId(), initial.getFromTag(), initial.getToTag(), 10L)))
                .thenReturn(CompletableFuture.completedFuture(response(
                        404, initial.getCallId(), initial.getFromTag(), initial.getToTag(), 11L)));

        assertThrows(RuntimeException.class,
                () -> service.renewIfDue(DEVICE_ID, DeviceSubscribeEventType.ALARM));
        assertEquals(3, cached.get().getFailureCount());
        assertTrue(renewalUncertain(cached.get()));

        assertThrows(RuntimeException.class,
                () -> service.renewIfDue(DEVICE_ID, DeviceSubscribeEventType.ALARM));
        assertEquals(1, cached.get().getFailureCount());
        assertFalse(renewalUncertain(cached.get()));
        assertThrows(RuntimeException.class,
                () -> service.renewIfDue(DEVICE_ID, DeviceSubscribeEventType.ALARM));
        assertEquals(2, cached.get().getFailureCount());
        assertThrows(RuntimeException.class,
                () -> service.renewIfDue(DEVICE_ID, DeviceSubscribeEventType.ALARM));

        verify(manager).remove(TENANT_ID, DEVICE_ID, DeviceSubscribeEventType.ALARM);
    }

    @Test
    void explicitMobileIntervalIsValidatedAndExistingDialogPreventsManualDuplicate() {
        DeviceSubscribeDialog existing = dialog(
                DeviceSubscribeEventType.MOBILE_POSITION, 0, NOW.plusSeconds(1800));
        when(manager.get(TENANT_ID, DEVICE_ID, DeviceSubscribeEventType.MOBILE_POSITION))
                .thenReturn(Optional.of(existing));

        assertThrows(RuntimeException.class,
                () -> service.subscribeIfAbsent(
                        DEVICE_ID, DeviceSubscribeEventType.MOBILE_POSITION, 0));
        assertFalse(service.subscribeIfAbsent(
                DEVICE_ID, DeviceSubscribeEventType.MOBILE_POSITION, 15));

        verify(commander, never()).subscribe(anyString(), anyString(), anyInt(), anyString(),
                any(GbProtocolAdapter.class), any(), anyInt(), anyInt(), any());
    }

    @Test
    void renewRejectsInvalidTimestampFailClosedWithoutSending() {
        DeviceSubscribeDialog existing = dialog(DeviceSubscribeEventType.ALARM, 0, NOW.plusSeconds(1801));
        existing.setExpiresAt("not-an-instant");
        when(manager.get(TENANT_ID, DEVICE_ID, DeviceSubscribeEventType.ALARM))
                .thenReturn(Optional.of(existing));

        assertThrows(RuntimeException.class,
                () -> service.renewIfDue(DEVICE_ID, DeviceSubscribeEventType.ALARM));

        verify(commander, never()).subscribe(anyString(), anyString(), anyInt(), anyString(),
                any(GbProtocolAdapter.class), any(), anyInt(), anyInt(), any());
        verify(manager, never()).put(anyLong(), any());
        verify(manager, never()).remove(anyLong(), anyString(), any());
    }

    @Test
    void renewalFailureSanitizesUntrustedExceptionTextBeforeLogging(CapturedOutput output) {
        DeviceSubscribeDialog existing = dialog(DeviceSubscribeEventType.CATALOG, 0, NOW);
        when(manager.get(TENANT_ID, DEVICE_ID, DeviceSubscribeEventType.CATALOG))
                .thenReturn(Optional.of(existing));
        when(commander.subscribe(anyString(), anyString(), anyInt(), anyString(),
                same(adapter), eq(DeviceSubscribeEventType.CATALOG), anyInt(), eq(3600), same(existing)))
                .thenReturn(CompletableFuture.failedFuture(
                        new IllegalStateException("{\"token\":\"lifecycle-secret\"}")));

        assertThrows(RuntimeException.class,
                () -> service.renewIfDue(DEVICE_ID, DeviceSubscribeEventType.CATALOG));

        assertTrue(output.getAll().contains("\"token\":\"***\""));
        assertFalse(output.getAll().contains("lifecycle-secret"));
    }

    @Test
    void renewKeepsExistingToTagWhenSuccessfulResponseOmitsIt() {
        DeviceSubscribeDialog existing = dialog(DeviceSubscribeEventType.ALARM, 0, NOW);
        when(manager.get(TENANT_ID, DEVICE_ID, DeviceSubscribeEventType.ALARM))
                .thenReturn(Optional.of(existing));
        SipSubscribe.EventResult<?> success = response(
                200, existing.getCallId(), existing.getFromTag(), null, 8L);
        when(commander.subscribe(anyString(), anyString(), anyInt(), anyString(),
                same(adapter), eq(DeviceSubscribeEventType.ALARM), anyInt(), eq(3600), same(existing)))
                .thenReturn(CompletableFuture.completedFuture(success));

        assertTrue(service.renewIfDue(DEVICE_ID, DeviceSubscribeEventType.ALARM));

        ArgumentCaptor<DeviceSubscribeDialog> saved = ArgumentCaptor.forClass(DeviceSubscribeDialog.class);
        verify(manager, times(2)).put(eq(TENANT_ID), saved.capture());
        assertEquals(existing.getToTag(), saved.getAllValues().get(1).getToTag());
    }

    @Test
    void changedToTagIsUncertainAndNeverDeletesDialog() {
        DeviceSubscribeDialog first = dialog(DeviceSubscribeEventType.ALARM, 0, NOW);
        AtomicReference<DeviceSubscribeDialog> cached = cacheDialog(
                DeviceSubscribeEventType.ALARM, first);
        SipSubscribe.EventResult<?> firstChangedToTag = response(
                200, first.getCallId(), first.getFromTag(), "changed-to", 8L);
        SipSubscribe.EventResult<?> secondChangedToTag = response(
                200, first.getCallId(), first.getFromTag(), "changed-to", 9L);
        SipSubscribe.EventResult<?> thirdChangedToTag = response(
                200, first.getCallId(), first.getFromTag(), "changed-to", 10L);
        when(commander.subscribe(anyString(), anyString(), anyInt(), anyString(),
                same(adapter), eq(DeviceSubscribeEventType.ALARM), anyInt(), eq(3600), any()))
                .thenReturn(CompletableFuture.completedFuture(firstChangedToTag))
                .thenReturn(CompletableFuture.completedFuture(secondChangedToTag))
                .thenReturn(CompletableFuture.completedFuture(thirdChangedToTag));

        for (int attempt = 0; attempt < 3; attempt++) {
            assertThrows(RuntimeException.class,
                    () -> service.renewIfDue(DEVICE_ID, DeviceSubscribeEventType.ALARM));
        }

        assertEquals(10L, cached.get().getCseq());
        assertEquals(3, cached.get().getFailureCount());
        assertTrue(renewalUncertain(cached.get()));
        verify(manager, never()).remove(anyLong(), anyString(), any());
    }

    @Test
    void renewWithoutDialogPerformsRecoveryFirstSubscribe() {
        when(manager.get(TENANT_ID, DEVICE_ID, DeviceSubscribeEventType.CATALOG))
                .thenReturn(Optional.empty());
        SipSubscribe.EventResult<?> success = response(
                200, "recovery-call", "recovery-from", null, 1L);
        when(commander.subscribe(anyString(), anyString(), anyInt(), anyString(),
                same(adapter), eq(DeviceSubscribeEventType.CATALOG), anyInt(), eq(3600), isNull()))
                .thenReturn(CompletableFuture.completedFuture(success));

        assertTrue(service.renewIfDue(DEVICE_ID, DeviceSubscribeEventType.CATALOG));

        verify(manager).put(eq(TENANT_ID), any(DeviceSubscribeDialog.class));
    }

    @Test
    void unsubscribeAbsentDialogReturnsFalseWithoutLoadingDeviceOrSending() {
        when(manager.get(TENANT_ID, DEVICE_ID, DeviceSubscribeEventType.CATALOG))
                .thenReturn(Optional.empty());

        assertFalse(service.unsubscribeIfPresent(DEVICE_ID, DeviceSubscribeEventType.CATALOG));

        verify(deviceService, never()).getByDeviceIdentification(anyString());
        verify(commander, never()).subscribe(anyString(), anyString(), anyInt(), anyString(),
                any(GbProtocolAdapter.class), any(), anyInt(), anyInt(), any());
        verify(manager, never()).remove(anyLong(), anyString(), any());
    }

    @Test
    void unsubscribeSendsSameDialogWithZeroExpiresAndRemovesWithoutAwaitingResponse() {
        DeviceSubscribeDialog existing = dialog(DeviceSubscribeEventType.RECORD_STATUS, 0, NOW.plusSeconds(1800));
        when(manager.get(TENANT_ID, DEVICE_ID, DeviceSubscribeEventType.RECORD_STATUS))
                .thenReturn(Optional.of(existing));
        CompletableFuture<SipSubscribe.EventResult<?>> neverCompletes = new CompletableFuture<>();
        when(commander.subscribe(eq(DEVICE_ID), eq("192.0.2.60"), eq(5060), eq("UDP"),
                same(adapter), eq(DeviceSubscribeEventType.RECORD_STATUS), eq(0), eq(0), same(existing)))
                .thenReturn(neverCompletes);

        assertTrue(service.unsubscribeIfPresent(DEVICE_ID, DeviceSubscribeEventType.RECORD_STATUS));

        verify(manager).remove(TENANT_ID, DEVICE_ID, DeviceSubscribeEventType.RECORD_STATUS);
        assertFalse(neverCompletes.isDone());
    }

    @Test
    void manualMobileUnsubscribeUsesPersistedDialogAndInterval() {
        DeviceSubscribeDialog existing = dialog(
                DeviceSubscribeEventType.MOBILE_POSITION, 0, NOW.plusSeconds(1800))
                .toBuilder().interval(15).build();
        when(manager.get(TENANT_ID, DEVICE_ID, DeviceSubscribeEventType.MOBILE_POSITION))
                .thenReturn(Optional.of(existing));
        CompletableFuture<SipSubscribe.EventResult<?>> sent = new CompletableFuture<>();
        when(commander.subscribe(eq(DEVICE_ID), eq("192.0.2.60"), eq(5060), eq("UDP"),
                same(adapter), eq(DeviceSubscribeEventType.MOBILE_POSITION), eq(15), eq(0), same(existing)))
                .thenReturn(sent);

        assertTrue(service.unsubscribeIfPresent(
                DEVICE_ID, DeviceSubscribeEventType.MOBILE_POSITION));

        verify(manager).remove(
                TENANT_ID, DEVICE_ID, DeviceSubscribeEventType.MOBILE_POSITION);
        assertFalse(sent.isDone());
    }

    @Test
    void unsubscribeSynchronousSendFailureKeepsDialog() {
        DeviceSubscribeDialog existing = dialog(DeviceSubscribeEventType.CATALOG, 0, NOW.plusSeconds(1800));
        when(manager.get(TENANT_ID, DEVICE_ID, DeviceSubscribeEventType.CATALOG))
                .thenReturn(Optional.of(existing));
        when(commander.subscribe(anyString(), anyString(), anyInt(), anyString(),
                same(adapter), eq(DeviceSubscribeEventType.CATALOG), anyInt(), eq(0), same(existing)))
                .thenThrow(new IllegalStateException("send failed before future creation"));

        assertThrows(IllegalStateException.class,
                () -> service.unsubscribeIfPresent(DEVICE_ID, DeviceSubscribeEventType.CATALOG));

        verify(manager, never()).remove(anyLong(), anyString(), any());
    }

    @Test
    void unsubscribeNullOrAlreadyExceptionalFutureKeepsDialog() {
        DeviceSubscribeDialog existing = dialog(DeviceSubscribeEventType.RECORD_STATUS, 0, NOW.plusSeconds(1800));
        when(manager.get(TENANT_ID, DEVICE_ID, DeviceSubscribeEventType.RECORD_STATUS))
                .thenReturn(Optional.of(existing));
        when(commander.subscribe(anyString(), anyString(), anyInt(), anyString(),
                same(adapter), eq(DeviceSubscribeEventType.RECORD_STATUS), anyInt(), eq(0), same(existing)))
                .thenReturn(CompletableFuture.failedFuture(new IllegalStateException("unsupported")))
                .thenReturn(null);

        assertThrows(RuntimeException.class,
                () -> service.unsubscribeIfPresent(DEVICE_ID, DeviceSubscribeEventType.RECORD_STATUS));
        assertThrows(RuntimeException.class,
                () -> service.unsubscribeIfPresent(DEVICE_ID, DeviceSubscribeEventType.RECORD_STATUS));

        verify(manager, never()).remove(anyLong(), anyString(), any());
    }

    private VideoDeviceResultVO onlineDevice(VideoDeviceProtocolConfig protocolConfig) {
        return new VideoDeviceResultVO()
                .setDeviceIdentification(DEVICE_ID)
                .setAccessProtocol("GB28181")
                .setHost("192.0.2.60")
                .setPort(5060)
                .setTransport("UDP")
                .setOnlineStatus(true)
                .setProtocolConfig(protocolConfig);
    }

    private DeviceSubscribeDialog dialog(DeviceSubscribeEventType eventType,
                                         int failureCount, Instant expiresAt) {
        return DeviceSubscribeDialog.builder()
                .deviceIdentification(DEVICE_ID)
                .eventType(eventType.getLogicalValue())
                .callId("persisted-call")
                .fromTag("persisted-from")
                .toTag("persisted-to")
                .cseq(7L)
                .expires(3600)
                .subscribedAt(NOW.minusSeconds(1800).toString())
                .expiresAt(expiresAt.toString())
                .failureCount(failureCount)
                .build();
    }

    private AtomicReference<DeviceSubscribeDialog> cacheDialog(
            DeviceSubscribeEventType eventType, DeviceSubscribeDialog initial) {
        AtomicReference<DeviceSubscribeDialog> cached = new AtomicReference<>(initial);
        when(manager.get(TENANT_ID, DEVICE_ID, eventType))
                .thenAnswer(invocation -> Optional.of(cached.get()));
        doAnswer(invocation -> {
            cached.set(invocation.getArgument(1));
            return null;
        }).when(manager).put(eq(TENANT_ID), any(DeviceSubscribeDialog.class));
        return cached;
    }

    private boolean renewalUncertain(DeviceSubscribeDialog dialog) {
        try {
            return (boolean) DeviceSubscribeDialog.class
                    .getMethod("isRenewalUncertain")
                    .invoke(dialog);
        } catch (ReflectiveOperationException missingCompatibilityField) {
            throw new AssertionError("DeviceSubscribeDialog must expose primitive renewalUncertain",
                    missingCompatibilityField);
        }
    }

    private SipSubscribe.EventResult<?> response(int status, String callId, String fromTag,
                                                  String toTag, long cseq) {
        SIPResponse sipResponse = mock(SIPResponse.class);
        ResponseEvent responseEvent = mock(ResponseEvent.class);
        CallIdHeader callIdHeader = mock(CallIdHeader.class);
        FromHeader fromHeader = mock(FromHeader.class);
        ToHeader toHeader = mock(ToHeader.class);
        CSeqHeader cSeqHeader = mock(CSeqHeader.class);
        when(responseEvent.getResponse()).thenReturn(sipResponse);
        when(sipResponse.getStatusCode()).thenReturn(status);
        when(sipResponse.getCallIdHeader()).thenReturn(callIdHeader);
        when(sipResponse.getCSeqHeader()).thenReturn(cSeqHeader);
        when(sipResponse.getHeader(FromHeader.NAME)).thenReturn(fromHeader);
        when(sipResponse.getHeader(ToHeader.NAME)).thenReturn(toHeader);
        when(callIdHeader.getCallId()).thenReturn(callId);
        when(fromHeader.getTag()).thenReturn(fromTag);
        when(toHeader.getTag()).thenReturn(toTag);
        when(cSeqHeader.getSeqNumber()).thenReturn(cseq);
        when(cSeqHeader.getMethod()).thenReturn(Request.SUBSCRIBE);

        SipSubscribe.EventResult<ResponseEvent> result = new SipSubscribe.EventResult<>();
        result.type = SipSubscribe.EventResultType.response;
        result.statusCode = status;
        result.callId = callId;
        result.event = responseEvent;
        return result;
    }

    private SipSubscribe.EventResult<?> nonResponseResult() {
        SipSubscribe.EventResult<Object> result = new SipSubscribe.EventResult<>();
        result.type = SipSubscribe.EventResultType.timeout;
        result.statusCode = -1024;
        result.event = new Object();
        return result;
    }
}
