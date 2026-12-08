package com.mqttsnet.thinglinks.video.gb28181.session;

import com.mqttsnet.basic.cache.lock.DistributedLock;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.video.cache.TenantSipConfig;
import com.mqttsnet.thinglinks.video.config.UserSetting;
import com.mqttsnet.thinglinks.video.enumeration.stream.SsrcPrefixEnum;
import com.mqttsnet.thinglinks.video.gb28181.TenantSipConfigProvider;
import com.mqttsnet.thinglinks.video.gb28181.event.publisher.SsrcEventPublisher;
import com.mqttsnet.thinglinks.video.manager.ssrc.SsrcPoolManager;
import com.mqttsnet.thinglinks.video.manager.ssrc.SsrcTransactionManager;
import com.mqttsnet.thinglinks.video.service.stream.SsrcPoolService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OutboundSsrcPoolServiceTest {

    private static final long TENANT_ID = 61L;
    private static final String MEDIA = "zlm-a";

    @AfterEach
    void clearTenantContext() {
        ContextUtil.remove();
    }

    @Test
    void explicitDomainInitializationPassesOnlyTheValidatedFourDigitSuffix() {
        Fixture fixture = new Fixture();

        withTenant(TENANT_ID, () -> {
            fixture.service.initOutboundPool(MEDIA, "3402003401");
            return null;
        });

        verify(fixture.manager).ensureOutboundPool(MEDIA, "3401");
        assertEquals(2, SsrcPrefixEnum.values().length);
    }

    @Test
    void explicitDomainRejectsBlankShortAndNonAsciiNumericSuffixBeforeManagerAccess() {
        Fixture fixture = new Fixture();

        for (String invalidDomain : new String[]{
                null, "", "340200340", "34020034011", "中文00000001", "340200abcd", "340200٣٤٠١"}) {
            assertThrows(IllegalArgumentException.class,
                    () -> fixture.service.ensureOutboundPoolInitialized(MEDIA, invalidDomain));
        }

        verifyNoInteractions(fixture.manager);
    }

    @Test
    void explicitLeaseGenerationIsPartOfTheSsrcOwner() {
        Fixture fixture = new Fixture();
        when(fixture.manager.claimOutboundLease(
                MEDIA, "3401", "0", "7:lease-a8:call:a/b"))
                .thenReturn(new SsrcPoolManager.OutboundLeaseClaim(
                        TENANT_ID, MEDIA, "3401", "0340100001",
                        "7:lease-a8:call:a/b", 1L));

        String claimed = withTenant(TENANT_ID, () -> fixture.service.claimOutboundSsrc(
                MEDIA, "3402003401", SsrcPrefixEnum.PLAY, "lease-a", "call:a/b"));

        assertEquals("0340100001", claimed);
        verify(fixture.manager).claimOutboundLease(
                MEDIA, "3401", "0", "7:lease-a8:call:a/b");
    }

    @Test
    void exhaustionFailsClosedWithoutPublishingAReceiveDeviceEvent() {
        Fixture fixture = new Fixture();
        when(fixture.manager.claimOutboundLease(MEDIA, "3401", "1",
                "7:lease-a13:playback-call"))
                .thenReturn(null);

        assertThrows(BizException.class, () -> withTenant(TENANT_ID,
                () -> fixture.service.claimOutboundSsrc(
                        MEDIA, "3402003401", SsrcPrefixEnum.PLAYBACK,
                        "lease-a", "playback-call")));

        verifyNoInteractions(fixture.publisher);
    }

    @Test
    void releaseUsesTheSameCallIdOwnerAndPropagatesOwnerCasResult() {
        Fixture fixture = new Fixture();
        when(fixture.manager.releaseOutbound(MEDIA, "0340100001",
                "7:lease-a6:call-1"))
                .thenReturn(false);

        boolean released = withTenant(TENANT_ID,
                () -> fixture.service.releaseOutboundSsrc(
                        MEDIA, "0340100001", "lease-a", "call-1"));

        assertFalse(released);
        verify(fixture.manager).releaseOutbound(MEDIA, "0340100001",
                "7:lease-a6:call-1");
        verifyNoInteractions(fixture.publisher);
    }

    @Test
    void commitReleaseUsesTheSameOwnerAfterTheSessionCheckpoint() {
        Fixture fixture = new Fixture();
        when(fixture.manager.commitOutboundRelease(
                MEDIA, "0340100001", "7:lease-a6:call-1"))
                .thenReturn(true);

        boolean committed = withTenant(TENANT_ID,
                () -> fixture.service.commitOutboundSsrcRelease(
                        MEDIA, "0340100001", "lease-a", "call-1"));

        assertTrue(committed);
        verify(fixture.manager).commitOutboundRelease(
                MEDIA, "0340100001", "7:lease-a6:call-1");
    }

    @Test
    void repeatedEnsureDelegatesACompactSuffixSpecAndLeavesFastPathToManager() {
        Fixture fixture = new Fixture();

        withTenant(TENANT_ID, () -> {
            fixture.service.ensureOutboundPoolInitialized(MEDIA, "3402003401");
            fixture.service.ensureOutboundPoolInitialized(MEDIA, "4401003401");
            return null;
        });

        verify(fixture.manager, times(2)).ensureOutboundPool(MEDIA, "3401");
    }

    private static <T> T withTenant(long tenantId, Supplier<T> action) {
        ContextUtil.setTenantId(tenantId);
        try {
            return action.get();
        } finally {
            ContextUtil.remove();
        }
    }

    private static final class Fixture {
        private final SsrcPoolManager manager = mock(SsrcPoolManager.class);
        private final TenantSipConfigProvider sipConfigProvider = mock(TenantSipConfigProvider.class);
        private final SsrcEventPublisher publisher = mock(SsrcEventPublisher.class);
        private final SsrcPoolService service;

        private Fixture() {
            lenient().when(sipConfigProvider.resolve()).thenReturn(TenantSipConfig.builder()
                    .domain("3402003401")
                    .build());
            service = new SsrcPoolService(
                    manager,
                    mock(SsrcTransactionManager.class),
                    sipConfigProvider,
                    mock(UserSetting.class),
                    publisher,
                    mock(DistributedLock.class));
        }
    }
}
