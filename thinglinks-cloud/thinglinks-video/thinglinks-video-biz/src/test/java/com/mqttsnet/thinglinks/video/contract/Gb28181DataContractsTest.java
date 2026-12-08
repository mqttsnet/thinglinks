package com.mqttsnet.thinglinks.video.contract;

import com.alibaba.fastjson2.JSON;
import com.mqttsnet.thinglinks.video.dto.device.config.Gb28181DeviceConfig;
import com.mqttsnet.thinglinks.video.dto.device.config.VideoDeviceProtocolConfig;
import com.mqttsnet.thinglinks.video.dto.gb28181.SipTransactionInfo;
import com.mqttsnet.thinglinks.video.dto.gb28181.audio.AudioBroadcastSession;
import com.mqttsnet.thinglinks.video.enumeration.gb28181.AudioBroadcastCatchStatusEnum;
import com.mqttsnet.thinglinks.video.vo.result.stream.BroadcastStartResultVO;
import com.mqttsnet.thinglinks.video.vo.result.stream.BroadcastStatusResultVO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.Serializable;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DisplayName("GB28181 D3/D5 data contracts")
class Gb28181DataContractsTest {

    @Test
    @DisplayName("builder supplies every frozen GB28181 default")
    void builderSuppliesEveryGb28181Default() {
        Gb28181DeviceConfig config = Gb28181DeviceConfig.builder().build();

        assertGb28181Defaults(config);
    }

    @Test
    @DisplayName("read normalization falls back for every null or blank field")
    void readNormalizationFallsBackForEveryNullOrBlankField() {
        Gb28181DeviceConfig stored = Gb28181DeviceConfig.builder()
                .gbVersion(" \t")
                .charset("")
                .geoCoordSys(null)
                .ssrcCheck(null)
                .subscribeCycleForCatalog(null)
                .subscribeCycleForMobilePosition(null)
                .subscribeCycleForAlarm(null)
                .mobilePositionSubmissionInterval(null)
                .positionCapability(null)
                .asMessageChannel(null)
                .broadcastPushAfterAck(null)
                .talkUsePs(null)
                .build();
        VideoDeviceProtocolConfig protocolConfig = VideoDeviceProtocolConfig.builder()
                .gb28181(stored)
                .build();

        Gb28181DeviceConfig normalized = protocolConfig.gb28181OrDefault();

        assertGb28181Defaults(normalized);
    }

    @Test
    @DisplayName("read normalization preserves explicit false and zero values")
    void readNormalizationPreservesExplicitFalseAndZeroValues() {
        Gb28181DeviceConfig stored = Gb28181DeviceConfig.builder()
                .talkUsePs(false)
                .mobilePositionSubmissionInterval(0)
                .positionCapability(0)
                .build();
        VideoDeviceProtocolConfig protocolConfig = VideoDeviceProtocolConfig.builder()
                .gb28181(stored)
                .build();

        Gb28181DeviceConfig normalized = protocolConfig.gb28181OrDefault();

        assertFalse(normalized.getTalkUsePs());
        assertEquals(0, normalized.getMobilePositionSubmissionInterval());
        assertEquals(0, normalized.getPositionCapability());
    }

    @Test
    @DisplayName("read normalization returns a defensive copy without mutating stored data")
    void readNormalizationReturnsDefensiveCopyWithoutMutatingStoredData() {
        Gb28181DeviceConfig stored = Gb28181DeviceConfig.builder()
                .gbVersion(null)
                .charset(null)
                .talkUsePs(null)
                .build();
        VideoDeviceProtocolConfig protocolConfig = VideoDeviceProtocolConfig.builder()
                .gb28181(stored)
                .build();

        Gb28181DeviceConfig normalized = protocolConfig.gb28181OrDefault();

        assertNotSame(stored, normalized);
        assertNull(stored.getGbVersion());
        assertNull(stored.getCharset());
        assertNull(stored.getTalkUsePs());
        normalized.setCharset("UTF-8");
        assertNull(stored.getCharset());
    }

    @Test
    @DisplayName("missing GB28181 section returns a fresh normalized default each time")
    void missingGb28181SectionReturnsFreshNormalizedDefaultEachTime() {
        VideoDeviceProtocolConfig protocolConfig = new VideoDeviceProtocolConfig();

        Gb28181DeviceConfig first = protocolConfig.gb28181OrDefault();
        Gb28181DeviceConfig second = protocolConfig.gb28181OrDefault();

        assertGb28181Defaults(first);
        assertNotSame(first, second);
        assertNull(protocolConfig.getGb28181());
    }

