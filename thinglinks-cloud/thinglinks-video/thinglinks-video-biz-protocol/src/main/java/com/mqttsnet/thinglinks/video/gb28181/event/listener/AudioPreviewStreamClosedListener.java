package com.mqttsnet.thinglinks.video.gb28181.event.listener;

import com.mqttsnet.thinglinks.video.gb28181.event.StreamClosedEvent;
import com.mqttsnet.thinglinks.video.gb28181.service.talk.PreviewStreamClosedService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.util.Objects;

/** Dedicated audio cleanup consumer for exact preview stream-close events. */
@Slf4j
@Component
public class AudioPreviewStreamClosedListener {

    private final PreviewStreamClosedService service;

    public AudioPreviewStreamClosedListener(PreviewStreamClosedService service) {
        this.service = Objects.requireNonNull(service, "service");
    }

    @EventListener
    @Order(Ordered.HIGHEST_PRECEDENCE)
    public void onStreamClosed(StreamClosedEvent event) {
        if (event == null) return;
        try {
            service.handle(event.getEventSource());
        } catch (RuntimeException unavailable) {
            log.warn("audio preview-close routing failed closed; errorType={}",
                    unavailable.getClass().getName());
        }
    }
}
