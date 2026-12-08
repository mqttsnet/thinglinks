package com.mqttsnet.thinglinks.video.gb28181.event;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.mqttsnet.thinglinks.video.gb28181.event.publisher.StreamEventPublisher;
import com.mqttsnet.thinglinks.video.gb28181.event.source.StreamClosedEventSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class StreamClosedLoggingSafetyTest {

    @Test
    void publishingAStreamCloseNeverLogsTheRawCloseReason() {
        String secret = "sip:secret-user:secret-password@192.0.2.1";
        ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
        StreamEventPublisher publisher = new StreamEventPublisher(events);
        Logger logger = (Logger) LoggerFactory.getLogger(StreamEventPublisher.class);
        Level previous = logger.getLevel();
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        logger.setLevel(Level.DEBUG);
        try {
            publisher.publishStreamClosedEvent(StreamClosedEventSource.builder()
                    .tenantId(41L)
                    .deviceIdentification("device-1")
                    .channelIdentification("channel-1")
                    .closeReason(secret)
                    .build());

            String logs = appender.list.stream().map(ILoggingEvent::getFormattedMessage)
                    .reduce("", (left, right) -> left + '\n' + right);
            assertFalse(logs.contains(secret), logs);
            verify(events).publishEvent(any(StreamClosedEvent.class));
        } finally {
            logger.setLevel(previous);
            logger.detachAppender(appender);
            appender.stop();
        }
    }
}