    @Test
    @DisplayName("inbound XML charset distinguishes a missing GB node from configured defaults")
    void inboundXmlCharsetUsesTheFrozenFourStateMatrix() {
        VideoDeviceProtocolConfig missingNode = new VideoDeviceProtocolConfig();
        VideoDeviceProtocolConfig presentButCleared = VideoDeviceProtocolConfig.builder()
                .gb28181(Gb28181DeviceConfig.builder().charset(null).build())
                .build();
        VideoDeviceProtocolConfig explicitGb2312 = VideoDeviceProtocolConfig.builder()
                .gb28181(Gb28181DeviceConfig.builder().charset("GB2312").build())
                .build();
        VideoDeviceProtocolConfig explicitUtf8 = VideoDeviceProtocolConfig.builder()
                .gb28181(Gb28181DeviceConfig.builder().charset("utf8").build())
                .build();
        VideoDeviceProtocolConfig invalid = VideoDeviceProtocolConfig.builder()
                .gb28181(Gb28181DeviceConfig.builder().charset("UTF-16").build())
                .build();

        assertNull(missingNode.inboundXmlCharsetOverrideOrNull());
        assertEquals("GB2312", presentButCleared.inboundXmlCharsetOverrideOrNull());
        assertEquals("GB2312", explicitGb2312.inboundXmlCharsetOverrideOrNull());
        assertEquals("UTF-8", explicitUtf8.inboundXmlCharsetOverrideOrNull());
        assertThrows(IllegalArgumentException.class, invalid::inboundXmlCharsetOverrideOrNull);
    }

    @Test
    @DisplayName("merge replaces the whole non-null GB28181 section and keeps it for a null patch")
    void mergeReplacesWholeNonNullGb28181SectionAndKeepsItForNullPatch() {
        Gb28181DeviceConfig original = Gb28181DeviceConfig.builder().charset("UTF-8").build();
        Gb28181DeviceConfig replacement = Gb28181DeviceConfig.builder()
                .gbVersion("2022")
                .charset(null)
                .build();
        VideoDeviceProtocolConfig target = VideoDeviceProtocolConfig.builder().gb28181(original).build();

        target.merge(VideoDeviceProtocolConfig.builder().gb28181(replacement).build());

        assertSame(replacement, target.getGb28181());
        assertNull(target.getGb28181().getCharset());

        target.merge(new VideoDeviceProtocolConfig());
        assertSame(replacement, target.getGb28181());
    }

