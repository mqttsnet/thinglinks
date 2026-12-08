package com.mqttsnet.thinglinks.generator.controller;

import org.junit.jupiter.api.Test;
import org.springframework.web.bind.annotation.PostMapping;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertFalse;

class DefGenProjectControllerTest {

    @Test
    void doesNotExposeJvmSystemProperties() {
        boolean exposesSystemProperties = Arrays.stream(DefGenProjectController.class.getDeclaredMethods())
                .map(method -> method.getAnnotation(PostMapping.class))
                .anyMatch(this::mapsSystemPropertiesEndpoint);

        assertFalse(exposesSystemProperties);
    }

    private boolean mapsSystemPropertiesEndpoint(PostMapping mapping) {
        return mapping != null && (Arrays.asList(mapping.value()).contains("/anno/getProperties")
                || Arrays.asList(mapping.path()).contains("/anno/getProperties"));
    }
}
