package com.mqttsnet.thinglinks.video.manager.audio;

import com.alibaba.fastjson2.JSON;
import com.mqttsnet.basic.cache.redis2.RedisOps;
import com.mqttsnet.basic.cache.lock.DistributedLock;
import com.mqttsnet.basic.cache.utils.RedisObjectSerializer;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.model.cache.CacheKeyBuilder;
import com.mqttsnet.thinglinks.common.cache.video.audio.AudioBroadcastSessionCacheKeyBuilder;
import com.mqttsnet.thinglinks.video.config.VideoNestedSafeRedisDistributedLock;
import com.mqttsnet.thinglinks.video.dto.gb28181.SipTransactionInfo;
import com.mqttsnet.thinglinks.video.dto.gb28181.audio.AudioBroadcastSession;
import com.mqttsnet.thinglinks.video.enumeration.gb28181.AudioBroadcastCatchStatusEnum;
import com.mqttsnet.thinglinks.video.gb28181.service.talk.TalkByeRequestValidator;
import gov.nist.javax.sip.message.SIPRequest;
import gov.nist.javax.sip.parser.StringMsgParser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.ReturnType;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.serializer.StringRedisSerializer;

import java.time.Duration;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AudioBroadcastManagerTest {

    private static final long TENANT_ID = 41L;

    @AfterEach
    void clearTenantContext() {
        ContextUtil.remove();
    }

    @Test
    void scalarAndObjectKeyShapesMatchTheirRedisSerializersExactly() {
        String previousPrefix = CacheKeyBuilder.Key.getPrefix();
        CacheKeyBuilder.Key.setPrefix("lc");
        try {
            withTenant(() -> {
                assertEquals("lc:41:video:def_audio_broadcast_channel:id:string:8:device-1:9:channel-1",
                        channelKey(session("shape-session")));
                assertEquals("lc:41:video:def_audio_broadcast_session:id:obj:shape-session",
                        sessionKey("shape-session"));
                assertEquals("lc:41:video:def_audio_broadcast_publish_token:id:string:shape-session",
                        tokenKey("shape-session"));
                assertEquals("lc:41:video:def_audio_broadcast_device:id:string:device-1",
                        deviceKey(session("shape-session")));
                assertEquals("lc:41:video:def_audio_broadcast_play:id:string:10:play-shape",
                        playKey("play-shape"));
                assertEquals("lc:41:video:def_audio_broadcast_notify:id:string:8:device-1:17",
                        notifyKey("device-1", 17L));
                assertEquals("lc:41:video:def_audio_broadcast_call:id:string:13:invite-call-1",
                        callKey("invite-call-1"));
                assertEquals("lc:41:video:def_audio_broadcast_sender:id:string:13:media-main@41:10:0123456789",
                        senderKey("media-main@41", "0123456789"));
                assertNull(AudioBroadcastSessionCacheKeyBuilder.buildSequence(TENANT_ID).getExpire());
                assertNull(AudioBroadcastSessionCacheKeyBuilder.buildTenantRegistry().getExpire());
                assertNull(AudioBroadcastSessionCacheKeyBuilder.buildRecovery(TENANT_ID).getExpire());
                assertNull(AudioBroadcastSessionCacheKeyBuilder.buildDue(TENANT_ID).getExpire());
                return true;
            });
        } finally {
            CacheKeyBuilder.Key.setPrefix(previousPrefix);
        }
    }

    @Test
    void channelKeyLengthPrefixesPreventColonComponentCollisions() {
        String first = AudioBroadcastSessionCacheKeyBuilder
                .buildChannel(TENANT_ID, "a:b", "c").getKey();
        String second = AudioBroadcastSessionCacheKeyBuilder
                .buildChannel(TENANT_ID, "a", "b:c").getKey();

        assertFalse(first.equals(second));
        assertTrue(first.endsWith("3:a:b:1:c"));
        assertTrue(second.endsWith("1:a:3:b:c"));
    }

    @Test
    void sameDeviceDifferentChannelsStillHasExactlyOneDurableCreationWinner() throws Exception {
        InMemoryAudioStore store = new InMemoryAudioStore();
        AudioBroadcastManager firstNode = manager(store);
        AudioBroadcastManager secondNode = manager(store);
        List<AudioBroadcastSession> sessions = IntStream.range(0, 32)
                .mapToObj(index -> durableSession("device-owner-" + index,
                        "device-owner", "channel-" + index, index + 1L))
                .toList();

        List<Boolean> results = runConcurrently(IntStream.range(0, sessions.size())
                .mapToObj(index -> (CheckedBooleanSupplier) () -> withTenant(() ->
                        (index % 2 == 0 ? firstNode : secondNode)
                                .tryCreateRecoverableSession(sessions.get(index),
                                        "token-" + index).created()))
                .toList());

        assertEquals(1L, results.stream().filter(Boolean::booleanValue).count());
        AudioBroadcastSession winner = sessions.get(results.indexOf(Boolean.TRUE));
        assertEquals(winner.getSessionId(),
                withTenant(() -> store.stringValue(deviceKey(winner))));
        AudioBroadcastSession recovery = firstNode.getRecovery(TENANT_ID, winner.getSessionId());
        assertEquals(AudioBroadcastSession.STAGE_WAITING, recovery.getLifecycleStage());
    }

    @Test
    void persistentSequenceIsPositiveUniqueAndSurvivesManagerReplacement() throws Exception {
        InMemoryAudioStore store = new InMemoryAudioStore();
        AudioBroadcastManager firstNode = manager(store);
        AudioBroadcastManager secondNode = manager(store);

        List<Long> values = java.util.Collections.synchronizedList(new ArrayList<>());
        runConcurrently(IntStream.range(0, 32)
                .mapToObj(index -> (CheckedBooleanSupplier) () -> withTenant(() -> {
                    values.add((index & 1) == 0
                            ? firstNode.nextBroadcastSn() : secondNode.nextBroadcastSn());
                    return true;
                })).toList());

        assertEquals(32, new HashSet<>(values).size());
        assertTrue(values.stream().allMatch(value -> value > 0L));
        assertEquals(33L, withTenant(secondNode::nextBroadcastSn));
        assertNull(store.ttl(sequenceKey()));
    }

    @Test
    void recoveryAndDueSurviveApiExpiryAndAReplacementManager() {
        InMemoryAudioStore store = new InMemoryAudioStore();
        AudioBroadcastManager creator = manager(store);
        AudioBroadcastSession candidate = durableSession(
                "restart-session", "restart-device", "restart-channel", 91L);
        assertTrue(withTenant(() -> creator.tryCreateRecoverableSession(
                candidate, "restart-token").created()));

        store.advance(Duration.ofSeconds(21));
        AudioBroadcastManager restarted = manager(store);
        assertNull(withTenant(() -> restarted.getSession(candidate.getSessionId())));
        AudioBroadcastSession recovery = restarted.getRecovery(TENANT_ID,
                candidate.getSessionId());
        assertEquals(AudioBroadcastSession.STAGE_WAITING, recovery.getLifecycleStage());
        assertTrue(restarted.listTenantIds().contains(TENANT_ID));
        List<AudioBroadcastManager.RecoveryTask> due =
                restarted.listDueForTenant(TENANT_ID, 64);
        assertEquals(1, due.size());
        assertEquals(candidate.getSessionId(), due.getFirst().session().getSessionId());
        assertTrue(restarted.completeRecovery(due.getFirst()));
        assertNull(restarted.getRecovery(TENANT_ID, candidate.getSessionId()));
    }

    @Test
    void businessWaitDeadlineIsTenSecondsWhileWaitingProjectionAndOwnersLiveTwenty() {
        InMemoryAudioStore store = new InMemoryAudioStore();
        AudioBroadcastManager manager = manager(store);
        AudioBroadcastSession candidate = durableSession(
                "deadline-session", "deadline-device", "deadline-channel", 95L);

        AudioBroadcastManager.CreationResult created = withTenant(() ->
                manager.tryCreateRecoverableSession(candidate, "deadline-token"));

        assertTrue(created.created());
        assertEquals(10_000L, created.session().getWaitDeadlineEpochMillis());
        assertEquals(10_000L, created.session().getNextActionEpochMillis());
        assertEquals(Duration.ofSeconds(20), store.ttl(
                sessionKey(candidate.getSessionId())));
        assertEquals(Duration.ofSeconds(20), store.ttl(channelKey(candidate)));
        assertEquals(Duration.ofSeconds(20), store.ttl(deviceKey(candidate)));
        assertEquals(Duration.ofSeconds(20), store.ttl(playKey(candidate.getPlayCallId())));
        assertEquals(Duration.ofSeconds(20), store.ttl(notifyKey(
                candidate.getDeviceIdentification(), candidate.getBroadcastSn())));

        store.advance(Duration.ofSeconds(9));
        assertTrue(manager.listDueForTenant(TENANT_ID, 64).isEmpty());
        store.advance(Duration.ofSeconds(2));
        assertEquals(1, manager.listDueForTenant(TENANT_ID, 64).size());
        assertTrue(withTenant(() -> manager.getSession(candidate.getSessionId())) != null,
                "20-second API projection must still expose the timeout result window");
        assertFalse(withTenant(() -> manager.markDeviceReady(
                candidate.getSessionId())).shouldStartRtp());
        assertTrue(withTenant(() -> manager.markFailed(candidate.getSessionId(),
                "109_001_001", "wait timeout")));
        assertEquals(Duration.ofSeconds(60), store.ttl(
                sessionKey(candidate.getSessionId())));
        assertEquals(AudioBroadcastSession.STAGE_TERMINAL,
                manager.getRecovery(TENANT_ID, candidate.getSessionId()).getLifecycleStage());
    }

    @Test
    void creationRejectsLegacySipTransactionState() {
        InMemoryAudioStore store = new InMemoryAudioStore();
        AudioBroadcastManager manager = manager(store);
        AudioBroadcastSession candidate = durableSession(
                "legacy-dialog-session", "legacy-device", "legacy-channel", 96L);
        candidate.setSipTransactionInfo(new SipTransactionInfo());

        assertThrows(IllegalArgumentException.class, () -> withTenant(() ->
                manager.tryCreateRecoverableSession(candidate, "legacy-dialog-token")));
        assertNull(withTenant(() -> manager.getSession(candidate.getSessionId())));
        assertNull(manager.getRecovery(TENANT_ID, candidate.getSessionId()));
    }

    @Test
    void creationRejectsAPreloadedTerminalCleanupHint() {
        InMemoryAudioStore store = new InMemoryAudioStore();
        AudioBroadcastManager manager = manager(store);
        AudioBroadcastSession candidate = durableSession(
                "creation-cleanup-hint", "creation-hint-device",
                "creation-hint-channel", 99L);
        candidate.setCleanupSenderAlreadyStopped(true);

        assertThrows(IllegalArgumentException.class, () -> withTenant(() ->
                manager.tryCreateRecoverableSession(candidate, "hint-token")));
        assertNull(manager.getRecovery(TENANT_ID, candidate.getSessionId()));
    }

    @Test
    void cleanupSenderHintRoundTripsThroughDefensiveCopyAndJson() {
        for (boolean value : List.of(false, true)) {
            AudioBroadcastSession source = durableSession(
                    "hint-roundtrip-" + value,
                    "hint-roundtrip-device-" + value,
                    "hint-roundtrip-channel-" + value,
                    value ? 105L : 104L);
            source.setCleanupSenderAlreadyStopped(value);

            AudioBroadcastSession copied = AudioBroadcastManager.copySession(source);
            AudioBroadcastSession decoded = JSON.parseObject(
                    JSON.toJSONString(copied), AudioBroadcastSession.class);

            assertEquals(value, copied.isCleanupSenderAlreadyStopped());
            assertEquals(value, decoded.isCleanupSenderAlreadyStopped());
        }
    }

    @Test
    void creationRejectsEachNewDialogUriScalarWithoutWritingAProjection() {
        for (String field : List.of("remoteContactUri", "remoteFromUri", "localToUri", "localContactUri")) {
            InMemoryAudioStore store = new InMemoryAudioStore();
            AudioBroadcastManager manager = manager(store);
            AudioBroadcastSession candidate = durableSession(
                    "partial-" + field, "partial-device-" + field, "partial-channel-" + field, 97L);
            switch (field) {
                case "remoteContactUri" -> candidate.setRemoteContactUri("sip:34020000001370000001@192.0.2.10:5060;transport=udp");
                case "remoteFromUri" -> candidate.setRemoteFromUri("sip:34020000001370000001@3402000000");
                case "localToUri" -> candidate.setLocalToUri("sip:34020000002000000001@3402000000");
                case "localContactUri" -> candidate.setLocalContactUri("sip:34020000002000000001@192.0.2.20:5060");
                default -> throw new IllegalStateException("unexpected dialog URI field");
            }

            assertThrows(IllegalArgumentException.class, () -> withTenant(() ->
                    manager.tryCreateRecoverableSession(candidate, "partial-token")));
            assertNull(withTenant(() -> manager.getSession(candidate.getSessionId())));
            assertNull(manager.getRecovery(TENANT_ID, candidate.getSessionId()));
        }
    }

    @Test
    void corruptRecoveryEntryIsIsolatedFromOtherDueSessions() {
        InMemoryAudioStore store = new InMemoryAudioStore();
        AudioBroadcastManager manager = manager(store);
        AudioBroadcastSession valid = durableSession(
                "valid-due", "valid-device", "valid-channel", 101L);
        assertTrue(withTenant(() -> manager.tryCreateRecoverableSession(
                valid, "valid-token").created()));
        store.corruptRecovery(TENANT_ID, "corrupt-session", "not-json", 1L);
        store.advance(Duration.ofSeconds(21));

        List<AudioBroadcastManager.RecoveryTask> due =
                manager.listDueForTenant(TENANT_ID, 64);

        assertEquals(1, due.size());
        assertEquals(valid.getSessionId(), due.getFirst().session().getSessionId());
    }

    @Test
    void malformedHeadPageAndInvalidMemberCannotStarveALaterValidDueTask() {
        InMemoryAudioStore store = new InMemoryAudioStore();
        AudioBroadcastManager manager = manager(store);
        AudioBroadcastSession valid = durableSession(
                "zz-valid-after-corrupt-head", "valid-head-device",
                "valid-head-channel", 102L);
        assertTrue(withTenant(() -> manager.tryCreateRecoverableSession(
                valid, "valid-head-token").created()));
        for (int index = 0; index < 63; index++) {
            store.corruptRecovery(TENANT_ID,
                    "corrupt-head-" + String.format("%02d", index),
                    "not-json", index + 1L);
        }
        String invalidMember = "x".repeat(129);
        store.corruptRecovery(TENANT_ID, invalidMember, "not-json", 64L);
        store.advance(Duration.ofSeconds(21));

        assertTrue(manager.listDueForTenant(TENANT_ID, 64).isEmpty(),
                "the bounded first page may contain only isolated corrupt members");
        List<AudioBroadcastManager.RecoveryTask> next =
                manager.listDueForTenant(TENANT_ID, 64);

        assertEquals(1, next.size());
        assertEquals(valid.getSessionId(), next.getFirst().session().getSessionId());
        String dueKey = AudioBroadcastSessionCacheKeyBuilder.buildDue(TENANT_ID).getKey();
        assertNull(store.getDueScore(dueKey, invalidMember));
        for (int index = 0; index < 63; index++) {
            assertNull(store.getDueScore(dueKey,
                    "corrupt-head-" + String.format("%02d", index)));
        }
    }

    @Test
    void nonterminalRecoveryWithTerminalCleanupHintIsIsolatedAsCorrupt() {
        InMemoryAudioStore store = new InMemoryAudioStore();
        AudioBroadcastManager manager = manager(store);
        AudioBroadcastSession candidate = durableSession(
                "nonterminal-cleanup-hint", "nonterminal-hint-device",
                "nonterminal-hint-channel", 103L);
        assertTrue(withTenant(() -> manager.tryCreateRecoverableSession(
                candidate, "nonterminal-hint-token").created()));
        AudioBroadcastSession corrupt = manager.getRecovery(
                TENANT_ID, candidate.getSessionId());
        corrupt.setCleanupSenderAlreadyStopped(true);
        store.setRecoverySnapshot(TENANT_ID, corrupt);
        store.advance(Duration.ofSeconds(11));

        assertTrue(manager.listDueForTenant(TENANT_ID, 64).isEmpty());
        assertNull(store.getDueScore(
                AudioBroadcastSessionCacheKeyBuilder.buildDue(TENANT_ID).getKey(),
                candidate.getSessionId()));
    }

    @Test
    void boundedRecoveryAuditRepairsAMissingSecondaryDueMemberAfterRestart() {
        InMemoryAudioStore store = new InMemoryAudioStore();
        AudioBroadcastManager creator = manager(store);
        AudioBroadcastSession candidate = durableSession(
                "repair-due", "repair-device", "repair-channel", 151L);
        assertTrue(withTenant(() -> creator.tryCreateRecoverableSession(
                candidate, "repair-token").created()));
        String availableToken = store.stringValue(tokenKey(candidate.getSessionId()));
        store.removeDueIndex(TENANT_ID, candidate.getSessionId());
        AudioBroadcastManager restarted = manager(store);

        assertNull(withTenant(() -> restarted.getSession(candidate.getSessionId())));
        assertFalse(withTenant(() -> restarted.authorizeTalkPublish(
                candidate.getSessionId(), "repair-token",
                candidate.getMediaIdentification(), candidate.getApp(),
                candidate.getStream()).authorized()));
        assertEquals(availableToken, store.stringValue(tokenKey(candidate.getSessionId())));
        AudioBroadcastManager.BarrierResult blocked = withTenant(() ->
                restarted.markDeviceReady(candidate.getSessionId()));
        assertNull(blocked.session());
        assertFalse(blocked.shouldStartRtp());
        AudioBroadcastSession unchanged = restarted.getRecovery(
                TENANT_ID, candidate.getSessionId());
        assertFalse(unchanged.isPublishReady());
        assertFalse(unchanged.isDeviceReady());
        assertTrue(restarted.listDueForTenant(TENANT_ID, 64).isEmpty(),
                "bounded audit repairs the future due member without returning it early");
        assertTrue(withTenant(() -> restarted.getSession(candidate.getSessionId())) != null);

        store.advance(Duration.ofSeconds(11));
        List<AudioBroadcastManager.RecoveryTask> due =
                restarted.listDueForTenant(TENANT_ID, 64);

        assertEquals(1, due.size());
        assertEquals(candidate.getSessionId(), due.getFirst().session().getSessionId());
        assertEquals(10_000L, due.getFirst().nextActionEpochMillis());
    }

    @Test
    void wrongDueScoreFailsClosedUntilBoundedAuditRepairsIt() {
        InMemoryAudioStore store = new InMemoryAudioStore();
        AudioBroadcastManager manager = manager(store);
        AudioBroadcastSession candidate = durableSession(
                "wrong-due", "wrong-due-device", "wrong-due-channel", 152L);
        assertTrue(withTenant(() -> manager.tryCreateRecoverableSession(
                candidate, "wrong-due-token").created()));
        String availableToken = store.stringValue(tokenKey(candidate.getSessionId()));
        store.setDueIndex(TENANT_ID, candidate.getSessionId(), 9_999L);

        assertNull(withTenant(() -> manager.getSession(candidate.getSessionId())));
        assertFalse(withTenant(() -> manager.authorizeTalkPublish(
                candidate.getSessionId(), "wrong-due-token",
                candidate.getMediaIdentification(), candidate.getApp(),
                candidate.getStream()).authorized()));
        assertEquals(availableToken, store.stringValue(tokenKey(candidate.getSessionId())));
        assertTrue(manager.listDueForTenant(TENANT_ID, 64).isEmpty());
        assertTrue(withTenant(() -> manager.getSession(candidate.getSessionId())) != null);
    }

    @Test
    void rescheduleRejectsForgedTaskScoreAndExternallyChangedDueWithoutMutatingRecovery() {
        InMemoryAudioStore store = new InMemoryAudioStore();
        AudioBroadcastManager manager = manager(store);
        AudioBroadcastSession candidate = durableSession(
                "reschedule-fence", "reschedule-device", "reschedule-channel", 153L);
        assertTrue(withTenant(() -> manager.tryCreateRecoverableSession(
                candidate, "reschedule-token").created()));
        AudioBroadcastSession recovery = manager.getRecovery(
                TENANT_ID, candidate.getSessionId());
        long originalVersion = recovery.getRecoveryVersion();
        long originalNextAction = recovery.getNextActionEpochMillis();

        AudioBroadcastManager.RecoveryTask forged = new AudioBroadcastManager.RecoveryTask(
                TENANT_ID, recovery, originalNextAction + 1L);
        assertThrows(IllegalArgumentException.class, () ->
                manager.reschedule(forged, originalNextAction + 10_000L));
        AudioBroadcastSession afterForged = manager.getRecovery(
                TENANT_ID, candidate.getSessionId());
        assertEquals(originalVersion, afterForged.getRecoveryVersion());
        assertEquals(originalNextAction, afterForged.getNextActionEpochMillis());

        AudioBroadcastManager.RecoveryTask exact = new AudioBroadcastManager.RecoveryTask(
                TENANT_ID, recovery, originalNextAction);
        store.setDueIndex(TENANT_ID, candidate.getSessionId(), originalNextAction - 1L);
        assertFalse(manager.reschedule(exact, originalNextAction + 10_000L));
        AudioBroadcastSession afterTamper = manager.getRecovery(
                TENANT_ID, candidate.getSessionId());
        assertEquals(originalVersion, afterTamper.getRecoveryVersion());
        assertEquals(originalNextAction, afterTamper.getNextActionEpochMillis());
    }

    @Test
    void restartAuthorizationCatchesUpExactOneVersionRecoveryBeforeCommittingReservedToken() {
        InMemoryAudioStore store = new InMemoryAudioStore();
        AudioBroadcastManager failingNode = manager(store);
        AudioBroadcastSession candidate = durableSession(
                "recovery-catch-up", "catch-up-device", "catch-up-channel", 154L);
        assertTrue(withTenant(() -> failingNode.tryCreateRecoverableSession(
                candidate, "catch-up-token").created()));
        store.failNextRecoveryCasAttempts(2);

        assertThrows(IllegalStateException.class, () -> withTenant(() ->
                failingNode.authorizeTalkPublish(candidate.getSessionId(),
                        "catch-up-token", candidate.getMediaIdentification(),
                        candidate.getApp(), candidate.getStream())));
        assertTrue(store.stringValue(tokenKey(candidate.getSessionId())).contains("RESERVED"));
        AudioBroadcastSession apiAhead = (AudioBroadcastSession) store.value(
                sessionKey(candidate.getSessionId()));
        AudioBroadcastSession recoveryBehind = failingNode.getRecovery(
                TENANT_ID, candidate.getSessionId());
        assertTrue(apiAhead.isPublishReady());
        assertEquals(recoveryBehind.getStateVersion() + 1L, apiAhead.getStateVersion());

        AudioBroadcastManager restarted = manager(store);
        AudioBroadcastManager.TalkPublishAuthorization recovered = withTenant(() ->
                restarted.authorizeTalkPublish(candidate.getSessionId(),
                        "catch-up-token", candidate.getMediaIdentification(),
                        candidate.getApp(), candidate.getStream()));

        assertTrue(recovered.authorized());
        assertFalse(recovered.shouldStartRtp());
        AudioBroadcastSession durable = restarted.getRecovery(
                TENANT_ID, candidate.getSessionId());
        assertTrue(durable.isPublishReady());
        assertEquals(apiAhead.getStateVersion(), durable.getStateVersion());
        assertEquals(apiAhead.getPublishAttemptId(), durable.getPublishAttemptId());
    }

    @Test
    void recoveryBusinessStateNewerThanApiProjectionFailsClosedWithoutTokenProgress() {
        InMemoryAudioStore store = new InMemoryAudioStore();
        AudioBroadcastManager manager = manager(store);
        AudioBroadcastSession candidate = durableSession(
                "recovery-newer", "recovery-newer-device",
                "recovery-newer-channel", 155L);
        assertTrue(withTenant(() -> manager.tryCreateRecoverableSession(
                candidate, "recovery-newer-token").created()));
        AudioBroadcastSession api = withTenant(() ->
                manager.getSession(candidate.getSessionId()));
        AudioBroadcastSession terminalRecovery = AudioBroadcastManager.copySession(api);
        terminalRecovery.setStatus(AudioBroadcastCatchStatusEnum.Ended);
        terminalRecovery.setLifecycleStage(AudioBroadcastSession.STAGE_TERMINAL);
        terminalRecovery.setStateVersion(api.getStateVersion() + 1L);
        terminalRecovery.setRecoveryVersion(api.getRecoveryVersion() + 1L);
        terminalRecovery.setNextActionEpochMillis(60_000L);
        store.setRecoverySnapshot(TENANT_ID, terminalRecovery);
        String availableToken = store.stringValue(tokenKey(candidate.getSessionId()));

        assertNull(withTenant(() -> manager.getSession(candidate.getSessionId())));
        assertFalse(withTenant(() -> manager.authorizeTalkPublish(
                candidate.getSessionId(), "recovery-newer-token",
                candidate.getMediaIdentification(), candidate.getApp(),
                candidate.getStream()).authorized()));
        assertEquals(availableToken, store.stringValue(tokenKey(candidate.getSessionId())));
        AudioBroadcastManager.BarrierResult blocked = withTenant(() ->
                manager.markDeviceReady(candidate.getSessionId()));
        assertNull(blocked.session());
        assertFalse(blocked.shouldStartRtp());
    }

    @Test
    void devicePlayAndNotifyResolversAllFailClosedOnAnUnknownOwnerRead() {
        InMemoryAudioStore store = new InMemoryAudioStore();
        AudioBroadcastManager manager = manager(store);
        AudioBroadcastSession candidate = durableSession(
                "resolver-session", "resolver-device", "resolver-channel", 181L);
        assertTrue(withTenant(() -> manager.tryCreateRecoverableSession(
                candidate, "resolver-token").created()));

        assertEquals(candidate.getSessionId(), withTenant(() ->
                manager.getSessionByDevice(candidate.getDeviceIdentification())).getSessionId());
        assertEquals(candidate.getSessionId(), withTenant(() ->
                manager.getSessionByPlayCallId(candidate.getPlayCallId())).getSessionId());
        assertEquals(candidate.getSessionId(), withTenant(() ->
                manager.getSessionByNotify(candidate.getDeviceIdentification(),
                        candidate.getBroadcastSn())).getSessionId());

        store.failNextStringRead(deviceKey(candidate));
        assertFalse(withTenant(() -> manager.authorizeTalkPublish(
                candidate.getSessionId(), "resolver-token",
                candidate.getMediaIdentification(), candidate.getApp(),
                candidate.getStream()).authorized()));
        assertTrue(store.stringValue(tokenKey(candidate.getSessionId())).contains("AVAILABLE"));
    }

    @Test
    void exactIndexRevocationNeverDeletesAReplacementOwner() {
        InMemoryAudioStore store = new InMemoryAudioStore();
        AudioBroadcastManager manager = manager(store);
        AudioBroadcastSession candidate = durableSession(
                "exact-revoke", "exact-device", "exact-channel", 191L);
        assertTrue(withTenant(() -> manager.tryCreateRecoverableSession(
                candidate, "exact-token").created()));
        store.put(playKey(candidate.getPlayCallId()), "replacement-session",
                Duration.ofSeconds(37));

        assertFalse(withTenant(() -> manager.revokePlayIndex(
                candidate.getPlayCallId(), candidate.getSessionId())));
        assertEquals("replacement-session", store.stringValue(
                playKey(candidate.getPlayCallId())));
        assertEquals(Duration.ofSeconds(37), store.ttl(
                playKey(candidate.getPlayCallId())));
    }

    @Test
    void terminalTransitionKeepsResourceOwnersForSixtySecondsAndDropsNotify() {
        InMemoryAudioStore store = new InMemoryAudioStore();
        AudioBroadcastManager manager = manager(store);
        AudioBroadcastSession candidate = durableSession(
                "terminal-indexes", "terminal-device", "terminal-channel", 201L);
        assertTrue(withTenant(() -> manager.tryCreateRecoverableSession(
                candidate, "terminal-token").created()));

        assertTrue(withTenant(() -> manager.markEnded(candidate.getSessionId())));

        assertEquals(Duration.ofSeconds(60), store.ttl(deviceKey(candidate)));
        assertEquals(Duration.ofSeconds(60), store.ttl(channelKey(candidate)));
        assertEquals(Duration.ofSeconds(60), store.ttl(playKey(candidate.getPlayCallId())));
        assertNull(store.value(notifyKey(candidate.getDeviceIdentification(),
                candidate.getBroadcastSn())));
        assertNull(store.value(tokenKey(candidate.getSessionId())));
        assertEquals(AudioBroadcastSession.STAGE_TERMINAL,
                manager.getRecovery(TENANT_ID, candidate.getSessionId()).getLifecycleStage());
    }

    @Test
    void creationCompensationCannotDeleteAReplacementDeviceOwner() {
        InMemoryAudioStore store = new InMemoryAudioStore();
        AudioBroadcastManager manager = manager(store);
        AudioBroadcastSession candidate = durableSession(
                "device-replacement", "replacement-device", "replacement-channel", 301L);
        withTenant(() -> {
            store.replaceBeforeWriteFailure("def_audio_broadcast_publish_token",
                    deviceKey(candidate), "replacement-session");
            return true;
        });

        assertThrows(IllegalStateException.class, () -> withTenant(() ->
                manager.tryCreateRecoverableSession(candidate, "token")));

        assertEquals("replacement-session", store.stringValue(deviceKey(candidate)));
        assertNull(manager.getRecovery(TENANT_ID, candidate.getSessionId()));
    }

    @Test
    void concurrentCreateHasOneWinnerAndWritesWaitingTtls() throws Exception {
        InMemoryAudioStore store = new InMemoryAudioStore();
        AudioBroadcastManager manager = manager(store);
        List<AudioBroadcastSession> sessions = IntStream.range(0, 32)
                .mapToObj(index -> session("session-" + index))
                .toList();

        List<Boolean> results = runConcurrently(sessions.stream()
                .map(session -> (CheckedBooleanSupplier) () -> withTenant(
                        () -> manager.tryCreateSession(session, "token-" + session.getSessionId())))
                .toList());

        assertEquals(1L, results.stream().filter(Boolean::booleanValue).count());
        AudioBroadcastSession winner = sessions.get(results.indexOf(Boolean.TRUE));
        withTenant(() -> {
            assertEquals(winner.getSessionId(), store.stringValue(channelKey(winner)));
            assertEquals(Duration.ofSeconds(20), store.ttl(channelKey(winner)));
            assertEquals(Duration.ofSeconds(20), store.ttl(sessionKey(winner.getSessionId())));
            assertEquals(Duration.ofSeconds(60), store.ttl(tokenKey(winner.getSessionId())));
            return true;
        });
    }

    @Test
    void talkPublishAuthorizationStoresOnlyAVerifierAndConsumesExactlyOnce() throws Exception {
        InMemoryAudioStore store = new InMemoryAudioStore();
        AudioBroadcastManager manager = manager(store);
        AudioBroadcastSession session = session("token-session");
        withTenant(() -> manager.tryCreateSession(session, "right-token"));

        String storedTokenState = withTenant(() -> store.stringValue(tokenKey(session.getSessionId())));
        assertFalse(storedTokenState.contains("right-token"));
        assertTrue(storedTokenState.contains("AVAILABLE"));
        assertFalse(withTenant(() -> manager.authorizeTalkPublish(
                session.getSessionId(), "wrong-token", session.getMediaIdentification(),
                session.getApp(), session.getStream()).authorized()));

        List<Boolean> results = runConcurrently(IntStream.range(0, 32)
                .mapToObj(index -> (CheckedBooleanSupplier) () -> withTenant(
                        () -> manager.authorizeTalkPublish(
                                session.getSessionId(), "right-token", session.getMediaIdentification(),
                                session.getApp(), session.getStream()).authorized()))
                .toList());

        assertEquals(1L, results.stream().filter(Boolean::booleanValue).count());
        String grantedState = withTenant(() -> store.stringValue(tokenKey(session.getSessionId())));
        assertTrue(grantedState.contains("GRANTED"));
        assertFalse(grantedState.contains("right-token"));
    }

    @Test
    void talkPublishTupleValidationHappensInsideTheSessionLockBeforeReservation() {
        InMemoryAudioStore store = new InMemoryAudioStore();
        AudioBroadcastManager manager = manager(store);
        AudioBroadcastSession session = session("tuple-session");
        assertTrue(withTenant(() -> manager.tryCreateSession(session, "tuple-token")));

        for (AudioBroadcastManager.TalkPublishAuthorization result : List.of(
                withTenant(() -> manager.authorizeTalkPublish(session.getSessionId(), "tuple-token",
                        "wrong-media@41", session.getApp(), session.getStream())),
                withTenant(() -> manager.authorizeTalkPublish(session.getSessionId(), "tuple-token",
                        session.getMediaIdentification(), "wrong-app", session.getStream())),
                withTenant(() -> manager.authorizeTalkPublish(session.getSessionId(), "tuple-token",
                        session.getMediaIdentification(), session.getApp(), "wrong-stream")))) {
            assertFalse(result.authorized());
        }
        String state = withTenant(() -> store.stringValue(tokenKey(session.getSessionId())));
        assertTrue(state.contains("AVAILABLE"));

        assertTrue(withTenant(() -> manager.authorizeTalkPublish(
                session.getSessionId(), "tuple-token", session.getMediaIdentification(),
                session.getApp(), session.getStream()).authorized()));
    }

    @Test
    void reservedTokenRecoversAfterSessionWriteFailureWithoutAcceptingWrongToken() {
        InMemoryAudioStore store = new InMemoryAudioStore();
        AudioBroadcastManager manager = manager(store);
        AudioBroadcastSession session = session("session-write-recovery");
        assertTrue(withTenant(() -> manager.tryCreateSession(session, "recover-token")));
        withTenant(() -> {
            store.failNextSessionCasBeforeWrite(sessionKey(session.getSessionId()));
            return true;
        });

        assertThrows(IllegalStateException.class, () -> withTenant(() -> manager.authorizeTalkPublish(
                session.getSessionId(), "recover-token", session.getMediaIdentification(),
                session.getApp(), session.getStream())));
        assertTrue(withTenant(() -> store.stringValue(tokenKey(session.getSessionId())))
                .contains("RESERVED"));
        assertFalse(withTenant(() -> manager.authorizeTalkPublish(
                session.getSessionId(), "wrong-token", session.getMediaIdentification(),
                session.getApp(), session.getStream()).authorized()));

        store.advance(Duration.ofSeconds(6));
        AudioBroadcastManager.TalkPublishAuthorization recovered = withTenant(() ->
                manager.authorizeTalkPublish(session.getSessionId(), "recover-token",
                        session.getMediaIdentification(), session.getApp(), session.getStream()));
        assertTrue(recovered.authorized());
        assertTrue(withTenant(() -> store.stringValue(tokenKey(session.getSessionId())))
                .contains("GRANTED"));
    }

    @Test
    void reservationResponseFailureRecoversAfterDeadlineWithTheSameToken() {
        InMemoryAudioStore store = new InMemoryAudioStore();
        AudioBroadcastManager manager = manager(store);
        AudioBroadcastSession session = session("reservation-recovery");
        assertTrue(withTenant(() -> manager.tryCreateSession(session, "recover-token")));
        withTenant(() -> {
            store.failNextCompareAndSetAfterWrite(tokenKey(session.getSessionId()));
            return true;
        });

        assertThrows(IllegalStateException.class, () -> withTenant(() -> manager.authorizeTalkPublish(
                session.getSessionId(), "recover-token", session.getMediaIdentification(),
                session.getApp(), session.getStream())));
        assertTrue(withTenant(() -> store.stringValue(tokenKey(session.getSessionId())))
                .contains("RESERVED"));

        store.advance(Duration.ofSeconds(6));
        assertTrue(withTenant(() -> manager.authorizeTalkPublish(
                session.getSessionId(), "recover-token", session.getMediaIdentification(),
                session.getApp(), session.getStream()).authorized()));
    }

    @Test
    void committedResponseFailureAllowsOneFinalGrantWinnerButOrdinaryReplayStillFails() {
        InMemoryAudioStore store = new InMemoryAudioStore();
        AudioBroadcastManager manager = manager(store);
        AudioBroadcastSession session = session("commit-response-recovery");
        assertTrue(withTenant(() -> manager.tryCreateSession(session, "recover-token")));
        withTenant(() -> {
            store.failCompareAndSetAfterWriteOnCall(tokenKey(session.getSessionId()), 2);
            return true;
        });

        assertThrows(IllegalStateException.class, () -> withTenant(() -> manager.authorizeTalkPublish(
                session.getSessionId(), "recover-token", session.getMediaIdentification(),
                session.getApp(), session.getStream())));
        assertTrue(withTenant(() -> store.stringValue(tokenKey(session.getSessionId())))
                .contains("COMMITTED"));
        assertTrue(withTenant(() -> manager.authorizeTalkPublish(
                session.getSessionId(), "recover-token", session.getMediaIdentification(),
                session.getApp(), session.getStream()).authorized()));
        assertFalse(withTenant(() -> manager.authorizeTalkPublish(
                session.getSessionId(), "recover-token", session.getMediaIdentification(),
                session.getApp(), session.getStream()).authorized()));
    }

    @Test
    void uncertainFinalGrantCasIsFailClosedAndObservedGrantedStateNeverReplays() {
        InMemoryAudioStore store = new InMemoryAudioStore();
        AudioBroadcastManager manager = manager(store);
        AudioBroadcastSession session = session("final-grant-uncertain");
        assertTrue(withTenant(() -> manager.tryCreateSession(session, "recover-token")));
        withTenant(() -> {
            store.failCompareAndSetAfterWriteOnCall(tokenKey(session.getSessionId()), 3);
            return true;
        });

        assertThrows(IllegalStateException.class, () -> withTenant(() -> manager.authorizeTalkPublish(
                session.getSessionId(), "recover-token", session.getMediaIdentification(),
                session.getApp(), session.getStream())));
        assertTrue(withTenant(() -> store.stringValue(tokenKey(session.getSessionId())))
                .contains("GRANTED"));
        assertFalse(withTenant(() -> manager.authorizeTalkPublish(
                session.getSessionId(), "recover-token", session.getMediaIdentification(),
                session.getApp(), session.getStream()).authorized()));
    }

    @Test
    void channelRenewalResponseFailureWithUnchangedOwnerKeepsAuthorizationApplied() {
        InMemoryAudioStore store = new InMemoryAudioStore();
        AudioBroadcastManager manager = manager(store);
        AudioBroadcastSession session = session("channel-cas-recovery");
        assertTrue(withTenant(() -> manager.tryCreateSession(session, "recover-token")));
        withTenant(() -> {
            store.failNextCompareAndExpire(channelKey(session));
            return true;
        });

        AudioBroadcastManager.TalkPublishAuthorization recovered = withTenant(() ->
                manager.authorizeTalkPublish(session.getSessionId(), "recover-token",
                        session.getMediaIdentification(), session.getApp(), session.getStream()));
        assertTrue(recovered.authorized());
        assertTrue(withTenant(() -> store.stringValue(tokenKey(session.getSessionId())))
                .contains("GRANTED"));
    }

    @Test
    void publishThenDeviceMergesBothBarriersAndOnlyTheSecondArrivalClaimsRtpStart() {
        InMemoryAudioStore store = new InMemoryAudioStore();
        AudioBroadcastManager manager = manager(store);
        AudioBroadcastSession session = session("publish-first");
        assertTrue(withTenant(() -> manager.tryCreateSession(session, "token")));

        AudioBroadcastManager.TalkPublishAuthorization publish = withTenant(() ->
                manager.authorizeTalkPublish(session.getSessionId(), "token",
                        session.getMediaIdentification(), session.getApp(), session.getStream()));
        AudioBroadcastManager.BarrierResult device =
                withTenant(() -> manager.markDeviceReady(session.getSessionId()));

        assertTrue(publish.authorized());
        assertFalse(publish.shouldStartRtp());
        assertTrue(publish.session().isPublishReady());
        assertFalse(publish.session().isDeviceReady());
        assertTrue(device.shouldStartRtp());
        assertTrue(device.session().isPublishReady());
        assertTrue(device.session().isDeviceReady());
        assertTrue(device.session().isRtpStarted());
        assertEquals(AudioBroadcastCatchStatusEnum.Starting, device.session().getStatus());
        assertNull(device.session().getConnectedAt());
        assertEquals(Duration.ofSeconds(60),
                withTenant(() -> store.ttl(sessionKey(session.getSessionId()))));
    }

    @Test
    void deviceThenPublishMergesBothBarriersAndOnlyTheSecondArrivalClaimsRtpStart() {
        InMemoryAudioStore store = new InMemoryAudioStore();
        AudioBroadcastManager manager = manager(store);
        AudioBroadcastSession session = session("device-first");
        assertTrue(withTenant(() -> manager.tryCreateSession(session, "token")));

        AudioBroadcastManager.BarrierResult device =
                withTenant(() -> manager.markDeviceReady(session.getSessionId()));
        AudioBroadcastManager.TalkPublishAuthorization publish = withTenant(() ->
                manager.authorizeTalkPublish(session.getSessionId(), "token",
                        session.getMediaIdentification(), session.getApp(), session.getStream()));

        assertFalse(device.shouldStartRtp());
        assertTrue(device.session().isDeviceReady());
        assertFalse(device.session().isPublishReady());
        assertTrue(publish.shouldStartRtp());
        assertTrue(publish.session().isPublishReady());
        assertTrue(publish.session().isDeviceReady());
        assertTrue(publish.session().isRtpStarted());
        assertEquals(AudioBroadcastCatchStatusEnum.Starting, publish.session().getStatus());
    }

    @Test
    void thirtyTwoConcurrentBarrierArrivalsProduceExactlyOneRtpStartWinner() throws Exception {
        InMemoryAudioStore store = new InMemoryAudioStore();
        AudioBroadcastManager manager = manager(store);
        AudioBroadcastSession session = session("barrier-race");
        assertTrue(withTenant(() -> manager.tryCreateSession(session, "token")));
        assertTrue(withTenant(() -> manager.authorizeTalkPublish(
                session.getSessionId(), "token", session.getMediaIdentification(),
                session.getApp(), session.getStream()).authorized()));

        List<Boolean> results = runConcurrently(IntStream.range(0, 32)
                .mapToObj(index -> (CheckedBooleanSupplier) () -> withTenant(() ->
                        (index % 2 == 0
                                ? manager.markPublishReady(session.getSessionId())
                                : manager.markDeviceReady(session.getSessionId())).shouldStartRtp()))
                .toList());

        assertEquals(1L, results.stream().filter(Boolean::booleanValue).count());
        AudioBroadcastSession persisted = withTenant(() -> manager.getSession(session.getSessionId()));
        assertTrue(persisted.isPublishReady());
        assertTrue(persisted.isDeviceReady());
        assertTrue(persisted.isRtpStarted());
    }

    @Test
    void appliedStartCasSupersededByEndedNeverReturnsTheOldStartWinner() throws Exception {
        InMemoryAudioStore delegate = new InMemoryAudioStore();
        CountDownLatch startCasApplied = new CountDownLatch(1);
        CountDownLatch resumeStartHolder = new CountDownLatch(1);
        BlockingAfterPutStore startingStore = new BlockingAfterPutStore(
                delegate, startCasApplied, resumeStartHolder);
        AudioBroadcastManager startingNode = new AudioBroadcastManager(
                startingStore, immediateLock(), delegate::currentTimeMillis,
                () -> "attempt-starting-node");
        AudioBroadcastManager endingNode = new AudioBroadcastManager(
                delegate, immediateLock(), delegate::currentTimeMillis,
                () -> "attempt-ending-node");
        AudioBroadcastSession session = session("start-superseded-by-ended");
        assertTrue(withTenant(() -> endingNode.tryCreateSession(session, "token")));
        assertTrue(withTenant(() -> endingNode.authorizeTalkPublish(
                session.getSessionId(), "token", session.getMediaIdentification(),
                session.getApp(), session.getStream()).authorized()));
        withTenant(() -> {
            startingStore.blockAfterNextSessionCas(sessionKey(session.getSessionId()));
            return true;
        });
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<AudioBroadcastManager.BarrierResult> staleStart = executor.submit(() ->
                    withTenant(() -> startingNode.markDeviceReady(session.getSessionId())));
            assertTrue(startCasApplied.await(5, TimeUnit.SECONDS));
            assertTrue(withTenant(() -> endingNode.markEnded(session.getSessionId())));
            resumeStartHolder.countDown();

            AudioBroadcastManager.BarrierResult staleResult = staleStart.get();
            assertFalse(staleResult.shouldStartRtp());
            AudioBroadcastSession terminal = withTenant(() ->
                    endingNode.getSession(session.getSessionId()));
            assertEquals(AudioBroadcastCatchStatusEnum.Ended, terminal.getStatus());
            assertFalse(terminal.isRtpStarted());
        } finally {
            resumeStartHolder.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void atomicWaitingStopChecksExactTupleAndResourceStateInsideTheSessionLock() {
        InMemoryAudioStore store = new InMemoryAudioStore();
        AudioBroadcastManager manager = manager(store);
        AudioBroadcastSession free = durableSession(
                "atomic-stop-free", "atomic-stop-device", "atomic-stop-channel", 401L);
        assertTrue(withTenant(() -> manager.tryCreateRecoverableSession(
                free, "atomic-stop-token").created()));

        assertEquals(AudioBroadcastManager.EndWaitingOutcome.ENDED,
                withTenant(() -> manager.markEndedIfResourceFree(free.getSessionId(), free.getDeviceIdentification(),
                        free.getChannelIdentification())));
        assertEquals(AudioBroadcastManager.EndWaitingOutcome.ALREADY_TERMINAL,
                withTenant(() -> manager.markEndedIfResourceFree(free.getSessionId(), free.getDeviceIdentification(),
                        free.getChannelIdentification())));

        AudioBroadcastSession dialog = durableSession(
                "atomic-stop-dialog", "dialog-device", "dialog-channel", 402L);
        assertTrue(withTenant(() -> manager.tryCreateRecoverableSession(
                dialog, "dialog-token").created()));
        AudioBroadcastSession withDialog = withTenant(() ->
                manager.getSession(dialog.getSessionId()));
        withDialog.setSipTransactionInfo(new SipTransactionInfo());
        withTenant(() -> {
            manager.saveWaitingSession(withDialog);
            return true;
        });
        assertEquals(AudioBroadcastManager.EndWaitingOutcome.RESOURCE_PRESENT,
                withTenant(() -> manager.markEndedIfResourceFree(dialog.getSessionId(), dialog.getDeviceIdentification(),
                        dialog.getChannelIdentification())));
        withDialog.setStatus(AudioBroadcastCatchStatusEnum.Failed);
        withDialog.setErrorCode("dialog-cleanup-required");
        withTenant(() -> {
            manager.saveTerminalSession(withDialog);
            return true;
        });
        assertEquals(AudioBroadcastManager.EndWaitingOutcome.RESOURCE_PRESENT,
                withTenant(() -> manager.markEndedIfResourceFree(dialog.getSessionId(), dialog.getDeviceIdentification(),
                        dialog.getChannelIdentification())));

        AudioBroadcastSession publishFirst = durableSession(
                "atomic-stop-publish", "publish-device", "publish-channel", 403L);
        assertTrue(withTenant(() -> manager.tryCreateRecoverableSession(
                publishFirst, "publish-token").created()));
        AudioBroadcastManager.TalkPublishAuthorization published = withTenant(() ->
                manager.authorizeTalkPublish(publishFirst.getSessionId(),
                        "publish-token", publishFirst.getMediaIdentification(),
                        publishFirst.getApp(), publishFirst.getStream()));
        assertTrue(published.authorized());
        assertFalse(published.shouldStartRtp());
        assertTrue(published.session().isPublishReady());
        assertFalse(published.session().isDeviceReady());
        assertEquals(AudioBroadcastManager.EndWaitingOutcome.RESOURCE_PRESENT,
                withTenant(() -> manager.markEndedIfResourceFree(
                        publishFirst.getSessionId(),
                        publishFirst.getDeviceIdentification(),
                        publishFirst.getChannelIdentification())));
    }

    @Test
    void waitingOnlyStopCannotEndAnActuallyBoundInviteSnapshot() {
        InMemoryAudioStore store = new InMemoryAudioStore();
        AudioBroadcastManager manager = manager(store);
        AudioBroadcastSession session = durableSession(
                "bound-stop", "bound-stop-device", "bound-stop-channel", 405L);
        assertTrue(withTenant(() -> manager.tryCreateRecoverableSession(session, "bound-stop-token")
                .created()));
        AudioBroadcastManager.ResourceBinding binding = resourceBinding(session, false);
        assertEquals(AudioBroadcastManager.ResourceBindStatus.BOUND, withTenant(() ->
                manager.bindInviteResources(session.getSessionId(),
                        session.getDeviceIdentification(), session.getChannelIdentification(), binding).status()));

        assertEquals(AudioBroadcastManager.EndWaitingOutcome.RESOURCE_PRESENT, withTenant(() ->
                manager.markEndedIfResourceFree(session.getSessionId(),
                        session.getDeviceIdentification(), session.getChannelIdentification())));
        AudioBroadcastSession unchanged = withTenant(() -> manager.getSession(session.getSessionId()));
        assertEquals(AudioBroadcastSession.STAGE_WAITING, unchanged.getLifecycleStage());
        assertEquals(AudioBroadcastSession.RESOURCE_STAGE_BOUND, unchanged.getResourceStage());
        assertEquals(binding.remoteContactUri(), unchanged.getRemoteContactUri());
        assertEquals(binding.remoteFromUri(), unchanged.getRemoteFromUri());
        assertEquals(binding.localToUri(), unchanged.getLocalToUri());
        assertEquals(binding.localContactUri(), unchanged.getLocalContactUri());
        assertEquals(binding.ssrc(), unchanged.getSsrc());
        assertEquals(binding.localRtpPort(), unchanged.getLocalRtpPort());
    }

    @Test
    void userStopTerminalizationIsExactRetainsResourcesAndKeepsReplayDeadline() {
        InMemoryAudioStore store = new InMemoryAudioStore();
        AudioBroadcastManager manager = manager(store);
        AudioBroadcastSession session = durableSession(
                "user-stop-bound", "user-stop-device", "user-stop-channel", 4051L);
        assertTrue(withTenant(() -> manager.tryCreateRecoverableSession(
                session, "user-stop-token").created()));
        AudioBroadcastManager.ResourceBinding binding = resourceBinding(session, false);
        assertEquals(AudioBroadcastManager.ResourceBindStatus.BOUND, withTenant(() ->
                manager.bindInviteResources(session.getSessionId(),
                        session.getDeviceIdentification(), session.getChannelIdentification(),
                        binding).status()));

        AudioBroadcastManager.UserStopTerminalResult first = withTenant(() ->
                manager.terminalizeForUserStop(session.getSessionId(),
                        session.getDeviceIdentification(), session.getChannelIdentification()));

        assertEquals(AudioBroadcastManager.UserStopTerminalStatus.TERMINALIZED, first.status());
        assertEquals(AudioBroadcastCatchStatusEnum.Ended, first.session().getStatus());
        assertEquals(AudioBroadcastSession.STAGE_TERMINAL, first.session().getLifecycleStage());
        assertEquals(AudioBroadcastSession.RESOURCE_STAGE_STOPPING,
                first.session().getResourceStage());
        assertEquals(binding.inviteCallId(), first.session().getInviteCallId());
        assertEquals(binding.ssrc(), first.session().getSsrc());
        assertEquals(binding.localRtpPort(), first.session().getLocalRtpPort());
        long fixedDeadline = first.session().getNextActionEpochMillis();

        AudioBroadcastManager.UserStopTerminalResult replay = withTenant(() ->
                manager.terminalizeForUserStop(session.getSessionId(),
                        session.getDeviceIdentification(), session.getChannelIdentification()));
        assertEquals(AudioBroadcastManager.UserStopTerminalStatus.ALREADY_TERMINAL,
                replay.status());
        assertEquals(fixedDeadline, replay.session().getNextActionEpochMillis());
        assertEquals(0L, replay.session().getLocalByeCseq());
        assertNull(replay.session().getLocalByeBranch());
    }

    @Test
    void userStopReturnsDurableAuthoritativeSnapshotWhenNextProjectionReadFails() {
        InMemoryAudioStore store = new InMemoryAudioStore();
        AudioBroadcastManager manager = manager(store);
        AudioBroadcastSession session = durableSession(
                "user-stop-authoritative", "user-stop-device-a",
                "user-stop-channel-a", 4052L);
        assertTrue(withTenant(() -> manager.tryCreateRecoverableSession(
                session, "user-stop-authoritative-token").created()));
        AudioBroadcastManager.ResourceBinding binding = resourceBinding(session, false);
        assertEquals(AudioBroadcastManager.ResourceBindStatus.BOUND, withTenant(() ->
                manager.bindInviteResources(session.getSessionId(),
                        session.getDeviceIdentification(), session.getChannelIdentification(),
                        binding).status()));
        store.failObjectReadAfterSessionCasOnCall(sessionKey(session.getSessionId()), 3);

        AudioBroadcastManager.UserStopTerminalResult stopped = withTenant(() ->
                manager.terminalizeForUserStop(session.getSessionId(),
                        session.getDeviceIdentification(), session.getChannelIdentification()));

        assertEquals(AudioBroadcastManager.UserStopTerminalStatus.TERMINALIZED,
                stopped.status());
        assertEquals(AudioBroadcastSession.STAGE_TERMINAL,
                stopped.session().getLifecycleStage());
        assertEquals(AudioBroadcastSession.RESOURCE_STAGE_STOPPING,
                stopped.session().getResourceStage());
        assertNull(withTenant(() -> manager.getSession(session.getSessionId())),
                "the injected next projection read must fail after durable stop acceptance");
        AudioBroadcastSession recovery = manager.getRecovery(TENANT_ID, session.getSessionId());
        assertEquals(AudioBroadcastSession.STAGE_TERMINAL, recovery.getLifecycleStage());
        assertEquals(AudioBroadcastSession.RESOURCE_STAGE_STOPPING,
                recovery.getResourceStage());
    }

    @Test
    void eachDialogUriIdentityChangeConflictsAfterTheFirstBind() {
        InMemoryAudioStore store = new InMemoryAudioStore();
        AudioBroadcastManager manager = manager(store);
        AudioBroadcastSession session = durableSession(
                "uri-conflict", "uri-conflict-device", "uri-conflict-channel", 406L);
        assertTrue(withTenant(() -> manager.tryCreateRecoverableSession(session, "uri-conflict-token")
                .created()));
        AudioBroadcastManager.ResourceBinding bound = resourceBinding(session, false);
        assertEquals(AudioBroadcastManager.ResourceBindStatus.BOUND, withTenant(() ->
                manager.bindInviteResources(session.getSessionId(),
                        session.getDeviceIdentification(), session.getChannelIdentification(), bound).status()));
        for (AudioBroadcastManager.ResourceBinding changed : List.of(
                copyWithUris(bound, "sip:" + session.getDeviceIdentification()
                        + "@192.0.2.10:5060", bound.remoteFromUri(), bound.localToUri(), bound.localContactUri()),
                copyWithUris(bound, bound.remoteContactUri(), "sip:" + session.getDeviceIdentification()
                        + "@3402000001", bound.localToUri(), bound.localContactUri()),
                copyWithUris(bound, bound.remoteContactUri(), bound.remoteFromUri(),
                        "sip:34020000002000000001@3402000001", bound.localContactUri()),
                copyWithUris(bound, bound.remoteContactUri(), bound.remoteFromUri(), bound.localToUri(),
                        "sip:34020000002000000001@192.0.2.20:5060;transport=udp"))) {
            assertEquals(AudioBroadcastManager.ResourceBindStatus.CONFLICT, withTenant(() ->
                    manager.bindInviteResources(session.getSessionId(),
                            session.getDeviceIdentification(), session.getChannelIdentification(), changed).status()));
        }
    }

    @Test
    void resourceBindingRejectsUriRoleAndCanonicalPortMismatches() {
        AudioBroadcastSession session = durableSession(
                "uri-role", "uri-role-device", "uri-role-channel", 407L);
        AudioBroadcastManager.ResourceBinding binding = resourceBinding(session, false);
        assertThrows(IllegalArgumentException.class, () -> copyWithUris(binding,
                binding.remoteContactUri(), "sip:another-device@3402000000",
                binding.localToUri(), binding.localContactUri()));
        assertThrows(IllegalArgumentException.class, () -> copyWithUris(binding,
                "sip:" + session.getDeviceIdentification() + "@192.0.2.10:05060;transport=udp",
                binding.remoteFromUri(), binding.localToUri(), binding.localContactUri()));
        assertThrows(IllegalArgumentException.class, () -> copyWithUris(binding,
                binding.remoteContactUri(), binding.remoteFromUri(), binding.localToUri(),
                "sip:34020000002000000001@192.0.2.99:5060"));
    }

    @Test
    void corruptRecoveryUriRoleTupleFailsClosed() {
        InMemoryAudioStore store = new InMemoryAudioStore();
        AudioBroadcastManager manager = manager(store);
        AudioBroadcastSession session = durableSession(
                "uri-recovery", "uri-recovery-device", "uri-recovery-channel", 408L);
        assertTrue(withTenant(() -> manager.tryCreateRecoverableSession(session, "uri-recovery-token")
                .created()));
        assertEquals(AudioBroadcastManager.ResourceBindStatus.BOUND, withTenant(() ->
                manager.bindInviteResources(session.getSessionId(),
                        session.getDeviceIdentification(), session.getChannelIdentification(),
                        resourceBinding(session, false)).status()));
        AudioBroadcastSession corrupt = manager.getRecovery(TENANT_ID, session.getSessionId());
        corrupt.setRemoteContactUri("sip:another-device@192.0.2.10:5060;transport=udp");
        store.corruptRecovery(TENANT_ID, session.getSessionId(), JSON.toJSONString(corrupt),
                corrupt.getNextActionEpochMillis());

        assertThrows(IllegalStateException.class,
                () -> manager.getRecovery(TENANT_ID, session.getSessionId()));
    }

    @Test
    void expiredSessionLockInterleavingStillProducesOnlyOneFinalPublishGrant() throws Exception {
        InMemoryAudioStore delegate = new InMemoryAudioStore();
        CountDownLatch staleSessionWriteLanded = new CountDownLatch(1);
        CountDownLatch resumeStaleHolder = new CountDownLatch(1);
        BlockingAfterPutStore staleStore = new BlockingAfterPutStore(
                delegate, staleSessionWriteLanded, resumeStaleHolder);
        AudioBroadcastManager staleNode = new AudioBroadcastManager(
                staleStore, immediateLock(), delegate::currentTimeMillis, () -> "attempt-stale");
        AudioBroadcastManager recoveringNode = new AudioBroadcastManager(
                delegate, immediateLock(), delegate::currentTimeMillis, () -> "attempt-recovery");
        AudioBroadcastSession session = session("expired-lock-race");
        assertTrue(withTenant(() -> recoveringNode.tryCreateSession(session, "race-token")));
        withTenant(() -> {
            staleStore.blockBeforeNextSessionCas(sessionKey(session.getSessionId()));
            return true;
        });
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<AudioBroadcastManager.TalkPublishAuthorization> stale = executor.submit(() ->
                    withTenant(() -> staleNode.authorizeTalkPublish(
                            session.getSessionId(), "race-token", session.getMediaIdentification(),
                            session.getApp(), session.getStream())));
            assertTrue(staleSessionWriteLanded.await(5, TimeUnit.SECONDS));

            delegate.advance(Duration.ofSeconds(6));

            AudioBroadcastManager.TalkPublishAuthorization recovered = withTenant(() ->
                    recoveringNode.authorizeTalkPublish(
                            session.getSessionId(), "race-token", session.getMediaIdentification(),
                            session.getApp(), session.getStream()));
            assertTrue(withTenant(() -> recoveringNode.markEnded(session.getSessionId())));
            resumeStaleHolder.countDown();
            AudioBroadcastManager.TalkPublishAuthorization staleResult = stale.get();

            assertEquals(1L, java.util.stream.Stream.of(recovered, staleResult)
                    .filter(AudioBroadcastManager.TalkPublishAuthorization::authorized)
                    .count());
            assertTrue(recovered.authorized());
            assertFalse(staleResult.authorized());
            AudioBroadcastSession terminal = withTenant(() ->
                    recoveringNode.getSession(session.getSessionId()));
            assertEquals(AudioBroadcastCatchStatusEnum.Ended, terminal.getStatus());
            assertFalse(terminal.isRtpStarted());
        } finally {
            resumeStaleHolder.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void deviceBarrierCannotStartBeforeFinalGrantAndFinalWinnerSeesLateDeviceReadiness() throws Exception {
        InMemoryAudioStore delegate = new InMemoryAudioStore();
        CountDownLatch publishPrepared = new CountDownLatch(1);
        CountDownLatch resumePublisher = new CountDownLatch(1);
        BlockingAfterPutStore publisherStore = new BlockingAfterPutStore(
                delegate, publishPrepared, resumePublisher);
        AudioBroadcastManager publisher = new AudioBroadcastManager(
                publisherStore, immediateLock(), delegate::currentTimeMillis, () -> "attempt-publisher");
        AudioBroadcastManager deviceNode = new AudioBroadcastManager(
                delegate, immediateLock(), delegate::currentTimeMillis, () -> "unused-attempt");
        AudioBroadcastSession session = session("device-before-final-grant");
        assertTrue(withTenant(() -> deviceNode.tryCreateSession(session, "race-token")));
        withTenant(() -> {
            publisherStore.blockAfterNextSessionCas(sessionKey(session.getSessionId()));
            return true;
        });
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<AudioBroadcastManager.TalkPublishAuthorization> publish = executor.submit(() ->
                    withTenant(() -> publisher.authorizeTalkPublish(
                            session.getSessionId(), "race-token", session.getMediaIdentification(),
                            session.getApp(), session.getStream())));
            assertTrue(publishPrepared.await(5, TimeUnit.SECONDS));

            AudioBroadcastManager.BarrierResult device = withTenant(() ->
                    deviceNode.markDeviceReady(session.getSessionId()));
            assertFalse(device.shouldStartRtp());
            resumePublisher.countDown();
            AudioBroadcastManager.TalkPublishAuthorization granted = publish.get();

            assertTrue(granted.authorized());
            assertTrue(granted.shouldStartRtp());
            assertTrue(granted.session().isDeviceReady());
        } finally {
            resumePublisher.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void deviceNodeMayWinStartAfterFinalGrantWithoutDenyingThePublishGrantWinner() throws Exception {
        InMemoryAudioStore delegate = new InMemoryAudioStore();
        CountDownLatch finalGrantLanded = new CountDownLatch(1);
        CountDownLatch resumePublisher = new CountDownLatch(1);
        BlockingAfterPutStore publisherStore = new BlockingAfterPutStore(
                delegate, finalGrantLanded, resumePublisher);
        AudioBroadcastManager publisher = new AudioBroadcastManager(
                publisherStore, immediateLock(), delegate::currentTimeMillis, () -> "attempt-publisher");
        AudioBroadcastManager deviceNode = new AudioBroadcastManager(
                delegate, immediateLock(), delegate::currentTimeMillis, () -> "unused-device");
        AudioBroadcastSession session = session("device-wins-after-final-grant");
        assertTrue(withTenant(() -> deviceNode.tryCreateSession(session, "race-token")));
        withTenant(() -> {
            publisherStore.blockAfterNextFinalGrant(tokenKey(session.getSessionId()));
            return true;
        });

        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<AudioBroadcastManager.TalkPublishAuthorization> publish = executor.submit(() ->
                    withTenant(() -> publisher.authorizeTalkPublish(
                            session.getSessionId(), "race-token", session.getMediaIdentification(),
                            session.getApp(), session.getStream())));
            assertTrue(finalGrantLanded.await(5, TimeUnit.SECONDS));

            AudioBroadcastManager.BarrierResult device = withTenant(() ->
                    deviceNode.markDeviceReady(session.getSessionId()));
            assertTrue(device.shouldStartRtp());
            resumePublisher.countDown();
            AudioBroadcastManager.TalkPublishAuthorization granted = publish.get();

            assertTrue(granted.authorized());
            assertFalse(granted.shouldStartRtp());
            assertTrue(granted.session().isRtpStarted());
            assertEquals(device.session().getStartAttemptId(), granted.session().getStartAttemptId());
        } finally {
            resumePublisher.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void appliedStartSessionCasResponseFailureIsRecoveredOnlyByItsStartAttemptId() {
        InMemoryAudioStore store = new InMemoryAudioStore();
        AudioBroadcastManager manager = manager(store);
        AudioBroadcastSession session = session("start-session-cas-unknown");
        assertTrue(withTenant(() -> manager.tryCreateSession(session, "token")));
        assertFalse(withTenant(() -> manager.markDeviceReady(session.getSessionId())).shouldStartRtp());
        withTenant(() -> {
            store.failNextStartSessionCasAfterWrite(sessionKey(session.getSessionId()));
            return true;
        });

        AudioBroadcastManager.TalkPublishAuthorization authorization = withTenant(() ->
                manager.authorizeTalkPublish(session.getSessionId(), "token",
                        session.getMediaIdentification(), session.getApp(), session.getStream()));

        assertTrue(authorization.authorized());
        assertTrue(authorization.shouldStartRtp());
        assertTrue(authorization.session().isRtpStarted());
        assertTrue(authorization.session().getStartAttemptId() != null);
    }

    @Test
    void failedChannelRenewalAfterStartCasKeepsTheUniqueStartWinnerWhenOwnerIsUnchanged() {
        InMemoryAudioStore store = new InMemoryAudioStore();
        AudioBroadcastManager manager = manager(store);
        AudioBroadcastSession session = session("start-channel-renewal-unknown");
        assertTrue(withTenant(() -> manager.tryCreateSession(session, "token")));
        assertFalse(withTenant(() -> manager.markDeviceReady(session.getSessionId())).shouldStartRtp());
        withTenant(() -> {
            store.failCompareAndExpireOnCall(channelKey(session), 2);
            return true;
        });

        AudioBroadcastManager.TalkPublishAuthorization authorization = withTenant(() ->
                manager.authorizeTalkPublish(session.getSessionId(), "token",
                        session.getMediaIdentification(), session.getApp(), session.getStream()));

        assertTrue(authorization.authorized());
        assertTrue(authorization.shouldStartRtp());
        assertTrue(authorization.session().isRtpStarted());
    }

    @Test
    void unprovenChannelTtlAfterStartCasFailsClosedEvenWhenOwnerReadMatches() {
        InMemoryAudioStore store = new InMemoryAudioStore();
        AudioBroadcastManager manager = manager(store);
        AudioBroadcastSession session = session("start-channel-ttl-unproven");
        assertTrue(withTenant(() -> manager.tryCreateSession(session, "token")));
        assertFalse(withTenant(() -> manager.markDeviceReady(session.getSessionId())).shouldStartRtp());
        withTenant(() -> {
            store.failCompareAndExpireStartingAtCall(channelKey(session), 2, 2);
            return true;
        });

        AudioBroadcastManager.TalkPublishAuthorization authorization = withTenant(() ->
                manager.authorizeTalkPublish(session.getSessionId(), "token",
                        session.getMediaIdentification(), session.getApp(), session.getStream()));

        assertFalse(authorization.authorized());
        assertFalse(authorization.shouldStartRtp());
        AudioBroadcastSession journal = (AudioBroadcastSession) withTenant(() ->
                store.value(sessionKey(session.getSessionId())));
        assertTrue(journal.isRtpStarted());
        assertTrue(journal.getStartAttemptId() != null);
        assertEquals(Duration.ofSeconds(20), withTenant(() -> store.ttl(channelKey(session))));
    }

    @Test
    void unknownOwnerAfterAppliedStartCasFailsClosedWithoutGrantingMediaStart() {
        InMemoryAudioStore store = new InMemoryAudioStore();
        AudioBroadcastManager manager = manager(store);
        AudioBroadcastSession session = session("start-owner-unknown");
        assertTrue(withTenant(() -> manager.tryCreateSession(session, "token")));
        assertFalse(withTenant(() -> manager.markDeviceReady(session.getSessionId())).shouldStartRtp());
        withTenant(() -> {
            store.failOwnerReadAfterCompareAndExpireOnCall(channelKey(session), 2);
            return true;
        });

        AudioBroadcastManager.TalkPublishAuthorization authorization = withTenant(() ->
                manager.authorizeTalkPublish(session.getSessionId(), "token",
                        session.getMediaIdentification(), session.getApp(), session.getStream()));

        assertFalse(authorization.authorized());
        assertFalse(authorization.shouldStartRtp());
        AudioBroadcastSession journal = (AudioBroadcastSession) withTenant(() ->
                store.value(sessionKey(session.getSessionId())));
        assertTrue(journal.isRtpStarted());
        assertTrue(journal.getStartAttemptId() != null);
        assertTrue(withTenant(() -> store.stringValue(tokenKey(session.getSessionId())))
                .contains("GRANTED"));
    }

    @Test
    void staleConnectedTouchCannotRaiseTerminalTtlAfterEndedCasWins() throws Exception {
        InMemoryAudioStore delegate = new InMemoryAudioStore();
        CountDownLatch touchReadOldSession = new CountDownLatch(1);
        CountDownLatch resumeStaleTouch = new CountDownLatch(1);
        BlockingAfterPutStore staleTouchStore = new BlockingAfterPutStore(
                delegate, touchReadOldSession, resumeStaleTouch);
        AudioBroadcastManager staleTouchNode = new AudioBroadcastManager(
                staleTouchStore, immediateLock(), delegate::currentTimeMillis, () -> "unused-touch");
        AudioBroadcastManager terminalNode = new AudioBroadcastManager(
                delegate, immediateLock(), delegate::currentTimeMillis, () -> "attempt-active");
        AudioBroadcastSession session = session("stale-touch-terminal");
        assertTrue(withTenant(() -> terminalNode.tryCreateSession(session, "touch-token")));
        assertTrue(withTenant(() -> terminalNode.authorizeTalkPublish(
                session.getSessionId(), "touch-token", session.getMediaIdentification(),
                session.getApp(), session.getStream()).authorized()));
        assertTrue(withTenant(() -> terminalNode.markDeviceReady(session.getSessionId())).shouldStartRtp());
        assertTrue(withTenant(() -> terminalNode.markRtpStartedSuccess(
                session.getSessionId(), "2026-08-30T08:00:00Z")));
        withTenant(() -> {
            staleTouchStore.blockBeforeNextSessionCas(sessionKey(session.getSessionId()));
            return true;
        });
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<Boolean> staleTouch = executor.submit(() ->
                    withTenant(() -> staleTouchNode.touchConnectedSession(session.getSessionId())));
            assertTrue(touchReadOldSession.await(5, TimeUnit.SECONDS));
            assertTrue(withTenant(() -> terminalNode.markEnded(session.getSessionId())));
            Duration terminalTtl = withTenant(() ->
                    delegate.ttl(sessionKey(session.getSessionId())));
            resumeStaleTouch.countDown();

            assertFalse(staleTouch.get());
            assertEquals(AudioBroadcastCatchStatusEnum.Ended,
                    withTenant(() -> terminalNode.getSession(session.getSessionId())).getStatus());
            assertEquals(terminalTtl,
                    withTenant(() -> delegate.ttl(sessionKey(session.getSessionId()))));
        } finally {
            resumeStaleTouch.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void staleRtpSuccessCannotReviveSessionAfterEndedCasWins() throws Exception {
        InMemoryAudioStore delegate = new InMemoryAudioStore();
        CountDownLatch successReadStarting = new CountDownLatch(1);
        CountDownLatch resumeStaleSuccess = new CountDownLatch(1);
        BlockingAfterPutStore staleSuccessStore = new BlockingAfterPutStore(
                delegate, successReadStarting, resumeStaleSuccess);
        AudioBroadcastManager staleSuccessNode = new AudioBroadcastManager(
                staleSuccessStore, immediateLock(), delegate::currentTimeMillis, () -> "unused-success");
        AudioBroadcastManager terminalNode = new AudioBroadcastManager(
                delegate, immediateLock(), delegate::currentTimeMillis, () -> "attempt-starting");
        AudioBroadcastSession session = session("stale-success-terminal");
        assertTrue(withTenant(() -> terminalNode.tryCreateSession(session, "success-token")));
        assertTrue(withTenant(() -> terminalNode.authorizeTalkPublish(
                session.getSessionId(), "success-token", session.getMediaIdentification(),
                session.getApp(), session.getStream()).authorized()));
        assertTrue(withTenant(() -> terminalNode.markDeviceReady(session.getSessionId())).shouldStartRtp());
        withTenant(() -> {
            staleSuccessStore.blockBeforeNextSessionCas(sessionKey(session.getSessionId()));
            return true;
        });
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<Boolean> staleSuccess = executor.submit(() -> withTenant(() ->
                    staleSuccessNode.markRtpStartedSuccess(
                            session.getSessionId(), "2026-08-30T08:00:00Z")));
            assertTrue(successReadStarting.await(5, TimeUnit.SECONDS));
            assertTrue(withTenant(() -> terminalNode.markEnded(session.getSessionId())));
            resumeStaleSuccess.countDown();

            assertFalse(staleSuccess.get());
            AudioBroadcastSession terminal = withTenant(() ->
                    terminalNode.getSession(session.getSessionId()));
            assertEquals(AudioBroadcastCatchStatusEnum.Ended, terminal.getStatus());
            assertFalse(terminal.isRtpStarted());
        } finally {
            resumeStaleSuccess.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void rtpStartSuccessAndFailureAreFencedByStartingState() {
        InMemoryAudioStore successStore = new InMemoryAudioStore();
        AudioBroadcastManager successManager = manager(successStore);
        AudioBroadcastSession successful = session("rtp-success");
        assertTrue(withTenant(() -> successManager.tryCreateSession(successful, "token")));
        assertTrue(withTenant(() -> successManager.authorizeTalkPublish(
                successful.getSessionId(), "token", successful.getMediaIdentification(),
                successful.getApp(), successful.getStream()).authorized()));
        assertTrue(withTenant(() -> successManager.markDeviceReady(successful.getSessionId())).shouldStartRtp());

        assertTrue(withTenant(() -> successManager.markRtpStartedSuccess(
                successful.getSessionId(), "2026-08-30T08:00:00Z")));
        assertFalse(withTenant(() -> successManager.markRtpStartFailed(
                successful.getSessionId(), "late", "late failure")));
        AudioBroadcastSession active = withTenant(() -> successManager.getSession(successful.getSessionId()));
        assertEquals(AudioBroadcastCatchStatusEnum.Ok, active.getStatus());
        assertEquals("2026-08-30T08:00:00Z", active.getConnectedAt());
        assertNull(active.getErrorCode());
        assertEquals(Duration.ofMinutes(5),
                withTenant(() -> successStore.ttl(sessionKey(successful.getSessionId()))));

        InMemoryAudioStore failureStore = new InMemoryAudioStore();
        AudioBroadcastManager failureManager = manager(failureStore);
        AudioBroadcastSession failed = session("rtp-failed");
        assertTrue(withTenant(() -> failureManager.tryCreateSession(failed, "token")));
        assertTrue(withTenant(() -> failureManager.authorizeTalkPublish(
                failed.getSessionId(), "token", failed.getMediaIdentification(),
                failed.getApp(), failed.getStream()).authorized()));
        assertTrue(withTenant(() -> failureManager.markDeviceReady(failed.getSessionId())).shouldStartRtp());

        assertTrue(withTenant(() -> failureManager.markRtpStartFailed(
                failed.getSessionId(), "109_002_005", "rtp start failed")));
        assertFalse(withTenant(() -> failureManager.markRtpStartedSuccess(
                failed.getSessionId(), "late-success")));
        AudioBroadcastSession terminal = withTenant(() -> failureManager.getSession(failed.getSessionId()));
        assertEquals(AudioBroadcastCatchStatusEnum.Failed, terminal.getStatus());
        assertFalse(terminal.isRtpStarted());
        assertEquals("109_002_005", terminal.getErrorCode());
        assertEquals(Duration.ofSeconds(60),
                withTenant(() -> failureStore.ttl(sessionKey(failed.getSessionId()))));
    }

    @Test
    void duplicateBarrierOnActiveSessionRenewsRatherThanShrinksTheFiveMinuteTtl() {
        InMemoryAudioStore store = new InMemoryAudioStore();
        AudioBroadcastManager manager = manager(store);
        AudioBroadcastSession session = session("active-duplicate-barrier");
        assertTrue(withTenant(() -> manager.tryCreateSession(session, "token")));
        assertTrue(withTenant(() -> manager.authorizeTalkPublish(
                session.getSessionId(), "token", session.getMediaIdentification(),
                session.getApp(), session.getStream()).authorized()));
        assertTrue(withTenant(() -> manager.markDeviceReady(session.getSessionId())).shouldStartRtp());
        assertTrue(withTenant(() -> manager.markRtpStartedSuccess(
                session.getSessionId(), "2026-08-30T08:00:00Z")));
        store.advance(Duration.ofMinutes(4));

        AudioBroadcastManager.BarrierResult duplicate =
                withTenant(() -> manager.markPublishReady(session.getSessionId()));

        assertFalse(duplicate.shouldStartRtp());
        assertEquals(AudioBroadcastCatchStatusEnum.Ok, duplicate.session().getStatus());
        assertTrue(duplicate.session().isRtpStarted());
        assertEquals(Duration.ofMinutes(5),
                withTenant(() -> store.ttl(sessionKey(session.getSessionId()))));
        assertEquals(Duration.ofMinutes(5), withTenant(() -> store.ttl(channelKey(session))));
    }

    @Test
    void terminalOrErroredSessionCannotBeReclaimedByALateBarrier() {
        InMemoryAudioStore store = new InMemoryAudioStore();
        AudioBroadcastManager manager = manager(store);
        AudioBroadcastSession session = session("terminal-late-barrier");
        session.setErrorCode("109_001_001");
        assertTrue(withTenant(() -> manager.tryCreateSession(session, "token")));
        withTenant(() -> {
            manager.saveTerminalSession(session);
            return true;
        });

        AudioBroadcastManager.BarrierResult late =
                withTenant(() -> manager.markDeviceReady(session.getSessionId()));

        assertNull(late.session());
        assertFalse(late.shouldStartRtp());
        AudioBroadcastSession persisted = withTenant(() -> manager.getSession(session.getSessionId()));
        assertEquals(AudioBroadcastCatchStatusEnum.Failed, persisted.getStatus());
        assertFalse(persisted.isDeviceReady());
        assertFalse(persisted.isRtpStarted());
    }

    @Test
    void publishEventFailureTurnsAStartClaimIntoTerminalFailureAndBlocksLateStart() {
        InMemoryAudioStore store = new InMemoryAudioStore();
        AudioBroadcastManager manager = manager(store);
        AudioBroadcastSession session = session("publish-event-failed");
        assertTrue(withTenant(() -> manager.tryCreateSession(session, "token")));
        withTenant(() -> manager.markDeviceReady(session.getSessionId()));
        AudioBroadcastManager.TalkPublishAuthorization claim = withTenant(() ->
                manager.authorizeTalkPublish(session.getSessionId(), "token",
                        session.getMediaIdentification(), session.getApp(), session.getStream()));
        assertTrue(claim.shouldStartRtp());
        assertEquals(AudioBroadcastCatchStatusEnum.Starting, claim.session().getStatus());

        assertTrue(withTenant(() -> manager.markPublishEventFailed(
                session.getSessionId(), "109_002_005", "publish event dispatch failed")));

        AudioBroadcastSession terminal = withTenant(() -> manager.getSession(session.getSessionId()));
        assertEquals(AudioBroadcastCatchStatusEnum.Failed, terminal.getStatus());
        assertFalse(terminal.isRtpStarted());
        assertEquals("109_002_005", terminal.getErrorCode());
        assertEquals(Duration.ofSeconds(60),
                withTenant(() -> store.ttl(sessionKey(session.getSessionId()))));
        AudioBroadcastManager.BarrierResult late =
                withTenant(() -> manager.markDeviceReady(session.getSessionId()));
        assertNull(late.session());
        assertFalse(late.shouldStartRtp());
        assertFalse(withTenant(() -> manager.markRtpStartedSuccess(
                session.getSessionId(), "late-success")));
    }

    @Test
    void barrierLockFailureIsFailClosedAndDoesNotMutateSession() {
        InMemoryAudioStore store = new InMemoryAudioStore();
        DistributedLock unavailable = mock(DistributedLock.class);
        AudioBroadcastManager manager = new AudioBroadcastManager(store, unavailable);
        AudioBroadcastSession session = session("lock-unavailable");
        assertTrue(withTenant(() -> manager.tryCreateSession(session, "token")));

        assertThrows(IllegalStateException.class,
                () -> withTenant(() -> manager.markPublishReady(session.getSessionId())));

        AudioBroadcastSession persisted = withTenant(() -> manager.getSession(session.getSessionId()));
        assertFalse(persisted.isPublishReady());
        assertFalse(persisted.isRtpStarted());
    }

    @Test
    void failedTokenWriteRemovesTheUnchangedOwnedChannelClaim() {
        InMemoryAudioStore store = new InMemoryAudioStore();
        AudioBroadcastManager manager = manager(store);
        AudioBroadcastSession session = session("failed-session");
        store.failWritesContaining("publish_token");

        assertThrows(IllegalStateException.class,
                () -> withTenant(() -> manager.tryCreateSession(session, "token")));

        withTenant(() -> {
            assertNull(store.value(sessionKey(session.getSessionId())));
            assertNull(store.stringValue(tokenKey(session.getSessionId())));
            assertNull(store.stringValue(channelKey(session)));
            return true;
        });

        store.clearWriteFailure();
        assertTrue(withTenant(() -> manager.tryCreateSession(session("replacement"), "replacement-token")));
    }

    @Test
    void failedCreationCompensationPreservesAReplacementChannelClaim() {
        InMemoryAudioStore store = new InMemoryAudioStore();
        AudioBroadcastManager manager = manager(store);
        AudioBroadcastSession session = session("failed-owner");
        withTenant(() -> {
            store.replaceBeforeWriteFailure("publish_token", channelKey(session), "replacement-owner");
            return true;
        });

        assertThrows(IllegalStateException.class,
                () -> withTenant(() -> manager.tryCreateSession(session, "token")));

        assertEquals("replacement-owner", withTenant(() -> store.stringValue(channelKey(session))));
        assertNull(withTenant(() -> store.value(sessionKey(session.getSessionId()))));
    }

    @Test
    void activeTouchSlidesBothSessionAndChannelAndTerminalRetainsResult() {
        InMemoryAudioStore store = new InMemoryAudioStore();
        AudioBroadcastManager manager = manager(store);
        AudioBroadcastSession session = session("lifecycle-session");
        assertTrue(withTenant(() -> manager.tryCreateSession(session, "token")));

        store.advance(Duration.ofSeconds(5));
        withTenant(() -> {
            manager.saveWaitingSession(session);
            return true;
        });
        assertEquals(Duration.ofSeconds(20), withTenant(() -> store.ttl(sessionKey(session.getSessionId()))));
        assertEquals(Duration.ofSeconds(20), withTenant(() -> store.ttl(channelKey(session))));

        makeConnected(session);
        withTenant(() -> {
            manager.saveActiveSession(session);
            return true;
        });
        assertEquals(Duration.ofMinutes(5), withTenant(() -> store.ttl(sessionKey(session.getSessionId()))));
        assertEquals(Duration.ofMinutes(5), withTenant(() -> store.ttl(channelKey(session))));

        store.advance(Duration.ofMinutes(4));
        assertTrue(withTenant(() -> manager.touchConnectedSession(session.getSessionId())));
        assertEquals(Duration.ofMinutes(5), withTenant(() -> store.ttl(sessionKey(session.getSessionId()))));
        assertEquals(Duration.ofMinutes(5), withTenant(() -> store.ttl(channelKey(session))));

        store.advance(Duration.ofMinutes(4));
        assertTrue(withTenant(() -> manager.touchConnectedSession(session.getSessionId())));
        assertEquals(session.getSessionId(),
                withTenant(() -> manager.getSession(session.getSessionId()).getSessionId()));
        assertEquals(Duration.ofMinutes(5), withTenant(() -> store.ttl(sessionKey(session.getSessionId()))));
        assertEquals(Duration.ofMinutes(5), withTenant(() -> store.ttl(channelKey(session))));

        withTenant(() -> {
            manager.saveTerminalSession(session);
            return true;
        });
        assertEquals(Duration.ofSeconds(60), withTenant(() -> store.ttl(sessionKey(session.getSessionId()))));
        assertEquals(Duration.ofSeconds(60), withTenant(() -> store.ttl(channelKey(session))));
        assertNull(withTenant(() -> store.stringValue(tokenKey(session.getSessionId()))));
    }

    @Test
    void terminalPersistentOwnerBlocksReplacementUntilExactRecoveryCompletion() {
        InMemoryAudioStore store = new InMemoryAudioStore();
        AudioBroadcastManager manager = manager(store);
        AudioBroadcastSession first = session("terminal-owner");
        assertTrue(withTenant(() -> manager.tryCreateSession(first, "first-token")));
        withTenant(() -> {
            manager.saveTerminalSession(first);
            return true;
        });

        assertFalse(withTenant(() -> manager.tryCreateSession(session("too-early"), "second-token")));
        store.advance(Duration.ofSeconds(60));
        AudioBroadcastManager.RecoveryTask terminal = manager
                .listDueForTenant(TENANT_ID, 64).getFirst();
        assertTrue(manager.completeRecovery(terminal));
        assertTrue(withTenant(() -> manager.tryCreateSession(session("after-expiry"), "third-token")));
    }

    @Test
    void semanticTerminalTransitionsAreIdempotentAndNeverRefreshOrTouchTerminalTtl() {
        InMemoryAudioStore store = new InMemoryAudioStore();
        AudioBroadcastManager manager = manager(store);
        AudioBroadcastSession session = session("terminal-idempotency");
        assertTrue(withTenant(() -> manager.tryCreateSession(session, "token")));

        assertTrue(withTenant(() -> manager.markEnded(session.getSessionId())));
        assertEquals(Duration.ofSeconds(60),
                withTenant(() -> store.ttl(sessionKey(session.getSessionId()))));
        store.advance(Duration.ofSeconds(20));

        assertFalse(withTenant(() -> manager.markEnded(session.getSessionId())));
        assertFalse(withTenant(() -> manager.markFailed(
                session.getSessionId(), "late", "late failure")));
        assertFalse(withTenant(() -> manager.touchConnectedSession(session.getSessionId())));
        assertEquals(Duration.ofSeconds(40),
                withTenant(() -> store.ttl(sessionKey(session.getSessionId()))));
        assertEquals(Duration.ofSeconds(40), withTenant(() -> store.ttl(channelKey(session))));
    }

    @Test
    void failureTransitionsRequireNonBlankCodeAndExplicitFailedStatusIsNeverDowngraded() {
        InMemoryAudioStore store = new InMemoryAudioStore();
        AudioBroadcastManager manager = manager(store);
        AudioBroadcastSession session = session("failure-validation");
        assertTrue(withTenant(() -> manager.tryCreateSession(session, "token")));

        assertThrows(IllegalArgumentException.class,
                () -> withTenant(() -> manager.markFailed(session.getSessionId(), " ", "failure")));
        assertThrows(IllegalArgumentException.class,
                () -> withTenant(() -> manager.markRtpStartFailed(session.getSessionId(), "", "failure")));

        session.setStatus(AudioBroadcastCatchStatusEnum.Failed);
        session.setErrorCode(null);
        session.setErrorMsg(null);
        withTenant(() -> {
            manager.saveTerminalSession(session);
            return true;
        });
        assertEquals(AudioBroadcastCatchStatusEnum.Failed,
                withTenant(() -> manager.getSession(session.getSessionId())).getStatus());
    }

    @Test
    void rawLifecycleMutationMethodsAreNotPublicBusinessApis() throws Exception {
        for (String method : List.of(
                "saveWaitingSession", "saveActiveSession", "saveTerminalSession",
                "touchActiveSession", "getActiveSession", "markPublishReady",
                "markDeviceReady")) {
            java.lang.reflect.Method lifecycleMethod = java.util.Arrays.stream(
                            AudioBroadcastManager.class.getDeclaredMethods())
                    .filter(candidate -> candidate.getName().equals(method))
                    .findFirst()
                    .orElseThrow();
            assertFalse(java.lang.reflect.Modifier.isPublic(lifecycleMethod.getModifiers()), method);
        }
    }

    @Test
    void sessionReadRejectsAStaleReverseIndex() {
        InMemoryAudioStore store = new InMemoryAudioStore();
        AudioBroadcastManager manager = manager(store);
        AudioBroadcastSession session = session("stale-session");
        assertTrue(withTenant(() -> manager.tryCreateSession(session, "token")));
        withTenant(() -> {
            store.put(channelKey(session), "newer-session", Duration.ofSeconds(20));
            return true;
        });

        assertNull(withTenant(() -> manager.getSession(session.getSessionId())));
    }

    @Test
    void activeReadDoesNotRenewAReplacementClaimSwappedAfterOwnershipLookup() {
        InMemoryAudioStore store = new InMemoryAudioStore();
        AudioBroadcastManager manager = manager(store);
        AudioBroadcastSession session = session("interleaved-read");
        assertTrue(withTenant(() -> manager.tryCreateSession(session, "token")));
        makeConnected(session);
        withTenant(() -> {
            manager.saveActiveSession(session);
            return true;
        });

        withTenant(() -> {
            store.replaceAfterNextRead(channelKey(session), "replacement-owner", Duration.ofSeconds(37));
            return true;
        });

        assertFalse(withTenant(() -> manager.touchConnectedSession(session.getSessionId())));
        assertEquals("replacement-owner", withTenant(() -> store.stringValue(channelKey(session))));
        assertEquals(Duration.ofSeconds(37), withTenant(() -> store.ttl(channelKey(session))));
    }

    @Test
    void lifecycleSaveDoesNotRenewAReplacementClaimSwappedAfterOwnershipLookup() {
        InMemoryAudioStore store = new InMemoryAudioStore();
        AudioBroadcastManager manager = manager(store);
        AudioBroadcastSession session = session("interleaved-save");
        assertTrue(withTenant(() -> manager.tryCreateSession(session, "token")));

        withTenant(() -> {
            store.replaceAfterNextRead(channelKey(session), "replacement-owner", Duration.ofSeconds(37));
            return true;
        });

        assertThrows(IllegalStateException.class,
                () -> withTenant(() -> {
                    manager.saveActiveSession(session);
                    return true;
                }));
        assertEquals("replacement-owner", withTenant(() -> store.stringValue(channelKey(session))));
        assertEquals(Duration.ofSeconds(37), withTenant(() -> store.ttl(channelKey(session))));
    }

    @Test
    void failedSessionRenewalDoesNotProlongOwnedChannel() {
        InMemoryAudioStore store = new InMemoryAudioStore();
        AudioBroadcastManager manager = manager(store);
        AudioBroadcastSession session = session("failed-renewal");
        assertTrue(withTenant(() -> manager.tryCreateSession(session, "token")));
        makeConnected(session);
        withTenant(() -> {
            manager.saveActiveSession(session);
            return true;
        });
        store.advance(Duration.ofSeconds(5));
        withTenant(() -> {
            store.failNextSessionCasReturningFalse(sessionKey(session.getSessionId()));
            return true;
        });

        assertFalse(withTenant(() -> manager.touchConnectedSession(session.getSessionId())));
        assertEquals(session.getSessionId(), withTenant(() -> store.stringValue(channelKey(session))));
        assertEquals(Duration.ofMinutes(4).plusSeconds(55),
                withTenant(() -> store.ttl(channelKey(session))));
        assertEquals(Duration.ofMinutes(4).plusSeconds(55),
                withTenant(() -> store.ttl(sessionKey(session.getSessionId()))));
    }

    @Test
    void failedSessionWriteDoesNotProlongOwnedChannel() {
        InMemoryAudioStore store = new InMemoryAudioStore();
        AudioBroadcastManager manager = manager(store);
        AudioBroadcastSession session = session("failed-save");
        assertTrue(withTenant(() -> manager.tryCreateSession(session, "token")));
        store.advance(Duration.ofSeconds(5));
        withTenant(() -> {
            store.failNextSessionCasBeforeWrite(sessionKey(session.getSessionId()));
            return true;
        });

        assertThrows(IllegalStateException.class,
                () -> withTenant(() -> {
                    manager.saveActiveSession(session);
                    return true;
                }));
        assertEquals(session.getSessionId(), withTenant(() -> store.stringValue(channelKey(session))));
        assertEquals(Duration.ofSeconds(15), withTenant(() -> store.ttl(channelKey(session))));
        assertEquals(Duration.ofSeconds(15), withTenant(() -> store.ttl(sessionKey(session.getSessionId()))));
    }

    @Test
    void replacementAfterSessionWriteDeletesInaccessibleSessionWithoutRenewingReplacement() {
        InMemoryAudioStore store = new InMemoryAudioStore();
        AudioBroadcastManager manager = manager(store);
        AudioBroadcastSession session = session("replacement-after-write");
        assertTrue(withTenant(() -> manager.tryCreateSession(session, "token")));
        withTenant(() -> {
            store.replaceAfterWrite(sessionKey(session.getSessionId()), channelKey(session),
                    "replacement-owner", Duration.ofSeconds(37));
            return true;
        });

        assertThrows(IllegalStateException.class,
                () -> withTenant(() -> {
                    manager.saveActiveSession(session);
                    return true;
                }));
        assertNull(withTenant(() -> store.value(sessionKey(session.getSessionId()))));
        assertEquals("replacement-owner", withTenant(() -> store.stringValue(channelKey(session))));
        assertEquals(Duration.ofSeconds(37), withTenant(() -> store.ttl(channelKey(session))));
    }

    @Test
    void concurrentInviteBindingHasOneWinnerAndExactRetransmissionsReuseResources() throws Exception {
        InMemoryAudioStore store = new InMemoryAudioStore();
        DistributedLock sharedLock = serializingLock();
        AudioBroadcastManager first = new AudioBroadcastManager(
                store, sharedLock, store::currentTimeMillis, () -> "bind-attempt-a");
        AudioBroadcastManager second = new AudioBroadcastManager(
                store, sharedLock, store::currentTimeMillis, () -> "bind-attempt-b");
        AudioBroadcastSession candidate = durableSession(
                "bind-race", "bind-device", "bind-channel", 501L);
        assertTrue(withTenant(() -> first.tryCreateRecoverableSession(
                candidate, "bind-token").created()));
        AudioBroadcastManager.ResourceBinding binding = resourceBinding(candidate, false);
        List<AudioBroadcastManager.ResourceBindStatus> statuses =
                java.util.Collections.synchronizedList(new ArrayList<>());

        runConcurrently(IntStream.range(0, 32)
                .mapToObj(index -> (CheckedBooleanSupplier) () -> withTenant(() -> {
                    AudioBroadcastManager node = (index & 1) == 0 ? first : second;
                    statuses.add(node.bindInviteResources(candidate.getSessionId(),
                            candidate.getDeviceIdentification(), candidate.getChannelIdentification(),
                            binding).status());
                    return true;
                })).toList());

        assertEquals(1L, statuses.stream()
                .filter(AudioBroadcastManager.ResourceBindStatus.BOUND::equals).count());
        assertEquals(31L, statuses.stream()
                .filter(AudioBroadcastManager.ResourceBindStatus.RETRANSMISSION::equals).count());
        AudioBroadcastSession byCall = withTenant(() -> first.getSessionByInviteCallId(
                binding.inviteCallId()));
        AudioBroadcastSession bySender = withTenant(() -> second.getSessionBySender(
                binding.mediaIdentification(), binding.ssrc()));
        assertEquals(binding.localToTag(), byCall.getLocalToTag());
        assertEquals(candidate.getSessionId(), bySender.getSessionId());
    }

    @Test
    void inviteRetransmissionVariantDeadlineAndAppliedTimeoutFailClosed() {
        InMemoryAudioStore store = new InMemoryAudioStore();
        AudioBroadcastManager manager = manager(store);
        AudioBroadcastSession candidate = durableSession(
                "bind-variants", "variant-device", "variant-channel", 502L);
        assertTrue(withTenant(() -> manager.tryCreateRecoverableSession(
                candidate, "variant-token").created()));
        AudioBroadcastManager.ResourceBinding binding = resourceBinding(candidate, false);
        store.failNextSessionCasAfterWrite(sessionKey(candidate.getSessionId()));

        assertEquals(AudioBroadcastManager.ResourceBindStatus.BOUND,
                withTenant(() -> manager.bindInviteResources(candidate.getSessionId(),
                        candidate.getDeviceIdentification(), candidate.getChannelIdentification(),
                        binding).status()));
        AudioBroadcastManager.ResourceBinding variant = resourceBinding(
                candidate, false, "changed-from-tag", 42000);
        assertEquals(AudioBroadcastManager.ResourceBindStatus.CONFLICT,
                withTenant(() -> manager.bindInviteResources(candidate.getSessionId(),
                        candidate.getDeviceIdentification(), candidate.getChannelIdentification(),
                        variant).status()));

        InMemoryAudioStore expiredStore = new InMemoryAudioStore();
        AudioBroadcastManager expiredManager = manager(expiredStore);
        AudioBroadcastSession expired = durableSession(
                "bind-expired", "expired-device", "expired-channel", 503L);
        assertTrue(withTenant(() -> expiredManager.tryCreateRecoverableSession(
                expired, "expired-token").created()));
        expiredStore.advance(Duration.ofSeconds(11));
        assertEquals(AudioBroadcastManager.ResourceBindStatus.EXPIRED,
                withTenant(() -> expiredManager.bindInviteResources(expired.getSessionId(),
                        expired.getDeviceIdentification(), expired.getChannelIdentification(),
                        resourceBinding(expired, false)).status()));
    }

    @Test
    void exactInviteRetransmissionReusesBoundDialogAfterDeadlineStartingAndActive() {
        InMemoryAudioStore deadlineStore = new InMemoryAudioStore();
        AudioBroadcastManager deadlineManager = manager(deadlineStore);
        AudioBroadcastSession deadlineSession = durableSession(
                "retransmit-after-deadline", "deadline-device", "deadline-channel", 506L);
        AudioBroadcastManager.ResourceBinding deadlineBinding =
                resourceBinding(deadlineSession, false);
        assertTrue(withTenant(() -> deadlineManager.tryCreateRecoverableSession(
                deadlineSession, "deadline-retransmit-token").created()));
        assertEquals(AudioBroadcastManager.ResourceBindStatus.BOUND,
                withTenant(() -> deadlineManager.bindInviteResources(
                        deadlineSession.getSessionId(),
                        deadlineSession.getDeviceIdentification(),
                        deadlineSession.getChannelIdentification(), deadlineBinding).status()));
        deadlineStore.advance(Duration.ofSeconds(11));
        assertEquals(AudioBroadcastManager.ResourceBindStatus.RETRANSMISSION,
                withTenant(() -> deadlineManager.bindInviteResources(
                        deadlineSession.getSessionId(),
                        deadlineSession.getDeviceIdentification(),
                        deadlineSession.getChannelIdentification(), deadlineBinding).status()));

        InMemoryAudioStore lifecycleStore = new InMemoryAudioStore();
        AudioBroadcastManager lifecycleManager = manager(lifecycleStore);
        AudioBroadcastSession lifecycleSession = durableSession(
                "retransmit-after-start", "lifecycle-device", "lifecycle-channel", 507L);
        AudioBroadcastManager.ResourceBinding lifecycleBinding =
                resourceBinding(lifecycleSession, false);
        assertTrue(withTenant(() -> lifecycleManager.tryCreateRecoverableSession(
                lifecycleSession, "lifecycle-token").created()));
        assertEquals(AudioBroadcastManager.ResourceBindStatus.BOUND,
                withTenant(() -> lifecycleManager.bindInviteResources(
                        lifecycleSession.getSessionId(),
                        lifecycleSession.getDeviceIdentification(),
                        lifecycleSession.getChannelIdentification(), lifecycleBinding).status()));
        assertFalse(withTenant(() -> lifecycleManager.markDeviceReadyForDialog(
                lifecycleSession.getSessionId(), lifecycleBinding.inviteCallId(), false))
                .shouldStartRtp());
        AudioBroadcastManager.TalkPublishAuthorization authorized = withTenant(() ->
                lifecycleManager.authorizeTalkPublish(
                        lifecycleSession.getSessionId(), "lifecycle-token",
                        lifecycleSession.getMediaIdentification(), lifecycleSession.getApp(),
                        lifecycleSession.getStream()));
        assertTrue(authorized.authorized());
        assertTrue(authorized.shouldStartRtp());
        assertEquals(AudioBroadcastCatchStatusEnum.Starting,
                authorized.session().getStatus());
        assertEquals(AudioBroadcastSession.STAGE_STARTING,
                authorized.session().getLifecycleStage());
        assertEquals(AudioBroadcastSession.RESOURCE_STAGE_STARTING,
                authorized.session().getResourceStage());
        assertEquals(AudioBroadcastManager.RtpStartOwnerLookupStatus.ELIGIBLE,
                withTenant(() -> lifecycleManager.inspectRtpStartOwner(
                        lifecycleSession.getSessionId(), authorized.session().getStartAttemptId())).status());
        assertEquals(AudioBroadcastManager.RtpStartOwnerLookupStatus.CONFLICT,
                withTenant(() -> lifecycleManager.inspectRtpStartOwner(
                        lifecycleSession.getSessionId(), "delayed-old-attempt")).status());
        assertEquals(AudioBroadcastManager.ResourceBindStatus.RETRANSMISSION,
                withTenant(() -> lifecycleManager.bindInviteResources(
                        lifecycleSession.getSessionId(),
                        lifecycleSession.getDeviceIdentification(),
                        lifecycleSession.getChannelIdentification(), lifecycleBinding).status()));

        assertTrue(withTenant(() -> lifecycleManager.markRtpStartedSuccess(
                lifecycleSession.getSessionId(), authorized.session().getStartAttemptId(),
                "2026-08-30T00:00:00Z")));
        AudioBroadcastSession activeLifecycle = withTenant(() -> lifecycleManager.getSession(
                lifecycleSession.getSessionId()));
        assertEquals(AudioBroadcastSession.STAGE_ACTIVE,
                activeLifecycle.getLifecycleStage());
        assertEquals(AudioBroadcastSession.RESOURCE_STAGE_ACTIVE,
                activeLifecycle.getResourceStage());
        assertEquals(AudioBroadcastManager.RtpStartOwnerLookupStatus.ALREADY_HANDLED,
                withTenant(() -> lifecycleManager.inspectRtpStartOwner(
                        lifecycleSession.getSessionId(), authorized.session().getStartAttemptId())).status());
        assertEquals(AudioBroadcastManager.ResourceBindStatus.RETRANSMISSION,
                withTenant(() -> lifecycleManager.bindInviteResources(
                        lifecycleSession.getSessionId(),
                        lifecycleSession.getDeviceIdentification(),
                        lifecycleSession.getChannelIdentification(), lifecycleBinding).status()));

        AudioBroadcastManager.ResourceBinding variant = resourceBinding(
                lifecycleSession, false, "variant-after-active", 43_000);
        assertEquals(AudioBroadcastManager.ResourceBindStatus.CONFLICT,
                withTenant(() -> lifecycleManager.bindInviteResources(
                        lifecycleSession.getSessionId(),
                        lifecycleSession.getDeviceIdentification(),
                        lifecycleSession.getChannelIdentification(), variant).status()));
    }

    @Test
    void durableExactStartTupleRemainsAuthoritativeAfterPublishGrantTokenExpires() {
        InMemoryAudioStore successStore = new InMemoryAudioStore();
        AudioBroadcastManager successManager = manager(successStore);
        AudioBroadcastSession successSession = durableSession(
                "start-after-grant-expiry-success", "expiry-device-1", "expiry-channel-1", 4100L);
        AudioBroadcastManager.ResourceBinding successBinding = resourceBinding(successSession, false);
        assertTrue(withTenant(() -> successManager.tryCreateRecoverableSession(
                successSession, "expiry-token-1").created()));
        assertEquals(AudioBroadcastManager.ResourceBindStatus.BOUND,
                withTenant(() -> successManager.bindInviteResources(successSession.getSessionId(), successSession.getDeviceIdentification(),
                        successSession.getChannelIdentification(), successBinding).status()));
        assertFalse(withTenant(() -> successManager.markDeviceReadyForDialog(
                successSession.getSessionId(), successBinding.inviteCallId(), false)).shouldStartRtp());
        AudioBroadcastManager.TalkPublishAuthorization successClaim = withTenant(() ->
                successManager.authorizeTalkPublish(successSession.getSessionId(), "expiry-token-1",
                        successSession.getMediaIdentification(), successSession.getApp(),
                        successSession.getStream()));
        assertTrue(successClaim.shouldStartRtp());
        successStore.delete(tokenKey(successSession.getSessionId()));
        successStore.delete(sessionKey(successSession.getSessionId()));

        assertEquals(AudioBroadcastManager.RtpStartOwnerLookupStatus.ELIGIBLE,
                withTenant(() -> successManager.inspectRtpStartOwner(successSession.getSessionId(),
                        successClaim.session().getStartAttemptId())).status());
        assertNull(successStore.value(sessionKey(successSession.getSessionId())));
        assertTrue(withTenant(() -> successManager.markRtpStartedSuccess(successSession.getSessionId(),
                successClaim.session().getStartAttemptId(), "2026-08-30T00:00:00Z")));

        InMemoryAudioStore failureStore = new InMemoryAudioStore();
        AudioBroadcastManager failureManager = manager(failureStore);
        AudioBroadcastSession failureSession = durableSession(
                "start-after-grant-expiry-failure", "expiry-device-2", "expiry-channel-2", 4100L);
        AudioBroadcastManager.ResourceBinding failureBinding = resourceBinding(failureSession, false);
        assertTrue(withTenant(() -> failureManager.tryCreateRecoverableSession(
                failureSession, "expiry-token-2").created()));
        assertEquals(AudioBroadcastManager.ResourceBindStatus.BOUND,
                withTenant(() -> failureManager.bindInviteResources(failureSession.getSessionId(), failureSession.getDeviceIdentification(),
                        failureSession.getChannelIdentification(), failureBinding).status()));
        assertFalse(withTenant(() -> failureManager.markDeviceReadyForDialog(
                failureSession.getSessionId(), failureBinding.inviteCallId(), false)).shouldStartRtp());
        AudioBroadcastManager.TalkPublishAuthorization failureClaim = withTenant(() ->
                failureManager.authorizeTalkPublish(failureSession.getSessionId(), "expiry-token-2",
                        failureSession.getMediaIdentification(), failureSession.getApp(),
                        failureSession.getStream()));
        assertTrue(failureClaim.shouldStartRtp());
        failureStore.delete(tokenKey(failureSession.getSessionId()));
        failureStore.delete(sessionKey(failureSession.getSessionId()));

        assertTrue(withTenant(() -> failureManager.markRtpStartFailed(failureSession.getSessionId(),
                failureClaim.session().getStartAttemptId(), "MEDIA_UNAVAILABLE", "failed")));
    }

    @Test
    void dialogReadyHonorsBeforeAckAndAfterAckConfigurationsAndExactAckTuple() {
        InMemoryAudioStore beforeStore = new InMemoryAudioStore();
        AudioBroadcastManager before = manager(beforeStore);
        AudioBroadcastSession beforeSession = durableSession(
                "before-ack", "before-device", "before-channel", 504L);
        AudioBroadcastManager.ResourceBinding beforeBinding = resourceBinding(beforeSession, false);
        assertTrue(withTenant(() -> before.tryCreateRecoverableSession(
                beforeSession, "before-token").created()));
        assertEquals(AudioBroadcastManager.ResourceBindStatus.BOUND,
                withTenant(() -> before.bindInviteResources(beforeSession.getSessionId(),
                        beforeSession.getDeviceIdentification(), beforeSession.getChannelIdentification(),
                        beforeBinding).status()));
        assertTrue(withTenant(() -> before.markDeviceReadyForDialog(
                beforeSession.getSessionId(), beforeBinding.inviteCallId(), false))
                .session().isDeviceReady());
        assertNull(withTenant(() -> before.markTalkAckReady(beforeSession.getSessionId(),
                ackBinding(beforeBinding))).session());

        InMemoryAudioStore afterStore = new InMemoryAudioStore();
        AudioBroadcastManager after = manager(afterStore);
        AudioBroadcastSession afterSession = durableSession(
                "after-ack", "after-device", "after-channel", 505L);
        afterSession.setBroadcastPushAfterAck(true);
        AudioBroadcastManager.ResourceBinding afterBinding = resourceBinding(afterSession, true);
        assertTrue(withTenant(() -> after.tryCreateRecoverableSession(
                afterSession, "after-token").created()));
        assertEquals(AudioBroadcastManager.ResourceBindStatus.BOUND,
                withTenant(() -> after.bindInviteResources(afterSession.getSessionId(),
                        afterSession.getDeviceIdentification(), afterSession.getChannelIdentification(),
                        afterBinding).status()));
        assertNull(withTenant(() -> after.markDeviceReadyForDialog(
                afterSession.getSessionId(), afterBinding.inviteCallId(), true)).session());
        AudioBroadcastManager.AckBinding wrong = new AudioBroadcastManager.AckBinding(
                afterBinding.inviteCallId(), "wrong-tag", afterBinding.localToTag(),
                afterBinding.originalInviteCseq(), afterBinding.remoteSipHost(),
                afterBinding.remoteSipPort(), afterBinding.remoteSipTransport());
        assertNull(withTenant(() -> after.markTalkAckReady(
                afterSession.getSessionId(), wrong)).session());
        assertTrue(withTenant(() -> after.markTalkAckReady(afterSession.getSessionId(),
                ackBinding(afterBinding))).session().isDeviceReady());
    }

    @Test
    void startCompletionRequiresTheExactStartAttemptFence() {
        InMemoryAudioStore store = new InMemoryAudioStore();
        AudioBroadcastManager manager = manager(store);
        AudioBroadcastSession candidate = durableSession(
                "start-fence", "start-device", "start-channel", 506L);
        AudioBroadcastManager.ResourceBinding binding = resourceBinding(candidate, false);
        assertTrue(withTenant(() -> manager.tryCreateRecoverableSession(
                candidate, "start-token").created()));
        assertEquals(AudioBroadcastManager.ResourceBindStatus.BOUND,
                withTenant(() -> manager.bindInviteResources(candidate.getSessionId(),
                        candidate.getDeviceIdentification(), candidate.getChannelIdentification(),
                        binding).status()));
        assertTrue(withTenant(() -> manager.authorizeTalkPublish(candidate.getSessionId(),
                "start-token", candidate.getMediaIdentification(), "talk",
                candidate.getStream())).authorized());
        AudioBroadcastManager.BarrierResult start = withTenant(() ->
                manager.markDeviceReadyForDialog(candidate.getSessionId(),
                        binding.inviteCallId(), false));
        assertTrue(start.shouldStartRtp());
        assertFalse(withTenant(() -> manager.markRtpStartedSuccess(
                candidate.getSessionId(), "stale-start-attempt", "connected")));
        assertFalse(withTenant(() -> manager.markRtpStartFailed(
                candidate.getSessionId(), "stale-start-attempt", "109001002", "stale")));
        assertTrue(withTenant(() -> manager.markRtpStartedSuccess(candidate.getSessionId(),
                start.session().getStartAttemptId(), "connected")));
        assertEquals(AudioBroadcastSession.RESOURCE_STAGE_ACTIVE,
                withTenant(() -> manager.getSession(candidate.getSessionId())).getResourceStage());
    }

    @Test
    void persistentOwnersSurviveProjectionExpiryAndBlockReplacementUntilExactCompletion() {
        InMemoryAudioStore store = new InMemoryAudioStore();
        AudioBroadcastManager manager = manager(store);
        AudioBroadcastSession original = durableSession(
                "persistent-owner", "persistent-device", "persistent-channel", 507L);
        assertTrue(withTenant(() -> manager.tryCreateRecoverableSession(
                original, "persistent-token").created()));
        store.advance(Duration.ofSeconds(21));

        AudioBroadcastSession replacement = durableSession(
                "persistent-replacement", "persistent-device", "other-channel", 508L);
        assertEquals(AudioBroadcastManager.CreationStatus.DEVICE_BUSY,
                withTenant(() -> manager.tryCreateRecoverableSession(
                        replacement, "replacement-token")).status());
        assertEquals(original.getSessionId(), withTenant(() ->
                manager.getSessionByDevice(original.getDeviceIdentification())).getSessionId());
        AudioBroadcastManager.RecoveryTask due = manager
                .listDueForTenant(TENANT_ID, 64).getFirst();
        assertEquals(AudioBroadcastManager.DueWaitingOutcome.FAILED,
                withTenant(() -> manager.failDueWaiting(due)));
        AudioBroadcastSession failed = withTenant(() -> manager.getSession(original.getSessionId()));
        assertEquals("109001001", failed.getErrorCode());
        assertEquals(com.mqttsnet.thinglinks.common.exception.code.BusinessExceptionCode
                .VIDEO_TALK_DEVICE_NO_RESPONSE.getMsg(), failed.getErrorMsg());
        store.advance(Duration.ofSeconds(61));
        AudioBroadcastManager.RecoveryTask terminalDue = manager
                .listDueForTenant(TENANT_ID, 64).getFirst();
        assertTrue(manager.completeRecovery(terminalDue));
        assertTrue(withTenant(() -> manager.tryCreateRecoverableSession(
                replacement, "replacement-token")).created());
    }

    @Test
    void staleDueTaskCannotFailStartingAndPublishOnlyTimeoutUsesFrozenCode() {
        InMemoryAudioStore store = new InMemoryAudioStore();
        AudioBroadcastManager manager = manager(store);
        AudioBroadcastSession starting = durableSession(
                "stale-timeout", "stale-device", "stale-channel", 509L);
        AudioBroadcastManager.ResourceBinding binding = resourceBinding(starting, false);
        assertTrue(withTenant(() -> manager.tryCreateRecoverableSession(
                starting, "stale-token").created()));
        AudioBroadcastSession oldSnapshot = manager.getRecovery(TENANT_ID, starting.getSessionId());
        AudioBroadcastManager.RecoveryTask staleTask = new AudioBroadcastManager.RecoveryTask(
                TENANT_ID, oldSnapshot, oldSnapshot.getNextActionEpochMillis());
        assertEquals(AudioBroadcastManager.ResourceBindStatus.BOUND,
                withTenant(() -> manager.bindInviteResources(starting.getSessionId(),
                        starting.getDeviceIdentification(), starting.getChannelIdentification(),
                        binding).status()));
        assertTrue(withTenant(() -> manager.authorizeTalkPublish(starting.getSessionId(),
                "stale-token", starting.getMediaIdentification(), "talk",
                starting.getStream())).authorized());
        assertTrue(withTenant(() -> manager.markDeviceReadyForDialog(starting.getSessionId(),
                binding.inviteCallId(), false)).shouldStartRtp());
        store.advance(Duration.ofSeconds(11));
        assertEquals(AudioBroadcastManager.DueWaitingOutcome.STALE,
                withTenant(() -> manager.failDueWaiting(staleTask)));

        InMemoryAudioStore missingPublishStore = new InMemoryAudioStore();
        AudioBroadcastManager missingPublish = manager(missingPublishStore);
        AudioBroadcastSession waiting = durableSession(
                "missing-publish", "missing-publish-device", "missing-publish-channel", 510L);
        AudioBroadcastManager.ResourceBinding waitingBinding = resourceBinding(waiting, false);
        assertTrue(withTenant(() -> missingPublish.tryCreateRecoverableSession(
                waiting, "missing-token").created()));
        assertEquals(AudioBroadcastManager.ResourceBindStatus.BOUND,
                withTenant(() -> missingPublish.bindInviteResources(waiting.getSessionId(),
                        waiting.getDeviceIdentification(), waiting.getChannelIdentification(),
                        waitingBinding).status()));
        assertTrue(withTenant(() -> missingPublish.markDeviceReadyForDialog(
                waiting.getSessionId(), waitingBinding.inviteCallId(), false))
                .session().isDeviceReady());
        missingPublishStore.advance(Duration.ofSeconds(11));
        AudioBroadcastManager.RecoveryTask missingPublishDue = missingPublish
                .listDueForTenant(TENANT_ID, 64).getFirst();
        assertEquals(AudioBroadcastManager.DueWaitingOutcome.FAILED,
                withTenant(() -> missingPublish.failDueWaiting(missingPublishDue)));
        AudioBroadcastSession failed = withTenant(() ->
                missingPublish.getSession(waiting.getSessionId()));
        assertEquals("109002005", failed.getErrorCode());
        assertEquals(com.mqttsnet.thinglinks.common.exception.code.BusinessExceptionCode
                .VIDEO_TALK_PUBLISH_CREDENTIAL_INVALID.getMsg(), failed.getErrorMsg());
    }

    @Test
    void resourceBindingRejectsDnsUnsafePeerMismatchedTargetAndWrongTenantMedia() {
        AudioBroadcastSession candidate = durableSession(
                "binding-input", "binding-device", "binding-channel", 511L);
        assertThrows(IllegalArgumentException.class,
                () -> resourceBinding(candidate, false, "bad tag", 40000));
        assertThrows(IllegalArgumentException.class, () -> new AudioBroadcastManager.ResourceBinding(
                "invite-call", "remote-tag", "local-tag", 1L, 1L, 1L,
                "sip:34020000001370000001@192.0.2.10:5060;transport=udp",
                "sip:34020000001370000001@3402000000", "sip:34020000002000000001@3402000000",
                "sip:34020000002000000001@192.0.2.20:5060",
                "device.example", 5060, "udp", "34020000002000000001",
                "192.0.2.20", "192.0.2.21", "0000000000000000000000000000000000000000000000000000000000000000", 5060, "3402000000", "udp", "media@41",
                "0123456789", null, 30000, "device.example", 40000,
                8, false, false, true, false, true));
        assertThrows(IllegalArgumentException.class, () -> new AudioBroadcastManager.ResourceBinding(
                "invite-call", "remote-tag", "local-tag", 1L, 1L, 1L,
                "sip:34020000001370000001@127.0.0.1:5060;transport=udp",
                "sip:34020000001370000001@3402000000", "sip:34020000002000000001@3402000000",
                "sip:34020000002000000001@192.0.2.20:5060",
                "127.0.0.1", 5060, "udp", "34020000002000000001",
                "192.0.2.20", "192.0.2.21", "0000000000000000000000000000000000000000000000000000000000000000", 5060, "3402000000", "udp", "media@41",
                "0123456789", null, 30000, "127.0.0.1", 40000,
                8, false, false, true, false, true));
        assertThrows(IllegalArgumentException.class, () -> new AudioBroadcastManager.ResourceBinding(
                "invite-call", "remote-tag", "local-tag", 1L, 1L, 1L,
                "sip:34020000001370000001@192.0.2.10:5060;transport=udp",
                "sip:34020000001370000001@3402000000", "sip:34020000002000000001@3402000000",
                "sip:34020000002000000001@192.0.2.20:5060",
                "192.0.2.10", 5060, "udp", "34020000002000000001",
                "192.0.2.20", "192.0.2.21", "0000000000000000000000000000000000000000000000000000000000000000", 5060, "3402000000", "udp", "media@41",
                "0123456789", null, 30000, "192.0.2.11", 40000,
                8, false, false, true, false, true));

        InMemoryAudioStore store = new InMemoryAudioStore();
        AudioBroadcastManager manager = manager(store);
        assertTrue(withTenant(() -> manager.tryCreateRecoverableSession(
                candidate, "input-token").created()));
        AudioBroadcastManager.ResourceBinding wrongTenant = new AudioBroadcastManager.ResourceBinding(
                "invite-call", "remote-tag", "local-tag", 1L, 1L, 1L,
                "sip:34020000001370000001@192.0.2.10:5060;transport=udp",
                "sip:34020000001370000001@3402000000", "sip:34020000002000000001@3402000000",
                "sip:34020000002000000001@192.0.2.20:5060",
                "192.0.2.10", 5060, "udp", "34020000002000000001",
                "192.0.2.20", "192.0.2.21", "0000000000000000000000000000000000000000000000000000000000000000", 5060, "3402000000", "udp", "media@42",
                "0123456789", null, 30000, "192.0.2.10", 40000,
                8, false, false, true, false, true);
        assertEquals(AudioBroadcastManager.ResourceBindStatus.NOT_FOUND,
                withTenant(() -> manager.bindInviteResources(candidate.getSessionId(),
                        candidate.getDeviceIdentification(), candidate.getChannelIdentification(),
                        wrongTenant).status()));
    }

    @Test
    void deviceLookupReportsUnavailableWhenOwnerStoreReadFails() {
        AudioBroadcastManager.Store failing = mock(AudioBroadcastManager.Store.class);
        DistributedLock locks = mock(DistributedLock.class);
        when(failing.getString(anyString())).thenThrow(new IllegalStateException("redis unavailable"));
        AudioBroadcastManager manager = new AudioBroadcastManager(failing, locks);

        AudioBroadcastManager.DeviceSessionLookup lookup = withTenant(
                () -> manager.lookupSessionByDevice("lookup-device"));

        assertEquals(AudioBroadcastManager.DeviceSessionLookupStatus.UNAVAILABLE, lookup.status());
        assertNull(lookup.session());
    }

    @Test
    void deviceLookupTreatsExistingOwnerWithoutProjectionAsUnavailable() {
        AudioBroadcastManager.Store store = mock(AudioBroadcastManager.Store.class);
        DistributedLock locks = mock(DistributedLock.class);
        when(store.getString(anyString())).thenReturn("missing-projection");
        AudioBroadcastManager manager = new AudioBroadcastManager(store, locks);

        AudioBroadcastManager.DeviceSessionLookup lookup = withTenant(
                () -> manager.lookupSessionByDevice("lookup-device"));

        assertEquals(AudioBroadcastManager.DeviceSessionLookupStatus.UNAVAILABLE, lookup.status());
    }

    @Test
    void callAndSenderLookupsDistinguishFoundAbsentUnavailableAndReturnDefensiveCopies() {
        InMemoryAudioStore store = new InMemoryAudioStore();
        AudioBroadcastManager manager = manager(store);
        AudioBroadcastSession candidate = durableSession(
                "owner-lookup", "lookup-device", "lookup-channel", 880L);
        AudioBroadcastManager.ResourceBinding binding = resourceBinding(candidate, false);

        assertEquals(AudioBroadcastManager.OwnerSessionLookupStatus.ABSENT,
                withTenant(() -> manager.lookupSessionByInviteCallId(binding.inviteCallId())).status());
        assertEquals(AudioBroadcastManager.OwnerSessionLookupStatus.ABSENT,
                withTenant(() -> manager.lookupSessionBySender(
                        binding.mediaIdentification(), binding.ssrc())).status());
        assertTrue(withTenant(() -> manager.tryCreateRecoverableSession(candidate, "lookup-token").created()));
        assertEquals(AudioBroadcastManager.ResourceBindStatus.BOUND,
                withTenant(() -> manager.bindInviteResources(candidate.getSessionId(),
                        candidate.getDeviceIdentification(), candidate.getChannelIdentification(), binding).status()));

        AudioBroadcastManager.OwnerSessionLookup call = withTenant(
                () -> manager.lookupSessionByInviteCallId(binding.inviteCallId()));
        AudioBroadcastManager.OwnerSessionLookup sender = withTenant(
                () -> manager.lookupSessionBySender(binding.mediaIdentification(), binding.ssrc()));
        assertEquals(AudioBroadcastManager.OwnerSessionLookupStatus.FOUND, call.status());
        assertEquals(AudioBroadcastManager.OwnerSessionLookupStatus.FOUND, sender.status());
        call.session().setInviteCallId("mutated");
        assertEquals(binding.inviteCallId(), withTenant(
                () -> manager.lookupSessionByInviteCallId(binding.inviteCallId())).session().getInviteCallId());

        store.failNextStringRead(callKey(binding.inviteCallId()));
        assertEquals(AudioBroadcastManager.OwnerSessionLookupStatus.UNAVAILABLE,
                withTenant(() -> manager.lookupSessionByInviteCallId(binding.inviteCallId())).status());
        store.put(senderKey(binding.mediaIdentification(), binding.ssrc()),
                "missing-owner", Duration.ofSeconds(60));
        assertEquals(AudioBroadcastManager.OwnerSessionLookupStatus.UNAVAILABLE,
                withTenant(() -> manager.lookupSessionBySender(
                        binding.mediaIdentification(), binding.ssrc())).status());
        store.delete(callKey(binding.inviteCallId()));
        store.setPersistentOwner(TENANT_ID,
                AudioBroadcastManager.persistentCallField(binding.inviteCallId()), " ");
        assertEquals(AudioBroadcastManager.OwnerSessionLookupStatus.UNAVAILABLE,
                withTenant(() -> manager.lookupSessionByInviteCallId(binding.inviteCallId())).status());
    }

    @Test
    void playLookupDistinguishesFoundAbsentUnavailableAndReturnsDefensiveCopies() {
        InMemoryAudioStore store = new InMemoryAudioStore();
        AudioBroadcastManager manager = manager(store);
        AudioBroadcastSession candidate = durableSession(
                "play-owner-lookup", "play-owner-device", "play-owner-channel", 8801L);

        assertEquals(AudioBroadcastManager.OwnerSessionLookupStatus.ABSENT,
                withTenant(() -> manager.lookupSessionByPlayCallId(
                        candidate.getPlayCallId())).status());
        assertTrue(withTenant(() -> manager.tryCreateRecoverableSession(
                candidate, "play-owner-token").created()));

        AudioBroadcastManager.OwnerSessionLookup found = withTenant(() ->
                manager.lookupSessionByPlayCallId(candidate.getPlayCallId()));
        assertEquals(AudioBroadcastManager.OwnerSessionLookupStatus.FOUND, found.status());
        found.session().setPlayCallId("mutated");
        assertEquals(candidate.getPlayCallId(), withTenant(() ->
                manager.lookupSessionByPlayCallId(candidate.getPlayCallId()))
                .session().getPlayCallId());

        store.failNextStringRead(playKey(candidate.getPlayCallId()));
        assertEquals(AudioBroadcastManager.OwnerSessionLookupStatus.UNAVAILABLE,
                withTenant(() -> manager.lookupSessionByPlayCallId(
                        candidate.getPlayCallId())).status());
    }

    @Test
    void cleanupSignalTerminalizationRequiresExactOwnerAndRetainsFrozenResources() {
        InMemoryAudioStore store = new InMemoryAudioStore();
        AudioBroadcastManager manager = manager(store);
        AudioBroadcastSession stopped = durableSession(
                "hook-stop", "hook-stop-device", "hook-stop-channel", 8802L);
        assertTrue(withTenant(() -> manager.tryCreateRecoverableSession(
                stopped, "hook-stop-token").created()));
        AudioBroadcastManager.ResourceBinding resources = resourceBinding(stopped, false);
        assertEquals(AudioBroadcastManager.ResourceBindStatus.BOUND, withTenant(() ->
                manager.bindInviteResources(stopped.getSessionId(),
                        stopped.getDeviceIdentification(), stopped.getChannelIdentification(),
                        resources).status()));

        assertEquals(AudioBroadcastManager.CleanupSignalTerminalStatus.NOT_FOUND,
                withTenant(() -> manager.terminalizeForUnexpectedSenderStop(
                        stopped.getSessionId(),
                        stopped.getMediaIdentification(), resources.ssrc(), "talk",
                        "wrong-stream", "109002003", "media stopped")).status());
        AudioBroadcastManager.CleanupSignalTerminalResult failed = withTenant(() ->
                manager.terminalizeForUnexpectedSenderStop(
                        stopped.getSessionId(),
                        stopped.getMediaIdentification(), resources.ssrc(), stopped.getApp(),
                        stopped.getStream(), "109002003", "media stopped"));

        assertEquals(AudioBroadcastManager.CleanupSignalTerminalStatus.TERMINALIZED,
                failed.status());
        assertEquals(AudioBroadcastCatchStatusEnum.Failed, failed.session().getStatus());
        assertEquals("109002003", failed.session().getErrorCode());
        assertEquals(AudioBroadcastSession.RESOURCE_STAGE_STOPPING,
                failed.session().getResourceStage());
        assertTrue(failed.session().isCleanupSenderAlreadyStopped());
        assertTrue(manager.getRecovery(TENANT_ID,
                stopped.getSessionId()).isCleanupSenderAlreadyStopped());
        assertEquals(resources.inviteCallId(), failed.session().getInviteCallId());
        long fixedDeadline = failed.session().getNextActionEpochMillis();

        AudioBroadcastManager.CleanupSignalTerminalResult replay = withTenant(() ->
                manager.terminalizeForUnexpectedSenderStop(
                        stopped.getSessionId(),
                        stopped.getMediaIdentification(), resources.ssrc(), stopped.getApp(),
                        stopped.getStream(), "109002003", "media stopped"));
        assertEquals(AudioBroadcastManager.CleanupSignalTerminalStatus.ALREADY_TERMINAL,
                replay.status());
        assertEquals(fixedDeadline, replay.session().getNextActionEpochMillis());

        AudioBroadcastSession preview = durableSession(
                "preview-close", "preview-device", "preview-channel", 8803L);
        preview.setMediaIdentification("media-preview@41");
        assertTrue(withTenant(() -> manager.tryCreateRecoverableSession(
                preview, "preview-close-token").created()));
        AudioBroadcastManager.ResourceBinding previewResources = resourceBinding(preview, false);
        assertEquals(AudioBroadcastManager.ResourceBindStatus.BOUND, withTenant(() ->
                manager.bindInviteResources(preview.getSessionId(),
                        preview.getDeviceIdentification(), preview.getChannelIdentification(),
                        previewResources).status()));

        assertEquals(AudioBroadcastManager.CleanupSignalTerminalStatus.NOT_FOUND,
                withTenant(() -> manager.terminalizeForPreviewClose(
                        preview.getSessionId(), "old-play-call",
                        preview.getDeviceIdentification(), preview.getChannelIdentification(),
                        preview.getMediaIdentification())).status());
        AudioBroadcastManager.CleanupSignalTerminalResult ended = withTenant(() ->
                manager.terminalizeForPreviewClose(
                        preview.getSessionId(), preview.getPlayCallId(),
                        preview.getDeviceIdentification(), preview.getChannelIdentification(),
                        preview.getMediaIdentification()));
        assertEquals(AudioBroadcastManager.CleanupSignalTerminalStatus.TERMINALIZED,
                ended.status());
        assertEquals(AudioBroadcastCatchStatusEnum.Ended, ended.session().getStatus());
        assertNull(ended.session().getErrorCode());
        assertEquals(AudioBroadcastSession.RESOURCE_STAGE_STOPPING,
                ended.session().getResourceStage());
        assertFalse(ended.session().isCleanupSenderAlreadyStopped());
    }

    @Test
    void cleanupSignalsReturnUnknownAfterAppliedSessionCasTimeout() {
        assertCleanupSignalAppliedTimeout(false, false);
        assertCleanupSignalAppliedTimeout(true, false);
    }

    @Test
    void cleanupSignalsReturnUnknownAfterAppliedRecoveryCasTimeout() {
        assertCleanupSignalAppliedTimeout(false, true);
        assertCleanupSignalAppliedTimeout(true, true);
    }

    @Test
    void unexpectedSenderStopRejectsAnOwnerChangedAfterTheExactProbeReread() {
        InMemoryAudioStore store = new InMemoryAudioStore();
        AudioBroadcastManager manager = manager(store);
        AudioBroadcastSession candidate = durableSession(
                "hook-owner-reread", "hook-reread-device", "hook-reread-channel", 8806L);
        assertTrue(withTenant(() -> manager.tryCreateRecoverableSession(
                candidate, "hook-reread-token").created()));
        AudioBroadcastManager.ResourceBinding binding = resourceBinding(candidate, false);
        assertEquals(AudioBroadcastManager.ResourceBindStatus.BOUND, withTenant(() ->
                manager.bindInviteResources(candidate.getSessionId(),
                        candidate.getDeviceIdentification(), candidate.getChannelIdentification(),
                        binding).status()));
        AudioBroadcastSession observed = withTenant(() -> manager.lookupSessionBySender(
                candidate.getMediaIdentification(), binding.ssrc())).session();
        assertNotNull(observed);
        assertNotNull(withTenant(() -> manager.markPublishReady(candidate.getSessionId())).session());

        AudioBroadcastManager.CleanupSignalTerminalResult result = withTenant(() ->
                manager.terminalizeForUnexpectedSenderStop(
                        candidate.getSessionId(), observed.getStateVersion(), candidate.getMediaIdentification(),
                        binding.ssrc(), candidate.getApp(), candidate.getStream(),
                        "109002003", "media stopped"));

        assertEquals(AudioBroadcastManager.CleanupSignalTerminalStatus.NOT_FOUND, result.status());
        assertEquals(AudioBroadcastCatchStatusEnum.Ready,
                withTenant(() -> manager.getSession(candidate.getSessionId())).getStatus());
    }

    private void assertCleanupSignalAppliedTimeout(boolean previewClose,
                                                   boolean recoveryCasTimeout) {
        InMemoryAudioStore store = new InMemoryAudioStore();
        AudioBroadcastManager manager = manager(store);
        String suffix = (previewClose ? "preview" : "hook")
                + (recoveryCasTimeout ? "-recovery" : "-session");
        AudioBroadcastSession candidate = durableSession(
                "signal-timeout-" + suffix, "signal-device-" + suffix,
                "signal-channel-" + suffix, previewClose ? 8805L : 8804L);
        assertTrue(withTenant(() -> manager.tryCreateRecoverableSession(
                candidate, "signal-timeout-token-" + suffix).created()));
        AudioBroadcastManager.ResourceBinding binding = resourceBinding(candidate, false);
        assertEquals(AudioBroadcastManager.ResourceBindStatus.BOUND, withTenant(() ->
                manager.bindInviteResources(candidate.getSessionId(),
                        candidate.getDeviceIdentification(), candidate.getChannelIdentification(),
                        binding).status()));
        if (recoveryCasTimeout) {
            store.failNextRecoveryCasAfterWrite();
        } else {
            store.failNextSessionCasAfterWrite(sessionKey(candidate.getSessionId()));
        }

        AudioBroadcastManager.CleanupSignalTerminalResult result = previewClose
                ? withTenant(() -> manager.terminalizeForPreviewClose(
                candidate.getSessionId(), candidate.getPlayCallId(),
                candidate.getDeviceIdentification(), candidate.getChannelIdentification(),
                candidate.getMediaIdentification()))
                : withTenant(() -> manager.terminalizeForUnexpectedSenderStop(
                candidate.getSessionId(),
                candidate.getMediaIdentification(), binding.ssrc(), candidate.getApp(),
                candidate.getStream(), "109002003", "media stopped"));

        assertEquals(AudioBroadcastManager.CleanupSignalTerminalStatus.UNKNOWN, result.status());
        AudioBroadcastSession durable = manager.getRecovery(TENANT_ID, candidate.getSessionId());
        assertEquals(previewClose ? AudioBroadcastCatchStatusEnum.Ended
                : AudioBroadcastCatchStatusEnum.Failed, durable.getStatus());
        assertEquals(AudioBroadcastSession.RESOURCE_STAGE_STOPPING, durable.getResourceStage());
    }

    @Test
    void remoteByeClaimIsAtomicIdempotentAndTerminalizesWithoutDroppingOwners() throws Exception {
        InMemoryAudioStore store = new InMemoryAudioStore();
        AudioBroadcastManager first = manager(store);
        AudioBroadcastManager second = manager(store);
        AudioBroadcastSession candidate = durableSession(
                "remote-bye", "bye-device", "bye-channel", 881L);
        AudioBroadcastManager.ResourceBinding resources = resourceBinding(candidate, false);
        assertTrue(withTenant(() -> first.tryCreateRecoverableSession(candidate, "bye-token").created()));
        assertEquals(AudioBroadcastManager.ResourceBindStatus.BOUND,
                withTenant(() -> first.bindInviteResources(candidate.getSessionId(),
                        candidate.getDeviceIdentification(), candidate.getChannelIdentification(), resources).status()));
        AudioBroadcastManager.RemoteByeBinding bye = remoteByeBinding(resources, 18L);

        List<Boolean> accepted = runConcurrently(IntStream.range(0, 32)
                .mapToObj(index -> (CheckedBooleanSupplier) () -> withTenant(() ->
                        (index % 2 == 0 ? first : second).claimRemoteBye(candidate.getSessionId(), bye)
                                == AudioBroadcastManager.RemoteByeClaimOutcome.ACCEPTED)).toList());

        assertEquals(1L, accepted.stream().filter(Boolean::booleanValue).count());
        store.advance(Duration.ofSeconds(7));
        Duration beforeReplay = store.ttl(sessionKey(candidate.getSessionId()));
        assertEquals(AudioBroadcastManager.RemoteByeClaimOutcome.RETRANSMISSION,
                withTenant(() -> first.claimRemoteBye(candidate.getSessionId(), bye)));
        assertEquals(beforeReplay, store.ttl(sessionKey(candidate.getSessionId())));
        AudioBroadcastSession terminal = withTenant(() -> first.getSession(candidate.getSessionId()));
        assertEquals(AudioBroadcastCatchStatusEnum.Ended, terminal.getStatus());
        assertEquals(AudioBroadcastSession.RESOURCE_STAGE_STOPPING, terminal.getResourceStage());
        assertEquals(18L, terminal.getRemoteDialogCseq());
        assertFalse(terminal.isRtpStarted());
        assertNull(terminal.getErrorCode());
        assertEquals(candidate.getSessionId(), store.stringValue(callKey(resources.inviteCallId())));
        assertEquals(candidate.getSessionId(), store.stringValue(
                senderKey(resources.mediaIdentification(), resources.ssrc())));
        assertEquals(AudioBroadcastManager.RemoteByeClaimOutcome.CONFLICT,
                withTenant(() -> first.claimRemoteBye(candidate.getSessionId(), remoteByeBinding(resources, 17L))));
        assertEquals(AudioBroadcastManager.RemoteByeClaimOutcome.CONFLICT,
                withTenant(() -> first.claimRemoteBye(candidate.getSessionId(), remoteByeBinding(resources, 19L))));
    }

    @Test
    void exactRemoteByeWireValidatesBeforeFirstClaimAndTerminalRetransmissionWithoutTtlRenewal()
            throws Exception {
        InMemoryAudioStore store = new InMemoryAudioStore();
        AudioBroadcastManager manager = manager(store);
        AudioBroadcastSession candidate = durableSession(
                "remote-bye-wire", "34020000001370000001", "34020000001320000001", 892L);
        AudioBroadcastManager.ResourceBinding resources = resourceBinding(candidate, false);
        assertTrue(withTenant(() -> manager.tryCreateRecoverableSession(candidate, "wire-token").created()));
        assertEquals(AudioBroadcastManager.ResourceBindStatus.BOUND,
                withTenant(() -> manager.bindInviteResources(candidate.getSessionId(),
                        candidate.getDeviceIdentification(), candidate.getChannelIdentification(), resources).status()));
        SIPRequest wire = remoteByeRequest(resources, 18L);
        TalkByeRequestValidator validator = new TalkByeRequestValidator();
        TalkByeRequestValidator.TransportPeer peer = new TalkByeRequestValidator.TransportPeer(
                resources.remoteSipHost(), resources.remoteSipPort(), resources.remoteSipTransport());

        TalkByeRequestValidator.ValidatedRemoteBye first = validator.validate(
                wire, peer, withTenant(() -> manager.getSession(candidate.getSessionId())));
        assertEquals(AudioBroadcastManager.RemoteByeClaimOutcome.ACCEPTED,
                withTenant(() -> manager.claimRemoteBye(candidate.getSessionId(), remoteByeBinding(first))));
        store.advance(Duration.ofSeconds(9));
        Duration beforeReplay = store.ttl(sessionKey(candidate.getSessionId()));
        TalkByeRequestValidator.ValidatedRemoteBye replay = validator.validate(
                wire, peer, withTenant(() -> manager.getSession(candidate.getSessionId())));
        assertEquals(AudioBroadcastManager.RemoteByeClaimOutcome.RETRANSMISSION,
                withTenant(() -> manager.claimRemoteBye(candidate.getSessionId(), remoteByeBinding(replay))));
        assertEquals(beforeReplay, store.ttl(sessionKey(candidate.getSessionId())));
    }

    @Test
    void remoteByeAppliedThenTimeoutNeverReportsAcceptedAndLateTerminalCannotBeClaimed() {
        InMemoryAudioStore store = new InMemoryAudioStore();
        AudioBroadcastManager manager = manager(store);
        AudioBroadcastSession candidate = durableSession(
                "remote-bye-uncertain", "bye-uncertain-device", "bye-uncertain-channel", 882L);
        AudioBroadcastManager.ResourceBinding resources = resourceBinding(candidate, false);
        assertTrue(withTenant(() -> manager.tryCreateRecoverableSession(candidate, "bye-token").created()));
        assertEquals(AudioBroadcastManager.ResourceBindStatus.BOUND,
                withTenant(() -> manager.bindInviteResources(candidate.getSessionId(),
                        candidate.getDeviceIdentification(), candidate.getChannelIdentification(), resources).status()));
        store.failNextSessionCasAfterWrite(sessionKey(candidate.getSessionId()));

        assertEquals(AudioBroadcastManager.RemoteByeClaimOutcome.UNKNOWN,
                withTenant(() -> manager.claimRemoteBye(candidate.getSessionId(),
                        remoteByeBinding(resources, 18L))));

        InMemoryAudioStore lateStore = new InMemoryAudioStore();
        AudioBroadcastManager late = manager(lateStore);
        AudioBroadcastSession lateCandidate = durableSession(
                "remote-bye-late", "bye-late-device", "bye-late-channel", 883L);
        AudioBroadcastManager.ResourceBinding lateResources = resourceBinding(lateCandidate, false);
        assertTrue(withTenant(() -> late.tryCreateRecoverableSession(lateCandidate, "late-token").created()));
        assertEquals(AudioBroadcastManager.ResourceBindStatus.BOUND,
                withTenant(() -> late.bindInviteResources(lateCandidate.getSessionId(),
                        lateCandidate.getDeviceIdentification(), lateCandidate.getChannelIdentification(), lateResources).status()));
        assertTrue(withTenant(() -> late.markFailed(lateCandidate.getSessionId(), "failed", "late")));
        assertEquals(AudioBroadcastManager.RemoteByeClaimOutcome.CONFLICT,
                withTenant(() -> late.claimRemoteBye(lateCandidate.getSessionId(),
                        remoteByeBinding(lateResources, 18L))));
    }

    @Test
    void remoteByeRecoveryCasAppliedThenTimeoutReturnsUnknown() {
        InMemoryAudioStore store = new InMemoryAudioStore();
        AudioBroadcastManager manager = manager(store);
        AudioBroadcastSession candidate = durableSession(
                "remote-bye-recovery-timeout", "remote-timeout-device", "remote-timeout-channel", 893L);
        AudioBroadcastManager.ResourceBinding resources = resourceBinding(candidate, false);
        assertTrue(withTenant(() -> manager.tryCreateRecoverableSession(candidate, "remote-timeout-token").created()));
        assertEquals(AudioBroadcastManager.ResourceBindStatus.BOUND,
                withTenant(() -> manager.bindInviteResources(candidate.getSessionId(),
                        candidate.getDeviceIdentification(), candidate.getChannelIdentification(), resources).status()));
        store.failNextRecoveryCasAfterWrite();

        assertEquals(AudioBroadcastManager.RemoteByeClaimOutcome.UNKNOWN,
                withTenant(() -> manager.claimRemoteBye(candidate.getSessionId(),
                        remoteByeBinding(resources, 18L))));
    }

    @Test
    void localByePrepareRecoveryCasAppliedThenTimeoutReturnsUnknown() {
        InMemoryAudioStore store = new InMemoryAudioStore();
        AudioBroadcastManager manager = manager(store);
        AudioBroadcastSession candidate = durableSession(
                "local-prepare-recovery-timeout", "prepare-timeout-device", "prepare-timeout-channel", 894L);
        AudioBroadcastManager.ResourceBinding resources = resourceBinding(candidate, false);
        assertTrue(withTenant(() -> manager.tryCreateRecoverableSession(candidate, "prepare-timeout-token").created()));
        assertEquals(AudioBroadcastManager.ResourceBindStatus.BOUND,
                withTenant(() -> manager.bindInviteResources(candidate.getSessionId(),
                        candidate.getDeviceIdentification(), candidate.getChannelIdentification(), resources).status()));
        assertTrue(withTenant(() -> manager.markFailed(candidate.getSessionId(), "failed", "cleanup")));
        store.failNextRecoveryCasAfterWrite();

        assertEquals(AudioBroadcastManager.LocalByePreparationStatus.UNKNOWN,
                withTenant(() -> manager.prepareLocalBye(candidate.getSessionId(),
                        resources.inviteCallId(), "z9hG4bK-prepare-timeout")).status());
    }

    @Test
    void localByeDispatchRecoveryCasAppliedThenTimeoutReturnsUnknown() {
        InMemoryAudioStore store = new InMemoryAudioStore();
        AudioBroadcastManager manager = manager(store);
        AudioBroadcastSession candidate = durableSession(
                "local-dispatch-recovery-timeout", "dispatch-timeout-device", "dispatch-timeout-channel", 895L);
        AudioBroadcastManager.ResourceBinding resources = resourceBinding(candidate, false);
        assertTrue(withTenant(() -> manager.tryCreateRecoverableSession(candidate, "dispatch-timeout-token").created()));
        assertEquals(AudioBroadcastManager.ResourceBindStatus.BOUND,
                withTenant(() -> manager.bindInviteResources(candidate.getSessionId(),
                        candidate.getDeviceIdentification(), candidate.getChannelIdentification(), resources).status()));
        assertTrue(withTenant(() -> manager.markFailed(candidate.getSessionId(), "failed", "cleanup")));
        AudioBroadcastManager.LocalByePreparation prepared = withTenant(() -> manager.prepareLocalBye(
                candidate.getSessionId(), resources.inviteCallId(), "z9hG4bK-dispatch-timeout"));
        assertEquals(AudioBroadcastManager.LocalByePreparationStatus.PREPARED, prepared.status());
        store.failNextRecoveryCasAfterWrite();

        assertEquals(AudioBroadcastManager.LocalByeDispatchOutcome.UNKNOWN,
                withTenant(() -> manager.markLocalByeDispatched(candidate.getSessionId(),
                        resources.inviteCallId(), prepared.cseq(), prepared.branch())));
    }

    @Test
    void localByePreparationAndDispatchAreFencedMonotonicAndReplayDoesNotRenewTtl() throws Exception {
        InMemoryAudioStore store = new InMemoryAudioStore();
        AudioBroadcastManager first = manager(store);
        AudioBroadcastManager second = manager(store);
        AudioBroadcastSession candidate = durableSession(
                "local-bye", "local-bye-device", "local-bye-channel", 884L);
        AudioBroadcastManager.ResourceBinding resources = resourceBinding(candidate, false);
        assertTrue(withTenant(() -> first.tryCreateRecoverableSession(candidate, "local-token").created()));
        assertEquals(AudioBroadcastManager.ResourceBindStatus.BOUND,
                withTenant(() -> first.bindInviteResources(candidate.getSessionId(),
                        candidate.getDeviceIdentification(), candidate.getChannelIdentification(), resources).status()));
        assertTrue(withTenant(() -> first.markFailed(candidate.getSessionId(), "failed", "cleanup")));

        List<Boolean> prepared = runConcurrently(IntStream.range(0, 32)
                .mapToObj(index -> (CheckedBooleanSupplier) () -> withTenant(() -> {
                    AudioBroadcastManager.LocalByePreparation result = (index % 2 == 0 ? first : second)
                            .prepareLocalBye(candidate.getSessionId(), resources.inviteCallId(),
                                    "z9hG4bK-frozen-branch");
                    return result.status() == AudioBroadcastManager.LocalByePreparationStatus.PREPARED;
                })).toList());
        assertEquals(1L, prepared.stream().filter(Boolean::booleanValue).count());
        store.advance(Duration.ofSeconds(5));
        Duration beforePrepareReplay = store.ttl(sessionKey(candidate.getSessionId()));
        AudioBroadcastManager.LocalByePreparation replay = withTenant(() -> second.prepareLocalBye(
                candidate.getSessionId(), resources.inviteCallId(), "z9hG4bK-other-ignored"));
        assertEquals(AudioBroadcastManager.LocalByePreparationStatus.ALREADY_PREPARED, replay.status());
        assertEquals(2L, replay.cseq());
        assertEquals("z9hG4bK-frozen-branch", replay.branch());
        assertEquals(beforePrepareReplay, store.ttl(sessionKey(candidate.getSessionId())));

        assertEquals(AudioBroadcastManager.LocalByeDispatchOutcome.DISPATCHED,
                withTenant(() -> first.markLocalByeDispatched(candidate.getSessionId(),
                        resources.inviteCallId(), replay.cseq(), replay.branch())));
        store.advance(Duration.ofSeconds(7));
        Duration beforeReplay = store.ttl(sessionKey(candidate.getSessionId()));
        assertEquals(AudioBroadcastManager.LocalByeDispatchOutcome.ALREADY_DISPATCHED,
                withTenant(() -> second.markLocalByeDispatched(candidate.getSessionId(),
                        resources.inviteCallId(), replay.cseq(), replay.branch())));
        assertEquals(beforeReplay, store.ttl(sessionKey(candidate.getSessionId())));
        assertEquals(AudioBroadcastManager.LocalByeDispatchOutcome.CONFLICT,
                withTenant(() -> second.markLocalByeDispatched(candidate.getSessionId(),
                        resources.inviteCallId(), replay.cseq() + 1, replay.branch())));
    }

    @Test
    void terminalByeAndCleanupCheckpointsPreserveOriginalDueAndConsumeRemainingTtl() {
        InMemoryAudioStore store = new InMemoryAudioStore();
        AudioBroadcastManager manager = manager(store);
        AudioBroadcastSession candidate = durableSession(
                "fixed-terminal-deadline", "deadline-device", "deadline-channel", 897L);
        AudioBroadcastManager.ResourceBinding resources = resourceBinding(candidate, false);
        assertTrue(withTenant(() -> manager.tryCreateRecoverableSession(
                candidate, "fixed-deadline-token").created()));
        assertEquals(AudioBroadcastManager.ResourceBindStatus.BOUND,
                withTenant(() -> manager.bindInviteResources(candidate.getSessionId(),
                        candidate.getDeviceIdentification(), candidate.getChannelIdentification(),
                        resources).status()));
        assertTrue(withTenant(() -> manager.markFailed(
                candidate.getSessionId(), "failed", "cleanup")));

        AudioBroadcastSession terminal = withTenant(() -> manager.getSession(candidate.getSessionId()));
        long originalDue = terminal.getNextActionEpochMillis();
        assertEquals(originalDue, store.getDueScore(
                AudioBroadcastSessionCacheKeyBuilder.buildDue(TENANT_ID).getKey(),
                candidate.getSessionId()));
        assertEquals(Duration.ofSeconds(60), store.ttl(sessionKey(candidate.getSessionId())));

        store.advance(Duration.ofSeconds(7));
        AudioBroadcastManager.LocalByePreparation prepared = withTenant(() -> manager.prepareLocalBye(
                candidate.getSessionId(), resources.inviteCallId(), "z9hG4bK-fixed-deadline"));
        assertEquals(AudioBroadcastManager.LocalByePreparationStatus.PREPARED, prepared.status());
        assertTerminalDeadline(store, manager, candidate.getSessionId(), originalDue,
                Duration.ofSeconds(53));

        store.advance(Duration.ofSeconds(5));
        assertEquals(AudioBroadcastManager.LocalByeDispatchOutcome.DISPATCHED,
                withTenant(() -> manager.markLocalByeDispatched(candidate.getSessionId(),
                        resources.inviteCallId(), prepared.cseq(), prepared.branch())));
        assertTerminalDeadline(store, manager, candidate.getSessionId(), originalDue,
                Duration.ofSeconds(48));

        for (AudioBroadcastManager.ResourceCleanupCheckpoint checkpoint : List.of(
                AudioBroadcastManager.ResourceCleanupCheckpoint.STOP_COMPLETED,
                AudioBroadcastManager.ResourceCleanupCheckpoint.PORT_RELEASE_PREPARED,
                AudioBroadcastManager.ResourceCleanupCheckpoint.SSRC_RELEASE_PREPARED,
                AudioBroadcastManager.ResourceCleanupCheckpoint.RELEASED)) {
            store.advance(Duration.ofSeconds(3));
            assertTrue(withTenant(() -> manager.advanceResourceCleanup(candidate.getSessionId(),
                    resources.inviteCallId(), checkpoint)));
            terminal = withTenant(() -> manager.getSession(candidate.getSessionId()));
            assertEquals(originalDue, terminal.getNextActionEpochMillis());
            assertEquals(originalDue, store.getDueScore(
                    AudioBroadcastSessionCacheKeyBuilder.buildDue(TENANT_ID).getKey(),
                    candidate.getSessionId()));
            long versionBeforeReplay = terminal.getStateVersion();
            Duration ttlBeforeReplay = store.ttl(sessionKey(candidate.getSessionId()));
            assertTrue(withTenant(() -> manager.advanceResourceCleanup(candidate.getSessionId(),
                    resources.inviteCallId(), checkpoint)));
            AudioBroadcastSession replayed = withTenant(() ->
                    manager.getSession(candidate.getSessionId()));
            assertEquals(versionBeforeReplay, replayed.getStateVersion());
            assertEquals(ttlBeforeReplay, store.ttl(sessionKey(candidate.getSessionId())));
        }
        assertEquals(Duration.ofSeconds(36), store.ttl(sessionKey(candidate.getSessionId())));

        Duration beforeReplay = store.ttl(sessionKey(candidate.getSessionId()));
        assertTrue(withTenant(() -> manager.advanceResourceCleanup(candidate.getSessionId(),
                resources.inviteCallId(),
                AudioBroadcastManager.ResourceCleanupCheckpoint.RELEASED)));
        assertEquals(beforeReplay, store.ttl(sessionKey(candidate.getSessionId())));
    }

    @Test
    void dueTerminalProjectionIsNotRevivedButPersistentRecoveryRemainsQueryable() {
        InMemoryAudioStore store = new InMemoryAudioStore();
        AudioBroadcastManager manager = manager(store);
        AudioBroadcastSession candidate = durableSession(
                "due-terminal-no-revive", "due-device", "due-channel", 898L);
        AudioBroadcastManager.ResourceBinding resources = resourceBinding(candidate, false);
        assertTrue(withTenant(() -> manager.tryCreateRecoverableSession(
                candidate, "due-terminal-token").created()));
        assertEquals(AudioBroadcastManager.ResourceBindStatus.BOUND,
                withTenant(() -> manager.bindInviteResources(candidate.getSessionId(),
                        candidate.getDeviceIdentification(), candidate.getChannelIdentification(),
                        resources).status()));
        assertTrue(withTenant(() -> manager.markFailed(
                candidate.getSessionId(), "failed", "cleanup")));
        long originalDue = withTenant(() -> manager.getSession(candidate.getSessionId()))
                .getNextActionEpochMillis();

        store.advance(Duration.ofSeconds(61));

        AudioBroadcastManager.RecoveryTask due = manager
                .listDueForTenant(TENANT_ID, 64).getFirst();
        assertEquals(AudioBroadcastManager.ProjectionRestoreOutcome.STALE,
                manager.restoreProjection(due));
        assertEquals(AudioBroadcastManager.LocalByePreparationStatus.NOT_FOUND,
                withTenant(() -> manager.prepareLocalBye(candidate.getSessionId(),
                        resources.inviteCallId(), "z9hG4bK-due-terminal")).status());
        assertNull(withTenant(() -> manager.getSession(candidate.getSessionId())));
        AudioBroadcastSession recovery = manager.getRecovery(TENANT_ID, candidate.getSessionId());
        assertNotNull(recovery);
        assertEquals(originalDue, recovery.getNextActionEpochMillis());
        assertEquals(originalDue, store.getDueScore(
                AudioBroadcastSessionCacheKeyBuilder.buildDue(TENANT_ID).getKey(),
                candidate.getSessionId()));
    }

    private static void assertTerminalDeadline(InMemoryAudioStore store,
                                               AudioBroadcastManager manager,
                                               String sessionId,
                                               long originalDue,
                                               Duration expectedTtl) {
        AudioBroadcastSession current = withTenant(() -> manager.getSession(sessionId));
        assertEquals(originalDue, current.getNextActionEpochMillis());
        assertEquals(originalDue, store.getDueScore(
                AudioBroadcastSessionCacheKeyBuilder.buildDue(TENANT_ID).getKey(), sessionId));
        assertEquals(expectedTtl, store.ttl(sessionKey(sessionId)));
    }

    @Test
    void localByeFieldsRejectPartialCreationAndSurviveJsonJavaAndCopySerialization() throws Exception {
        for (String field : List.of("localByeCseq", "localByeBranch", "localByePrepared", "localByeDispatched")) {
            InMemoryAudioStore store = new InMemoryAudioStore();
            AudioBroadcastManager manager = manager(store);
            AudioBroadcastSession candidate = durableSession(
                    "partial-" + field, "partial-bye-device-" + field, "partial-bye-channel-" + field, 890L);
            switch (field) {
                case "localByeCseq" -> candidate.setLocalByeCseq(2L);
                case "localByeBranch" -> candidate.setLocalByeBranch("z9hG4bK-partial");
                case "localByePrepared" -> candidate.setLocalByePrepared(true);
                case "localByeDispatched" -> candidate.setLocalByeDispatched(true);
                default -> throw new IllegalStateException();
            }
            assertThrows(IllegalArgumentException.class, () -> withTenant(() ->
                    manager.tryCreateRecoverableSession(candidate, "partial-token")));
        }

        AudioBroadcastSession source = durableSession("serialized-bye", "serialized-device", "serialized-channel", 891L);
        source.setLocalByeCseq(2L);
        source.setLocalByeBranch("z9hG4bK-serialized");
        source.setLocalByePrepared(true);
        source.setLocalByeDispatched(true);
        AudioBroadcastSession json = JSON.parseObject(JSON.toJSONString(source), AudioBroadcastSession.class);
        assertEquals(source.getLocalByeCseq(), json.getLocalByeCseq());
        assertEquals(source.getLocalByeBranch(), json.getLocalByeBranch());
        assertTrue(json.isLocalByePrepared());
        assertTrue(json.isLocalByeDispatched());
        assertEquals(source.getLocalByeBranch(), AudioBroadcastManager.copySession(source).getLocalByeBranch());

        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ObjectOutputStream output = new ObjectOutputStream(bytes)) { output.writeObject(source); }
        try (ObjectInputStream input = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
            AudioBroadcastSession restored = (AudioBroadcastSession) input.readObject();
            assertEquals(source.getLocalByeCseq(), restored.getLocalByeCseq());
            assertEquals(source.getLocalByeBranch(), restored.getLocalByeBranch());
            assertTrue(restored.isLocalByePrepared());
            assertTrue(restored.isLocalByeDispatched());
        }
    }

    @Test
    void preparedAndDispatchedRecoveryRequireTerminalBusinessLifecycleAndResourceStage() {
        InMemoryAudioStore store = new InMemoryAudioStore();
        AudioBroadcastManager manager = manager(store);
        AudioBroadcastSession candidate = durableSession(
                "local-bye-invariant", "invariant-device", "invariant-channel", 896L);
        AudioBroadcastManager.ResourceBinding resources = resourceBinding(candidate, false);
        assertTrue(withTenant(() -> manager.tryCreateRecoverableSession(candidate, "invariant-token").created()));
        assertEquals(AudioBroadcastManager.ResourceBindStatus.BOUND,
                withTenant(() -> manager.bindInviteResources(candidate.getSessionId(),
                        candidate.getDeviceIdentification(), candidate.getChannelIdentification(), resources).status()));
        assertTrue(withTenant(() -> manager.markFailed(candidate.getSessionId(), "failed", "cleanup")));
        AudioBroadcastManager.LocalByePreparation prepared = withTenant(() -> manager.prepareLocalBye(
                candidate.getSessionId(), resources.inviteCallId(), "z9hG4bK-invariant"));
        assertEquals(AudioBroadcastManager.LocalByePreparationStatus.PREPARED, prepared.status());

        for (boolean dispatched : List.of(false, true)) {
            if (dispatched) {
                assertEquals(AudioBroadcastManager.LocalByeDispatchOutcome.DISPATCHED,
                        withTenant(() -> manager.markLocalByeDispatched(candidate.getSessionId(),
                                resources.inviteCallId(), prepared.cseq(), prepared.branch())));
            }
            AudioBroadcastSession baseline = manager.getRecovery(TENANT_ID, candidate.getSessionId());
            AudioBroadcastSession ended = AudioBroadcastManager.copySession(baseline);
            ended.setStatus(AudioBroadcastCatchStatusEnum.Ended);
            store.setRecoverySnapshot(TENANT_ID, ended);
            assertEquals(AudioBroadcastCatchStatusEnum.Ended,
                    manager.getRecovery(TENANT_ID, candidate.getSessionId()).getStatus());
            store.setRecoverySnapshot(TENANT_ID, baseline);
            for (String corruption : List.of("status", "lifecycle", "resourceStage")) {
                AudioBroadcastSession corrupt = AudioBroadcastManager.copySession(baseline);
                switch (corruption) {
                    case "status" -> corrupt.setStatus(AudioBroadcastCatchStatusEnum.Ready);
                    case "lifecycle" -> corrupt.setLifecycleStage(AudioBroadcastSession.STAGE_WAITING);
                    case "resourceStage" -> corrupt.setResourceStage(AudioBroadcastSession.RESOURCE_STAGE_BOUND);
                    default -> throw new IllegalStateException();
                }
                store.setRecoverySnapshot(TENANT_ID, corrupt);
                assertThrows(IllegalStateException.class,
                        () -> manager.getRecovery(TENANT_ID, candidate.getSessionId()),
                        "dispatched=" + dispatched + ", corruption=" + corruption);
                store.setRecoverySnapshot(TENANT_ID, baseline);
            }
        }
    }

    @Test
    void creationRejectsCandidateCarryingOnlyLocalRtpHostBeforeAnyWrite() {
        InMemoryAudioStore store = new InMemoryAudioStore();
        AudioBroadcastManager manager = manager(store);
        AudioBroadcastSession candidate = durableSession("only-rtp-host", "device-r", "channel-r", 901L);
        candidate.setLocalRtpHost("192.0.2.21");

        assertThrows(IllegalArgumentException.class, () -> withTenant(
                () -> manager.tryCreateRecoverableSession(candidate, "token-r")));
        assertNull(withTenant(() -> manager.getSession(candidate.getSessionId())));
        assertNull(manager.getRecovery(TENANT_ID, candidate.getSessionId()));
    }

    @Test
    void creationRejectsCandidateCarryingOnlyOfferDigestBeforeAnyWrite() {
        InMemoryAudioStore store = new InMemoryAudioStore();
        AudioBroadcastManager manager = manager(store);
        AudioBroadcastSession candidate = durableSession("only-offer-digest", "device-d", "channel-d", 902L);
        candidate.setOfferSdpSha256("0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef");

        assertThrows(IllegalArgumentException.class, () -> withTenant(
                () -> manager.tryCreateRecoverableSession(candidate, "token-d")));
        assertNull(withTenant(() -> manager.getSession(candidate.getSessionId())));
        assertNull(manager.getRecovery(TENANT_ID, candidate.getSessionId()));
    }

    @Test
    void boundRecoveryCannotCompleteUntilCleanupCheckpointsAndCallSenderAbaStayOwned() {
        InMemoryAudioStore store = new InMemoryAudioStore();
        AudioBroadcastManager manager = manager(store);
        AudioBroadcastSession first = durableSession(
                "cleanup-first", "cleanup-device", "cleanup-channel", 512L);
        AudioBroadcastManager.ResourceBinding binding = resourceBinding(first, false);
        assertTrue(withTenant(() -> manager.tryCreateRecoverableSession(
                first, "cleanup-token").created()));
        assertEquals(AudioBroadcastManager.ResourceBindStatus.BOUND,
                withTenant(() -> manager.bindInviteResources(first.getSessionId(),
                        first.getDeviceIdentification(), first.getChannelIdentification(),
                        binding).status()));
        assertTrue(withTenant(() -> manager.markFailed(
                first.getSessionId(), "109001002", "cleanup")));
        assertEquals(first.getSessionId(), withTenant(() ->
                manager.getSessionByInviteCallId(binding.inviteCallId())).getSessionId());
        assertTrue(withTenant(() -> manager.advanceResourceCleanup(first.getSessionId(),
                binding.inviteCallId(), AudioBroadcastManager.ResourceCleanupCheckpoint.STOP_COMPLETED)));
        assertTrue(withTenant(() -> manager.advanceResourceCleanup(first.getSessionId(),
                binding.inviteCallId(), AudioBroadcastManager.ResourceCleanupCheckpoint.PORT_RELEASE_PREPARED)));
        assertTrue(withTenant(() -> manager.advanceResourceCleanup(first.getSessionId(),
                binding.inviteCallId(), AudioBroadcastManager.ResourceCleanupCheckpoint.SSRC_RELEASE_PREPARED)));
        assertTrue(withTenant(() -> manager.advanceResourceCleanup(first.getSessionId(),
                binding.inviteCallId(), AudioBroadcastManager.ResourceCleanupCheckpoint.RELEASED)));
        store.advance(Duration.ofSeconds(61));
        AudioBroadcastManager.RecoveryTask clean = manager
                .listDueForTenant(TENANT_ID, 64).getFirst();
        assertTrue(manager.completeRecovery(clean));

        AudioBroadcastSession replacement = durableSession(
                "cleanup-replacement", "cleanup-device", "cleanup-channel", 513L);
        assertTrue(withTenant(() -> manager.tryCreateRecoverableSession(
                replacement, "cleanup-token-2").created()));
        AudioBroadcastManager.ResourceBinding replacementBinding = resourceBinding(replacement, false);
        AudioBroadcastManager.ResourceBinding sameOwners = new AudioBroadcastManager.ResourceBinding(
                binding.inviteCallId(), replacementBinding.remoteFromTag(),
                replacementBinding.localToTag(), replacementBinding.originalInviteCseq(),
                replacementBinding.remoteDialogCseq(), replacementBinding.localDialogCseq(),
                replacementBinding.remoteContactUri(), replacementBinding.remoteFromUri(),
                replacementBinding.localToUri(), replacementBinding.localContactUri(),
                replacementBinding.remoteSipHost(), replacementBinding.remoteSipPort(),
                replacementBinding.remoteSipTransport(), replacementBinding.localSipId(),
                replacementBinding.localSipHost(), replacementBinding.localRtpHost(),
                replacementBinding.offerSdpSha256(), replacementBinding.localSipPort(),
                replacementBinding.localSipDomain(), replacementBinding.localSipTransport(),
                replacementBinding.mediaIdentification(), binding.ssrc(), binding.peerSsrc(),
                replacementBinding.localRtpPort(), replacementBinding.remoteRtpHost(),
                replacementBinding.remoteRtpPort(), replacementBinding.payloadType(),
                replacementBinding.tcp(), replacementBinding.tcpActive(),
                replacementBinding.onlyAudio(), replacementBinding.broadcastPushAfterAck(),
                replacementBinding.talkUsePs());
        assertEquals(AudioBroadcastManager.ResourceBindStatus.BOUND,
                withTenant(() -> manager.bindInviteResources(replacement.getSessionId(),
                        replacement.getDeviceIdentification(), replacement.getChannelIdentification(),
                        sameOwners).status()));
        assertFalse(store.compareAndDelete(callKey(binding.inviteCallId()), first.getSessionId()));
        assertFalse(store.compareAndDelete(senderKey(binding.mediaIdentification(), binding.ssrc()),
                first.getSessionId()));
        assertEquals(replacement.getSessionId(), withTenant(() ->
                manager.getSessionByInviteCallId(binding.inviteCallId())).getSessionId());
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void redisOwnerCasDelegationUsesOneKeyAndStringSerialization() {
        RedisOps redisOps = mock(RedisOps.class);
        RedisTemplate<String, Object> objects = mock(RedisTemplate.class);
        StringRedisTemplate strings = mock(StringRedisTemplate.class);
        RedisConnection connection = mock(RedisConnection.class);
        StringRedisSerializer serializer = new StringRedisSerializer();

        when(redisOps.getStringRedisTemplate()).thenReturn(strings);
        when(redisOps.getRedisTemplate()).thenReturn(objects);
        when(strings.getStringSerializer()).thenReturn(serializer);
        when(connection.eval(any(byte[].class), any(ReturnType.class), anyInt(), any(byte[][].class)))
                .thenAnswer(invocation -> {
                    assertEquals(ReturnType.BOOLEAN, invocation.getArgument(1));
                    assertEquals(1, invocation.<Integer>getArgument(2));
                    Object[] arguments = invocation.getArguments();
                    assertEquals(5, arguments.length);
                    assertTrue(serializer.deserialize((byte[]) arguments[0]).contains("del"));
                    assertEquals(withTenant(() -> playKey("play-call")),
                            serializer.deserialize((byte[]) arguments[3]));
                    assertEquals("delegation-session",
                            serializer.deserialize((byte[]) arguments[4]));
                    return true;
                });
        when(strings.execute(any(RedisCallback.class))).thenAnswer(invocation ->
                ((RedisCallback<Boolean>) invocation.getArgument(0)).doInRedis(connection));

        AudioBroadcastManager manager = new AudioBroadcastManager(redisOps, serializingLock());
        assertTrue(withTenant(() -> manager.revokePlayIndex(
                "play-call", "delegation-session")));

        verify(connection).eval(any(byte[].class), eq(ReturnType.BOOLEAN), eq(1), any(byte[][].class));
    }

    @Test
    @EnabledIfSystemProperty(named = "thinglinks.redis.integration", matches = "true")
    void realRedisProvesAtomicCreateTokenReplayAndCrossInstanceBarrierFencing() throws Exception {
        String host = System.getProperty("thinglinks.redis.host", "127.0.0.1");
        int port = Integer.parseInt(System.getProperty("thinglinks.redis.port", "6379"));
        LettuceConnectionFactory factory = new LettuceConnectionFactory(host, port);
        factory.afterPropertiesSet();
        StringRedisTemplate strings = new StringRedisTemplate(factory);
        strings.afterPropertiesSet();
        RedisTemplate<String, Object> objects = objectTemplate(factory);
        RedisOps redisOps = new RedisOps(objects, strings, false);
        AudioBroadcastManager firstNode = new AudioBroadcastManager(
                redisOps, new VideoNestedSafeRedisDistributedLock(objects));
        AudioBroadcastManager secondNode = new AudioBroadcastManager(
                redisOps, new VideoNestedSafeRedisDistributedLock(objects));
        List<AudioBroadcastSession> sessions = IntStream.range(0, 32)
                .mapToObj(index -> session("real-session-" + index))
                .toList();

        try {
            List<Boolean> results = runConcurrently(sessions.stream()
                    .map(session -> (CheckedBooleanSupplier) () -> withTenant(
                            () -> firstNode.tryCreateSession(session, "real-token")))
                    .toList());
            assertEquals(1L, results.stream().filter(Boolean::booleanValue).count());
            AudioBroadcastSession winner = sessions.get(results.indexOf(Boolean.TRUE));
            long channelTtl = strings.getExpire(withTenant(() -> channelKey(winner)));
            assertTrue(channelTtl > 0 && channelTtl <= 20);
            assertFalse(withTenant(() -> secondNode.authorizeTalkPublish(
                    winner.getSessionId(), "wrong", winner.getMediaIdentification(),
                    winner.getApp(), winner.getStream()).authorized()));
            List<Boolean> tokenResults = runConcurrently(IntStream.range(0, 32)
                    .mapToObj(index -> (CheckedBooleanSupplier) () -> withTenant(() ->
                            (index % 2 == 0 ? firstNode : secondNode)
                                    .authorizeTalkPublish(winner.getSessionId(), "real-token",
                                            winner.getMediaIdentification(), winner.getApp(), winner.getStream())
                                    .authorized()))
                    .toList());
            assertEquals(1L, tokenResults.stream().filter(Boolean::booleanValue).count());

            List<Boolean> barrierResults = runConcurrently(IntStream.range(0, 32)
                    .mapToObj(index -> (CheckedBooleanSupplier) () -> withTenant(() -> {
                        AudioBroadcastManager node = index % 2 == 0 ? firstNode : secondNode;
                        return (index % 4 < 2
                                ? node.markPublishReady(winner.getSessionId())
                                : node.markDeviceReady(winner.getSessionId())).shouldStartRtp();
                    }))
                    .toList());
            assertEquals(1L, barrierResults.stream().filter(Boolean::booleanValue).count());
            AudioBroadcastSession persisted = withTenant(
                    () -> firstNode.getSession(winner.getSessionId()));
            assertTrue(persisted.isPublishReady());
            assertTrue(persisted.isDeviceReady());
            assertTrue(persisted.isRtpStarted());
            assertEquals(AudioBroadcastCatchStatusEnum.Starting, persisted.getStatus());

            assertTrue(withTenant(() -> firstNode.markEnded(winner.getSessionId())));
            long terminalTtlBefore = objects.getExpire(withTenant(
                    () -> sessionKey(winner.getSessionId())));
            Thread.sleep(1_100L);
            assertFalse(withTenant(() -> secondNode.markEnded(winner.getSessionId())));
            assertFalse(withTenant(() -> secondNode.touchConnectedSession(winner.getSessionId())));
            assertFalse(withTenant(() -> secondNode.markRtpStartedSuccess(
                    winner.getSessionId(), "late-success")));
            long terminalTtlAfter = objects.getExpire(withTenant(
                    () -> sessionKey(winner.getSessionId())));
            assertTrue(terminalTtlAfter < terminalTtlBefore,
                    "terminal replay/touch must not refresh the fixed 60-second TTL");
        } finally {
            for (AudioBroadcastSession session : sessions) {
                AudioBroadcastSession recovery = null;
                try {
                    recovery = firstNode.getRecovery(TENANT_ID, session.getSessionId());
                } catch (RuntimeException ignored) {
                    // Cleanup continues using the known immutable test tuple.
                }
                AudioBroadcastSession cleanup = recovery == null ? session : recovery;
                strings.delete(withTenant(() -> channelKey(cleanup)));
                strings.delete(AudioBroadcastSessionCacheKeyBuilder.buildDevice(
                        TENANT_ID, cleanup.getDeviceIdentification()).getKey());
                if (cleanup.getPlayCallId() != null) {
                    strings.delete(playKey(cleanup.getPlayCallId()));
                }
                if (cleanup.getBroadcastSn() != null) {
                    strings.delete(notifyKey(cleanup.getDeviceIdentification(),
                            cleanup.getBroadcastSn()));
                }
                strings.delete(withTenant(() -> tokenKey(session.getSessionId())));
                objects.delete(withTenant(() -> sessionKey(session.getSessionId())));
                deletePersistentRecoveryFields(strings, AudioBroadcastSessionCacheKeyBuilder
                        .buildRecovery(TENANT_ID).getKey(), cleanup);
                strings.opsForZSet().remove(AudioBroadcastSessionCacheKeyBuilder
                        .buildDue(TENANT_ID).getKey(), session.getSessionId());
            }
            strings.delete(sequenceKey());
            strings.opsForHash().delete(AudioBroadcastSessionCacheKeyBuilder
                    .buildTenantRegistry().getKey(), Long.toString(TENANT_ID));
            factory.destroy();
        }
    }

    @Test
    @EnabledIfSystemProperty(named = "thinglinks.redis.integration", matches = "true")
    void realRedisProvesDeviceWideAdmissionPersistentSequenceAndRecoveryAcrossRestart()
            throws Exception {
        String host = System.getProperty("thinglinks.redis.host", "127.0.0.1");
        int port = Integer.parseInt(System.getProperty("thinglinks.redis.port", "6379"));
        LettuceConnectionFactory factory = new LettuceConnectionFactory(host, port);
        factory.afterPropertiesSet();
        StringRedisTemplate strings = new StringRedisTemplate(factory);
        strings.afterPropertiesSet();
        RedisTemplate<String, Object> objects = objectTemplate(factory);
        RedisOps redisOps = new RedisOps(objects, strings, false);
        AudioBroadcastManager firstNode = new AudioBroadcastManager(
                redisOps, new VideoNestedSafeRedisDistributedLock(objects));
        AudioBroadcastManager restartedNode = new AudioBroadcastManager(
                redisOps, new VideoNestedSafeRedisDistributedLock(objects));
        String suffix = Long.toUnsignedString(System.nanoTime());
        String device = "real-durable-device-" + suffix;
        List<Long> sequences = java.util.Collections.synchronizedList(new ArrayList<>());
        List<AudioBroadcastSession> sessions = new ArrayList<>();

        try {
            runConcurrently(IntStream.range(0, 32)
                    .mapToObj(index -> (CheckedBooleanSupplier) () -> withTenant(() -> {
                        AudioBroadcastManager node = (index & 1) == 0
                                ? firstNode : restartedNode;
                        sequences.add(node.nextBroadcastSn());
                        return true;
                    })).toList());
            assertEquals(32, new HashSet<>(sequences).size());
            assertTrue(sequences.stream().allMatch(value -> value > 0L));
            assertEquals(-1L, strings.getExpire(sequenceKey()));

            for (int index = 0; index < 32; index++) {
                sessions.add(durableSession("real-durable-" + suffix + "-" + index,
                        device, "real-channel-" + index, sequences.get(index)));
            }
            List<Boolean> created = runConcurrently(IntStream.range(0, sessions.size())
                    .mapToObj(index -> (CheckedBooleanSupplier) () -> withTenant(() ->
                            ((index & 1) == 0 ? firstNode : restartedNode)
                                    .tryCreateRecoverableSession(sessions.get(index),
                                            "real-durable-token-" + index).created()))
                    .toList());
            assertEquals(1L, created.stream().filter(Boolean::booleanValue).count());
            AudioBroadcastSession winnerCandidate = sessions.get(created.indexOf(Boolean.TRUE));
            AudioBroadcastSession winner = withTenant(() ->
                    restartedNode.getSession(winnerCandidate.getSessionId()));
            assertTrue(winner != null);
            assertEquals(winner.getSessionId(), strings.opsForValue().get(deviceKey(winner)));
            assertEquals(winner.getSessionId(), strings.opsForValue().get(
                    playKey(winner.getPlayCallId())));
            assertEquals(winner.getSessionId(), strings.opsForValue().get(
                    notifyKey(winner.getDeviceIdentification(), winner.getBroadcastSn())));
            assertEquals(AudioBroadcastSession.STAGE_WAITING,
                    restartedNode.getRecovery(TENANT_ID,
                            winner.getSessionId()).getLifecycleStage());
            assertEquals(-1L, strings.getExpire(AudioBroadcastSessionCacheKeyBuilder
                    .buildRecovery(TENANT_ID).getKey()));
            assertEquals(-1L, strings.getExpire(AudioBroadcastSessionCacheKeyBuilder
                    .buildDue(TENANT_ID).getKey()));

            AudioBroadcastManager.ResourceBinding binding = resourceBinding(winner, false);
            List<AudioBroadcastManager.ResourceBindStatus> bindStatuses =
                    java.util.Collections.synchronizedList(new ArrayList<>());
            runConcurrently(IntStream.range(0, 32)
                    .mapToObj(index -> (CheckedBooleanSupplier) () -> withTenant(() -> {
                        AudioBroadcastManager node = (index & 1) == 0
                                ? firstNode : restartedNode;
                        bindStatuses.add(node.bindInviteResources(winner.getSessionId(),
                                winner.getDeviceIdentification(), winner.getChannelIdentification(),
                                binding).status());
                        return true;
                    })).toList());
            assertEquals(1L, bindStatuses.stream()
                    .filter(AudioBroadcastManager.ResourceBindStatus.BOUND::equals).count());
            assertEquals(31L, bindStatuses.stream()
                    .filter(AudioBroadcastManager.ResourceBindStatus.RETRANSMISSION::equals).count());
            assertEquals(winner.getSessionId(), withTenant(() -> restartedNode
                    .getSessionByInviteCallId(binding.inviteCallId())).getSessionId());

            assertTrue(withTenant(() -> firstNode.markEnded(winner.getSessionId())));
            long deviceTtl = strings.getExpire(deviceKey(winner));
            long channelTtl = strings.getExpire(withTenant(() -> channelKey(winner)));
            long playTtl = strings.getExpire(playKey(winner.getPlayCallId()));
            assertTrue(deviceTtl > 0L && deviceTtl <= 60L);
            assertTrue(channelTtl > 0L && channelTtl <= 60L);
            assertTrue(playTtl > 0L && playTtl <= 60L);
            assertNull(strings.opsForValue().get(notifyKey(
                    winner.getDeviceIdentification(), winner.getBroadcastSn())));

            objects.expire(withTenant(() -> sessionKey(winner.getSessionId())),
                    Duration.ofSeconds(1));
            Thread.sleep(1_100L);
            assertNull(withTenant(() -> restartedNode.getSession(winner.getSessionId())));
            assertEquals(AudioBroadcastSession.STAGE_TERMINAL,
                    restartedNode.getRecovery(TENANT_ID,
                            winner.getSessionId()).getLifecycleStage());
        } finally {
            for (AudioBroadcastSession candidate : sessions) {
                AudioBroadcastSession recovery = null;
                try {
                    recovery = firstNode.getRecovery(TENANT_ID, candidate.getSessionId());
                } catch (RuntimeException ignored) {
                    // Continue exact cleanup from the test candidate.
                }
                AudioBroadcastSession cleanup = recovery == null ? candidate : recovery;
                strings.delete(AudioBroadcastSessionCacheKeyBuilder.buildChannel(
                        TENANT_ID, cleanup.getDeviceIdentification(),
                        cleanup.getChannelIdentification()).getKey());
                strings.delete(deviceKey(cleanup));
                strings.delete(playKey(cleanup.getPlayCallId()));
                strings.delete(notifyKey(cleanup.getDeviceIdentification(),
                        cleanup.getBroadcastSn()));
                if (cleanup.getInviteCallId() != null) {
                    strings.delete(callKey(cleanup.getInviteCallId()));
                }
                if (cleanup.getSsrc() != null) {
                    strings.delete(senderKey(cleanup.getMediaIdentification(), cleanup.getSsrc()));
                }
                strings.delete(AudioBroadcastSessionCacheKeyBuilder.buildPublishToken(
                        TENANT_ID, cleanup.getSessionId()).getKey());
                objects.delete(AudioBroadcastSessionCacheKeyBuilder.buildSession(
                        TENANT_ID, cleanup.getSessionId()).getKey());
                deletePersistentRecoveryFields(strings, AudioBroadcastSessionCacheKeyBuilder
                        .buildRecovery(TENANT_ID).getKey(), cleanup);
                strings.opsForZSet().remove(AudioBroadcastSessionCacheKeyBuilder
                        .buildDue(TENANT_ID).getKey(), cleanup.getSessionId());
            }
            strings.delete(sequenceKey());
            strings.opsForHash().delete(AudioBroadcastSessionCacheKeyBuilder
                    .buildTenantRegistry().getKey(), Long.toString(TENANT_ID));
            factory.destroy();
        }
    }

    @Test
    @EnabledIfSystemProperty(named = "thinglinks.redis.integration", matches = "true")
    void realRedisPrunesSixtyFourInvalidDueHeadEntriesWithoutStarvingValidRecovery() {
        String host = System.getProperty("thinglinks.redis.host", "127.0.0.1");
        int port = Integer.parseInt(System.getProperty("thinglinks.redis.port", "6379"));
        LettuceConnectionFactory factory = new LettuceConnectionFactory(host, port);
        factory.afterPropertiesSet();
        StringRedisTemplate strings = new StringRedisTemplate(factory);
        strings.afterPropertiesSet();
        RedisTemplate<String, Object> objects = objectTemplate(factory);
        RedisOps redisOps = new RedisOps(objects, strings, false);
        AudioBroadcastManager manager = new AudioBroadcastManager(
                redisOps, new VideoNestedSafeRedisDistributedLock(objects));
        String suffix = Long.toUnsignedString(System.nanoTime());
        AudioBroadcastSession candidate = durableSession(
                "due-head-" + suffix, "due-head-device-" + suffix,
                "due-head-channel-" + suffix, 990_001L);
        String recoveryKey = AudioBroadcastSessionCacheKeyBuilder
                .buildRecovery(TENANT_ID).getKey();
        String dueKey = AudioBroadcastSessionCacheKeyBuilder.buildDue(TENANT_ID).getKey();

        try {
            assertTrue(withTenant(() -> manager.tryCreateRecoverableSession(
                    candidate, "due-head-token").created()));
            AudioBroadcastSession dueSnapshot = manager.getRecovery(
                    TENANT_ID, candidate.getSessionId());
            long dueAt = System.currentTimeMillis() - 1_000L;
            dueSnapshot.setUpdatedAtEpochMillis(System.currentTimeMillis());
            dueSnapshot.setNextActionEpochMillis(dueAt);
            dueSnapshot.setRecoveryVersion(dueSnapshot.getRecoveryVersion() + 1L);
            strings.opsForHash().put(recoveryKey,
                    AudioBroadcastManager.persistentSessionField(candidate.getSessionId()),
                    JSON.toJSONString(dueSnapshot));
            strings.opsForZSet().add(dueKey, candidate.getSessionId(), dueAt);
            for (int index = 0; index < 64; index++) {
                strings.opsForZSet().add(dueKey,
                        "invalid-due-" + suffix + "-" + index,
                        index + 0.5D);
            }

            assertTrue(manager.listDueForTenant(TENANT_ID, 64).isEmpty());
            List<AudioBroadcastManager.RecoveryTask> secondPass =
                    manager.listDueForTenant(TENANT_ID, 64);
            assertEquals(1, secondPass.size());
            assertEquals(candidate.getSessionId(),
                    secondPass.getFirst().session().getSessionId());
            assertEquals(1L, strings.opsForZSet().size(dueKey));
        } finally {
            strings.delete(AudioBroadcastSessionCacheKeyBuilder.buildChannel(
                    TENANT_ID, candidate.getDeviceIdentification(),
                    candidate.getChannelIdentification()).getKey());
            strings.delete(deviceKey(candidate));
            strings.delete(playKey(candidate.getPlayCallId()));
            strings.delete(notifyKey(candidate.getDeviceIdentification(),
                    candidate.getBroadcastSn()));
            strings.delete(AudioBroadcastSessionCacheKeyBuilder.buildPublishToken(
                    TENANT_ID, candidate.getSessionId()).getKey());
            objects.delete(AudioBroadcastSessionCacheKeyBuilder.buildSession(
                    TENANT_ID, candidate.getSessionId()).getKey());
            deletePersistentRecoveryFields(strings, recoveryKey, candidate);
            strings.opsForZSet().remove(dueKey, candidate.getSessionId());
            for (int index = 0; index < 64; index++) {
                strings.opsForZSet().remove(dueKey,
                        "invalid-due-" + suffix + "-" + index);
            }
            strings.opsForHash().delete(AudioBroadcastSessionCacheKeyBuilder
                    .buildTenantRegistry().getKey(), Long.toString(TENANT_ID));
            factory.destroy();
        }
    }

    private static RedisTemplate<String, Object> objectTemplate(LettuceConnectionFactory factory) {
        RedisTemplate<String, Object> template = new RedisTemplate<>();
        RedisObjectSerializer objects = new RedisObjectSerializer();
        template.setConnectionFactory(factory);
        template.setKeySerializer(new StringRedisSerializer());
        template.setHashKeySerializer(new StringRedisSerializer());
        template.setValueSerializer(objects);
        template.setHashValueSerializer(objects);
        template.afterPropertiesSet();
        return template;
    }

    private static void deletePersistentRecoveryFields(StringRedisTemplate strings,
                                                       String recoveryKey,
                                                       AudioBroadcastSession session) {
        List<Object> fields = new ArrayList<>();
        fields.add(AudioBroadcastManager.persistentSessionField(session.getSessionId()));
        if (session.getDeviceIdentification() != null) {
            fields.add(AudioBroadcastManager.persistentDeviceField(
                    session.getDeviceIdentification()));
        }
        if (session.getDeviceIdentification() != null
                && session.getChannelIdentification() != null) {
            fields.add(AudioBroadcastManager.persistentChannelField(
                    session.getDeviceIdentification(), session.getChannelIdentification()));
        }
        if (session.getPlayCallId() != null) {
            fields.add(AudioBroadcastManager.persistentPlayField(session.getPlayCallId()));
        }
        if (session.getDeviceIdentification() != null && session.getBroadcastSn() != null) {
            fields.add(AudioBroadcastManager.persistentNotifyField(
                    session.getDeviceIdentification(), session.getBroadcastSn()));
        }
        if (session.getInviteCallId() != null) {
            fields.add(AudioBroadcastManager.persistentCallField(session.getInviteCallId()));
        }
        if (session.getMediaIdentification() != null && session.getSsrc() != null) {
            fields.add(AudioBroadcastManager.persistentSenderField(
                    session.getMediaIdentification(), session.getSsrc()));
        }
        strings.opsForHash().delete(recoveryKey, fields.toArray());
    }

    private static AudioBroadcastSession session(String sessionId) {
        return AudioBroadcastSession.builder()
                .sessionId(sessionId)
                .deviceIdentification("device-1")
                .channelIdentification("channel-1")
                .mediaIdentification("media-main@41")
                .app("talk")
                .stream("device-1_channel-1")
                .status(AudioBroadcastCatchStatusEnum.Ready)
                .build();
    }

    static AudioBroadcastSession durableSession(String sessionId,
                                                 String deviceIdentification,
                                                 String channelIdentification,
                                                 long broadcastSn) {
        return AudioBroadcastSession.builder()
                .tenantId(TENANT_ID)
                .createdOrgId(4100L)
                .broadcastSn(broadcastSn)
                .sessionId(sessionId)
                .deviceIdentification(deviceIdentification)
                .channelIdentification(channelIdentification)
                .mediaIdentification("media-main@41")
                .app("talk")
                .stream(deviceIdentification + "_" + channelIdentification)
                .playCallId("play-" + sessionId)
                .status(AudioBroadcastCatchStatusEnum.Ready)
                .broadcastPushAfterAck(false)
                .talkUsePs(true)
                .build();
    }

    static AudioBroadcastManager.ResourceBinding resourceBinding(
            AudioBroadcastSession session, boolean pushAfterAck) {
        return resourceBinding(session, pushAfterAck, "remote-from-tag", 40000);
    }

    private static AudioBroadcastManager.ResourceBinding copyWithUris(
            AudioBroadcastManager.ResourceBinding binding, String remoteContactUri,
            String remoteFromUri, String localToUri, String localContactUri) {
        return new AudioBroadcastManager.ResourceBinding(binding.inviteCallId(), binding.remoteFromTag(),
                binding.localToTag(), binding.originalInviteCseq(), binding.remoteDialogCseq(),
                binding.localDialogCseq(), remoteContactUri, remoteFromUri, localToUri,
                localContactUri, binding.remoteSipHost(), binding.remoteSipPort(),
                binding.remoteSipTransport(), binding.localSipId(), binding.localSipHost(),
                binding.localRtpHost(), binding.offerSdpSha256(), binding.localSipPort(),
                binding.localSipDomain(), binding.localSipTransport(), binding.mediaIdentification(),
                binding.ssrc(), binding.peerSsrc(), binding.localRtpPort(), binding.remoteRtpHost(),
                binding.remoteRtpPort(), binding.payloadType(), binding.tcp(), binding.tcpActive(),
                binding.onlyAudio(), binding.broadcastPushAfterAck(), binding.talkUsePs());
    }

    private static AudioBroadcastManager.ResourceBinding resourceBinding(
            AudioBroadcastSession session, boolean pushAfterAck,
            String remoteFromTag, int remoteRtpPort) {
        return new AudioBroadcastManager.ResourceBinding(
                "invite-" + session.getSessionId(), remoteFromTag, "local-to-tag",
                17L, 17L, 1L,
                "sip:" + session.getDeviceIdentification() + "@192.0.2.10:5060;transport=udp",
                "sip:" + session.getDeviceIdentification() + "@3402000000", "sip:34020000002000000001@3402000000",
                "sip:34020000002000000001@192.0.2.20:5060",
                "192.0.2.10", 5060, "UDP",
                "34020000002000000001", "192.0.2.20", "192.0.2.21",
                "0000000000000000000000000000000000000000000000000000000000000000", 5060,
                "3402000000", "UDP", session.getMediaIdentification(),
                "0123456789", "0987654321", 30000,
                "192.0.2.10", remoteRtpPort, 8,
                false, false, true, pushAfterAck, session.isTalkUsePs());
    }

    private static AudioBroadcastManager.AckBinding ackBinding(
            AudioBroadcastManager.ResourceBinding binding) {
        return new AudioBroadcastManager.AckBinding(binding.inviteCallId(),
                binding.remoteFromTag(), binding.localToTag(),
                binding.originalInviteCseq(), binding.remoteSipHost(),
                binding.remoteSipPort(), binding.remoteSipTransport());
    }

    private static AudioBroadcastManager.RemoteByeBinding remoteByeBinding(
            AudioBroadcastManager.ResourceBinding binding, long cseq) {
        return new AudioBroadcastManager.RemoteByeBinding(binding.inviteCallId(),
                binding.remoteFromUri(), binding.remoteFromTag(), binding.localToUri(),
                binding.localToTag(), binding.localContactUri(), binding.remoteContactUri(),
                binding.remoteSipHost(), binding.remoteSipPort(), binding.remoteSipTransport(), cseq);
    }

    private static AudioBroadcastManager.RemoteByeBinding remoteByeBinding(
            TalkByeRequestValidator.ValidatedRemoteBye binding) {
        return new AudioBroadcastManager.RemoteByeBinding(binding.inviteCallId(),
                binding.remoteFromUri(), binding.remoteFromTag(), binding.localToUri(),
                binding.localToTag(), binding.requestUri(), binding.remoteContactUri(),
                binding.remoteSipHost(), binding.remoteSipPort(), binding.remoteSipTransport(),
                binding.cseq());
    }

    private static SIPRequest remoteByeRequest(AudioBroadcastManager.ResourceBinding binding,
                                               long cseq) throws Exception {
        String wire = "BYE " + binding.localContactUri() + " SIP/2.0\r\n"
                + "Via: SIP/2.0/UDP " + binding.remoteSipHost() + ":" + binding.remoteSipPort()
                + ";branch=z9hG4bK-manager-wire;received=" + binding.remoteSipHost()
                + ";rport=" + binding.remoteSipPort() + "\r\n"
                + "Max-Forwards: 0\r\n"
                + "From: <" + binding.remoteFromUri() + ">;tag=" + binding.remoteFromTag() + "\r\n"
                + "To: <" + binding.localToUri() + ">;tag=" + binding.localToTag() + "\r\n"
                + "Call-ID: " + binding.inviteCallId() + "\r\n"
                + "CSeq: " + cseq + " BYE\r\nContent-Length: 0\r\n\r\n";
        SIPRequest request = (SIPRequest) new StringMsgParser().parseSIPMessage(
                wire.getBytes(StandardCharsets.US_ASCII), true, true, null);
        InetAddress address = InetAddress.getByName(binding.remoteSipHost());
        request.setRemoteAddress(address);
        request.setRemotePort(binding.remoteSipPort());
        request.setPeerPacketSourceAddress(address);
        request.setPeerPacketSourcePort(binding.remoteSipPort());
        return request;
    }

    private static void makeConnected(AudioBroadcastSession session) {
        session.setStatus(AudioBroadcastCatchStatusEnum.Ok);
        session.setPublishReady(true);
        session.setDeviceReady(true);
        session.setRtpStarted(true);
        session.setConnectedAt("2026-08-30T08:00:00Z");
    }

    @SuppressWarnings("unchecked")
    static AudioBroadcastManager manager(InMemoryAudioStore store) {
        DistributedLock lock = serializingLock();
        AtomicLong attempts = new AtomicLong();
        return new AudioBroadcastManager(store, lock, store::currentTimeMillis,
                () -> "attempt-" + attempts.incrementAndGet());
    }

    @SuppressWarnings("unchecked")
    private static DistributedLock serializingLock() {
        DistributedLock lock = mock(DistributedLock.class);
        lenient().when(lock.tryLockAndRun(anyString(), anyLong(), anyLong(), any(TimeUnit.class),
                any(Runnable.class))).thenAnswer(invocation -> {
            synchronized (lock) {
                invocation.<Runnable>getArgument(4).run();
                return true;
            }
        });
        return lock;
    }

    @SuppressWarnings("unchecked")
    private static DistributedLock immediateLock() {
        DistributedLock lock = mock(DistributedLock.class);
        when(lock.tryLockAndRun(anyString(), anyLong(), anyLong(), any(TimeUnit.class),
                any(Runnable.class))).thenAnswer(invocation -> {
            invocation.<Runnable>getArgument(4).run();
            return true;
        });
        return lock;
    }

    private static String channelKey(AudioBroadcastSession session) {
        return AudioBroadcastSessionCacheKeyBuilder
                .buildChannel(TENANT_ID, session.getDeviceIdentification(),
                        session.getChannelIdentification()).getKey();
    }

    private static String sessionKey(String sessionId) {
        return AudioBroadcastSessionCacheKeyBuilder.buildSession(TENANT_ID, sessionId).getKey();
    }

    private static String tokenKey(String sessionId) {
        return AudioBroadcastSessionCacheKeyBuilder
                .buildPublishToken(TENANT_ID, sessionId).getKey();
    }

    private static String deviceKey(AudioBroadcastSession session) {
        return AudioBroadcastSessionCacheKeyBuilder
                .buildDevice(TENANT_ID, session.getDeviceIdentification()).getKey();
    }

    private static String playKey(String playCallId) {
        return AudioBroadcastSessionCacheKeyBuilder.buildPlay(TENANT_ID, playCallId).getKey();
    }

    private static String notifyKey(String deviceIdentification, long broadcastSn) {
        return AudioBroadcastSessionCacheKeyBuilder
                .buildNotify(TENANT_ID, deviceIdentification, broadcastSn).getKey();
    }

    private static String sequenceKey() {
        return AudioBroadcastSessionCacheKeyBuilder.buildSequence(TENANT_ID).getKey();
    }

    private static String callKey(String inviteCallId) {
        return AudioBroadcastSessionCacheKeyBuilder.buildCall(TENANT_ID, inviteCallId).getKey();
    }

    private static String senderKey(String mediaIdentification, String ssrc) {
        return AudioBroadcastSessionCacheKeyBuilder
                .buildSender(TENANT_ID, mediaIdentification, ssrc).getKey();
    }

    private static <T> T withTenant(CheckedSupplier<T> supplier) {
        ContextUtil.setTenantId(TENANT_ID);
        try {
            return supplier.get();
        } finally {
            ContextUtil.remove();
        }
    }

    private static List<Boolean> runConcurrently(List<CheckedBooleanSupplier> calls) throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(calls.size());
        CountDownLatch ready = new CountDownLatch(calls.size());
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Boolean>> futures = new ArrayList<>();
            for (CheckedBooleanSupplier call : calls) {
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    start.await();
                    return call.getAsBoolean();
                }));
            }
            ready.await();
            start.countDown();
            List<Boolean> results = new ArrayList<>();
            for (Future<Boolean> future : futures) {
                results.add(future.get());
            }
            return results;
        } finally {
            executor.shutdownNow();
        }
    }

    @FunctionalInterface
    private interface CheckedSupplier<T> {
        T get();
    }

    @FunctionalInterface
    private interface CheckedBooleanSupplier {
        boolean getAsBoolean() throws Exception;
    }

    private static final class BlockingAfterPutStore implements AudioBroadcastManager.Store {
        private final InMemoryAudioStore delegate;
        private final CountDownLatch putLanded;
        private final CountDownLatch resume;
        private volatile String blockBeforeSessionCasKey;
        private volatile String blockAfterSessionCasKey;
        private volatile String blockAfterFinalGrantKey;

        private BlockingAfterPutStore(InMemoryAudioStore delegate,
                                      CountDownLatch putLanded,
                                      CountDownLatch resume) {
            this.delegate = delegate;
            this.putLanded = putLanded;
            this.resume = resume;
        }

        void blockBeforeNextSessionCas(String key) {
            blockBeforeSessionCasKey = key;
        }

        void blockAfterNextSessionCas(String key) {
            blockAfterSessionCasKey = key;
        }

        void blockAfterNextFinalGrant(String key) {
            blockAfterFinalGrantKey = key;
        }

        @Override
        public boolean putIfAbsent(String key, String value, Duration ttl) {
            return delegate.putIfAbsent(key, value, ttl);
        }

        @Override
        public boolean putObjectIfAbsent(String key, AudioBroadcastSession value, Duration ttl) {
            return delegate.putObjectIfAbsent(key, value, ttl);
        }

        @Override
        public void put(String key, Object value, Duration ttl) {
            delegate.put(key, value, ttl);
        }

        @Override
        public Object getObject(String key) {
            return delegate.getObject(key);
        }

        @Override
        public String getString(String key) {
            return delegate.getString(key);
        }

        @Override
        public boolean compareAndDelete(String key, String expectedValue) {
            return delegate.compareAndDelete(key, expectedValue);
        }

        @Override
        public boolean compareAndExpire(String key, String expectedValue, Duration ttl) {
            return delegate.compareAndExpire(key, expectedValue, ttl);
        }

        @Override
        public boolean compareAndSet(String key, String expectedValue, String replacementValue) {
            boolean updated = delegate.compareAndSet(key, expectedValue, replacementValue);
            if (updated && Objects.equals(key, blockAfterFinalGrantKey)
                    && replacementValue.contains("|GRANTED|")) {
                blockAfterFinalGrantKey = null;
                awaitResume();
            }
            return updated;
        }

        @Override
        public boolean compareAndSetSession(String key,
                                            AudioBroadcastSession expectedValue,
                                            AudioBroadcastSession replacementValue,
                                            Duration ttl) {
            if (Objects.equals(key, blockBeforeSessionCasKey)) {
                blockBeforeSessionCasKey = null;
                awaitResume();
            }
            boolean updated = delegate.compareAndSetSession(
                    key, expectedValue, replacementValue, ttl);
            if (updated && Objects.equals(key, blockAfterSessionCasKey)) {
                blockAfterSessionCasKey = null;
                awaitResume();
            }
            return updated;
        }

        @Override
        public boolean compareAndDeleteSession(String key,
                                               AudioBroadcastSession expectedValue) {
            return delegate.compareAndDeleteSession(key, expectedValue);
        }

        @Override
        public void delete(String key) {
            delegate.delete(key);
        }

        @Override
        public boolean expire(String key, Duration ttl) {
            return delegate.expire(key, ttl);
        }

        @Override
        public long incrementPersistent(String key) {
            return delegate.incrementPersistent(key);
        }

        @Override
        public boolean registerTenant(String registryKey, long tenantId,
                                      long registeredAtEpochMillis) {
            return delegate.registerTenant(registryKey, tenantId, registeredAtEpochMillis);
        }

        @Override
        public boolean isTenantRegistered(String registryKey, long tenantId) {
            return delegate.isTenantRegistered(registryKey, tenantId);
        }

        @Override
        public List<Long> listTenantIds(String registryKey, int limit) {
            return delegate.listTenantIds(registryKey, limit);
        }

        @Override
        public AudioBroadcastManager.PersistentCreationStatus beginRecovery(
                String recoveryKey, String dueKey, String sessionId,
                AudioBroadcastSession snapshot, long nextActionEpochMillis) {
            return delegate.beginRecovery(recoveryKey, dueKey, sessionId,
                    snapshot, nextActionEpochMillis);
        }

        @Override
        public String getPersistentOwner(String recoveryKey, String ownerField) {
            return delegate.getPersistentOwner(recoveryKey, ownerField);
        }

        @Override
        public AudioBroadcastManager.ResourceOwnerClaimStatus claimResourceOwners(
                String recoveryKey, AudioBroadcastSession expected,
                String inviteCallId, String mediaIdentification, String ssrc) {
            return delegate.claimResourceOwners(recoveryKey, expected,
                    inviteCallId, mediaIdentification, ssrc);
        }

        @Override
        public boolean releaseResourceOwners(String recoveryKey,
                                             AudioBroadcastSession expected,
                                             String inviteCallId,
                                             String mediaIdentification,
                                             String ssrc) {
            return delegate.releaseResourceOwners(recoveryKey, expected,
                    inviteCallId, mediaIdentification, ssrc);
        }

        @Override
        public AudioBroadcastSession getRecovery(String recoveryKey, String sessionId) {
            return delegate.getRecovery(recoveryKey, sessionId);
        }

        @Override
        public Long getDueScore(String dueKey, String sessionId) {
            return delegate.getDueScore(dueKey, sessionId);
        }

        @Override
        public boolean compareAndSetRecovery(String recoveryKey, String dueKey,
                                             String sessionId,
                                             AudioBroadcastSession expected,
                                             AudioBroadcastSession replacement,
                                             long nextActionEpochMillis) {
            return delegate.compareAndSetRecovery(recoveryKey, dueKey, sessionId,
                    expected, replacement, nextActionEpochMillis);
        }

        @Override
        public boolean compareAndSetRecoverySnapshot(String recoveryKey, String sessionId,
                                                     AudioBroadcastSession expected,
                                                     AudioBroadcastSession replacement) {
            return delegate.compareAndSetRecoverySnapshot(
                    recoveryKey, sessionId, expected, replacement);
        }

        @Override
        public List<AudioBroadcastManager.StoreDueReference> listDue(
                String dueKey, long nowEpochMillis, int limit) {
            return delegate.listDue(dueKey, nowEpochMillis, limit);
        }

        @Override
        public List<String> listRecoverySessionIds(String recoveryKey, int limit) {
            return delegate.listRecoverySessionIds(recoveryKey, limit);
        }

        @Override
        public boolean scheduleDue(String dueKey, String sessionId,
                                   long nextActionEpochMillis) {
            return delegate.scheduleDue(dueKey, sessionId, nextActionEpochMillis);
        }

        @Override
        public boolean removeDueIfScore(String dueKey, String sessionId,
                                        long expectedNextActionEpochMillis) {
            return delegate.removeDueIfScore(dueKey, sessionId,
                    expectedNextActionEpochMillis);
        }

        @Override
        public boolean removeDueIfRawScore(String dueKey, String sessionId,
                                           double expectedScore) {
            return delegate.removeDueIfRawScore(dueKey, sessionId, expectedScore);
        }

        @Override
        public boolean replaceDueIfScore(String dueKey, String sessionId,
                                         long expectedNextActionEpochMillis,
                                         long replacementNextActionEpochMillis) {
            return delegate.replaceDueIfScore(dueKey, sessionId,
                    expectedNextActionEpochMillis, replacementNextActionEpochMillis);
        }

        @Override
        public boolean rescheduleRecovery(String recoveryKey, String dueKey,
                                          String sessionId,
                                          AudioBroadcastSession expected,
                                          AudioBroadcastSession replacement) {
            return delegate.rescheduleRecovery(recoveryKey, dueKey, sessionId,
                    expected, replacement);
        }

        @Override
        public boolean completeRecovery(String recoveryKey, String dueKey,
                                        String sessionId,
                                        AudioBroadcastSession expected) {
            return delegate.completeRecovery(recoveryKey, dueKey, sessionId, expected);
        }

        private void awaitResume() {
            putLanded.countDown();
            try {
                if (!resume.await(5, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("timed out waiting to resume stale lock holder");
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("stale lock holder interrupted", interrupted);
            }
        }
    }

    static class InMemoryAudioStore implements AudioBroadcastManager.Store {
        private final AtomicLong nowMillis = new AtomicLong();
        private final Map<String, Entry> entries = new ConcurrentHashMap<>();
        private final Map<String, AtomicLong> sequences = new ConcurrentHashMap<>();
        private final Map<String, Map<Long, Long>> tenants = new ConcurrentHashMap<>();
        private final Map<String, Map<String, Object>> recoveries = new ConcurrentHashMap<>();
        private final Map<String, Map<String, Long>> due = new ConcurrentHashMap<>();
        private volatile String failingKeyFragment;
        private volatile String failNextPutKey;
        private volatile String failNextCompareAndExpireKey;
        private volatile String failNextCompareAndSetAfterWriteKey;
        private volatile int failCompareAndSetAfterWriteCall;
        private volatile int compareAndSetCallsForFailureKey;
        private volatile String failNextSessionCasBeforeWriteKey;
        private volatile String failNextSessionCasReturningFalseKey;
        private volatile String failNextSessionCasAfterWriteKey;
        private volatile String failNextStartSessionCasAfterWriteKey;
        private volatile String failObjectReadAfterSessionCasKey;
        private volatile int failObjectReadAfterSessionCasCall;
        private volatile int objectReadsAfterSessionCas;
        private volatile boolean countObjectReadsAfterSessionCas;
        private volatile String failCompareAndExpireOnCallKey;
        private volatile int failCompareAndExpireCall;
        private volatile int compareAndExpireCallsForFailureKey;
        private volatile String failOwnerReadAfterCompareAndExpireKey;
        private volatile int failOwnerReadAfterCompareAndExpireCall;
        private volatile int compareAndExpireCallsForOwnerReadFailure;
        private volatile String failNextGetStringKey;
        private volatile String failCompareAndExpireStartingAtCallKey;
        private volatile int failCompareAndExpireStartingCall;
        private volatile int compareAndExpireCallsForConsecutiveFailure;
        private volatile int compareAndExpireFailuresRemaining;
        private volatile String replacementKey;
        private volatile String replacementValue;
        private volatile String replaceAfterReadKey;
        private volatile String replaceAfterReadValue;
        private volatile Duration replaceAfterReadTtl;
        private volatile String failNextExpireKey;
        private volatile String replaceAfterWriteTriggerKey;
        private volatile String replaceAfterWriteKey;
        private volatile String replaceAfterWriteValue;
        private volatile Duration replaceAfterWriteTtl;
        private volatile int recoveryCasFailuresRemaining;
        private volatile boolean failNextRecoveryCasAfterWrite;

        @Override
        public synchronized boolean putIfAbsent(String key, String value, Duration ttl) {
            prune(key);
            if (entries.containsKey(key)) {
                return false;
            }
            put(key, value, ttl);
            return true;
        }

        @Override
        public synchronized boolean putObjectIfAbsent(
                String key, AudioBroadcastSession value, Duration ttl) {
            prune(key);
            if (entries.containsKey(key)) {
                return false;
            }
            put(key, value, ttl);
            return true;
        }

        @Override
        public synchronized void put(String key, Object value, Duration ttl) {
            if (Objects.equals(key, failNextPutKey)) {
                failNextPutKey = null;
                throw new IllegalStateException("deterministic one-shot write failure for " + key);
            }
            if (failingKeyFragment != null && key.contains(failingKeyFragment)) {
                if (replacementKey != null) {
                    entries.put(replacementKey,
                            new Entry(replacementValue, nowMillis.get() + Duration.ofSeconds(20).toMillis()));
                }
                throw new IllegalStateException("deterministic write failure for " + key);
            }
            Object storedValue = value instanceof AudioBroadcastSession session
                    ? copy(session) : value;
            entries.put(key, new Entry(storedValue, nowMillis.get() + ttl.toMillis()));
            if (Objects.equals(key, replaceAfterWriteTriggerKey)) {
                entries.put(replaceAfterWriteKey, new Entry(replaceAfterWriteValue,
                        nowMillis.get() + replaceAfterWriteTtl.toMillis()));
                replaceAfterWriteTriggerKey = null;
                replaceAfterWriteKey = null;
                replaceAfterWriteValue = null;
                replaceAfterWriteTtl = null;
            }
        }

        @Override
        public synchronized Object getObject(String key) {
            if (countObjectReadsAfterSessionCas
                    && Objects.equals(key, failObjectReadAfterSessionCasKey)
                    && ++objectReadsAfterSessionCas == failObjectReadAfterSessionCasCall) {
                failObjectReadAfterSessionCasKey = null;
                failObjectReadAfterSessionCasCall = 0;
                objectReadsAfterSessionCas = 0;
                countObjectReadsAfterSessionCas = false;
                throw new IllegalStateException(
                        "deterministic projection read failure after session CAS for " + key);
            }
            prune(key);
            Entry entry = entries.get(key);
            if (entry == null) return null;
            return entry.value instanceof AudioBroadcastSession session
                    ? copy(session) : entry.value;
        }

        @Override
        public synchronized String getString(String key) {
            if (Objects.equals(key, failNextGetStringKey)) {
                failNextGetStringKey = null;
                throw new IllegalStateException(
                        "deterministic owner read failure for " + key);
            }
            String value = (String) getObject(key);
            if (Objects.equals(key, replaceAfterReadKey)) {
                entries.put(key, new Entry(replaceAfterReadValue,
                        nowMillis.get() + replaceAfterReadTtl.toMillis()));
                replaceAfterReadKey = null;
                replaceAfterReadValue = null;
                replaceAfterReadTtl = null;
            }
            return value;
        }

        @Override
        public synchronized boolean compareAndDelete(String key, String expectedValue) {
            prune(key);
            Entry entry = entries.get(key);
            if (entry == null || !Objects.equals(entry.value, expectedValue)) {
                return false;
            }
            entries.remove(key);
            return true;
        }

        @Override
        public synchronized boolean compareAndExpire(String key, String expectedValue, Duration ttl) {
            prune(key);
            if (Objects.equals(key, failCompareAndExpireStartingAtCallKey)) {
                int call = ++compareAndExpireCallsForConsecutiveFailure;
                if (call >= failCompareAndExpireStartingCall
                        && compareAndExpireFailuresRemaining > 0) {
                    compareAndExpireFailuresRemaining--;
                    if (compareAndExpireFailuresRemaining == 0) {
                        failCompareAndExpireStartingAtCallKey = null;
                    }
                    return false;
                }
            }
            if (Objects.equals(key, failNextCompareAndExpireKey)) {
                failNextCompareAndExpireKey = null;
                return false;
            }
            Entry entry = entries.get(key);
            if (entry == null || !Objects.equals(entry.value, expectedValue)) {
                return false;
            }
            entries.put(key, new Entry(entry.value, nowMillis.get() + ttl.toMillis()));
            if (Objects.equals(key, failCompareAndExpireOnCallKey)
                    && ++compareAndExpireCallsForFailureKey == failCompareAndExpireCall) {
                failCompareAndExpireOnCallKey = null;
                failCompareAndExpireCall = 0;
                compareAndExpireCallsForFailureKey = 0;
                return false;
            }
            if (Objects.equals(key, failOwnerReadAfterCompareAndExpireKey)
                    && ++compareAndExpireCallsForOwnerReadFailure
                    == failOwnerReadAfterCompareAndExpireCall) {
                failOwnerReadAfterCompareAndExpireKey = null;
                failOwnerReadAfterCompareAndExpireCall = 0;
                compareAndExpireCallsForOwnerReadFailure = 0;
                failNextGetStringKey = key;
                throw new IllegalStateException(
                        "deterministic channel renewal response failure for " + key);
            }
            return true;
        }

        @Override
        public synchronized boolean compareAndSet(String key, String expectedValue,
                                                  String replacementValue) {
            prune(key);
            Entry entry = entries.get(key);
            if (entry == null || !Objects.equals(entry.value, expectedValue)) {
                return false;
            }
            entries.put(key, new Entry(replacementValue, entry.expiresAtMillis));
            if (Objects.equals(key, failNextCompareAndSetAfterWriteKey)
                    && ++compareAndSetCallsForFailureKey == failCompareAndSetAfterWriteCall) {
                failNextCompareAndSetAfterWriteKey = null;
                failCompareAndSetAfterWriteCall = 0;
                compareAndSetCallsForFailureKey = 0;
                throw new IllegalStateException("deterministic CAS response failure for " + key);
            }
            return true;
        }

        @Override
        public synchronized boolean compareAndSetSession(String key,
                                                         AudioBroadcastSession expectedValue,
                                                         AudioBroadcastSession replacementValue,
                                                         Duration ttl) {
            prune(key);
            if (Objects.equals(key, failNextSessionCasBeforeWriteKey)) {
                failNextSessionCasBeforeWriteKey = null;
                throw new IllegalStateException(
                        "deterministic session CAS failure before write for " + key);
            }
            if (Objects.equals(key, failNextSessionCasReturningFalseKey)) {
                failNextSessionCasReturningFalseKey = null;
                return false;
            }
            Entry entry = entries.get(key);
            if (entry == null || !Objects.equals(entry.value, expectedValue)) {
                return false;
            }
            entries.put(key, new Entry(copy(replacementValue),
                    nowMillis.get() + ttl.toMillis()));
            if (Objects.equals(key, failObjectReadAfterSessionCasKey)) {
                objectReadsAfterSessionCas = 0;
                countObjectReadsAfterSessionCas = true;
            }
            if (Objects.equals(key, replaceAfterWriteTriggerKey)) {
                entries.put(replaceAfterWriteKey, new Entry(replaceAfterWriteValue,
                        nowMillis.get() + replaceAfterWriteTtl.toMillis()));
                replaceAfterWriteTriggerKey = null;
                replaceAfterWriteKey = null;
                replaceAfterWriteValue = null;
                replaceAfterWriteTtl = null;
            }
            if (Objects.equals(key, failNextSessionCasAfterWriteKey)) {
                failNextSessionCasAfterWriteKey = null;
                throw new IllegalStateException(
                        "deterministic session CAS response failure after write for " + key);
            }
            if (Objects.equals(key, failNextStartSessionCasAfterWriteKey)
                    && replacementValue.isRtpStarted()
                    && replacementValue.getStatus() == AudioBroadcastCatchStatusEnum.Starting) {
                failNextStartSessionCasAfterWriteKey = null;
                throw new IllegalStateException(
                        "deterministic start session CAS response failure after write for " + key);
            }
            return true;
        }

        @Override
        public synchronized boolean compareAndDeleteSession(
                String key, AudioBroadcastSession expectedValue) {
            prune(key);
            Entry entry = entries.get(key);
            if (entry == null || !Objects.equals(entry.value, expectedValue)) {
                return false;
            }
            entries.remove(key);
            return true;
        }

        @Override
        public synchronized void delete(String key) {
            entries.remove(key);
        }

        @Override
        public synchronized boolean expire(String key, Duration ttl) {
            prune(key);
            if (Objects.equals(key, failNextExpireKey)) {
                failNextExpireKey = null;
                return false;
            }
            Entry entry = entries.get(key);
            if (entry == null) {
                return false;
            }
            entries.put(key, new Entry(entry.value, nowMillis.get() + ttl.toMillis()));
            return true;
        }

        @Override
        public long incrementPersistent(String key) {
            return sequences.computeIfAbsent(key, ignored -> new AtomicLong()).incrementAndGet();
        }

        @Override
        public synchronized boolean registerTenant(String registryKey, long tenantId,
                                                   long registeredAtEpochMillis) {
            tenants.computeIfAbsent(registryKey, ignored -> new ConcurrentHashMap<>())
                    .putIfAbsent(tenantId, registeredAtEpochMillis);
            return true;
        }

        @Override
        public synchronized boolean isTenantRegistered(String registryKey, long tenantId) {
            Long value = tenants.getOrDefault(registryKey, Map.of()).get(tenantId);
            return value != null && value >= 0L;
        }

        @Override
        public synchronized List<Long> listTenantIds(String registryKey, int limit) {
            return tenants.getOrDefault(registryKey, Map.of()).keySet().stream()
                    .filter(value -> value > 0L).sorted().limit(limit).toList();
        }

        @Override
        public synchronized AudioBroadcastManager.PersistentCreationStatus beginRecovery(
                String recoveryKey, String dueKey, String sessionId,
                AudioBroadcastSession snapshot, long nextActionEpochMillis) {
            Map<String, Object> bucket = recoveries.computeIfAbsent(
                    recoveryKey, ignored -> new ConcurrentHashMap<>());
            String sessionField = AudioBroadcastManager.persistentSessionField(sessionId);
            String deviceField = AudioBroadcastManager.persistentDeviceField(
                    snapshot.getDeviceIdentification());
            String channelField = AudioBroadcastManager.persistentChannelField(
                    snapshot.getDeviceIdentification(), snapshot.getChannelIdentification());
            String playField = AudioBroadcastManager.persistentPlayField(snapshot.getPlayCallId());
            String notifyField = AudioBroadcastManager.persistentNotifyField(
                    snapshot.getDeviceIdentification(), snapshot.getBroadcastSn());
            if (bucket.containsKey(sessionField)) {
                return AudioBroadcastManager.PersistentCreationStatus.SESSION_CONFLICT;
            }
            if (bucket.containsKey(deviceField)) {
                return AudioBroadcastManager.PersistentCreationStatus.DEVICE_BUSY;
            }
            if (bucket.containsKey(channelField)) {
                return AudioBroadcastManager.PersistentCreationStatus.CHANNEL_BUSY;
            }
            if (bucket.containsKey(playField) || bucket.containsKey(notifyField)) {
                return AudioBroadcastManager.PersistentCreationStatus.INDEX_BUSY;
            }
            bucket.put(sessionField, copy(snapshot));
            bucket.put(deviceField, sessionId);
            bucket.put(channelField, sessionId);
            bucket.put(playField, sessionId);
            bucket.put(notifyField, sessionId);
            scheduleDue(dueKey, sessionId, nextActionEpochMillis);
            return AudioBroadcastManager.PersistentCreationStatus.CREATED;
        }

        @Override
        public synchronized String getPersistentOwner(String recoveryKey, String ownerField) {
            Object raw = recoveries.getOrDefault(recoveryKey, Map.of()).get(ownerField);
            return raw instanceof String owner ? owner : null;
        }

        @Override
        public synchronized AudioBroadcastManager.ResourceOwnerClaimStatus claimResourceOwners(
                String recoveryKey, AudioBroadcastSession expected,
                String inviteCallId, String mediaIdentification, String ssrc) {
            Map<String, Object> bucket = recoveries.get(recoveryKey);
            String sessionField = AudioBroadcastManager.persistentSessionField(
                    expected.getSessionId());
            if (bucket == null || !Objects.equals(bucket.get(sessionField), expected)) {
                return AudioBroadcastManager.ResourceOwnerClaimStatus.STALE;
            }
            String callField = AudioBroadcastManager.persistentCallField(inviteCallId);
            String senderField = AudioBroadcastManager.persistentSenderField(
                    mediaIdentification, ssrc);
            Object callOwner = bucket.get(callField);
            Object senderOwner = bucket.get(senderField);
            if ((callOwner != null && !Objects.equals(expected.getSessionId(), callOwner))
                    || (senderOwner != null
                    && !Objects.equals(expected.getSessionId(), senderOwner))) {
                return AudioBroadcastManager.ResourceOwnerClaimStatus.CONFLICT;
            }
            bucket.put(callField, expected.getSessionId());
            bucket.put(senderField, expected.getSessionId());
            return AudioBroadcastManager.ResourceOwnerClaimStatus.CLAIMED;
        }

        @Override
        public synchronized boolean releaseResourceOwners(
                String recoveryKey, AudioBroadcastSession expected,
                String inviteCallId, String mediaIdentification, String ssrc) {
            Map<String, Object> bucket = recoveries.get(recoveryKey);
            if (bucket == null || !Objects.equals(bucket.get(
                    AudioBroadcastManager.persistentSessionField(expected.getSessionId())),
                    expected)) {
                return false;
            }
            String callField = AudioBroadcastManager.persistentCallField(inviteCallId);
            String senderField = AudioBroadcastManager.persistentSenderField(
                    mediaIdentification, ssrc);
            if (!Objects.equals(expected.getSessionId(), bucket.get(callField))
                    || !Objects.equals(expected.getSessionId(), bucket.get(senderField))) {
                return false;
            }
            bucket.remove(callField);
            bucket.remove(senderField);
            return true;
        }

        @Override
        public synchronized AudioBroadcastSession getRecovery(
                String recoveryKey, String sessionId) {
            Object raw = recoveries.getOrDefault(recoveryKey, Map.of()).get(
                    AudioBroadcastManager.persistentSessionField(sessionId));
            if (raw == null) return null;
            if (!(raw instanceof AudioBroadcastSession session)) {
                throw new AudioBroadcastManager.CorruptRecoverySnapshotException(
                        "corrupt in-memory recovery");
            }
            return copy(session);
        }

        @Override
        public synchronized Long getDueScore(String dueKey, String sessionId) {
            return due.getOrDefault(dueKey, Map.of()).get(sessionId);
        }

        @Override
        public synchronized boolean compareAndSetRecovery(
                String recoveryKey, String dueKey, String sessionId,
                AudioBroadcastSession expected, AudioBroadcastSession replacement,
                long nextActionEpochMillis) {
            if (recoveryCasFailuresRemaining > 0) {
                recoveryCasFailuresRemaining--;
                throw new IllegalStateException(
                        "deterministic recovery CAS failure for " + sessionId);
            }
            Map<String, Object> bucket = recoveries.get(recoveryKey);
            String sessionField = AudioBroadcastManager.persistentSessionField(sessionId);
            if (bucket == null || !Objects.equals(bucket.get(sessionField), expected)) {
                return false;
            }
            bucket.put(sessionField, copy(replacement));
            scheduleDue(dueKey, sessionId, nextActionEpochMillis);
            if (failNextRecoveryCasAfterWrite) {
                failNextRecoveryCasAfterWrite = false;
                throw new IllegalStateException(
                        "deterministic recovery CAS response failure after write for " + sessionId);
            }
            return true;
        }

        @Override
        public synchronized boolean compareAndSetRecoverySnapshot(
                String recoveryKey, String sessionId,
                AudioBroadcastSession expected, AudioBroadcastSession replacement) {
            if (recoveryCasFailuresRemaining > 0) {
                recoveryCasFailuresRemaining--;
                throw new IllegalStateException(
                        "deterministic recovery CAS failure for " + sessionId);
            }
            Map<String, Object> bucket = recoveries.get(recoveryKey);
            String sessionField = AudioBroadcastManager.persistentSessionField(sessionId);
            if (bucket == null || !Objects.equals(bucket.get(sessionField), expected)) {
                return false;
            }
            bucket.put(sessionField, copy(replacement));
            if (failNextRecoveryCasAfterWrite) {
                failNextRecoveryCasAfterWrite = false;
                throw new IllegalStateException(
                        "deterministic recovery CAS response failure after write for " + sessionId);
            }
            return true;
        }

        @Override
        public synchronized List<AudioBroadcastManager.StoreDueReference> listDue(
                String dueKey, long nowEpochMillis, int limit) {
            return due.getOrDefault(dueKey, Map.of()).entrySet().stream()
                    .filter(entry -> entry.getValue() <= nowEpochMillis)
                    .sorted(Map.Entry.<String, Long>comparingByValue()
                            .thenComparing(Map.Entry.comparingByKey()))
                    .limit(limit)
                    .map(entry -> new AudioBroadcastManager.StoreDueReference(
                            entry.getKey(), entry.getValue()))
                    .toList();
        }

        @Override
        public synchronized List<String> listRecoverySessionIds(
                String recoveryKey, int limit) {
            return recoveries.getOrDefault(recoveryKey, Map.of()).keySet().stream()
                    .map(AudioBroadcastManager::persistentSessionIdFromField)
                    .filter(Objects::nonNull).sorted().limit(limit).toList();
        }

        @Override
        public synchronized boolean scheduleDue(String dueKey, String sessionId,
                                                long nextActionEpochMillis) {
            due.computeIfAbsent(dueKey, ignored -> new ConcurrentHashMap<>())
                    .put(sessionId, nextActionEpochMillis);
            return true;
        }

        @Override
        public synchronized boolean removeDueIfScore(String dueKey, String sessionId,
                                                     long expectedNextActionEpochMillis) {
            Map<String, Long> bucket = due.get(dueKey);
            return bucket != null && bucket.remove(
                    sessionId, expectedNextActionEpochMillis);
        }

        @Override
        public synchronized boolean removeDueIfRawScore(String dueKey, String sessionId,
                                                        double expectedScore) {
            Map<String, Long> bucket = due.get(dueKey);
            if (bucket == null || !Double.isFinite(expectedScore)) return false;
            Long current = bucket.get(sessionId);
            return current != null && current.doubleValue() == expectedScore
                    && bucket.remove(sessionId, current);
        }

        @Override
        public synchronized boolean replaceDueIfScore(
                String dueKey, String sessionId,
                long expectedNextActionEpochMillis,
                long replacementNextActionEpochMillis) {
            Map<String, Long> bucket = due.get(dueKey);
            if (bucket == null || !Objects.equals(
                    expectedNextActionEpochMillis, bucket.get(sessionId))) {
                return false;
            }
            bucket.put(sessionId, replacementNextActionEpochMillis);
            return true;
        }

        @Override
        public synchronized boolean rescheduleRecovery(
                String recoveryKey, String dueKey, String sessionId,
                AudioBroadcastSession expected, AudioBroadcastSession replacement) {
            Map<String, Object> bucket = recoveries.get(recoveryKey);
            String sessionField = AudioBroadcastManager.persistentSessionField(sessionId);
            if (bucket == null || !Objects.equals(bucket.get(sessionField), expected)) {
                return false;
            }
            bucket.put(sessionField, copy(replacement));
            scheduleDue(dueKey, sessionId, replacement.getNextActionEpochMillis());
            return true;
        }

        @Override
        public synchronized boolean completeRecovery(
                String recoveryKey, String dueKey, String sessionId,
                AudioBroadcastSession expected) {
            Map<String, Object> bucket = recoveries.get(recoveryKey);
            String sessionField = AudioBroadcastManager.persistentSessionField(sessionId);
            if (bucket == null || !Objects.equals(bucket.get(sessionField), expected)) {
                return false;
            }
            List<String> owners = AudioBroadcastManager
                    .persistentOwnerCompletionArguments(expected);
            for (int index = 0; index < owners.size(); index += 2) {
                if (!Objects.equals(owners.get(index + 1), bucket.get(owners.get(index)))) {
                    return false;
                }
            }
            bucket.remove(sessionField);
            for (int index = 0; index < owners.size(); index += 2) {
                bucket.remove(owners.get(index));
            }
            removeDueIfScore(dueKey, sessionId, expected.getNextActionEpochMillis());
            return true;
        }

        private static AudioBroadcastSession copy(AudioBroadcastSession source) {
            return AudioBroadcastManager.copySession(source);
        }

        Object value(String key) {
            return getObject(key);
        }

        String stringValue(String key) {
            return getString(key);
        }

        synchronized Duration ttl(String key) {
            prune(key);
            Entry entry = entries.get(key);
            return entry == null ? null : Duration.ofMillis(entry.expiresAtMillis - nowMillis.get());
        }

        void advance(Duration duration) {
            nowMillis.addAndGet(duration.toMillis());
        }

        long currentTimeMillis() {
            return nowMillis.get();
        }

        void failWritesContaining(String keyFragment) {
            failingKeyFragment = keyFragment;
        }

        void failNextPut(String key) {
            failNextPutKey = key;
        }

        void failNextCompareAndExpire(String key) {
            failNextCompareAndExpireKey = key;
        }

        void failNextCompareAndSetAfterWrite(String key) {
            failCompareAndSetAfterWriteOnCall(key, 1);
        }

        void failCompareAndSetAfterWriteOnCall(String key, int call) {
            failNextCompareAndSetAfterWriteKey = key;
            failCompareAndSetAfterWriteCall = call;
            compareAndSetCallsForFailureKey = 0;
        }

        void failNextSessionCasBeforeWrite(String key) {
            failNextSessionCasBeforeWriteKey = key;
        }

        void failNextSessionCasReturningFalse(String key) {
            failNextSessionCasReturningFalseKey = key;
        }

        void failNextSessionCasAfterWrite(String key) {
            failNextSessionCasAfterWriteKey = key;
        }

        void failNextStartSessionCasAfterWrite(String key) {
            failNextStartSessionCasAfterWriteKey = key;
        }

        void failObjectReadAfterSessionCasOnCall(String key, int call) {
            failObjectReadAfterSessionCasKey = key;
            failObjectReadAfterSessionCasCall = call;
            objectReadsAfterSessionCas = 0;
            countObjectReadsAfterSessionCas = false;
        }

        void failCompareAndExpireOnCall(String key, int call) {
            failCompareAndExpireOnCallKey = key;
            failCompareAndExpireCall = call;
            compareAndExpireCallsForFailureKey = 0;
        }

        void failOwnerReadAfterCompareAndExpireOnCall(String key, int call) {
            failOwnerReadAfterCompareAndExpireKey = key;
            failOwnerReadAfterCompareAndExpireCall = call;
            compareAndExpireCallsForOwnerReadFailure = 0;
        }

        void failCompareAndExpireStartingAtCall(String key, int firstCall, int attempts) {
            failCompareAndExpireStartingAtCallKey = key;
            failCompareAndExpireStartingCall = firstCall;
            compareAndExpireCallsForConsecutiveFailure = 0;
            compareAndExpireFailuresRemaining = attempts;
        }

        void clearWriteFailure() {
            failingKeyFragment = null;
            replacementKey = null;
            replacementValue = null;
        }

        void replaceBeforeWriteFailure(String keyFragment, String key, String value) {
            failingKeyFragment = keyFragment;
            replacementKey = key;
            replacementValue = value;
        }

        void replaceAfterNextRead(String key, String value, Duration ttl) {
            replaceAfterReadKey = key;
            replaceAfterReadValue = value;
            replaceAfterReadTtl = ttl;
        }

        void failNextExpire(String key) {
            failNextExpireKey = key;
        }

        void replaceAfterWrite(String triggerKey, String key, String value, Duration ttl) {
            replaceAfterWriteTriggerKey = triggerKey;
            replaceAfterWriteKey = key;
            replaceAfterWriteValue = value;
            replaceAfterWriteTtl = ttl;
        }

        synchronized void corruptRecovery(long tenantId, String sessionId,
                                          Object raw, long nextActionEpochMillis) {
            String recoveryKey = AudioBroadcastSessionCacheKeyBuilder
                    .buildRecovery(tenantId).getKey();
            String dueKey = AudioBroadcastSessionCacheKeyBuilder.buildDue(tenantId).getKey();
            recoveries.computeIfAbsent(recoveryKey, ignored -> new ConcurrentHashMap<>())
                    .put(AudioBroadcastManager.persistentSessionField(sessionId), raw);
            due.computeIfAbsent(dueKey, ignored -> new ConcurrentHashMap<>())
                    .put(sessionId, nextActionEpochMillis);
        }

        synchronized void removeDueIndex(long tenantId, String sessionId) {
            String dueKey = AudioBroadcastSessionCacheKeyBuilder.buildDue(tenantId).getKey();
            Map<String, Long> bucket = due.get(dueKey);
            if (bucket != null) bucket.remove(sessionId);
        }

        synchronized void setDueIndex(long tenantId, String sessionId,
                                      long nextActionEpochMillis) {
            String dueKey = AudioBroadcastSessionCacheKeyBuilder.buildDue(tenantId).getKey();
            due.computeIfAbsent(dueKey, ignored -> new ConcurrentHashMap<>())
                    .put(sessionId, nextActionEpochMillis);
        }

        synchronized void setRecoverySnapshot(long tenantId,
                                              AudioBroadcastSession snapshot) {
            String recoveryKey = AudioBroadcastSessionCacheKeyBuilder
                    .buildRecovery(tenantId).getKey();
            String dueKey = AudioBroadcastSessionCacheKeyBuilder.buildDue(tenantId).getKey();
            recoveries.computeIfAbsent(recoveryKey, ignored -> new ConcurrentHashMap<>())
                    .put(AudioBroadcastManager.persistentSessionField(
                            snapshot.getSessionId()), copy(snapshot));
            due.computeIfAbsent(dueKey, ignored -> new ConcurrentHashMap<>())
                    .put(snapshot.getSessionId(), snapshot.getNextActionEpochMillis());
        }

        synchronized void setPersistentOwner(long tenantId, String ownerField, String owner) {
            String recoveryKey = AudioBroadcastSessionCacheKeyBuilder
                    .buildRecovery(tenantId).getKey();
            recoveries.computeIfAbsent(recoveryKey, ignored -> new ConcurrentHashMap<>())
                    .put(ownerField, owner);
        }

        void failNextStringRead(String key) {
            failNextGetStringKey = key;
        }

        void failNextRecoveryCasAttempts(int attempts) {
            recoveryCasFailuresRemaining = attempts;
        }

        void failNextRecoveryCasAfterWrite() {
            failNextRecoveryCasAfterWrite = true;
        }

        private void prune(String key) {
            Entry entry = entries.get(key);
            if (entry != null && entry.expiresAtMillis <= nowMillis.get()) {
                entries.remove(key);
            }
        }

        private record Entry(Object value, long expiresAtMillis) {
        }
    }
}