    @Test
    @DisplayName("audio broadcast session round-trips as pure serializable cache data")
    void audioBroadcastSessionRoundTripsAsPureSerializableCacheData() {
        SipTransactionInfo transaction = new SipTransactionInfo();
        transaction.setCallId("call-1");
        transaction.setFromTag("from-1");
        transaction.setToTag("to-1");
        transaction.setViaBranch("branch-1");
        transaction.setAsSender(true);
        AudioBroadcastSession session = AudioBroadcastSession.builder()
                .sessionId("session-1")
                .deviceIdentification("device-1")
                .channelIdentification("channel-1")
                .mediaIdentification("media-1@41")
                .app("talk")
                .stream("device-1_channel-1")
                .isFromPlatform(true)
                .status(AudioBroadcastCatchStatusEnum.Ok)
                .sipTransactionInfo(transaction)
                .createdAt("2026-08-29T20:00:00+08:00")
                .connectedAt("2026-08-29T20:00:03+08:00")
                .playCallId("play-call-1")
                .inviteCallId("invite-call-1")
                .remoteFromTag("remote-from-1")
                .localToTag("local-to-1")
                .remoteContactUri("sip:34020000001370000001@192.0.2.10:5060;transport=udp")
                .remoteFromUri("sip:34020000001370000001@3402000000")
                .localToUri("sip:34020000002000000001@3402000000")
                .localContactUri("sip:34020000002000000001@192.0.2.20:5060")
                .originalInviteCseq(17L)
                .remoteDialogCseq(18L)
                .localDialogCseq(19L)
                .localByeCseq(19L)
                .localByeBranch("z9hG4bK-contract-json")
                .localByePrepared(true)
                .localByeDispatched(true)
                .remoteSipHost("192.0.2.10")
                .remoteSipPort(5060)
                .remoteSipTransport("udp")
                .localSipId("34020000002000000001")
                .localSipHost("192.0.2.20")
                .localRtpHost("192.0.2.21")
                .offerSdpSha256("0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef")
                .localSipPort(5060)
                .localSipDomain("3402000000")
                .localSipTransport("udp")
                .ssrc("0123456789")
                .peerSsrc("0987654321")
                .localRtpPort(30000)
                .remoteRtpHost("192.0.2.10")
                .remoteRtpPort(40000)
                .payloadType(8)
                .tcp(false)
                .tcpActive(false)
                .onlyAudio(true)
                .resourceStage(AudioBroadcastSession.RESOURCE_STAGE_BOUND)
                .stopCompleted(false)
                .portReleasePrepared(false)
                .ssrcReleasePrepared(false)
                .publishAttemptId("attempt-1")
                .startAttemptId("start-attempt-1")
                .publishReady(true)
                .deviceReady(true)
                .rtpStarted(true)
                .errorCode("109_001_002")
                .errorMsg("device rejected")
                .build();

        String json = JSON.toJSONString(session);
        AudioBroadcastSession restored = JSON.parseObject(json, AudioBroadcastSession.class);

        assertTrue(session instanceof Serializable);
        assertEquals(session.getSessionId(), restored.getSessionId());
        assertEquals(session.getDeviceIdentification(), restored.getDeviceIdentification());
        assertEquals(session.getChannelIdentification(), restored.getChannelIdentification());
        assertEquals(session.getMediaIdentification(), restored.getMediaIdentification());
        assertEquals(session.getApp(), restored.getApp());
        assertEquals(session.getStream(), restored.getStream());
        assertEquals(session.isFromPlatform(), restored.isFromPlatform());
        assertEquals(session.getStatus(), restored.getStatus());
        assertEquals("call-1", restored.getSipTransactionInfo().getCallId());
        assertEquals("from-1", restored.getSipTransactionInfo().getFromTag());
        assertEquals("to-1", restored.getSipTransactionInfo().getToTag());
        assertEquals("branch-1", restored.getSipTransactionInfo().getViaBranch());
        assertTrue(restored.getSipTransactionInfo().isAsSender());
        assertEquals(session.getCreatedAt(), restored.getCreatedAt());
        assertEquals(session.getConnectedAt(), restored.getConnectedAt());
        assertEquals(session.getPlayCallId(), restored.getPlayCallId());
        assertEquals(session.getInviteCallId(), restored.getInviteCallId());
        assertEquals(session.getRemoteFromTag(), restored.getRemoteFromTag());
        assertEquals(session.getLocalToTag(), restored.getLocalToTag());
        assertEquals(session.getRemoteContactUri(), restored.getRemoteContactUri());
        assertEquals(session.getRemoteFromUri(), restored.getRemoteFromUri());
        assertEquals(session.getLocalToUri(), restored.getLocalToUri());
        assertEquals(session.getLocalContactUri(), restored.getLocalContactUri());
        assertEquals(session.getOriginalInviteCseq(), restored.getOriginalInviteCseq());
        assertEquals(session.getRemoteDialogCseq(), restored.getRemoteDialogCseq());
        assertEquals(session.getLocalDialogCseq(), restored.getLocalDialogCseq());
        assertEquals(19L, restored.getLocalByeCseq());
        assertEquals("z9hG4bK-contract-json", restored.getLocalByeBranch());
        assertTrue(restored.isLocalByePrepared());
        assertTrue(restored.isLocalByeDispatched());
        assertEquals(session.getRemoteSipHost(), restored.getRemoteSipHost());
        assertEquals(session.getRemoteSipPort(), restored.getRemoteSipPort());
        assertEquals(session.getRemoteSipTransport(), restored.getRemoteSipTransport());
        assertEquals(session.getLocalSipId(), restored.getLocalSipId());
        assertEquals(session.getLocalSipHost(), restored.getLocalSipHost());
        assertEquals("192.0.2.21", restored.getLocalRtpHost());
        assertEquals("0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
                restored.getOfferSdpSha256());
        assertEquals(session.getLocalSipPort(), restored.getLocalSipPort());
        assertEquals(session.getLocalSipDomain(), restored.getLocalSipDomain());
        assertEquals(session.getLocalSipTransport(), restored.getLocalSipTransport());
        assertEquals(session.getSsrc(), restored.getSsrc());
        assertEquals(session.getPeerSsrc(), restored.getPeerSsrc());
        assertEquals(session.getLocalRtpPort(), restored.getLocalRtpPort());
        assertEquals(session.getRemoteRtpHost(), restored.getRemoteRtpHost());
        assertEquals(session.getRemoteRtpPort(), restored.getRemoteRtpPort());
        assertEquals(session.getPayloadType(), restored.getPayloadType());
        assertEquals(session.isTcp(), restored.isTcp());
        assertEquals(session.isTcpActive(), restored.isTcpActive());
        assertEquals(session.isOnlyAudio(), restored.isOnlyAudio());
        assertEquals(session.getResourceStage(), restored.getResourceStage());
        assertEquals(session.isStopCompleted(), restored.isStopCompleted());
        assertEquals(session.isPortReleasePrepared(), restored.isPortReleasePrepared());
        assertEquals(session.isSsrcReleasePrepared(), restored.isSsrcReleasePrepared());
        assertEquals(session.getPublishAttemptId(), restored.getPublishAttemptId());
        assertEquals(session.getStartAttemptId(), restored.getStartAttemptId());
        assertTrue(restored.isPublishReady());
        assertTrue(restored.isDeviceReady());
        assertTrue(restored.isRtpStarted());
        assertEquals(session.getErrorCode(), restored.getErrorCode());
        assertEquals(session.getErrorMsg(), restored.getErrorMsg());
    }

