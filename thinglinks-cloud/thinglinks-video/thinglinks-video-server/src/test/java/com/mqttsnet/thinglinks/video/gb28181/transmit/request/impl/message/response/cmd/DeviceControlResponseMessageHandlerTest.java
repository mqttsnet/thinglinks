package com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl.message.response.cmd;

import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.video.enumeration.gb28181.ErrorCodeEnum;
import com.mqttsnet.thinglinks.video.gb28181.event.publisher.DeviceControlEventPublisher;
import com.mqttsnet.thinglinks.video.gb28181.event.source.DeviceControlExecutedEventSource;
import com.mqttsnet.thinglinks.video.gb28181.event.subscribe.MessageSubscribe;
import com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl.message.response.ResponseMessageHandler;
import com.mqttsnet.thinglinks.video.manager.sip.MessageSubscribeManager;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import gov.nist.javax.sip.message.SIPRequest;
import gov.nist.javax.sip.message.SIPResponse;
import org.dom4j.DocumentHelper;
import org.dom4j.Element;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.test.util.ReflectionTestUtils;

import javax.sip.RequestEvent;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DeviceControlResponseMessageHandlerTest {

    private static final long TENANT_ID = 42L;
    private static final String DEVICE_ID = "34020000001110000001";
    private static final String CHANNEL_ID = "34020000001320000001";

    private ResponseMessageHandler rootHandler;
    private DeviceControlEventPublisher eventPublisher;
    private TestDeviceControlResponseMessageHandler handler;

    @BeforeEach
    void setUp() {
        ContextUtil.setTenantId(TENANT_ID);
        rootHandler = mock(ResponseMessageHandler.class);
        eventPublisher = mock(DeviceControlEventPublisher.class);
        handler = new TestDeviceControlResponseMessageHandler();
        ReflectionTestUtils.setField(handler, "responseMessageHandler", rootHandler);
        ReflectionTestUtils.setField(handler, "deviceControlEventPublisher", eventPublisher);
    }

    @AfterEach
    void clearTenant() {
        ContextUtil.remove();
    }

    @Test
    void registersOnlyBelowDeviceControlResponseRouter() throws Exception {
        handler.afterPropertiesSet();

        verify(rootHandler).addHandler("DeviceControl", handler);
    }

    @Test
    void acknowledgesAndPublishesResponseResultInsteadOfSendPhaseEvent() throws Exception {
        Element response = response("7", "ERROR");
        VideoDeviceResultVO device = device();

        handler.handForDevice(requestEvent(), device, response);

        assertTrue(handler.acknowledged);
        InOrder order = inOrder(rootHandler, eventPublisher);
        order.verify(rootHandler).completeDeviceControlResponse(device, response);
        ArgumentCaptor<DeviceControlExecutedEventSource> source =
                ArgumentCaptor.forClass(DeviceControlExecutedEventSource.class);
        order.verify(eventPublisher).publishDeviceControlExecutedEvent(source.capture());
        assertEquals(DEVICE_ID, source.getValue().getDeviceIdentification());
        assertEquals(CHANNEL_ID, source.getValue().getChannelIdentification());
        assertEquals("GuardCmd", source.getValue().getControlType());
        assertEquals("SetGuard", source.getValue().getControlValue());
        assertEquals("ERROR", source.getValue().getResult());
    }

    @Test
    void publicationFailureIsBestEffortAndRootStillCompletesWaitingFuture() throws Exception {
        ResponseMessageHandler realRoot = new ResponseMessageHandler();
        MessageSubscribe subscribe = mock(MessageSubscribe.class);
        ReflectionTestUtils.setField(realRoot, "messageSubscribe", subscribe);
        ReflectionTestUtils.setField(handler, "responseMessageHandler", realRoot);
        handler.afterPropertiesSet();
        when(subscribe.hasSubscribe(TENANT_ID, DEVICE_ID, "DeviceControl", "9")).thenReturn(true);
        doThrow(new IllegalStateException("token=should-not-leak"))
                .when(eventPublisher).publishDeviceControlExecutedEvent(any());

        assertDoesNotThrow(() -> realRoot.handForDevice(
                requestEvent(), device(), response("9", "OK")));

        verify(subscribe, times(1)).complete(
                TENANT_ID, DEVICE_ID, "DeviceControl", "9", 0, "成功", "OK");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "ERROR"})
    void strictCompletionRejectsEveryResultExceptOk(String result) throws Exception {
        ResponseMessageHandler realRoot = new ResponseMessageHandler();
        MessageSubscribe subscribe = mock(MessageSubscribe.class);
        ReflectionTestUtils.setField(realRoot, "messageSubscribe", subscribe);
        when(subscribe.hasSubscribe(TENANT_ID, DEVICE_ID, "DeviceControl", "11")).thenReturn(true);
        Element response = response("11", result);

        realRoot.completeDeviceControlResponse(device(), response);

        verify(subscribe).complete(
                TENANT_ID, DEVICE_ID, "DeviceControl", "11",
                ErrorCodeEnum.ERROR100.getCode(), ErrorCodeEnum.ERROR100.getMsg(),
                result == null ? null : result.trim());
    }

    @Test
    void slowEventPublicationCannotDelayAlreadyCompletedFuture() throws Exception {
        MessageSubscribeManager manager = mock(MessageSubscribeManager.class);
        MessageSubscribe subscribe = new MessageSubscribe(manager);
        ResponseMessageHandler realRoot = new ResponseMessageHandler();
        ReflectionTestUtils.setField(realRoot, "messageSubscribe", subscribe);
        ReflectionTestUtils.setField(handler, "responseMessageHandler", realRoot);
        handler.afterPropertiesSet();
        CompletableFuture<MessageSubscribe.MsgResult> waiting =
                subscribe.subscribe("DeviceControl", "12", DEVICE_ID, 5_000L);
        CountDownLatch eventStarted = new CountDownLatch(1);
        CountDownLatch releaseEvent = new CountDownLatch(1);
        doAnswer(invocation -> {
            eventStarted.countDown();
            assertTrue(releaseEvent.await(2, TimeUnit.SECONDS));
            return null;
        }).when(eventPublisher).publishDeviceControlExecutedEvent(any());
        ExecutorService executor = Executors.newSingleThreadExecutor();

        try {
            Future<?> handling = executor.submit(() -> {
                ContextUtil.setTenantId(TENANT_ID);
                try {
                    realRoot.handForDevice(requestEvent(), device(), responseUnchecked("12", "OK"));
                } finally {
                    ContextUtil.remove();
                }
            });
            assertTrue(eventStarted.await(1, TimeUnit.SECONDS));

            assertEquals("OK", waiting.get(250, TimeUnit.MILLISECONDS).getData());
            assertFalse(handling.isDone());
            releaseEvent.countDown();
            handling.get(1, TimeUnit.SECONDS);
        } finally {
            releaseEvent.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void nonDeviceControlResponsesKeepLegacyMissingResultSuccessBehavior() throws Exception {
        ResponseMessageHandler realRoot = new ResponseMessageHandler();
        MessageSubscribe subscribe = mock(MessageSubscribe.class);
        ReflectionTestUtils.setField(realRoot, "messageSubscribe", subscribe);
        when(subscribe.hasSubscribe(TENANT_ID, DEVICE_ID, "DeviceStatus", "13")).thenReturn(true);
        Element response = DocumentHelper.parseText("""
                <Response><CmdType>DeviceStatus</CmdType><SN>13</SN><DeviceID>%s</DeviceID></Response>
                """.formatted(DEVICE_ID)).getRootElement();

        realRoot.handForDevice(requestEvent(), device(), response);

        verify(subscribe).complete(
                TENANT_ID, DEVICE_ID, "DeviceStatus", "13", 0, "成功", null);
    }

    private static Element response(String sn, String result) throws Exception {
        String resultElement = result == null ? "" : "<Result>" + result + "</Result>";
        return DocumentHelper.parseText("""
                <Response>
                  <CmdType>DeviceControl</CmdType>
                  <SN>%s</SN>
                  <DeviceID>%s</DeviceID>
                  %s
                  <GuardCmd>SetGuard</GuardCmd>
                </Response>
                """.formatted(sn, CHANNEL_ID, resultElement)).getRootElement();
    }

    private static Element responseUnchecked(String sn, String result) {
        try {
            return response(sn, result);
        } catch (Exception failure) {
            throw new IllegalStateException(failure);
        }
    }

    private static VideoDeviceResultVO device() {
        return VideoDeviceResultVO.builder().deviceIdentification(DEVICE_ID).build();
    }

    private static RequestEvent requestEvent() {
        RequestEvent event = mock(RequestEvent.class);
        lenient().when(event.getRequest()).thenReturn(mock(SIPRequest.class));
        return event;
    }

    private static final class TestDeviceControlResponseMessageHandler
            extends DeviceControlResponseMessageHandler {
        private boolean acknowledged;

        @Override
        public SIPResponse responseAck(SIPRequest sipRequest, int statusCode) {
            acknowledged = true;
            return null;
        }
    }
}
