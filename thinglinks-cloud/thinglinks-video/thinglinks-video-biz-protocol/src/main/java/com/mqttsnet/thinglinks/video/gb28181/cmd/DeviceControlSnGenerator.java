package com.mqttsnet.thinglinks.video.gb28181.cmd;

import org.springframework.stereotype.Component;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * Process-wide sequence generator shared by every {@code DeviceControl} producer.
 * Values are always positive and wrap from {@link Integer#MAX_VALUE} to {@code 1}.
 */
@Component
public class DeviceControlSnGenerator {

    private final AtomicInteger sequence;

    public DeviceControlSnGenerator() {
        this(0);
    }

    DeviceControlSnGenerator(int initialValue) {
        if (initialValue < 0) {
            throw new IllegalArgumentException("initialValue must not be negative");
        }
        this.sequence = new AtomicInteger(initialValue);
    }

    public int next() {
        return sequence.updateAndGet(current ->
                current == Integer.MAX_VALUE ? 1 : current + 1);
    }
}