    @Test
    @DisplayName("audio broadcast session supports a full Java serialization round-trip")
    void audioBroadcastSessionSupportsFullJavaSerializationRoundTrip() throws Exception {
        SipTransactionInfo transaction = new SipTransactionInfo();
        transaction.setCallId("java-call-1");
        transaction.setFromTag("java-from-1");
        AudioBroadcastSession session = AudioBroadcastSession.builder()
                .sessionId("java-session-1")
                .deviceIdentification("java-device-1")
                .status(AudioBroadcastCatchStatusEnum.WaiteInvite)
                .localRtpHost("192.0.2.31")
                .offerSdpSha256("fedcba9876543210fedcba9876543210fedcba9876543210fedcba9876543210")
                .remoteContactUri("sip:34020000001370000001@192.0.2.10:5060;transport=udp")
                .remoteFromUri("sip:34020000001370000001@3402000000")
                .localToUri("sip:34020000002000000001@3402000000")
                .localContactUri("sip:34020000002000000001@192.0.2.31:5060")
                .localByeCseq(23L)
                .localByeBranch("z9hG4bK-contract-java")
                .localByePrepared(true)
                .localByeDispatched(true)
                .sipTransactionInfo(transaction)
                .publishReady(true)
                .build();

        AudioBroadcastSession restored = javaSerializationRoundTrip(session, AudioBroadcastSession.class);

        assertNotSame(session, restored);
        assertEquals("java-session-1", restored.getSessionId());
        assertEquals("java-device-1", restored.getDeviceIdentification());
        assertEquals(AudioBroadcastCatchStatusEnum.WaiteInvite, restored.getStatus());
        assertEquals("java-call-1", restored.getSipTransactionInfo().getCallId());
        assertEquals("java-from-1", restored.getSipTransactionInfo().getFromTag());
        assertEquals("192.0.2.31", restored.getLocalRtpHost());
        assertEquals("fedcba9876543210fedcba9876543210fedcba9876543210fedcba9876543210",
                restored.getOfferSdpSha256());
        assertEquals("sip:34020000001370000001@192.0.2.10:5060;transport=udp",
                restored.getRemoteContactUri());
        assertEquals("sip:34020000001370000001@3402000000", restored.getRemoteFromUri());
        assertEquals("sip:34020000002000000001@3402000000", restored.getLocalToUri());
        assertEquals("sip:34020000002000000001@192.0.2.31:5060", restored.getLocalContactUri());
        assertEquals(23L, restored.getLocalByeCseq());
        assertEquals("z9hG4bK-contract-java", restored.getLocalByeBranch());
        assertTrue(restored.isLocalByePrepared());
        assertTrue(restored.isLocalByeDispatched());
        assertTrue(restored.isPublishReady());
    }

