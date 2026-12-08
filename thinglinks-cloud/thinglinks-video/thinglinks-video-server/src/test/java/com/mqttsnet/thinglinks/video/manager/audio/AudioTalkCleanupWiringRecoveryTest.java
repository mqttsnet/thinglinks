package com.mqttsnet.thinglinks.video.manager.audio;

import java.util.List;
import com.mqttsnet.thinglinks.video.service.stream.talk.TalkMediaStarterRegistry;
import com.mqttsnet.thinglinks.video.service.stream.talk.TalkProtocolStrategyRegistry;
import com.mqttsnet.thinglinks.video.service.stream.talk.Gb28181TalkStrategy;
import com.mqttsnet.thinglinks.video.service.device.VideoChannelService;
import com.mqttsnet.thinglinks.video.gb28181.cmd.BroadcastCommander;
import com.mqttsnet.thinglinks.video.gb28181.session.InviteSessionService;
import com.mqttsnet.thinglinks.video.service.media.VideoMediaServerService;
import com.mqttsnet.thinglinks.video.media.common.MediaNodeServiceFactory;
import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolVersionResolver;
import com.mqttsnet.basic.cache.lock.DistributedLock;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.common.cache.video.audio.AudioBroadcastSessionCacheKeyBuilder;
import com.mqttsnet.thinglinks.video.cache.TenantSipConfig;
import com.mqttsnet.thinglinks.video.cache.TenantSipConfigCacheVO;
import com.mqttsnet.thinglinks.video.cache.TenantSipConfigHolder;
import com.mqttsnet.thinglinks.video.config.gb28181.SipConfig;
import com.mqttsnet.thinglinks.video.dto.gb28181.audio.AudioBroadcastSession;
import com.mqttsnet.thinglinks.video.gb28181.SipLayer;
import com.mqttsnet.thinglinks.video.gb28181.TenantSipConfigProvider;
import com.mqttsnet.thinglinks.video.gb28181.service.cascade.OutboundRtpSessionService;
import com.mqttsnet.thinglinks.video.gb28181.service.talk.AudioTalkCleanupDispatcher;
import com.mqttsnet.thinglinks.video.gb28181.service.talk.AudioTalkCleanupService;
import com.mqttsnet.thinglinks.video.gb28181.service.talk.AudioTalkCleanupDispatcher;
import com.mqttsnet.thinglinks.video.gb28181.service.talk.AudioTalkMediaRecoveryService;
import com.mqttsnet.thinglinks.video.gb28181.service.talk.AudioTalkSenderProbe;
import com.mqttsnet.thinglinks.video.gb28181.service.talk.AudioTalkStoppedHookService;
import com.mqttsnet.thinglinks.video.gb28181.service.talk.TalkByeRequestValidator;
import com.mqttsnet.thinglinks.video.gb28181.cmd.BroadcastCommander;
import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolVersionResolver;
import com.mqttsnet.thinglinks.video.gb28181.session.InviteSessionService;
import com.mqttsnet.thinglinks.video.service.stream.StreamInfoService;
import com.mqttsnet.thinglinks.video.gb28181.transmit.observer.SIPProcessorObserver;
import com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl.ByeRequestProcessor;
import com.mqttsnet.thinglinks.video.service.device.VideoChannelService;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceService;
import com.mqttsnet.thinglinks.video.service.media.VideoMediaServerService;
import com.mqttsnet.thinglinks.video.service.stream.PlayService;
import com.mqttsnet.thinglinks.video.service.stream.BroadcastService;
import com.mqttsnet.thinglinks.video.media.common.MediaNodeServiceFactory;
import com.mqttsnet.thinglinks.video.media.common.MediaNodeService;
import com.mqttsnet.thinglinks.video.startup.AudioBroadcastReconciler;
import gov.nist.javax.sip.message.SIPRequest;
import gov.nist.javax.sip.message.SIPResponse;
import gov.nist.javax.sip.parser.StringMsgParser;
import gov.nist.javax.sip.stack.MessageChannel;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.MDC;
import org.springframework.test.util.ReflectionTestUtils;

