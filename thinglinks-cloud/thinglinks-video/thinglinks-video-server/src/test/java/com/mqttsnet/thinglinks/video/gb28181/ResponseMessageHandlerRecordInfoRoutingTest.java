package com.mqttsnet.thinglinks.video.gb28181;

import com.mqttsnet.thinglinks.video.gb28181.event.subscribe.MessageSubscribe;
import com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl.message.IMessageHandler;
import com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl.message.response.ResponseMessageHandler;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import org.dom4j.DocumentHelper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import javax.sip.RequestEvent;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
class ResponseMessageHandlerRecordInfoRoutingTest {

    @Test
    void recordInfoIsCompletedOnlyByItsTypedSubhandlerWithoutGenericNullFallback()
            throws Exception {
        ResponseMessageHandler root = new ResponseMessageHandler();
        MessageSubscribe subscriptions = mock(MessageSubscribe.class);
        ReflectionTestUtils.setField(root, "messageSubscribe", subscriptions);
        IMessageHandler typed = mock(IMessageHandler.class);
        root.addHandler("RecordInfo", typed);
        RequestEvent event = mock(RequestEvent.class);
        VideoDeviceResultVO device = new VideoDeviceResultVO()
                .setDeviceIdentification("device");
        var xml = DocumentHelper.parseText("""
                <Response><CmdType>RecordInfo</CmdType><SN>1</SN><DeviceID>channel</DeviceID></Response>
                """).getRootElement();

        root.handForDevice(event, device, xml);

        verify(typed).handForDevice(event, device, xml);
        verifyNoInteractions(subscriptions);
    }
}