    @Test
    @DisplayName("durable sender-stopped cleanup evidence survives JSON and Java serialization")
    void cleanupSenderAlreadyStoppedSurvivesEveryCacheSerializationPath() throws Exception {
        AudioBroadcastSession session = AudioBroadcastSession.builder()
                .sessionId("cleanup-sender-stopped-1")
                .status(AudioBroadcastCatchStatusEnum.Failed)
                .lifecycleStage(AudioBroadcastSession.STAGE_TERMINAL)
                .resourceStage(AudioBroadcastSession.RESOURCE_STAGE_STOPPING)
                .cleanupSenderAlreadyStopped(true)
                .build();

        AudioBroadcastSession jsonRestored = JSON.parseObject(
                JSON.toJSONString(session), AudioBroadcastSession.class);
        AudioBroadcastSession javaRestored = javaSerializationRoundTrip(
                session, AudioBroadcastSession.class);

        assertTrue(jsonRestored.isCleanupSenderAlreadyStopped());
        assertTrue(javaRestored.isCleanupSenderAlreadyStopped());
    }

    @Test
    @DisplayName("populated protocol config supports a full Java serialization round-trip")
    void populatedProtocolConfigSupportsFullJavaSerializationRoundTrip() throws Exception {
        VideoDeviceProtocolConfig protocolConfig = VideoDeviceProtocolConfig.builder()
                .sipUserAgent("camera-agent")
                .gb28181(Gb28181DeviceConfig.builder()
                        .gbVersion("2022")
                        .charset("UTF-8")
                        .talkUsePs(false)
                        .build())
                .build();

        VideoDeviceProtocolConfig restored = javaSerializationRoundTrip(
                protocolConfig, VideoDeviceProtocolConfig.class);

        assertNotSame(protocolConfig, restored);
        assertEquals("camera-agent", restored.getSipUserAgent());
        assertEquals("2022", restored.getGb28181().getGbVersion());
        assertEquals("UTF-8", restored.getGb28181().getCharset());
        assertFalse(restored.getGb28181().getTalkUsePs());
    }

    @Test
    @DisplayName("broadcast start textual output does not expose the token-bearing publish URL")
    void broadcastStartTextualOutputDoesNotExposeTokenBearingPublishUrl() {
        String secret = "one-time-token-secret";
        BroadcastStartResultVO result = BroadcastStartResultVO.builder()
                .sessionId("safe-session-1")
                .publishUrl("https://media.example/index/api/webrtc?app=talk&stream=s1&token=" + secret)
                .build();

        String textualOutput = result.toString();

        assertTrue(textualOutput.contains("safe-session-1"));
        assertFalse(textualOutput.contains("publishUrl"));
        assertFalse(textualOutput.contains(secret));
    }

    @Test
    @DisplayName("audio broadcast session contains only the frozen pure-data fields")
    void audioBroadcastSessionContainsOnlyFrozenPureDataFields() {
        Map<String, Class<?>> expectedFields = Map.ofEntries(
                Map.entry("tenantId", Long.class),
                Map.entry("createdOrgId", Long.class),
                Map.entry("broadcastSn", Long.class),
                Map.entry("waitDeadlineEpochMillis", long.class),
                Map.entry("nextActionEpochMillis", long.class),
                Map.entry("updatedAtEpochMillis", long.class),
                Map.entry("stateVersion", long.class),
                Map.entry("recoveryVersion", long.class),
                Map.entry("lifecycleStage", String.class),
                Map.entry("broadcastPushAfterAck", boolean.class),
                // 会话建立时的接入协议：收尾按它挑策略，不能回查设备（设备的协议可能已被改过）
                Map.entry("accessProtocol", String.class),
                Map.entry("talkUsePs", boolean.class),
                Map.entry("deviceIdentification", String.class),
                Map.entry("channelIdentification", String.class),
                Map.entry("mediaIdentification", String.class),
                Map.entry("app", String.class),
                Map.entry("stream", String.class),
                Map.entry("isFromPlatform", boolean.class),
                Map.entry("status", AudioBroadcastCatchStatusEnum.class),
                Map.entry("sipTransactionInfo", SipTransactionInfo.class),
                Map.entry("sessionId", String.class),
                Map.entry("createdAt", String.class),
                Map.entry("connectedAt", String.class),
                Map.entry("playCallId", String.class),
                Map.entry("inviteCallId", String.class),
                Map.entry("remoteFromTag", String.class),
                Map.entry("localToTag", String.class),
                Map.entry("remoteContactUri", String.class),
                Map.entry("remoteFromUri", String.class),
                Map.entry("localToUri", String.class),
                Map.entry("localContactUri", String.class),
                Map.entry("originalInviteCseq", long.class),
                Map.entry("remoteDialogCseq", long.class),
                Map.entry("localDialogCseq", long.class),
                Map.entry("localByeCseq", long.class),
                Map.entry("localByeBranch", String.class),
                Map.entry("localByePrepared", boolean.class),
                Map.entry("localByeDispatched", boolean.class),
                Map.entry("remoteSipHost", String.class),
                Map.entry("remoteSipPort", int.class),
                Map.entry("remoteSipTransport", String.class),
                Map.entry("localSipId", String.class),
                Map.entry("localSipHost", String.class),
                Map.entry("localRtpHost", String.class),
                Map.entry("offerSdpSha256", String.class),
                Map.entry("localSipPort", int.class),
                Map.entry("localSipDomain", String.class),
                Map.entry("localSipTransport", String.class),
                Map.entry("ssrc", String.class),
                Map.entry("peerSsrc", String.class),
                Map.entry("localRtpPort", int.class),
                Map.entry("remoteRtpHost", String.class),
                Map.entry("remoteRtpPort", int.class),
                Map.entry("payloadType", int.class),
                Map.entry("tcp", boolean.class),
                Map.entry("tcpActive", boolean.class),
                Map.entry("onlyAudio", boolean.class),
                Map.entry("resourceStage", String.class),
                Map.entry("cleanupSenderAlreadyStopped", boolean.class),
                Map.entry("stopCompleted", boolean.class),
                Map.entry("portReleasePrepared", boolean.class),
                Map.entry("ssrcReleasePrepared", boolean.class),
                Map.entry("publishAttemptId", String.class),
                Map.entry("startAttemptId", String.class),
                Map.entry("publishReady", boolean.class),
                Map.entry("deviceReady", boolean.class),
                Map.entry("rtpStarted", boolean.class),
                Map.entry("errorCode", String.class),
                Map.entry("errorMsg", String.class));

        assertEquals(expectedFields, instanceFields(AudioBroadcastSession.class));
        assertFalse(expectedFields.containsKey("event"));
        assertFalse(expectedFields.containsKey("mediaServerItem"));
        assertFalse(expectedFields.containsKey("publishToken"));
        assertFalse(expectedFields.containsKey("publishTokenVerifier"));
        assertFalse(expectedFields.containsKey("tokenExpiresAt"));
    }