import javax.sip.RequestEvent;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Cross-layer recovery proof for an applied-but-response-unknown remote BYE claim. */
@ExtendWith(MockitoExtension.class)
class AudioTalkCleanupWiringRecoveryTest {

    private static final long TENANT = 41L;
    private static final long ORG = 4100L;
    private static final String LOCAL_SIP_ID = "34020000002000000001";

    @AfterEach
    void clearContext() {
        ContextUtil.remove();
        TenantSipConfigHolder.remove();
        MDC.clear();
    }

    @Test
    void broadcastStopAcceptsDurableTerminalSnapshotWhenNextProjectionReadFails() {
        AudioBroadcastManagerTest.InMemoryAudioStore store =
                new AudioBroadcastManagerTest.InMemoryAudioStore();
        AudioBroadcastManager manager = AudioBroadcastManagerTest.manager(store);
        ContextUtil.setTenantId(TENANT);
        ContextUtil.setCurrentCompanyId(ORG);
        ContextUtil.setCurrentDeptId(ORG);
        AudioBroadcastSession candidate = AudioBroadcastManagerTest.durableSession(
                "authoritative-stop-wiring", "stop-device", "stop-channel", 995L);
        AudioBroadcastManager.ResourceBinding binding =
                AudioBroadcastManagerTest.resourceBinding(candidate, false);
        assertTrue(manager.tryCreateRecoverableSession(candidate, "stop-wiring-token")
                .created());
        assertEquals(AudioBroadcastManager.ResourceBindStatus.BOUND,
                manager.bindInviteResources(candidate.getSessionId(),
                        candidate.getDeviceIdentification(), candidate.getChannelIdentification(),
                        binding).status());
        AudioTalkCleanupDispatcher dispatcher = mock(AudioTalkCleanupDispatcher.class);
        when(dispatcher.submit(any())).thenReturn(true);
        // 停止路径的收尾在国标策略里，注册表必须真有它，否则挂断指令没人发
        Gb28181TalkStrategy gb28181TalkStrategy = new Gb28181TalkStrategy(
                mock(VideoDeviceService.class), mock(VideoChannelService.class),
                mock(BroadcastCommander.class), mock(InviteSessionService.class),
                mock(StreamInfoService.class), mock(VideoMediaServerService.class),
                mock(MediaNodeServiceFactory.class), mock(GbProtocolVersionResolver.class),
                dispatcher);
        BroadcastService service = new BroadcastService(
                mock(VideoDeviceService.class), mock(StreamInfoService.class), manager,
                new TalkProtocolStrategyRegistry(mock(VideoDeviceService.class),
                        List.of(gb28181TalkStrategy)));
        String sessionKey = AudioBroadcastSessionCacheKeyBuilder
                .buildSession(TENANT, candidate.getSessionId()).getKey();
        store.failObjectReadAfterSessionCasOnCall(sessionKey, 3);

        assertTrue(service.stopBroadcast(candidate.getSessionId(),
                candidate.getDeviceIdentification(), candidate.getChannelIdentification()));

        verify(dispatcher).submit(new AudioTalkCleanupService.CleanupCommand(
                candidate.getSessionId(), binding.inviteCallId(), true, false));
        assertNull(manager.getSession(candidate.getSessionId()),
                "the injected post-persistence projection read must fail after acceptance");
        AudioBroadcastSession recovery = manager.getRecovery(TENANT, candidate.getSessionId());
        assertEquals(AudioBroadcastSession.STAGE_TERMINAL, recovery.getLifecycleStage());
        assertEquals(AudioBroadcastSession.RESOURCE_STAGE_STOPPING,
                recovery.getResourceStage());
    }

