package com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl.message.query.cmd;

import com.mqttsnet.thinglinks.context.ContextAwareExecutor;
import com.mqttsnet.basic.cache.lock.DistributedLock;
import com.mqttsnet.thinglinks.video.cache.TenantSipConfig;
import com.mqttsnet.thinglinks.video.dto.platform.VideoPlatformInfo;
import com.mqttsnet.thinglinks.video.entity.device.VideoChannel;
import com.mqttsnet.thinglinks.video.entity.platform.VideoPlatformChannel;
import com.mqttsnet.thinglinks.video.gb28181.TenantSipConfigProvider;
import com.mqttsnet.thinglinks.video.gb28181.cmd.SipMessageBuilder;
import com.mqttsnet.thinglinks.video.gb28181.platform.PlatformRegisterService;
import com.mqttsnet.thinglinks.video.gb28181.platform.PlatformCascadeCommander;
import com.mqttsnet.thinglinks.video.gb28181.protocol.Gb2016ProtocolAdapter;
import com.mqttsnet.thinglinks.video.gb28181.protocol.Gb2022ProtocolAdapter;
import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolAdapterFactory;
import com.mqttsnet.thinglinks.video.gb28181.transmit.SIPSender;
import com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl.message.query.QueryMessageHandler;
import com.mqttsnet.thinglinks.video.service.device.VideoChannelService;
import com.mqttsnet.thinglinks.video.service.platform.VideoPlatformChannelService;
import com.mqttsnet.thinglinks.video.manager.platform.VideoPlatformManager;
import com.mqttsnet.thinglinks.video.service.platform.VideoPlatformService;
import gov.nist.javax.sip.message.SIPRequest;
import gov.nist.javax.sip.message.SIPResponse;
import org.dom4j.DocumentHelper;
import org.dom4j.Element;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import javax.sip.RequestEvent;
import javax.sip.SipFactory;
import javax.sip.header.CallIdHeader;
import javax.sip.header.ContentTypeHeader;
import javax.sip.message.Message;
import javax.sip.message.Request;
import javax.sip.message.Response;
import java.nio.charset.Charset;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CatalogQueryMessageHandlerTest {

    private static final long PLATFORM_ID = 9_223_372_036_854_700L;
    private static final long ORG_ID = 88L;
    private static final String SERVER_ID = "34020000002000000001";
    private static final String LOCAL_ID = "34020000002000000999";

    private QueryMessageHandler rootHandler;
    private VideoPlatformChannelService relationService;
    private VideoChannelService channelService;
    private TestPlatformRegisterService registerService;
    private TenantSipConfigProvider tenantSipConfigProvider;
    private SIPSender sipSender;
    private ContextAwareExecutor contextAwareExecutor;
    private ThreadPoolExecutor videoExecutor;
    private TestCatalogQueryMessageHandler handler;
    private List<Message> sentMessages;
    private List<String> order;
    private AtomicInteger callIds;

    @BeforeAll
    static void configureSipFactory() {
        SipFactory.getInstance().setPathName("gov.nist");
    }

    @BeforeEach
    @SuppressWarnings({"unchecked", "rawtypes"})
    void setUp() throws Exception {
        rootHandler = mock(QueryMessageHandler.class);
        relationService = mock(VideoPlatformChannelService.class);
        channelService = mock(VideoChannelService.class);
        registerService = new TestPlatformRegisterService();
        tenantSipConfigProvider = mock(TenantSipConfigProvider.class);
        sipSender = mock(SIPSender.class);
        contextAwareExecutor = mock(ContextAwareExecutor.class);
        videoExecutor = mock(ThreadPoolExecutor.class);
        handler = new TestCatalogQueryMessageHandler();
        sentMessages = new ArrayList<>();
        order = new ArrayList<>();
        callIds = new AtomicInteger();

        ReflectionTestUtils.setField(handler, "queryMessageHandler", rootHandler);
        ReflectionTestUtils.setField(handler, "videoPlatformChannelService", relationService);
        ReflectionTestUtils.setField(handler, "videoChannelService", channelService);
        ReflectionTestUtils.setField(handler, "platformRegisterService", registerService);
        ReflectionTestUtils.setField(handler, "gbProtocolAdapterFactory",
                new GbProtocolAdapterFactory(List.of(new Gb2016ProtocolAdapter(), new Gb2022ProtocolAdapter())));
        ReflectionTestUtils.setField(handler, "tenantSipConfigProvider", tenantSipConfigProvider);
        ReflectionTestUtils.setField(handler, "sipMessageBuilder", new SipMessageBuilder(null));
        ReflectionTestUtils.setField(handler, "sipSender", sipSender);
        ReflectionTestUtils.setField(handler, "contextAwareExecutor", contextAwareExecutor);
        ReflectionTestUtils.setField(handler, "videoDefaultExecutor", videoExecutor);

        lenient().when(tenantSipConfigProvider.resolve()).thenAnswer(invocation -> {
            order.add("resolve");
            assertFalse(handler.acknowledged, "exact SIP configuration must resolve before SIP 200");
            return TenantSipConfig.builder()
                    .sipId("34020000002000000888")
                    .domain("3402000000")
                    .host("192.0.2.10")
                    .port(5060)
                    .build();
        });
        lenient().when(sipSender.getNewCallIdHeader(anyString(), anyString())).thenAnswer(invocation ->
                callId("catalog-" + callIds.incrementAndGet()));
        lenient().doAnswer(invocation -> {
            sentMessages.add(invocation.getArgument(1));
            order.add("send");
            return null;
        }).when(sipSender).transmitRequest(anyString(), any(Message.class));
        lenient().when(contextAwareExecutor.executeWithContext(any(Supplier.class), eq(videoExecutor)))
                .thenAnswer(invocation -> {
                    order.add("async");
                    Supplier<?> task = invocation.getArgument(0);
                    Object value = task.get();
                    return CompletableFuture.completedFuture(value);
                });
    }

    @Test
    void registersCatalogOnlyBelowQueryRootRouter() throws Exception {
        handler.afterPropertiesSet();

        verify(rootHandler).addHandler("Catalog", handler);
    }

    @Test
    void filtersAssignmentsAndUsesCustomThenRealIdentity() throws Exception {
        VideoPlatformInfo platform = platform("2022", 8);
        RequestEvent event = requestEvent();
        assertEquals(Long.valueOf(PLATFORM_ID), platform.getId());
        assertEquals("198.51.100.27",
                ((SIPRequest) event.getRequest()).getPeerPacketSourceAddress().getHostAddress());
        List<VideoPlatformChannel> relations = List.of(
                relation(1L, 11L, ORG_ID, 0, "device-a", "channel-a",
                        "34020000001320000991", "自定义 & 一"),
                relation(2L, 12L, ORG_ID, 0, "device-b", "channel-b", null, " "),
                relation(3L, 13L, ORG_ID, 1, "device-c", "channel-c", null, null),
                relation(4L, 14L, 99L, 0, "device-d", "channel-d", null, null),
                relation(5L, 15L, ORG_ID, 0, "device-e", "stale-id", null, null),
                relation(6L, 99L, ORG_ID, 0, "device-missing", "missing", null, null));
        List<VideoChannel> channels = List.of(
                channel(11L, ORG_ID, 0, "device-a", "channel-a", "真实一", true),
                channel(12L, ORG_ID, 0, "device-b", "channel-b", "真实二", false),
                channel(13L, ORG_ID, 0, "device-c", "channel-c", "已删关系", true),
                channel(14L, 99L, 0, "device-d", "channel-d", "跨租户", true),
                channel(15L, ORG_ID, 0, "device-e", "different-id", "关系失配", true));
        when(relationService.listByPlatformId(PLATFORM_ID)).thenAnswer(invocation -> {
            assertTrue(handler.acknowledged, "SIP 200 must be sent before querying assignments");
            return relations;
        });
        when(channelService.listByIds(any())).thenReturn(channels);

        handler.handForPlatform(event, platform, query("77"));

        assertEquals(List.of("resolve", "ack", "async", "send"), order);
        assertEquals(1, sentMessages.size());
        Element response = response(sentMessages.get(0), "UTF-8");
        // createdOrgId 不参与筛选，device-d 那条也在结果里
        assertEquals("3", response.elementTextTrim("SumNum"));
        List<Element> items = response.element("DeviceList").elements("Item");
        assertEquals(3, items.size());
        assertEquals("34020000001320000991", items.get(0).elementTextTrim("DeviceID"));
        assertEquals("自定义 & 一", items.get(0).elementText("Name"));
        assertEquals("channel-b", items.get(1).elementTextTrim("DeviceID"));
        assertEquals("真实二", items.get(1).elementText("Name"));
        assertEquals("OFF", items.get(1).elementTextTrim("Status"));
        assertEquals("channel-d", items.get(2).elementTextTrim("DeviceID"));
        verify(relationService, times(1)).listByPlatformId(PLATFORM_ID);
        verify(channelService, times(1)).listByIds(any());
        assertEquals(3, registerService.peerChecks);
    }

    @Test
    void zeroAssignedChannelsIsOneLegalZeroResponseWithoutChannelQuery() throws Exception {
        when(relationService.listByPlatformId(PLATFORM_ID)).thenReturn(List.of());

        handler.handForPlatform(requestEvent(), platform("2016", 8), query("2147483648"));

        assertEquals(1, sentMessages.size());
        Element response = response(sentMessages.get(0), "GB2312");
        assertEquals("2147483648", response.elementTextTrim("SN"));
        assertEquals("0", response.elementTextTrim("SumNum"));
        assertEquals("0", response.element("DeviceList").attributeValue("Num"));
        verifyNoInteractions(channelService);
    }

    @Test
    void nineChannelsUseConfiguredProtocolMaximumAsEightPlusOneWithSameSnAndTotal() throws Exception {
        List<VideoPlatformChannel> relations = IntStream.rangeClosed(1, 9)
                .mapToObj(i -> relation((long) i, (long) i, ORG_ID, 0,
                        "device-" + i, "channel-" + i, null, null))
                .toList();
        List<VideoChannel> channels = IntStream.rangeClosed(1, 9)
                .mapToObj(i -> channel((long) i, ORG_ID, 0,
                        "device-" + i, "channel-" + i, "camera-" + i, true))
                .toList();
        when(relationService.listByPlatformId(PLATFORM_ID)).thenReturn(relations);
        when(channelService.listByIds(any())).thenReturn(channels);

        handler.handForPlatform(requestEvent(), platform("2022", 99), query("93"));

        assertEquals(2, sentMessages.size());
        Element first = response(sentMessages.get(0), "UTF-8");
        Element second = response(sentMessages.get(1), "UTF-8");
        assertEquals("93", first.elementTextTrim("SN"));
        assertEquals("93", second.elementTextTrim("SN"));
        assertEquals("9", first.elementTextTrim("SumNum"));
        assertEquals("9", second.elementTextTrim("SumNum"));
        assertEquals("8", first.element("DeviceList").attributeValue("Num"));
        assertEquals("1", second.element("DeviceList").attributeValue("Num"));
        verify(relationService, times(1)).listByPlatformId(PLATFORM_ID);
        verify(channelService, times(1)).listByIds(any());
    }

    @ParameterizedTest(name = "{0} Catalog body bytes use {1}")
    @MethodSource("versions")
    void responseBodyBytesAndHeaderUseSelectedAdapter(String version, String charset) throws Exception {
        when(relationService.listByPlatformId(PLATFORM_ID)).thenReturn(List.of(
                relation(1L, 1L, ORG_ID, 0, "device-1", "channel-1", null, "中文摄像机")));
        when(channelService.listByIds(any())).thenReturn(List.of(
                channel(1L, ORG_ID, 0, "device-1", "channel-1", "fallback", true)));

        handler.handForPlatform(requestEvent(), platform(version, 8), query("101"));

        Request request = (Request) sentMessages.get(0);
        ContentTypeHeader contentType = (ContentTypeHeader) request.getHeader(ContentTypeHeader.NAME);
        assertEquals(charset, contentType.getParameter("charset"));
        String body = new String(request.getRawContent(), Charset.forName(charset));
        assertTrue(body.startsWith("<?xml version=\"1.0\" encoding=\"" + charset + "\"?>"));
        assertTrue(body.contains("中文摄像机"));
        assertFalse(body.contains("�"));
        assertEquals("中文摄像机",
                DocumentHelper.parseText(body).getRootElement()
                        .element("DeviceList").element("Item").elementText("Name"));
    }

    @Test
    void unregisteredPlatformFailsClosedWithoutAssignmentOrAsyncWork() throws Exception {
        registerService.script(false);

        handler.handForPlatform(requestEvent(), platform("2022", 8), query("7"));

        assertEquals(Response.FORBIDDEN, handler.lastAckStatus);
        assertEquals(List.of("ack"), order);
        verifyNoInteractions(relationService, channelService, contextAwareExecutor);
        verify(sipSender, never()).transmitRequest(anyString(), any(Message.class));
    }

    @Test
    void registrationExpiryAfterSipAckCancelsAsyncQueryBeforeDatabaseAccess() throws Exception {
        registerService.script(true, false);

        handler.handForPlatform(requestEvent(), platform("2022", 8), query("8"));

        assertEquals(Response.OK, handler.lastAckStatus);
        assertEquals(List.of("resolve", "ack", "async"), order);
        assertEquals(2, registerService.peerChecks);
        verifyNoInteractions(relationService, channelService);
        verify(sipSender, never()).transmitRequest(anyString(), any(Message.class));
    }

    @Test
    void exactSipConfigurationFailureIsRejectedBeforeSip200OrAsyncSubmission() throws Exception {
        doAnswer(invocation -> {
            throw new IllegalStateException("secret=must-not-leak");
        }).when(tenantSipConfigProvider).resolve();

        handler.handForPlatform(requestEvent(), platform("2022", 8), query("9"));

        assertEquals(Response.SERVICE_UNAVAILABLE, handler.lastAckStatus);
        assertFalse(handler.acknowledged);
        assertEquals(List.of("ack"), order);
        verifyNoInteractions(relationService, channelService, contextAwareExecutor);
        verify(sipSender, never()).transmitRequest(anyString(), any(Message.class));
    }

    @Test
    void registrationExpiryAfterDatabaseQueryPreventsAnyCatalogPacket() throws Exception {
        registerService.script(true, true, false);
        when(relationService.listByPlatformId(PLATFORM_ID)).thenReturn(List.of(
                relation(1L, 1L, ORG_ID, 0, "device-1", "channel-1", null, null)));
        when(channelService.listByIds(any())).thenReturn(List.of(
                channel(1L, ORG_ID, 0, "device-1", "channel-1", "camera", true)));

        handler.handForPlatform(requestEvent(), platform("2022", 8), query("10"));

        verify(relationService).listByPlatformId(PLATFORM_ID);
        verify(channelService).listByIds(any());
        verify(sipSender, never()).transmitRequest(anyString(), any(Message.class));
    }

    @ParameterizedTest(name = "invalid Catalog identity sn={0}, target={1}")
    @MethodSource("invalidQueries")
    void invalidSnOrTargetIsRejectedBeforeSip200AsyncOrDatabaseAccess(String sn,
                                                                      String targetDeviceId)
            throws Exception {
        handler.handForPlatform(requestEvent(), platform("2022", 8), query(sn, targetDeviceId));

        assertEquals(Response.BAD_REQUEST, handler.lastAckStatus);
        assertFalse(handler.acknowledged);
        assertEquals(List.of("ack"), order);
        verifyNoInteractions(relationService, channelService, contextAwareExecutor);
        verify(sipSender, never()).transmitRequest(anyString(), any(Message.class));
    }

    private static Stream<Arguments> versions() {
        return Stream.of(
                Arguments.of("2016", "GB2312"),
                Arguments.of("2022", "UTF-8"));
    }

    private static Stream<Arguments> invalidQueries() {
        return Stream.of(
                Arguments.of("", LOCAL_ID),
                Arguments.of("0", LOCAL_ID),
                Arguments.of("01", LOCAL_ID),
                Arguments.of("-1", LOCAL_ID),
                Arguments.of("١٢", LOCAL_ID),
                Arguments.of("9223372036854775808", LOCAL_ID),
                Arguments.of("12345678901234567890", LOCAL_ID),
                Arguments.of("77", "34020000002000000888"));
    }

    private static VideoPlatformInfo platform(String version, int catalogGroup) {
        VideoPlatformInfo platform = new VideoPlatformInfo();
        ReflectionTestUtils.setField(platform, "id", PLATFORM_ID);
        platform.setName("下级平台");
        platform.setServerGBId(SERVER_ID);
        platform.setServerGBDomain("3402000000");
        platform.setServerIp("192.0.2.20");
        platform.setServerPort(5060);
        platform.setDeviceGBId(LOCAL_ID);
        platform.setTransport("UDP");
        platform.setCatalogGroup(catalogGroup);
        ReflectionTestUtils.setField(platform, "gbVersion", version);
        ReflectionTestUtils.setField(platform, "sipIp", "192.0.2.10");
        ReflectionTestUtils.setField(platform, "sipPort", 5060);
        ReflectionTestUtils.setField(platform, "createdOrgId", ORG_ID);
        return platform;
    }

    private static VideoPlatformChannel relation(long id, long channelId, long orgId, int deleted,
                                                   String deviceId, String channelIdentification,
                                                   String customGbId, String customName) {
        VideoPlatformChannel relation = VideoPlatformChannel.builder()
                .platformId(PLATFORM_ID)
                .deviceChannelId(channelId)
                .deviceIdentification(deviceId)
                .channelIdentification(channelIdentification)
                .customGbId(customGbId)
                .customName(customName)
                .createdOrgId(orgId)
                .deleted(deleted)
                .build();
        relation.setId(id);
        return relation;
    }

    private static VideoChannel channel(long id, long orgId, int deleted,
                                        String deviceId, String channelIdentification,
                                        String name, boolean online) {
        VideoChannel channel = VideoChannel.builder()
                .deviceIdentification(deviceId)
                .channelIdentification(channelIdentification)
                .channelName(name)
                .manufacturer("maker")
                .model("model")
                .regionCode("340200")
                .fullAddress("room")
                .secrecy(0)
                .onlineStatus(online)
                .createdOrgId(orgId)
                .deleted(deleted)
                .build();
        channel.setId(id);
        return channel;
    }

    private static Element query(String sn) throws Exception {
        return query(sn, LOCAL_ID);
    }

    private static Element query(String sn, String deviceId) throws Exception {
        return DocumentHelper.parseText("""
                <Query><CmdType>Catalog</CmdType><SN>%s</SN><DeviceID>%s</DeviceID></Query>
                """.formatted(sn, deviceId)).getRootElement();
    }

    private static RequestEvent requestEvent() {
        RequestEvent event = mock(RequestEvent.class);
        SIPRequest request = mock(SIPRequest.class);
        try {
            when(request.getPeerPacketSourceAddress()).thenReturn(InetAddress.getByName("198.51.100.27"));
        } catch (Exception impossible) {
            throw new IllegalStateException(impossible);
        }
        when(event.getRequest()).thenReturn(request);
        return event;
    }

    private static Element response(Message message, String charset) throws Exception {
        return DocumentHelper.parseText(new String(message.getRawContent(), Charset.forName(charset)))
                .getRootElement();
    }

    private static CallIdHeader callId(String value) throws Exception {
        return SipFactory.getInstance().createHeaderFactory()
                .createCallIdHeader(value + "@192.0.2.10");
    }

    private final class TestCatalogQueryMessageHandler extends CatalogQueryMessageHandler {

        private boolean acknowledged;
        private Integer lastAckStatus;

        @Override
        public SIPResponse responseAck(SIPRequest request, int statusCode) {
            acknowledged = statusCode == Response.OK;
            lastAckStatus = statusCode;
            order.add("ack");
            return null;
        }

        @Override
        public SIPResponse responseAck(SIPRequest request, int statusCode, String message) {
            acknowledged = statusCode == Response.OK;
            lastAckStatus = statusCode;
            order.add("ack");
            return null;
        }
    }

    private static final class TestPlatformRegisterService extends PlatformRegisterService {

        private List<Boolean> scripted = List.of();
        private int scriptIndex;
        private int peerChecks;

        private TestPlatformRegisterService() {
            super(mock(PlatformCascadeCommander.class), mock(SIPSender.class),
                    mock(TenantSipConfigProvider.class), mock(VideoPlatformManager.class),
                    mock(VideoPlatformService.class),
                    mock(DistributedLock.class));
        }

        @Override
        public boolean isRegisteredPeer(Long platformId, String peerIp) {
            peerChecks++;
            assertEquals(Long.valueOf(PLATFORM_ID), platformId);
            assertEquals("198.51.100.27", peerIp);
            if (scripted.isEmpty()) {
                return true;
            }
            int index = Math.min(scriptIndex++, scripted.size() - 1);
            return scripted.get(index);
        }

        private void script(Boolean... results) {
            scripted = List.of(results);
            scriptIndex = 0;
            peerChecks = 0;
        }
    }
}