    @Test
    @DisplayName("broadcast result VOs expose exactly the frozen D5 fields and types")
    void broadcastResultVosExposeExactlyFrozenD5FieldsAndTypes() {
        assertTrue(Serializable.class.isAssignableFrom(BroadcastStartResultVO.class));
        assertEquals(Map.of(
                        "sessionId", String.class,
                        "mediaIdentification", String.class,
                        "publishUrl", String.class,
                        "app", String.class,
                        "stream", String.class,
                        "tokenExpiresAt", String.class,
                        "waitInviteTimeoutSeconds", int.class),
                instanceFields(BroadcastStartResultVO.class));

        assertTrue(Serializable.class.isAssignableFrom(BroadcastStatusResultVO.class));
        assertEquals(Map.of(
                        "sessionId", String.class,
                        "status", String.class,
                        "publishReady", boolean.class,
                        "deviceReady", boolean.class,
                        "elapsedSeconds", int.class,
                        "errorCode", String.class,
                        "errorMsg", String.class),
                instanceFields(BroadcastStatusResultVO.class));
    }

    private static Map<String, Class<?>> instanceFields(Class<?> type) {
        return Arrays.stream(type.getDeclaredFields())
                .filter(field -> !Modifier.isStatic(field.getModifiers()))
                .collect(Collectors.toMap(Field::getName, Field::getType));
    }

    private static <T extends Serializable> T javaSerializationRoundTrip(T value, Class<T> type)
            throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ObjectOutputStream output = new ObjectOutputStream(bytes)) {
            output.writeObject(value);
        }
        try (ObjectInputStream input = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
            return type.cast(input.readObject());
        }
    }

    private static void assertGb28181Defaults(Gb28181DeviceConfig config) {
        assertEquals("2016", config.getGbVersion());
        assertEquals("GB2312", config.getCharset());
        assertEquals("WGS84", config.getGeoCoordSys());
        assertFalse(config.getSsrcCheck());
        assertFalse(config.getSubscribeCycleForCatalog());
        assertFalse(config.getSubscribeCycleForMobilePosition());
        assertFalse(config.getSubscribeCycleForAlarm());
        assertEquals(5, config.getMobilePositionSubmissionInterval());
        assertEquals(0, config.getPositionCapability());
        assertFalse(config.getAsMessageChannel());
        assertFalse(config.getBroadcastPushAfterAck());
        assertTrue(config.getTalkUsePs());
    }
}
