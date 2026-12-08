package com.mqttsnet.thinglinks.video.gb28181;

import com.mqttsnet.thinglinks.video.config.UserSetting;
import com.mqttsnet.thinglinks.video.config.gb28181.DefaultProperties;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SipInboundSizeConfigurationTest {

    private static final String NIST_MAX_MESSAGE_SIZE = "gov.nist.javax.sip.MAX_MESSAGE_SIZE";

    @Test
    void defaultSipStackPropertiesCapInboundMessagesAtOneMebibyte() {
        Properties properties = DefaultProperties.getProperties("size-test", false, true);

        assertEquals("1048576", properties.getProperty(NIST_MAX_MESSAGE_SIZE));
    }

    @Test
    void configuredSipStackLimitIsPropagatedAndValidated() {
        int twoMebibytes = 2 * 1024 * 1024;

        Properties properties = DefaultProperties.getProperties("size-test", false, true, twoMebibytes);

        assertEquals(String.valueOf(twoMebibytes), properties.getProperty(NIST_MAX_MESSAGE_SIZE));
        assertThrows(IllegalArgumentException.class,
                () -> DefaultProperties.getProperties("size-test", false, true, 512 * 1024 - 1));
        assertThrows(IllegalArgumentException.class,
                () -> DefaultProperties.getProperties("size-test", false, true, 4 * 1024 * 1024 + 1));
        assertDoesNotThrow(
                () -> DefaultProperties.getProperties("size-test", false, true, 512 * 1024));
        assertDoesNotThrow(
                () -> DefaultProperties.getProperties("size-test", false, true, 4 * 1024 * 1024));
    }

    @Test
    void userSettingRejectsInvalidStackAndMessageBodyLimitsAtStartup() {
        UserSetting invalidStack = new UserSetting();
        invalidStack.setSipStackMaxMessageSizeBytes(512 * 1024 - 1);
        assertThrows(IllegalStateException.class, invalidStack::afterPropertiesSet);

        UserSetting invalidBody = new UserSetting();
        invalidBody.setSipMessageBodyMaxSizeBytes(0);
        assertThrows(IllegalStateException.class, invalidBody::afterPropertiesSet);

        UserSetting bodyOverStack = new UserSetting();
        bodyOverStack.setSipStackMaxMessageSizeBytes(512 * 1024);
        bodyOverStack.setSipMessageBodyMaxSizeBytes(512 * 1024 + 1);
        assertThrows(IllegalStateException.class, bodyOverStack::afterPropertiesSet);
    }

    @Test
    void newValidationDoesNotChangeLegacyInvalidBindingPolicyForOtherUserSettings() {
        ConfigurationProperties annotation = UserSetting.class.getAnnotation(ConfigurationProperties.class);

        assertTrue(annotation.ignoreInvalidFields());
    }

    @Test
    void userSettingAllowsBodyLimitAtStackLimitAndOrderIndependentBinding() {
        UserSetting setting = new UserSetting();
        setting.setSipMessageBodyMaxSizeBytes(2 * 1024 * 1024);
        setting.setSipStackMaxMessageSizeBytes(2 * 1024 * 1024);

        assertDoesNotThrow(setting::afterPropertiesSet);
    }

    @Test
    void invalidBoundSizeConfigurationFailsApplicationContextStartup() {
        ApplicationContextRunner contextRunner = new ApplicationContextRunner()
                .withUserConfiguration(TestConfiguration.class)
                .withPropertyValues(
                        "sip.user-settings.sip-stack-max-message-size-bytes=524288",
                        "sip.user-settings.sip-message-body-max-size-bytes=524289");

        contextRunner.run(context -> assertNotNull(context.getStartupFailure()));
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(UserSetting.class)
    static class TestConfiguration {
    }
}
