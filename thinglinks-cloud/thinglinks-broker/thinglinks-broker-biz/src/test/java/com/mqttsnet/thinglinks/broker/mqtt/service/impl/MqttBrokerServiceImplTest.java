package com.mqttsnet.thinglinks.broker.mqtt.service.impl;

import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.broker.BifroMqFacade;
import com.mqttsnet.thinglinks.broker.common.counter.DownLinkDataReportCounter;
import com.mqttsnet.thinglinks.broker.mqtt.exception.SessionNotFoundException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.http.ResponseEntity;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MqttBrokerServiceImplTest {

    private final BifroMqFacade bifroMqFacade = mock(BifroMqFacade.class);
    private final MqttBrokerServiceImpl service = new MqttBrokerServiceImpl(
            bifroMqFacade, mock(DownLinkDataReportCounter.class));

    @Test
    void getSessionInfoMapsHttp404ToSessionNotFound() {
        HttpClientErrorException.NotFound notFound = (HttpClientErrorException.NotFound)
                HttpClientErrorException.create(HttpStatus.NOT_FOUND, "Not Found", HttpHeaders.EMPTY,
                        new byte[0], StandardCharsets.UTF_8);
        when(bifroMqFacade.getSessionInfo(anyLong(), eq("tenant"), eq("device"), eq("client")))
                .thenThrow(notFound);

        SessionNotFoundException thrown = assertThrows(SessionNotFoundException.class,
                () -> service.getSessionInfo("tenant", "device", "client"));

        assertInstanceOf(HttpClientErrorException.NotFound.class, thrown.getCause());
    }

    @Test
    void getSessionInfoKeepsNon404HttpFailureAsUnknownState() {
        HttpServerErrorException unavailable = HttpServerErrorException.create(
                HttpStatus.SERVICE_UNAVAILABLE, "Service Unavailable", HttpHeaders.EMPTY,
                new byte[0], StandardCharsets.UTF_8);
        when(bifroMqFacade.getSessionInfo(anyLong(), eq("tenant"), eq("device"), eq("client")))
                .thenThrow(unavailable);

        Exception thrown = assertThrows(Exception.class,
                () -> service.getSessionInfo("tenant", "device", "client"));

        assertInstanceOf(HttpServerErrorException.class, thrown.getCause());
    }

    /**
     * 熔断降级生效后代理层不再抛异常，404 以状态码形式回来，仍必须判为「真离线」。
     */
    @Test
    void getSessionInfoMapsFallback404StatusToSessionNotFound() {
        when(bifroMqFacade.getSessionInfo(anyLong(), eq("tenant"), eq("device"), eq("client")))
                .thenReturn(ResponseEntity.status(HttpStatus.NOT_FOUND).build());

        SessionNotFoundException thrown = assertThrows(SessionNotFoundException.class,
                () -> service.getSessionInfo("tenant", "device", "client"));

        assertNull(thrown.getCause());
    }

    /**
     * 降级返回 503 表示 broker 不可达，属于「状态不确定」，不能被当成离线。
     */
    @Test
    void getSessionInfoMapsFallback503StatusToUnknownState() {
        when(bifroMqFacade.getSessionInfo(anyLong(), eq("tenant"), eq("device"), eq("client")))
                .thenReturn(ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body("BifroMQ 不可达"));

        assertThrows(BizException.class,
                () -> service.getSessionInfo("tenant", "device", "client"));
    }
}