    @Test
    void appliedThenTimeoutRemoteClaimConvergesThroughDueCleanupWithoutLocalBye() throws Exception {
        AudioBroadcastManagerTest.InMemoryAudioStore store =
                new AudioBroadcastManagerTest.InMemoryAudioStore();
        AudioBroadcastManager manager = AudioBroadcastManagerTest.manager(store);
        ContextUtil.setTenantId(TENANT);
        ContextUtil.setCurrentCompanyId(ORG);
        ContextUtil.setCurrentDeptId(ORG);
        AudioBroadcastSession candidate = AudioBroadcastManagerTest.durableSession(
                "remote-bye-recovery-chain", "34020000001370000001",
                "34020000001370000002", 996L);
        AudioBroadcastManager.ResourceBinding binding =
                AudioBroadcastManagerTest.resourceBinding(candidate, false);
        assertTrue(manager.tryCreateRecoverableSession(candidate, "remote-bye-chain-token")
                .created());
        assertEquals(AudioBroadcastManager.ResourceBindStatus.BOUND,
                manager.bindInviteResources(candidate.getSessionId(),
                        candidate.getDeviceIdentification(), candidate.getChannelIdentification(),
                        binding).status());

        InviteSessionService inviteSessions = mock(InviteSessionService.class);
        VideoChannelService channels = mock(VideoChannelService.class);
        PlayService plays = mock(PlayService.class);
        OutboundRtpSessionService outbound = mock(OutboundRtpSessionService.class);
        AudioTalkCleanupDispatcher dispatcher = mock(AudioTalkCleanupDispatcher.class);
        ByeRequestProcessor processor = spy(new ByeRequestProcessor(
                mock(SIPProcessorObserver.class), inviteSessions, channels, plays, outbound,
                manager, new TalkByeRequestValidator(), dispatcher));
        installTenantRouting(processor);
        AtomicInteger finalResponses = new AtomicInteger();
        lenient().doAnswer(invocation -> {
            finalResponses.incrementAndGet();
            return mock(SIPResponse.class);
        }).when(processor).responseAck(any(SIPRequest.class), anyInt());
        lenient().doAnswer(invocation -> {
            finalResponses.incrementAndGet();
            return mock(SIPResponse.class);
        }).when(processor).responseAck(any(SIPRequest.class), anyInt(), anyString());
        SIPRequest request = remoteByeRequest(binding, 18L);
        String sessionKey = AudioBroadcastSessionCacheKeyBuilder
                .buildSession(TENANT, candidate.getSessionId()).getKey();
        store.failNextSessionCasAfterWrite(sessionKey);

        processor.process(event(request));

        assertEquals(0, finalResponses.get());
        verifyNoInteractions(dispatcher, inviteSessions, channels, plays, outbound);
        AudioBroadcastSession stopping = manager.getRecovery(TENANT, candidate.getSessionId());
        assertEquals(AudioBroadcastSession.STAGE_TERMINAL, stopping.getLifecycleStage());
        assertEquals(AudioBroadcastSession.RESOURCE_STAGE_STOPPING,
                stopping.getResourceStage());
        assertEquals(18L, stopping.getRemoteDialogCseq());
        store.advance(Duration.ofSeconds(61));

        AudioTalkCleanupService cleanup = mock(AudioTalkCleanupService.class);
        doAnswer(invocation -> {
            AudioTalkCleanupService.CleanupCommand command = invocation.getArgument(0);
            assertFalse(command.notifyDevice());
            assertFalse(command.senderAlreadyStopped());
            for (AudioBroadcastManager.ResourceCleanupCheckpoint checkpoint :
                    AudioBroadcastManager.ResourceCleanupCheckpoint.values()) {
                AudioBroadcastManager.DurableCleanupCheckpointOutcome applied =
                        manager.advanceResourceCleanupDurably(
                                command.sessionId(), command.inviteCallId(), checkpoint);
                assertTrue(applied == AudioBroadcastManager.DurableCleanupCheckpointOutcome.APPLIED
                        || applied == AudioBroadcastManager.DurableCleanupCheckpointOutcome.ALREADY_APPLIED);
            }
            return AudioTalkCleanupService.CleanupOutcome.COMPLETE;
        }).when(cleanup).cleanup(any());
        TenantSipConfigProvider reconcilerSip = mock(TenantSipConfigProvider.class);
        when(reconcilerSip.resolve()).thenReturn(TenantSipConfig.builder()
                .sipId(LOCAL_SIP_ID).domain("3402000000")
                .host("192.0.2.20").port(5060).build());
        AudioBroadcastReconciler reconciler = new AudioBroadcastReconciler(
                manager, reconcilerSip, cleanup,
                mock(AudioTalkCleanupDispatcher.class),
                mock(AudioTalkMediaRecoveryService.class), Runnable::run,
                alwaysAcquiringLock(), new TalkMediaStarterRegistry(List.of()));

        reconciler.trigger();

        verify(cleanup).cleanup(new AudioTalkCleanupService.CleanupCommand(
                candidate.getSessionId(), binding.inviteCallId(), false, false));
        AudioBroadcastSession released = manager.getRecovery(TENANT, candidate.getSessionId());
        assertEquals(AudioBroadcastSession.RESOURCE_STAGE_RELEASED,
                released.getResourceStage());
        assertEquals(1, manager.listDueForTenant(TENANT, 64).size(),
                "the cleanup round must leave the original due member for a fresh reread");

        reconciler.trigger();

        assertNull(manager.getRecovery(TENANT, candidate.getSessionId()));
        verify(cleanup, never()).cleanup(new AudioTalkCleanupService.CleanupCommand(
                candidate.getSessionId(), binding.inviteCallId(), true, false));
    }

