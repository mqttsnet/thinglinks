package com.mqttsnet.thinglinks.video.gb28181;

import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.video.cache.TenantSipConfig;
import com.mqttsnet.thinglinks.video.gb28181.cmd.QueryCommander;
import com.mqttsnet.thinglinks.video.gb28181.cmd.SipMessageBuilder;
import com.mqttsnet.thinglinks.video.gb28181.event.publisher.SipCommandEventPublisher;
import com.mqttsnet.thinglinks.video.gb28181.protocol.Gb2016ProtocolAdapter;
import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolAdapter;
import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolAdapterFactory;
import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolVersionResolver;
import com.mqttsnet.thinglinks.video.gb28181.transmit.SIPSender;
import com.mqttsnet.thinglinks.video.manager.device.CatalogSyncManager;
import com.mqttsnet.thinglinks.video.manager.device.HandlerCatalogSyncFixture;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.util.ReflectionUtils;

import javax.sip.SipFactory;
import javax.sip.header.CallIdHeader;
import javax.sip.header.ContentTypeHeader;
import javax.sip.message.Message;
import javax.sip.message.Request;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CatalogQueryGenerationTest {

    private static final String DEVICE_ID = "34020000001110000001";

    private SipMessageBuilder builder;
    private SIPSender sender;
    private TenantSipConfigProvider tenantProvider;
    private SipCommandEventPublisher eventPublisher;
    private GbProtocolAdapter adapter;
    private GbProtocolAdapterFactory adapterFactory;
    private CatalogSyncManager syncManager;
    private QueryCommander commander;

    @BeforeAll
    static void configureSipFactory() {
        SipFactory.getInstance().setPathName("gov.nist");
    }

    @BeforeEach
    void setUp() throws Exception {
        builder = new SipMessageBuilder(null);
        sender = mock(SIPSender.class);
        tenantProvider = mock(TenantSipConfigProvider.class);
        eventPublisher = mock(SipCommandEventPublisher.class);
        adapter = mock(GbProtocolAdapter.class);
        adapterFactory = new GbProtocolAdapterFactory(List.of(new Gb2016ProtocolAdapter()));
        syncManager = mock(CatalogSyncManager.class);
        commander = new QueryCommander(builder, sender, tenantProvider, adapterFactory,
                eventPublisher, new GbProtocolVersionResolver(adapterFactory), syncManager);
        setFieldIfPresent(commander, "catalogSyncManager", syncManager);

        TenantSipConfig tenantConfig = TenantSipConfig.builder()
                .sipId("34020000002000000001")
                .domain("3402000000")
                .host("127.0.0.1")
                .port(5060)
                .build();
        CallIdHeader callId = SipFactory.getInstance().createHeaderFactory()
                .createCallIdHeader("catalog-generation@127.0.0.1");
        lenient().when(tenantProvider.resolve()).thenReturn(tenantConfig);
        lenient().when(sender.getNewCallIdHeader(anyString(), anyString())).thenReturn(callId);
        lenient().when(adapter.getEncoding()).thenReturn("UTF-8");
    }

    @Test
    @SuppressWarnings("unchecked")
    void catalogUsesPersistentGenerationAndKeepsBuildSendEventInsideRegistrationCallback() throws Exception {
        List<String> order = new ArrayList<>();
        when(syncManager.withNewGeneration(eq(DEVICE_ID), any())).thenAnswer(invocation -> {
            order.add("registered");
            Function<CatalogSyncManager.Generation, Object> callback = invocation.getArgument(1);
            order.add("callback-enter");
            try {
                return callback.apply(new CatalogSyncManager.Generation(77L, DEVICE_ID, "9001", "started"));
            } finally {
                order.add("callback-leave");
            }
        });
        when(adapter.buildCatalogQueryXml(anyString(), anyString())).thenAnswer(invocation -> {
            order.add("build");
            return "<?xml version=\"1.0\" encoding=\"UTF-8\"?><Query><CmdType>Catalog</CmdType><SN>"
                    + invocation.getArgument(0) + "</SN><DeviceID>" + invocation.getArgument(1)
                    + "</DeviceID></Query>";
        });
        doAnswer(invocation -> {
            order.add("send");
            return null;
        }).when(sender).transmitRequest(anyString(), any(Message.class));
        doAnswer(invocation -> {
            order.add("event");
            return null;
        }).when(eventPublisher).publishSipCommandSentEvent(any());

        commander.catalogQuery(DEVICE_ID, "127.0.0.1", 5060, "UDP", adapter);

        assertEquals(List.of("registered", "callback-enter", "build", "send", "event", "callback-leave"), order);
        verify(adapter).buildCatalogQueryXml("9001", DEVICE_ID);
        Request request = capturedRequest();
        assertInstanceOf(byte[].class, request.getContent());
        ContentTypeHeader contentType = (ContentTypeHeader) request.getHeader(ContentTypeHeader.NAME);
        assertEquals("UTF-8", contentType.getParameter("charset"));
        assertTrue(new String(request.getRawContent(), StandardCharsets.UTF_8).contains("<SN>9001</SN>"));
    }

    @Test
    void xmlBuildFailureKeepsNewGenerationInsteadOfRestoringOldMetadata() {
        HandlerCatalogSyncFixture.Fixture real = useRealManager(40L);
        String previousSn = real.begin(DEVICE_ID);
        when(adapter.buildCatalogQueryXml(anyString(), eq(DEVICE_ID)))
                .thenThrow(new IllegalStateException("synthetic XML build failure"));

        assertThrows(IllegalStateException.class,
                () -> real.runWithTenant(() ->
                        commander.catalogQuery(DEVICE_ID, "127.0.0.1", 5060, "UDP", adapter)));

        assertNewGenerationRemainsCurrent(real, previousSn, "42");
        verifyNoInteractions(sender, eventPublisher);
    }

    @Test
    void sipSendFailureKeepsNewGenerationInsteadOfRestoringOldMetadata() throws Exception {
        HandlerCatalogSyncFixture.Fixture real = useRealManager(50L);
        String previousSn = real.begin(DEVICE_ID);
        stubCatalogXml();
        doThrow(new IllegalStateException("synthetic send failure"))
                .when(sender).transmitRequest(anyString(), any(Message.class));

        assertThrows(BizException.class,
                () -> real.runWithTenant(() ->
                        commander.catalogQuery(DEVICE_ID, "127.0.0.1", 5060, "UDP", adapter)));

        assertNewGenerationRemainsCurrent(real, previousSn, "52");
        verifyNoInteractions(eventPublisher);
    }

    @Test
    void eventPublishFailureKeepsNewGenerationInsteadOfRestoringOldMetadata() throws Exception {
        HandlerCatalogSyncFixture.Fixture real = useRealManager(60L);
        String previousSn = real.begin(DEVICE_ID);
        stubCatalogXml();
        doThrow(new IllegalStateException("synthetic event failure"))
                .when(eventPublisher).publishSipCommandSentEvent(any());

        assertThrows(BizException.class,
                () -> real.runWithTenant(() ->
                        commander.catalogQuery(DEVICE_ID, "127.0.0.1", 5060, "UDP", adapter)));

        assertNewGenerationRemainsCurrent(real, previousSn, "62");
        verify(sender).transmitRequest(eq("127.0.0.1"), any(Message.class));
    }

    @Test
    void nonCatalogQueriesKeepLocalAtomicSequence() {
        when(adapter.buildDeviceInfoQueryXml(anyString(), eq(DEVICE_ID)))
                .thenReturn("<?xml version=\"1.0\" encoding=\"UTF-8\"?><Query/>");

        commander.deviceInfoQuery(DEVICE_ID, "127.0.0.1", 5060, "UDP", adapter);
        commander.deviceInfoQuery(DEVICE_ID, "127.0.0.1", 5060, "UDP", adapter);

        verify(adapter).buildDeviceInfoQueryXml("1", DEVICE_ID);
        verify(adapter).buildDeviceInfoQueryXml("2", DEVICE_ID);
        verifyNoInteractions(syncManager);
    }

    private Request capturedRequest() throws Exception {
        ArgumentCaptor<Message> request = ArgumentCaptor.forClass(Message.class);
        verify(sender).transmitRequest(eq("127.0.0.1"), request.capture());
        return (Request) request.getValue();
    }

    private HandlerCatalogSyncFixture.Fixture useRealManager(long initialSequence) {
        HandlerCatalogSyncFixture.Fixture real = HandlerCatalogSyncFixture.create(initialSequence, () -> true);
        syncManager = real.manager();
        commander = new QueryCommander(builder, sender, tenantProvider, adapterFactory,
                eventPublisher, new GbProtocolVersionResolver(adapterFactory), syncManager);
        return real;
    }

    private void stubCatalogXml() {
        when(adapter.buildCatalogQueryXml(anyString(), eq(DEVICE_ID))).thenAnswer(invocation ->
                "<?xml version=\"1.0\" encoding=\"UTF-8\"?><Query><CmdType>Catalog</CmdType><SN>"
                        + invocation.getArgument(0) + "</SN><DeviceID>" + DEVICE_ID + "</DeviceID></Query>");
    }

    private static void assertNewGenerationRemainsCurrent(HandlerCatalogSyncFixture.Fixture real,
                                                           String previousSn,
                                                           String expectedCurrentSn) {
        CatalogSyncManager.Metadata metadata = real.metadata(DEVICE_ID);
        assertEquals(expectedCurrentSn, metadata.getCurrentSn());
        assertNotEquals(previousSn, metadata.getCurrentSn(), "failed send stage must not restore the old generation");
        assertNull(metadata.getSumNum(), "new generation must remain unfrozen until a response arrives");
    }

    private static void setFieldIfPresent(Object target, String name, Object value) {
        if (ReflectionUtils.findField(target.getClass(), name) != null) {
            ReflectionTestUtils.setField(target, name, value);
        }
    }
}
