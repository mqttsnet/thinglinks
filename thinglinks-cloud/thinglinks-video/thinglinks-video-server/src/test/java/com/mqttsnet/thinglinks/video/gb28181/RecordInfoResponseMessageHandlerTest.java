package com.mqttsnet.thinglinks.video.gb28181;

import com.mqttsnet.thinglinks.video.dto.gb28181.cascade.CascadeRecordQuery;
import com.mqttsnet.thinglinks.video.dto.gb28181.record.RecordInfo;
import com.mqttsnet.thinglinks.video.gb28181.event.publisher.PlaybackEventPublisher;
import com.mqttsnet.thinglinks.video.gb28181.service.cascade.CascadeRecordInfoDispatchService;
import com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl.message.response.ResponseMessageHandler;
import com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl.message.response.cmd.RecordInfoResponseMessageHandler;
import com.mqttsnet.thinglinks.video.manager.record.CascadeRecordQueryManager;
import com.mqttsnet.thinglinks.video.service.stream.DeviceRecordQueryCollector;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import gov.nist.javax.sip.message.SIPRequest;
import org.dom4j.DocumentHelper;
import org.dom4j.Element;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

import javax.sip.RequestEvent;
import javax.sip.message.Response;
import com.mqttsnet.basic.context.ContextUtil;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RecordInfoResponseMessageHandlerTest {

    private ResponseMessageHandler responses;
    private PlaybackEventPublisher playback;
    private CascadeRecordQueryManager queries;
    private CascadeRecordInfoDispatchService dispatch;
    private RecordInfoResponseMessageHandler handler;
    private SIPRequest request;
    private RequestEvent event;
    private VideoDeviceResultVO device;

    @BeforeEach
    void setUp() throws Exception {
        responses = mock(ResponseMessageHandler.class);
        playback = mock(PlaybackEventPublisher.class);
        queries = mock(CascadeRecordQueryManager.class);
        dispatch = mock(CascadeRecordInfoDispatchService.class);
        handler = spy(new RecordInfoResponseMessageHandler(responses, playback, queries, dispatch));
        lenient().doReturn(null).when(handler).responseAck(any(), anyInt());
        request = mock(SIPRequest.class);
        event = mock(RequestEvent.class);
        when(event.getRequest()).thenReturn(request);
        device = new VideoDeviceResultVO().setDeviceIdentification("bottom-device");
    }

    @Test
    void localOnlyCompletesWithRecordInfoDtoAndAcknowledgesBeforeRedisLookup() throws Exception {
        Element root = DocumentHelper.parseText(validXml()).getRootElement();
        when(queries.get("bottom-device", "701")).thenReturn(null);

        handler.handForDevice(event, device, root);

        ArgumentCaptor<Object> data = ArgumentCaptor.forClass(Object.class);
        verify(responses).handMessageEvent(eq(device), eq(root), data.capture());
        RecordInfo recordInfo = assertInstanceOf(RecordInfo.class, data.getValue());
        assertEquals("701", recordInfo.getSn());
        assertEquals(1, recordInfo.getRecordList().size());
        InOrder order = inOrder(handler, queries);
        order.verify(handler).responseAck(request, Response.OK);
        order.verify(queries).get("bottom-device", "701");
        verify(dispatch, never()).submit(any(), anyString());
    }

    @Test
    void localCompletionSurvivesCascadeStagingAndDispatch() throws Exception {
        Element root = DocumentHelper.parseText(validXml()).getRootElement();
        CascadeRecordQuery mapping = mapping();
        when(queries.get("bottom-device", "701")).thenReturn(mapping);
        when(queries.stagePacket(eq("bottom-device"), eq("701"), eq(1),
                anyString(), any(RecordInfo.class), anyList())).thenReturn(
                new CascadeRecordQueryManager.StageDecision(
                        CascadeRecordQueryManager.StageStatus.READY,
                        mapping, "a".repeat(64), 1, 1));
        when(dispatch.submit(mapping, "a".repeat(64))).thenReturn(true);

        handler.handForDevice(event, device, root);

        ArgumentCaptor<Object> data = ArgumentCaptor.forClass(Object.class);
        verify(responses).handMessageEvent(eq(device), eq(root), data.capture());
        assertInstanceOf(RecordInfo.class, data.getValue());
        verify(dispatch).submit(mapping, "a".repeat(64));
    }

    @Test
    void localSynchronousQueryCompletesOnlyAfterAllPacketsArrive() throws Exception {
        ContextUtil.setTenantId(41L);
        DeviceRecordQueryCollector collector = new DeviceRecordQueryCollector();
        handler = spy(new RecordInfoResponseMessageHandler(
                responses, playback, queries, dispatch, collector));
        doReturn(null).when(handler).responseAck(any(), anyInt());
        var future = collector.register(41L, "bottom-device", "bottom-channel", "702", 1_000);
        when(queries.get("bottom-device", "702")).thenReturn(null);

        String first = validXml().replace("<SN>701</SN>", "<SN>702</SN>")
                .replace("<SumNum>1</SumNum>", "<SumNum>2</SumNum>")
                .replace("Num=\"1\"", "Num=\"1\"");
        String second = first.replace("<Name>record</Name>", "<Name>record-2</Name>")
                .replace("00:00:00", "00:02:00").replace("00:01:00", "00:03:00");

        handler.handForDevice(event, device, DocumentHelper.parseText(first).getRootElement());
        verify(responses, never()).handMessageEvent(any(VideoDeviceResultVO.class), any(Element.class), any());

        handler.handForDevice(event, device, DocumentHelper.parseText(second).getRootElement());

        RecordInfo result = future.get(1, java.util.concurrent.TimeUnit.SECONDS);
        assertEquals(2, result.getRecordList().size());
        verify(responses).handMessageEvent(eq(device), any(Element.class), any(RecordInfo.class));
        ContextUtil.remove();
    }

    @Test
    void strictCascadeRejectsWhitespaceTypeTimeAndNumWithoutBreakingLocalCompletion()
            throws Exception {
        CascadeRecordQuery mapping = mapping();
        when(queries.get("bottom-device", "701")).thenReturn(mapping);
        String[] invalid = {
                validXml().replace("<SN>701</SN>", "<SN> 701 </SN>"),
                validXml().replace("<SumNum>1</SumNum>", "<SumNum>01</SumNum>"),
                validXml().replace("Num=\"1\"", "Num=\" 1 \""),
                validXml().replace("<Type>time</Type>", "<Type>TIME</Type>"),
                validXml().replace("<Secrecy>0</Secrecy>", "<Secrecy>00</Secrecy>"),
                validXml().replace("2026-08-30T00:01:00", "2026-08-30T00:00:00")
        };
        for (String xml : invalid) {
            handler.handForDevice(event, device, DocumentHelper.parseText(xml).getRootElement());
        }
        verify(responses, org.mockito.Mockito.times(invalid.length))
                .handMessageEvent(eq(device), any(Element.class), any(RecordInfo.class));
        verify(queries, never()).stagePacket(anyString(), anyString(), anyInt(),
                anyString(), any(), anyList());
    }

    @Test
    void unrecoverableCapacityStatusesOwnerCasCancelGeneration() throws Exception {
        Element root = DocumentHelper.parseText(validXml()).getRootElement();
        CascadeRecordQuery mapping = mapping();
        when(queries.get("bottom-device", "701")).thenReturn(mapping);
        when(queries.stagePacket(eq("bottom-device"), eq("701"), eq(1),
                anyString(), any(RecordInfo.class), anyList())).thenReturn(
                new CascadeRecordQueryManager.StageDecision(
                        CascadeRecordQueryManager.StageStatus.CAPACITY_EXCEEDED,
                        mapping, null, 0, 0),
                new CascadeRecordQueryManager.StageDecision(
                        CascadeRecordQueryManager.StageStatus.DELIVERY_LIMIT_EXCEEDED,
                        mapping, null, 0, 0));
        when(queries.remove(mapping)).thenReturn(true);

        handler.handForDevice(event, device, root);
        handler.handForDevice(event, device, root);

        verify(queries, org.mockito.Mockito.times(2)).remove(mapping);
        verify(dispatch, never()).submit(any(), anyString());
    }

    private CascadeRecordQuery mapping() {
        return CascadeRecordQuery.builder().queryId("query").tenantId(41L).createdOrgId(410L)
                .downstreamSn("701").upstreamPlatformId(7L)
                .upstreamPlatformGbId("upper").initialRegisteredPeerIp("198.51.100.27")
                .upstreamSn("9001").exposedChannelId("exposed")
                .downstreamDeviceId("bottom-device").downstreamChannelId("bottom-channel")
                .relationId(71L).relationDeviceChannelId(81L)
                .localSipId("local").localSipHost("198.51.100.8").localSipPort(5070)
                .localSipDomain("3402000000").localSipTransport("UDP")
                .upstreamGbVersion("2016").upstreamServerIp("198.51.100.27")
                .upstreamServerPort(5060).upstreamTransport("UDP")
                .createdAtEpochMillis(1L).expiresAtEpochMillis(Long.MAX_VALUE).build();
    }

    private String validXml() {
        return """
                <Response>
                  <CmdType>RecordInfo</CmdType>
                  <SN>701</SN>
                  <DeviceID>bottom-channel</DeviceID>
                  <SumNum>1</SumNum>
                  <RecordList Num="1">
                    <Item>
                      <DeviceID>bottom-channel</DeviceID>
                      <Name>record</Name>
                      <FilePath>/record/a.ps</FilePath>
                      <Address>rtsp://example/a</Address>
                      <StartTime>2026-08-30T00:00:00</StartTime>
                      <EndTime>2026-08-30T00:01:00</EndTime>
                      <Secrecy>0</Secrecy>
                      <Type>time</Type>
                      <FileSize>1024</FileSize>
                    </Item>
                  </RecordList>
                </Response>
                """;
    }
}