    @Test
    void rejectedStoppedHookCleanupRetainsAlreadyStoppedHintAcrossRestart() {
        AudioBroadcastManagerTest.InMemoryAudioStore store =
                new AudioBroadcastManagerTest.InMemoryAudioStore();
        AudioBroadcastManager manager = AudioBroadcastManagerTest.manager(store);
        ContextUtil.setTenantId(TENANT);
        ContextUtil.setCurrentCompanyId(ORG);
        ContextUtil.setCurrentDeptId(ORG);
        AudioBroadcastSession candidate = AudioBroadcastManagerTest.durableSession(
                "stopped-hook-restart", "stopped-hook-device",
                "stopped-hook-channel", 997L);
        AudioBroadcastManager.ResourceBinding binding =
                AudioBroadcastManagerTest.resourceBinding(candidate, false);
        assertTrue(manager.tryCreateRecoverableSession(
                candidate, "stopped-hook-token").created());
        assertEquals(AudioBroadcastManager.ResourceBindStatus.BOUND,
                manager.bindInviteResources(candidate.getSessionId(),
                        candidate.getDeviceIdentification(),
                        candidate.getChannelIdentification(), binding).status());
        assertFalse(manager.markDeviceReadyForDialog(
                candidate.getSessionId(), binding.inviteCallId(), false).shouldStartRtp());
        assertTrue(manager.authorizeTalkPublish(
                candidate.getSessionId(), "stopped-hook-token",
                candidate.getMediaIdentification(), candidate.getApp(),
                candidate.getStream()).shouldStartRtp());
        AudioBroadcastSession starting = manager.getSession(candidate.getSessionId());
        assertTrue(manager.markRtpStartedSuccess(candidate.getSessionId(),
                starting.getStartAttemptId(), "2026-08-30T10:00:00Z"));

        AudioTalkCleanupDispatcher rejected = mock(AudioTalkCleanupDispatcher.class);
        when(rejected.submit(any())).thenReturn(false);
        AudioTalkSenderProbe probe = mock(AudioTalkSenderProbe.class);
        when(probe.probe(any()))
                .thenReturn(MediaNodeService.OutboundSenderState.ABSENT);
        AudioTalkStoppedHookService hook = new AudioTalkStoppedHookService(
                manager, rejected, probe);

        assertEquals(AudioTalkStoppedHookService.HandlingResult.PENDING,
                hook.handle(candidate.getMediaIdentification(), binding.ssrc(),
                        candidate.getApp(), candidate.getStream()));
        AudioBroadcastSession terminal = manager.getRecovery(
                TENANT, candidate.getSessionId());
        assertTrue(terminal.isCleanupSenderAlreadyStopped());
        store.advance(Duration.ofSeconds(61));

        AudioTalkCleanupService cleanup = mock(AudioTalkCleanupService.class);
        when(cleanup.cleanup(any())).thenReturn(
                AudioTalkCleanupService.CleanupOutcome.PENDING);
        TenantSipConfigProvider reconcilerSip = mock(TenantSipConfigProvider.class);
        when(reconcilerSip.resolve()).thenReturn(TenantSipConfig.builder()
                .sipId(LOCAL_SIP_ID).domain("3402000000")
                .host("192.0.2.20").port(5060).build());
        AudioBroadcastReconciler restarted = new AudioBroadcastReconciler(
                manager, reconcilerSip, cleanup,
                mock(AudioTalkCleanupDispatcher.class),
                mock(AudioTalkMediaRecoveryService.class), Runnable::run,
                alwaysAcquiringLock(), new TalkMediaStarterRegistry(List.of()));

        restarted.trigger();

        AudioTalkCleanupService.CleanupCommand durableCommand =
                new AudioTalkCleanupService.CleanupCommand(
                        candidate.getSessionId(), binding.inviteCallId(), true, true);
        verify(rejected).submit(durableCommand);
        verify(cleanup).cleanup(durableCommand);
    }

