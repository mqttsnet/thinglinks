package com.mqttsnet.thinglinks.video.gb28181;

import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.video.dto.gb28181.record.RecordInfo;
import com.mqttsnet.thinglinks.video.gb28181.event.publisher.PlaybackEventPublisher;
import com.mqttsnet.thinglinks.video.gb28181.event.subscribe.MessageSubscribe;
import com.mqttsnet.thinglinks.video.gb28181.service.cascade.CascadeRecordInfoDispatchService;
import com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl.message.response.ResponseMessageHandler;
import com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl.message.response.cmd.RecordInfoResponseMessageHandler;
import com.mqttsnet.thinglinks.video.manager.record.CascadeRecordQueryManager;
import com.mqttsnet.thinglinks.video.manager.sip.MessageSubscribeManager;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import gov.nist.javax.sip.message.SIPRequest;
import org.dom4j.DocumentHelper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import javax.sip.RequestEvent;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RecordInfoMessageSubscribeIntegrationTest {

    @AfterEach
    void clear() {
        ContextUtil.remove();
    }

    @Test
    void positiveResultCompletesDeviceKeyOnceWithTypedRecordInfo() throws Exception {
        Fixture fixture = new Fixture();
        var future = fixture.subscribe.subscribe(
                "RecordInfo", "701", "bottom-device", 10_000L);
        fixture.handle(positiveXml());
        MessageSubscribe.MsgResult result = future.get(2, TimeUnit.SECONDS);
        assertInstanceOf(RecordInfo.class, result.getData());
        verify(fixture.subscribeManager, times(1)).writeResult(
                eq(41L), eq("bottom-device"), eq("RecordInfo"), eq("701"),
                anyInt(), anyString());
    }

    @Test
    void zeroResultCompletesDeviceKeyOnceWithNullData() throws Exception {
        Fixture fixture = new Fixture();
        var future = fixture.subscribe.subscribe(
                "RecordInfo", "701", "bottom-device", 10_000L);
        fixture.handle(zeroXml());
        MessageSubscribe.MsgResult result = future.get(2, TimeUnit.SECONDS);
        assertNull(result.getData());
        verify(fixture.subscribeManager, times(1)).writeResult(
                eq(41L), eq("bottom-device"), eq("RecordInfo"), eq("701"),
                anyInt(), anyString());
    }

    private static final class Fixture {
        private final MessageSubscribeManager subscribeManager = mock(MessageSubscribeManager.class);
        private final MessageSubscribe subscribe = new MessageSubscribe(subscribeManager);
        private final ResponseMessageHandler root = new ResponseMessageHandler();
        private final RecordInfoResponseMessageHandler typed;
        private final RequestEvent event = mock(RequestEvent.class);
        private final VideoDeviceResultVO device = new VideoDeviceResultVO()
                .setDeviceIdentification("bottom-device");

        private Fixture() throws Exception {
            ContextUtil.setTenantId(41L);
            ReflectionTestUtils.setField(root, "messageSubscribe", subscribe);
            CascadeRecordQueryManager queries = mock(CascadeRecordQueryManager.class);
            when(queries.get("bottom-device", "701")).thenReturn(null);
            typed = spy(new RecordInfoResponseMessageHandler(root,
                    mock(PlaybackEventPublisher.class), queries,
                    mock(CascadeRecordInfoDispatchService.class)));
            doReturn(null).when(typed).responseAck(any(), anyInt());
            typed.afterPropertiesSet();
            when(event.getRequest()).thenReturn(mock(SIPRequest.class));
        }

        private void handle(String xml) throws Exception {
            root.handForDevice(event, device, DocumentHelper.parseText(xml).getRootElement());
        }
    }

    private static String positiveXml() {
        return """
                <Response><CmdType>RecordInfo</CmdType><SN>701</SN>
                <DeviceID>bottom-channel</DeviceID><SumNum>1</SumNum>
                <RecordList Num="1"><Item><DeviceID>bottom-channel</DeviceID>
                <Name>record</Name><StartTime>2026-08-30T00:00:00</StartTime>
                <EndTime>2026-08-30T00:01:00</EndTime><Secrecy>0</Secrecy>
                <Type>time</Type></Item></RecordList></Response>
                """;
    }

    private static String zeroXml() {
        return """
                <Response><CmdType>RecordInfo</CmdType><SN>701</SN>
                <DeviceID>bottom-channel</DeviceID><SumNum>0</SumNum>
                <RecordList Num="0"></RecordList></Response>
                """;
    }
}
