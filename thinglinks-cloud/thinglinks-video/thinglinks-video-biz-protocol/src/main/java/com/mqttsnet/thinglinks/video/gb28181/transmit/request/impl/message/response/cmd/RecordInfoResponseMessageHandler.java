package com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl.message.response.cmd;

import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.common.utils.SensitiveLogSanitizer;
import com.mqttsnet.thinglinks.video.dto.gb28181.cascade.CascadeRecordQuery;
import com.mqttsnet.thinglinks.video.dto.gb28181.record.RecordInfo;
import com.mqttsnet.thinglinks.video.dto.platform.VideoPlatformInfo;
import com.mqttsnet.thinglinks.video.enumeration.gb28181.CmdTypeEnum;
import com.mqttsnet.thinglinks.video.gb28181.event.publisher.PlaybackEventPublisher;
import com.mqttsnet.thinglinks.video.gb28181.event.source.RecordQueryCompletedEventSource;
import com.mqttsnet.thinglinks.video.gb28181.service.cascade.CascadeRecordInfoDispatchService;
import com.mqttsnet.thinglinks.video.gb28181.service.cascade.CascadeRecordInfoFingerprint;
import com.mqttsnet.thinglinks.video.gb28181.transmit.request.SIPRequestProcessorParent;
import com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl.message.IMessageHandler;
import com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl.message.response.ResponseMessageHandler;
import com.mqttsnet.thinglinks.video.manager.record.CascadeRecordQueryManager;
import com.mqttsnet.thinglinks.video.service.stream.DeviceRecordQueryCollector;
import com.mqttsnet.thinglinks.video.utils.gb28181.XmlUtil;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import gov.nist.javax.sip.message.SIPRequest;
import lombok.extern.slf4j.Slf4j;
import org.dom4j.Element;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import javax.sip.InvalidArgumentException;
import javax.sip.RequestEvent;
import javax.sip.SipException;
import javax.sip.message.Response;
import java.text.ParseException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;
import java.util.Locale;
import java.util.Set;