    @Test
    void delayedOldHookCannotTerminateAReplacementReusingTheExactSenderTuple() {
        AudioBroadcastManagerTest.InMemoryAudioStore store =
                new AudioBroadcastManagerTest.InMemoryAudioStore();
        AudioBroadcastManager manager = AudioBroadcastManagerTest.manager(store);
        ContextUtil.setTenantId(TENANT);
        ContextUtil.setCurrentCompanyId(ORG);
        ContextUtil.setCurrentDeptId(ORG);
        AudioBroadcastSession first = AudioBroadcastManagerTest.durableSession(
                "hook-aba-first", "hook-aba-device", "hook-aba-channel", 998L);
        AudioBroadcastManager.ResourceBinding firstBinding =
                AudioBroadcastManagerTest.resourceBinding(first, false);
        assertTrue(manager.tryCreateRecoverableSession(first, "hook-aba-token-1").created());
        assertEquals(AudioBroadcastManager.ResourceBindStatus.BOUND,
                manager.bindInviteResources(first.getSessionId(),
                        first.getDeviceIdentification(), first.getChannelIdentification(),
                        firstBinding).status());
        assertTrue(manager.markFailed(first.getSessionId(), "109002003", "old stopped"));
        for (AudioBroadcastManager.ResourceCleanupCheckpoint checkpoint :
                AudioBroadcastManager.ResourceCleanupCheckpoint.values()) {
            assertTrue(manager.advanceResourceCleanup(
                    first.getSessionId(), firstBinding.inviteCallId(), checkpoint));
        }
        store.advance(Duration.ofSeconds(61));
        assertTrue(manager.completeRecovery(manager.listDueForTenant(TENANT, 64).getFirst()));

        AudioBroadcastSession replacement = AudioBroadcastManagerTest.durableSession(
                "hook-aba-replacement", first.getDeviceIdentification(),
                first.getChannelIdentification(), 999L);
        assertTrue(manager.tryCreateRecoverableSession(
                replacement, "hook-aba-token-2").created());
        AudioBroadcastManager.ResourceBinding replacementBinding = withSenderSsrc(
                AudioBroadcastManagerTest.resourceBinding(replacement, false),
                firstBinding.ssrc());
        assertEquals(AudioBroadcastManager.ResourceBindStatus.BOUND,
                manager.bindInviteResources(replacement.getSessionId(),
                        replacement.getDeviceIdentification(), replacement.getChannelIdentification(),
                        replacementBinding).status());

        AudioTalkCleanupDispatcher dispatcher = mock(AudioTalkCleanupDispatcher.class);
        AudioTalkSenderProbe senderProbe = mock(AudioTalkSenderProbe.class);
        AudioTalkStoppedHookService hook = new AudioTalkStoppedHookService(
                manager, dispatcher, senderProbe);
        assertEquals(AudioTalkStoppedHookService.HandlingResult.PENDING,
                hook.handle(replacement.getMediaIdentification(), replacementBinding.ssrc(),
                        replacement.getApp(), replacement.getStream()));
        assertEquals(com.mqttsnet.thinglinks.video.enumeration.gb28181
                .AudioBroadcastCatchStatusEnum.Ready,
                manager.getSession(replacement.getSessionId()).getStatus());
        verifyNoInteractions(senderProbe, dispatcher);

        AudioBroadcastSession starting = manager.getSession(replacement.getSessionId());
        starting.setStatus(com.mqttsnet.thinglinks.video.enumeration.gb28181
                .AudioBroadcastCatchStatusEnum.Starting);
        starting.setPublishReady(true);
        starting.setDeviceReady(true);
        starting.setRtpStarted(true);
        starting.setStartAttemptId("replacement-start-attempt");
        starting.setResourceStage(AudioBroadcastSession.RESOURCE_STAGE_STARTING);
        manager.saveWaitingSession(starting);
        AudioBroadcastSession persistedStarting = manager.getSession(replacement.getSessionId());
        long startingStateVersion = persistedStarting.getStateVersion();

        assertEquals(AudioTalkStoppedHookService.HandlingResult.PENDING,
                hook.handle(replacement.getMediaIdentification(), replacementBinding.ssrc(),
                        replacement.getApp(), replacement.getStream()));
        AudioBroadcastSession retainedStarting = manager.getSession(replacement.getSessionId());
        assertEquals(replacement.getSessionId(), retainedStarting.getSessionId());
        assertEquals(startingStateVersion, retainedStarting.getStateVersion());
        assertEquals(com.mqttsnet.thinglinks.video.enumeration.gb28181
                .AudioBroadcastCatchStatusEnum.Starting, retainedStarting.getStatus());
        assertEquals(AudioBroadcastSession.STAGE_STARTING,
                retainedStarting.getLifecycleStage());
        assertEquals(AudioBroadcastSession.RESOURCE_STAGE_STARTING,
                retainedStarting.getResourceStage());
        verifyNoInteractions(senderProbe, dispatcher);

        AudioBroadcastSession active = AudioBroadcastManager.copySession(retainedStarting);
        active.setStatus(com.mqttsnet.thinglinks.video.enumeration.gb28181
                .AudioBroadcastCatchStatusEnum.Ok);
        active.setConnectedAt("2026-08-30T10:00:00Z");
        active.setResourceStage(AudioBroadcastSession.RESOURCE_STAGE_ACTIVE);
        manager.saveActiveSession(active);
        when(senderProbe.probe(any()))
                .thenReturn(MediaNodeService.OutboundSenderState.ACTIVE);

        assertEquals(AudioTalkStoppedHookService.HandlingResult.HANDLED,
                hook.handle(replacement.getMediaIdentification(), replacementBinding.ssrc(),
                        replacement.getApp(), replacement.getStream()));
        assertEquals(com.mqttsnet.thinglinks.video.enumeration.gb28181
                .AudioBroadcastCatchStatusEnum.Ok,
                manager.getSession(replacement.getSessionId()).getStatus());
        verifyNoInteractions(dispatcher);
    }

