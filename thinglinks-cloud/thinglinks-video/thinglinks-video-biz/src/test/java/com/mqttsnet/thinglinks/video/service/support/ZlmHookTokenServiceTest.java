package com.mqttsnet.thinglinks.video.service.support;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.mqttsnet.thinglinks.common.aspect.LampLogAspect;
import com.mqttsnet.thinglinks.common.properties.SystemProperties;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.reflect.MethodSignature;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ZlmHookTokenServiceTest {

    @Test
    void lampAspectNeverRecordsSecretTokenArgumentsDerivedResultsOrSensitiveExceptionText() throws Throwable {
        String secret = "zlm-secret-must-not-log";
        String hookToken = "a".repeat(64);
        String derivedToken = "b".repeat(64);
        SystemProperties properties = new SystemProperties();
        properties.setRecordLampArgs(true);
        properties.setRecordLampResult(true);
        LampLogAspect aspect = new LampLogAspect(properties);
        ProceedingJoinPoint success = tokenJoinPoint("verify",
                new Object[]{secret, "zlm-main@41", hookToken}, derivedToken);
        ProceedingJoinPoint failure = tokenJoinPoint("verify",
                new Object[]{secret, "zlm-main@41", hookToken}, null);
        when(failure.proceed()).thenThrow(new IllegalStateException(
                "secret=" + secret + " hookToken=" + hookToken));
        Logger logger = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            assertEquals(derivedToken, aspect.invoke(success));
            assertThrows(IllegalStateException.class, () -> aspect.invoke(failure));
            String logs = formattedLogs(appender);
            assertFalse(logs.contains(secret), logs);
            assertFalse(logs.contains(hookToken), logs);
            assertFalse(logs.contains(derivedToken), logs);
            assertTrue(logs.contains("ZlmHookTokenService"), logs);
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }
    }

    @Test
    void derivesTheStandardHmacSha256VectorAsLowercaseHex() {
        ZlmHookTokenService service = new ZlmHookTokenService();

        assertEquals("f7bc83f430538424b13298e6aa6fb143ef4d59a14946175997479dbc2d1a3cd8",
                service.deriveToken("key", "The quick brown fox jumps over the lazy dog"));
    }

    @Test
    void derivesUnicodeSecretAndMediaIdentificationUsingUtf8() {
        ZlmHookTokenService service = new ZlmHookTokenService();

        assertEquals("a216ffb0a69318eceeb0ed7a609138f06c7e0242953cf03aec8c896bd65a3f87",
                service.deriveToken("密钥🔐", "媒体节点-北京"));
    }

    @Test
    void deriveRejectsBlankSecretOrMediaIdentification() {
        ZlmHookTokenService service = new ZlmHookTokenService();

        assertThrows(IllegalArgumentException.class, () -> service.deriveToken(null, "zlm-a"));
        assertThrows(IllegalArgumentException.class, () -> service.deriveToken(" ", "zlm-a"));
        assertThrows(IllegalArgumentException.class, () -> service.deriveToken("secret", null));
        assertThrows(IllegalArgumentException.class, () -> service.deriveToken("secret", " "));
    }

    @Test
    void strictHexValidationHappensBeforeTheConstantTimeByteComparator() {
        AtomicInteger comparisons = new AtomicInteger();
        ZlmHookTokenService service = new ZlmHookTokenService((expected, presented) -> {
            comparisons.incrementAndGet();
            assertEquals(32, expected.length);
            assertEquals(32, presented.length);
            return java.security.MessageDigest.isEqual(expected, presented);
        });
        String valid = service.deriveToken("secret", "zlm-a");

        assertTrue(service.matchesExpectedToken(valid, valid));
        assertEquals(1, comparisons.get());

        for (String malformed : new String[]{
                null,
                "",
                valid.substring(1),
                valid + "0",
                valid.toUpperCase(java.util.Locale.ROOT),
                "g" + valid.substring(1)}) {
            assertFalse(service.matchesExpectedToken(valid, malformed));
        }
        assertFalse(service.matchesExpectedToken("bad", valid));
        assertEquals(1, comparisons.get(), "malformed values must never reach byte comparison");
    }

    @Test
    void verifyDerivesThenUsesTheSameStrictConstantTimeComparisonPath() {
        ZlmHookTokenService service = new ZlmHookTokenService();
        String expected = service.deriveToken("secret", "zlm-a");

        assertTrue(service.verify("secret", "zlm-a", expected));
        assertFalse(service.verify("secret", "zlm-b", expected));
        assertFalse(service.verify("secret", "zlm-a", expected.toUpperCase(java.util.Locale.ROOT)));
    }

    @Test
    void derivesAOneWayVerifierAndComparesHashedPresentedTokensInConstantTime() {
        AtomicInteger comparisons = new AtomicInteger();
        ZlmHookTokenService service = new ZlmHookTokenService((expected, presented) -> {
            comparisons.incrementAndGet();
            assertEquals(32, expected.length);
            assertEquals(32, presented.length);
            return java.security.MessageDigest.isEqual(expected, presented);
        });
        String token = service.deriveToken(
                "key", "The quick brown fox jumps over the lazy dog");
        String verifier = service.deriveVerifier(token);

        assertEquals("d010b72d53b9df82eb7f283848540d6ecda9073106e2d8ef5b90252564e0ab98",
                verifier);
        assertFalse(verifier.equals(token));
        assertTrue(service.matchesVerifier(verifier, token));
        assertFalse(service.matchesVerifier(verifier,
                "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"));
        assertFalse(service.matchesVerifier("bad", token));
        assertFalse(service.matchesVerifier(verifier, token.toUpperCase(java.util.Locale.ROOT)));
        assertEquals(2, comparisons.get(),
                "only canonical verifier/token pairs may reach the constant-time comparator");
    }

    private static ProceedingJoinPoint tokenJoinPoint(String methodName, Object[] args,
                                                       Object result) throws Throwable {
        ProceedingJoinPoint joinPoint = mock(ProceedingJoinPoint.class);
        MethodSignature signature = mock(MethodSignature.class);
        when(joinPoint.getSignature()).thenReturn(signature);
        when(signature.getDeclaringType()).thenReturn(ZlmHookTokenService.class);
        when(signature.getName()).thenReturn(methodName);
        when(signature.getParameterTypes()).thenReturn(new Class<?>[]{
                String.class, String.class, String.class});
        when(joinPoint.getArgs()).thenReturn(args);
        when(joinPoint.proceed()).thenReturn(result);
        return joinPoint;
    }

    private static String formattedLogs(ListAppender<ILoggingEvent> appender) {
        return appender.list.stream()
                .map(ILoggingEvent::getFormattedMessage)
                .reduce("", (left, right) -> left + "\n" + right);
    }
}
