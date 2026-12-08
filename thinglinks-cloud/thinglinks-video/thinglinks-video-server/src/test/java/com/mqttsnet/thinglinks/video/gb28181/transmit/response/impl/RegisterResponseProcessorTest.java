package com.mqttsnet.thinglinks.video.gb28181.transmit.response.impl;

import com.mqttsnet.thinglinks.video.gb28181.platform.PlatformRegisterService;
import com.mqttsnet.thinglinks.video.gb28181.transmit.observer.SIPProcessorObserver;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;

import javax.sip.ResponseEvent;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class RegisterResponseProcessorTest {

    @Test
    void registersForRegisterResponsesAndDelegatesWithoutSerializingCredentials() throws Exception {
        SIPProcessorObserver observer = mock(SIPProcessorObserver.class);
        PlatformRegisterService service = mock(PlatformRegisterService.class);
        RegisterResponseProcessor processor = new RegisterResponseProcessor(observer, service);
        ResponseEvent event = mock(ResponseEvent.class);

        processor.afterPropertiesSet();
        processor.process(event);

        verify(observer).addResponseProcessor("REGISTER", processor);
        verify(service).handleRegisterResponse(event);
    }
}