    private static AudioBroadcastManager.ResourceBinding withSenderSsrc(
            AudioBroadcastManager.ResourceBinding source, String ssrc) {
        return new AudioBroadcastManager.ResourceBinding(
                source.inviteCallId(), source.remoteFromTag(), source.localToTag(),
                source.originalInviteCseq(), source.remoteDialogCseq(), source.localDialogCseq(),
                source.remoteContactUri(), source.remoteFromUri(), source.localToUri(),
                source.localContactUri(), source.remoteSipHost(), source.remoteSipPort(),
                source.remoteSipTransport(), source.localSipId(), source.localSipHost(),
                source.localRtpHost(), source.offerSdpSha256(), source.localSipPort(),
                source.localSipDomain(), source.localSipTransport(), source.mediaIdentification(),
                ssrc, source.peerSsrc(), source.localRtpPort(), source.remoteRtpHost(),
                source.remoteRtpPort(), source.payloadType(), source.tcp(), source.tcpActive(),
                source.onlyAudio(), source.broadcastPushAfterAck(), source.talkUsePs());
    }

    private static void installTenantRouting(ByeRequestProcessor processor) {
        TenantSipConfigProvider provider = mock(TenantSipConfigProvider.class);
        when(provider.resolveBySipId(LOCAL_SIP_ID)).thenReturn(Optional.of(
                TenantSipConfigCacheVO.builder().tenantId(TENANT).createdOrgId(ORG)
                        .sipId(LOCAL_SIP_ID).sipDomain("3402000000")
                        .build()));
        SipLayer sipLayer = mock(SipLayer.class);
        when(sipLayer.getMonitorIp()).thenReturn("192.0.2.20");
        SipConfig sipConfig = mock(SipConfig.class);
        lenient().when(sipConfig.getPort()).thenReturn(5060);
        ReflectionTestUtils.setField(processor, "tenantSipConfigProvider", provider);
        ReflectionTestUtils.setField(processor, "sipLayer", sipLayer);
        ReflectionTestUtils.setField(processor, "sipConfig", sipConfig);
    }