/** Device RecordInfo response handler with a durable, at-least-once superior outbox. */
@Slf4j
@Component
public class RecordInfoResponseMessageHandler extends SIPRequestProcessorParent
        implements InitializingBean, IMessageHandler {

    private static final String CMD_TYPE = CmdTypeEnum.RECORD_INFO.getValue();
    private static final DateTimeFormatter WIRE_TIME = new DateTimeFormatterBuilder()
            .appendPattern("uuuu-MM-dd'T'HH:mm:ss").toFormatter(Locale.ROOT)
            .withResolverStyle(ResolverStyle.STRICT);
    private static final Set<String> TYPES = Set.of("all", "time", "alarm", "manual");

    private final ResponseMessageHandler responseHandlers;
    private final PlaybackEventPublisher playbackEvents;
    private final CascadeRecordQueryManager cascadeQueries;
    private final CascadeRecordInfoDispatchService cascadeDispatch;
    private final DeviceRecordQueryCollector localQueries;

    public RecordInfoResponseMessageHandler(
            ResponseMessageHandler responseHandlers,
            PlaybackEventPublisher playbackEvents,
            CascadeRecordQueryManager cascadeQueries,
            CascadeRecordInfoDispatchService cascadeDispatch) {
        this(responseHandlers, playbackEvents, cascadeQueries, cascadeDispatch, null);
    }

    @Autowired
    public RecordInfoResponseMessageHandler(
            ResponseMessageHandler responseHandlers,
            PlaybackEventPublisher playbackEvents,
            CascadeRecordQueryManager cascadeQueries,
            CascadeRecordInfoDispatchService cascadeDispatch,
            DeviceRecordQueryCollector localQueries) {
        this.responseHandlers = Objects.requireNonNull(responseHandlers, "responseHandlers");
        this.playbackEvents = Objects.requireNonNull(playbackEvents, "playbackEvents");
        this.cascadeQueries = Objects.requireNonNull(cascadeQueries, "cascadeQueries");
        this.cascadeDispatch = Objects.requireNonNull(cascadeDispatch, "cascadeDispatch");
        this.localQueries = localQueries;
    }

    @Override
    public void afterPropertiesSet() {
        responseHandlers.addHandler(CMD_TYPE, this);
    }

    @Override
    public void handForDevice(RequestEvent evt, VideoDeviceResultVO device, Element root) {
        SIPRequest request = (SIPRequest) evt.getRequest();
        // The device transaction is complete before XML/Redis/DB work. Durable outbox recovery,
        // rather than withholding SIP 200, owns every later failure.
        acknowledgeDevice(request);
        if (device == null) return;

        RecordInfo local = null;
        try {
            String sn = text(root, "SN");
            long tenantId = ContextUtil.getTenantId() == null ? -1L : ContextUtil.getTenantId();
            if (localQueries != null && tenantId > 0L
                    && localQueries.hasQuery(tenantId, device.getDeviceIdentification(), sn)) {
                // 本地同步列表只在聚合器收齐 SumNum 后完成；中间包不能提前完成 Future。
                RecordInfo completed = localQueries.acceptAndGet(tenantId,
                        device.getDeviceIdentification(), root);
                if (completed != null) {
                    publishLocal(device, root, completed);
                }
            } else {
                local = parseLegacy(device.getDeviceIdentification(), root);
                publishLocal(device, root, local);
            }
        } catch (RuntimeException localFailure) {
            log.warn("RecordInfo本地应答解析失败: deviceIdentification={}, error={}",
                    device.getDeviceIdentification(),
                    SensitiveLogSanitizer.sanitize(localFailure.getMessage()));
        }

        // Cascade failures are isolated from MessageSubscribe/playback completion above.
        try {
            forwardCascade(device.getDeviceIdentification(), root);
        } catch (RuntimeException cascadeFailure) {
            log.warn("RecordInfo级联应答暂存失败: deviceIdentification={}, error={}",
                    device.getDeviceIdentification(),
                    SensitiveLogSanitizer.sanitize(cascadeFailure.getMessage()));
        }
    }

    @Override
    public void handForPlatform(RequestEvent evt, VideoPlatformInfo platform, Element root) {
        acknowledgeDevice((SIPRequest) evt.getRequest());
    }

    private void publishLocal(VideoDeviceResultVO device, Element root, RecordInfo recordInfo) {
        if (recordInfo == null) return;
        String deviceId = device.getDeviceIdentification();
        int count = recordInfo.getRecordList() == null ? 0 : recordInfo.getRecordList().size();
        RecordQueryCompletedEventSource source = RecordQueryCompletedEventSource.builder()
                .deviceIdentification(deviceId)
                .channelIdentification(recordInfo.getChannelIdentification())
                .sn(recordInfo.getSn()).recordCount(count).build();
        try {
            playbackEvents.publishRecordQueryCompletedEvent(source);
        } catch (RuntimeException eventFailure) {
            log.warn("RecordInfo本地完成事件发布失败: deviceIdentification={}, sn={}",
                    deviceId, recordInfo.getSn());
        }
        responseHandlers.handMessageEvent(device, root,
                recordInfo.getSumNum() == 0 ? null : recordInfo);
    }

    private void forwardCascade(String deviceId, Element root) {
        String downstreamSn = canonicalPositiveLong(text(root, "SN"), "SN");
        CascadeRecordQuery mapping = cascadeQueries.get(deviceId, downstreamSn);
        if (mapping == null) return;
        RecordInfo strict = parseStrict(mapping, root);
        List<String> itemFingerprints = strict.getRecordList().stream()
                .map(CascadeRecordInfoFingerprint::item).toList();
        String packetFingerprint = CascadeRecordInfoFingerprint.packet(
                strict, itemFingerprints);
        CascadeRecordQueryManager.StageDecision staged = cascadeQueries.stagePacket(
                deviceId, downstreamSn, strict.getSumNum(), packetFingerprint,
                strict, itemFingerprints);
        if (staged.status() == CascadeRecordQueryManager.StageStatus.READY) {
            cascadeDispatch.submit(staged.query(), staged.deliveryId());
        } else if (staged.status() == CascadeRecordQueryManager.StageStatus.CAPACITY_EXCEEDED
                || staged.status()
                == CascadeRecordQueryManager.StageStatus.DELIVERY_LIMIT_EXCEEDED) {
            log.warn("RecordInfo级联generation容量终止: deviceIdentification={}, sn={}, status={}",
                    deviceId, downstreamSn, staged.status());
            if (staged.query() != null && !cascadeQueries.remove(staged.query())) {
                log.warn("RecordInfo级联generation容量终止待TTL: deviceIdentification={}, sn={}",
                        deviceId, downstreamSn);
            }
        } else if (staged.status() == CascadeRecordQueryManager.StageStatus.SUM_NUM_CONFLICT
                || staged.status() == CascadeRecordQueryManager.StageStatus.ITEM_COUNT_CONFLICT) {
            log.warn("RecordInfo级联包拒绝: deviceIdentification={}, sn={}, status={}",
                    deviceId, downstreamSn, staged.status());
        }
    }

    private RecordInfo parseStrict(CascadeRecordQuery mapping, Element root) {
        if (root == null || !"Response".equals(root.getName())) {
            throw new IllegalArgumentException("RecordInfo root is not Response");
        }
        if (!CMD_TYPE.equals(exactText(root, "CmdType"))) {
            throw new IllegalArgumentException("invalid CmdType");
        }
        String sn = canonicalPositiveLong(exactText(root, "SN"), "SN");
        if (!Objects.equals(sn, mapping.getDownstreamSn())) {
            throw new IllegalArgumentException("RecordInfo SN does not match mapping");
        }
        String channel = required(exactText(root, "DeviceID"), "DeviceID");
        if (!Objects.equals(channel, mapping.getDownstreamChannelId())) {
            throw new IllegalArgumentException("RecordInfo root DeviceID does not match channel");
        }
        int sumNum = canonicalNonNegativeInt(exactText(root, "SumNum"), "SumNum");
        List<Element> recordLists = root.elements("RecordList");
        if (recordLists.size() != 1) {
            throw new IllegalArgumentException("RecordList must occur exactly once");
        }
        Element list = recordLists.getFirst();
        List<Element> children = list.elements();
        if (list.attributeCount() != 1 || list.attribute("Num") == null) {
            throw new IllegalArgumentException("RecordList must contain only Num attribute");
        }
        int declaredNum = canonicalNonNegativeInt(list.attributeValue("Num"), "RecordList Num");
        if (declaredNum != children.size()) {
            throw new IllegalArgumentException("RecordList Num does not match Item count");
        }
        List<RecordInfo.RecordItem> items = new ArrayList<>(children.size());
        for (Element child : children) {
            if (!"Item".equals(child.getName())) {
                throw new IllegalArgumentException("RecordList contains non-Item element");
            }
            String itemDevice = required(exactText(child, "DeviceID"), "Item DeviceID");
            if (!Objects.equals(itemDevice, mapping.getDownstreamChannelId())) {
                throw new IllegalArgumentException("RecordInfo item DeviceID does not match channel");
            }
            String secrecyText = exactText(child, "Secrecy");
            if (!"0".equals(secrecyText) && !"1".equals(secrecyText)) {
                throw new IllegalArgumentException("invalid Secrecy");
            }
            int secrecy = secrecyText.charAt(0) - '0';
            Long fileSize = null;
            String fileSizeText = optionalExactText(child, "FileSize");
            if (fileSizeText != null) {
                fileSize = canonicalNonNegativeLong(fileSizeText, "FileSize");
            }
            String startText = exactText(child, "StartTime");
            String endText = exactText(child, "EndTime");
            LocalDateTime start = parseTime(startText, "StartTime");
            LocalDateTime end = parseTime(endText, "EndTime");
            if (!start.isBefore(end)) throw new IllegalArgumentException("invalid item time range");
            String type = exactText(child, "Type");
            if (!TYPES.contains(type)) throw new IllegalArgumentException("invalid Type");
            items.add(RecordInfo.RecordItem.builder().deviceIdentification(itemDevice)
                    .name(optionalExactText(child, "Name"))
                    .filePath(optionalExactText(child, "FilePath"))
                    .address(optionalExactText(child, "Address"))
                    .startTime(startText).endTime(endText)
                    .secrecy(secrecy).type(type)
                    .recorderId(optionalExactText(child, "RecorderID"))
                    .fileSize(fileSize).build());
        }
        if (sumNum == 0 && !items.isEmpty() || sumNum > 0 && items.isEmpty()
                || items.size() > sumNum) {
            throw new IllegalArgumentException("RecordInfo SumNum/packet cardinality is invalid");
        }
        return RecordInfo.builder().deviceIdentification(mapping.getDownstreamDeviceId())
                .channelIdentification(channel).sn(sn).sumNum(sumNum)
                .recordList(List.copyOf(items)).build();
    }

    private RecordInfo parseLegacy(String deviceId, Element root) {
        String sn = text(root, "SN");
        String channel = text(root, "DeviceID");
        int sumNum = parseInt(text(root, "SumNum"), 0);
        List<RecordInfo.RecordItem> items = new ArrayList<>();
        Element list = root == null ? null : root.element("RecordList");
        if (list != null) {
            Iterator<Element> iterator = list.elementIterator();
            while (iterator.hasNext()) {
                Element item = iterator.next();
                String itemDevice = text(item, "DeviceID");
                if (itemDevice == null) continue;
                items.add(RecordInfo.RecordItem.builder().deviceIdentification(itemDevice)
                        .name(text(item, "Name")).filePath(text(item, "FilePath"))
                        .address(text(item, "Address")).startTime(text(item, "StartTime"))
                        .endTime(text(item, "EndTime"))
                        .secrecy(parseNullableInt(text(item, "Secrecy")))
                        .type(text(item, "Type")).recorderId(text(item, "RecorderID"))
                        .fileSize(parseNullableLong(text(item, "FileSize"))).build());
            }
        }
        return RecordInfo.builder().deviceIdentification(deviceId)
                .channelIdentification(channel).sn(sn).sumNum(sumNum)
                .recordList(List.copyOf(items)).build();
    }

    private void acknowledgeDevice(SIPRequest request) {
        try {
            responseAck(request, Response.OK);
        } catch (SipException | InvalidArgumentException | ParseException failure) {
            log.warn("RecordInfo设备SIP 200发送失败: error={}",
                    SensitiveLogSanitizer.sanitize(failure.getMessage()));
        }
    }

    private String text(Element root, String name) {
        return root == null ? null : XmlUtil.getText(root, name);
    }

    private String required(String value, String name) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException(name + " is blank");
        return value;
    }

    private String exactText(Element parent, String name) {
        List<Element> matches = parent.elements(name);
        if (matches.size() != 1) {
            throw new IllegalArgumentException(name + " must occur exactly once");
        }
        return matches.getFirst().getText();
    }

    private String optionalExactText(Element parent, String name) {
        List<Element> matches = parent.elements(name);
        if (matches.size() > 1) {
            throw new IllegalArgumentException(name + " occurs more than once");
        }
        return matches.isEmpty() ? null : matches.getFirst().getText();
    }

    private LocalDateTime parseTime(String value, String name) {
        try {
            return LocalDateTime.parse(required(value, name), WIRE_TIME);
        } catch (DateTimeParseException invalid) {
            throw new IllegalArgumentException("invalid " + name, invalid);
        }
    }

    private String canonicalPositiveLong(String value, String name) {
        String result = required(value, name);
        if (result.length() > 19 || result.charAt(0) < '1' || result.charAt(0) > '9') {
            throw new IllegalArgumentException("invalid " + name);
        }
        asciiDigits(result, name);
        Long.parseLong(result);
        return result;
    }

    private int canonicalNonNegativeInt(String value, String name) {
        String result = required(value, name);
        if (result.length() > 1 && result.charAt(0) == '0') {
            throw new IllegalArgumentException("non-canonical " + name);
        }
        asciiDigits(result, name);
        try {
            return Integer.parseInt(result);
        } catch (NumberFormatException invalid) {
            throw new IllegalArgumentException("invalid " + name, invalid);
        }
    }

    private long canonicalNonNegativeLong(String value, String name) {
        String result = required(value, name);
        if (result.length() > 1 && result.charAt(0) == '0') {
            throw new IllegalArgumentException("non-canonical " + name);
        }
        asciiDigits(result, name);
        try {
            return Long.parseLong(result);
        } catch (NumberFormatException invalid) {
            throw new IllegalArgumentException("invalid " + name, invalid);
        }
    }

    private void asciiDigits(String value, String name) {
        for (int index = 0; index < value.length(); index++) {
            if (value.charAt(index) < '0' || value.charAt(index) > '9') {
                throw new IllegalArgumentException("invalid " + name);
            }
        }
    }

    private int parseInt(String value, int fallback) {
        try {
            return value == null ? fallback : Integer.parseInt(value.trim());
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    private Integer parseNullableInt(String value) {
        try {
            return StrUtil.isBlank(value) ? null : Integer.parseInt(value.trim());
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private Long parseNullableLong(String value) {
        try {
            return StrUtil.isBlank(value) ? null : Long.parseLong(value.trim());
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

}
