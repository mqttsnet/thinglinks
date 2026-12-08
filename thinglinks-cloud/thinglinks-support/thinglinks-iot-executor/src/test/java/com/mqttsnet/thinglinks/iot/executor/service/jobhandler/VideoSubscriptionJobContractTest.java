package com.mqttsnet.thinglinks.iot.executor.service.jobhandler;

import com.xxl.job.core.handler.annotation.XxlJob;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VideoSubscriptionJobContractTest {

    @Test
    void ninthVideoJobUsesFrozenHandlerName() throws Exception {
        XxlJob annotation = VideoJob.class
                .getMethod("refreshDeviceSubscriptionJobHandler")
                .getAnnotation(XxlJob.class);

        assertEquals("refreshDeviceSubscriptionJobHandler", annotation.value());
    }

    @Test
    void executorDependsOnCloudFacadeWithoutDirectProtocolDependency() throws Exception {
        String pom = Files.readString(Path.of("pom.xml").toAbsolutePath());

        assertTrue(pom.contains("<artifactId>thinglinks-video-cloud-impl</artifactId>"));
        assertFalse(pom.contains("<artifactId>thinglinks-video-biz-protocol</artifactId>"));

        ClassLoader loader = Thread.currentThread().getContextClassLoader();
        assertNotNull(Class.forName(
                "com.mqttsnet.thinglinks.video.facade.impl.RemoteVideoSubscriptionOpenInnerFacadeImpl",
                false, loader));
        assertThrows(ClassNotFoundException.class, () -> Class.forName(
                "com.mqttsnet.thinglinks.video.gb28181.cmd.SubscribeCommander", false, loader));
    }
}