    private static RequestEvent event(SIPRequest request) {
        RequestEvent event = mock(RequestEvent.class);
        when(event.getRequest()).thenReturn(request);
        return event;
    }

    private static SIPRequest remoteByeRequest(AudioBroadcastManager.ResourceBinding binding,
                                               long cseq) throws Exception {
        String wire = "BYE " + binding.localContactUri() + " SIP/2.0\r\n"
                + "Via: SIP/2.0/UDP " + binding.remoteSipHost() + ":"
                + binding.remoteSipPort()
                + ";branch=z9hG4bK-recovery-chain;received=" + binding.remoteSipHost()
                + ";rport=" + binding.remoteSipPort() + "\r\n"
                + "Max-Forwards: 70\r\n"
                + "From: <" + binding.remoteFromUri() + ">;tag="
                + binding.remoteFromTag() + "\r\n"
                + "To: <" + binding.localToUri() + ">;tag="
                + binding.localToTag() + "\r\n"
                + "Call-ID: " + binding.inviteCallId() + "\r\n"
                + "CSeq: " + cseq + " BYE\r\nContent-Length: 0\r\n\r\n";
        SIPRequest request = (SIPRequest) new StringMsgParser().parseSIPMessage(
                wire.getBytes(StandardCharsets.US_ASCII), true, true, null);
        InetAddress peer = InetAddress.getByName(binding.remoteSipHost());
        request.setRemoteAddress(peer);
        request.setRemotePort(binding.remoteSipPort());
        request.setPeerPacketSourceAddress(peer);
        request.setPeerPacketSourcePort(binding.remoteSipPort());
        MessageChannel channel = mock(MessageChannel.class);
        when(channel.getTransport()).thenReturn("UDP");
        when(channel.getPeerPacketSourceAddress()).thenReturn(peer);
        when(channel.getPeerPacketSourcePort()).thenReturn(binding.remoteSipPort());
        request.setMessageChannel(channel);
        return request;
    }

    /** 单副本场景的锁替身：对账的跨副本互斥由 AudioBroadcastReconcilerTest 覆盖。 */
    private static DistributedLock alwaysAcquiringLock() {
        DistributedLock lock = mock(DistributedLock.class);
        when(lock.lock(anyString(), anyLong(), anyInt(), anyLong())).thenReturn(true);
        when(lock.releaseLock(anyString())).thenReturn(true);
        return lock;
    }
}
