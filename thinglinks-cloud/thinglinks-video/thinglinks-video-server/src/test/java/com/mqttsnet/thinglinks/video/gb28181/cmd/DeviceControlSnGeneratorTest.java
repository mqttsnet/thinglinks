package com.mqttsnet.thinglinks.video.gb28181.cmd;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DeviceControlSnGeneratorTest {

    @Test
    void wrapsFromIntegerMaxValueBackToOneWithoutProducingZeroOrNegativeValues() {
        DeviceControlSnGenerator generator = new DeviceControlSnGenerator(Integer.MAX_VALUE - 1);

        assertEquals(Integer.MAX_VALUE, generator.next());
        assertEquals(1, generator.next());
        assertEquals(2, generator.next());
    }

    @Test
    void concurrentCallersReceiveUniquePositiveSequenceNumbers() throws Exception {
        DeviceControlSnGenerator generator = new DeviceControlSnGenerator();
        Set<Integer> values = ConcurrentHashMap.newKeySet();
        ExecutorService executor = Executors.newFixedThreadPool(8);

        try {
            IntStream.range(0, 10_000).forEach(ignored -> executor.execute(() -> {
                int value = generator.next();
                values.add(value);
            }));
        } finally {
            executor.shutdown();
            assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS));
        }

        assertEquals(10_000, values.size());
        assertTrue(values.stream().allMatch(value -> value > 0));
        assertEquals(10_000, new HashSet<>(values).size());
    }
}
