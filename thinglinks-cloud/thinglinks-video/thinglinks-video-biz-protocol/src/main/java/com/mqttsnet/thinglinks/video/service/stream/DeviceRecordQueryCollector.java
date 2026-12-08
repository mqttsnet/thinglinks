package com.mqttsnet.thinglinks.video.service.stream;

import com.mqttsnet.thinglinks.video.dto.gb28181.record.RecordInfo;
import org.dom4j.Element;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Bounded in-process collector for a GB28181 device RecordInfo response.
 *
 * <p>A GB device may split one response over several MESSAGE packets.  The
 * command SN, tenant, device and requested channel are kept together so a
 * packet for another channel cannot be folded into this query.  This class is
 * deliberately local to one signalling process; it is not a replacement for
 * a durable or cross-process query registry.</p>
 */
@Component
public class DeviceRecordQueryCollector {

    public static final int MAX_ACTIVE_QUERIES = 128;
    public static final int MAX_ITEMS = 10_000;
    public static final long MAX_PACKET_CHARS = 4L * 1024L * 1024L;
    public static final int MAX_FIELD_LENGTH = 4_096;
    private static final long MIN_TOMBSTONE_TTL_MS = 30_000L;
    private static final DateTimeFormatter WIRE_TIME = new DateTimeFormatterBuilder()
            .appendPattern("uuuu-MM-dd'T'HH:mm:ss")
            .toFormatter(Locale.ROOT)
            .withResolverStyle(ResolverStyle.STRICT);
    private static final Set<String> ITEM_TYPES = Set.of("all", "time", "alarm", "manual");
    private static final Set<String> RESPONSE_FIELDS = Set.of(
            "CmdType", "SN", "DeviceID", "Result", "SumNum", "RecordList");
    private static final Set<String> ITEM_FIELDS = Set.of(
            "DeviceID", "Name", "FilePath", "Address", "StartTime", "EndTime",
            "Secrecy", "Type", "RecorderID", "FileSize");
    private static final ScheduledExecutorService TIMEOUTS =
            Executors.newSingleThreadScheduledExecutor(runnable -> {
                Thread thread = new Thread(runnable, "video-record-query-timeout");
                thread.setDaemon(true);
                return thread;
            });

    private final Map<QueryKey, Entry> active = new ConcurrentHashMap<>();
    /** Blocks a late packet from matching an immediately reused SN. */
    private final Map<QueryKey, Long> tombstones = new ConcurrentHashMap<>();

    /** Register a query before the SIP MESSAGE is sent. */
    public CompletableFuture<RecordInfo> register(long tenantId, String deviceId,
                                                    String channelId, String sn,
                                                    long timeoutMs) {
        validateIdentity(tenantId, deviceId, channelId);
        String canonicalSn = positiveDecimal(sn, "SN");
        if (timeoutMs <= 0) {
            throw new IllegalArgumentException("timeoutMs must be positive");
        }
        QueryKey key = new QueryKey(tenantId, deviceId, canonicalSn);
        CompletableFuture<RecordInfo> future = new CompletableFuture<>();
        Entry entry = new Entry(key, channelId, future);
        Entry previous;
        synchronized (active) {
            long now = System.currentTimeMillis();
            purgeTombstones(now);
            Long blockedUntil = tombstones.get(key);
            if (blockedUntil != null && blockedUntil > now) {
                throw new IllegalStateException("RecordInfo query SN is still cooling down");
            }
            if (active.size() >= MAX_ACTIVE_QUERIES) {
                throw new IllegalStateException("RecordInfo query collector is full");
            }
            previous = active.putIfAbsent(key, entry);
        }
        if (previous != null) {
            throw new IllegalStateException("RecordInfo query already registered");
        }
        entry.timeout = TIMEOUTS.schedule(() -> fail(key, entry,
                new TimeoutException("RecordInfo query timed out")), timeoutMs, TimeUnit.MILLISECONDS);
        future.whenComplete((ignored, ignoredError) -> {
            active.remove(key, entry);
            ScheduledFuture<?> timeout = entry.timeout;
            if (timeout != null) {
                timeout.cancel(false);
            }
        });
        return future;
    }

    /**
     * Accept a device packet.  {@code true} means an active query was found,
     * including a packet that terminated it with a validation error.
     */
    public boolean accept(long tenantId, String deviceId, Element root) {
        ParsedEnvelope envelope = routeEnvelope(root);
        if (envelope == null) {
            return false;
        }
        QueryKey key = new QueryKey(tenantId, deviceId, envelope.sn());
        Entry entry = active.get(key);
        if (entry == null) {
            return false;
        }
        process(key, entry, root);
        return true;
    }

    /**
     * Accept a packet and return the aggregate only for the packet that
     * completes the query.  {@code null} means unknown, still incomplete, or
     * a packet that failed validation (the returned future is exceptional in
     * the latter case).
     */
    public RecordInfo acceptAndGet(long tenantId, String deviceId, Element root) {
        ParsedEnvelope envelope = routeEnvelope(root);
        if (envelope == null) {
            return null;
        }
        QueryKey key = new QueryKey(tenantId, deviceId, envelope.sn());
        Entry entry = active.get(key);
        if (entry == null) {
            return null;
        }
        return process(key, entry, root);
    }

    /** Return the currently active future, or {@code null} if the query is absent. */
    public CompletableFuture<RecordInfo> future(long tenantId, String deviceId, String sn) {
        if (deviceId == null || sn == null) {
            return null;
        }
        Entry entry = active.get(new QueryKey(tenantId, deviceId, sn));
        return entry == null ? null : entry.future;
    }

    public boolean hasQuery(long tenantId, String deviceId, String sn) {
        return sn != null && active.containsKey(new QueryKey(tenantId, deviceId, sn));
    }

    /** Cancel a query and complete its future as cancelled. */
    public void cancel(long tenantId, String deviceId, String sn) {
        if (sn == null) {
            return;
        }
        QueryKey key = new QueryKey(tenantId, deviceId, sn);
        Entry entry = active.remove(key);
        if (entry == null) {
            return;
        }
        markTombstone(key);
        ScheduledFuture<?> timeout = entry.timeout;
        if (timeout != null) {
            timeout.cancel(false);
        }
        entry.future.cancel(false);
    }

    private void purgeTombstones(long now) {
        tombstones.entrySet().removeIf(entry -> entry.getValue() <= now);
    }

    private void markTombstone(QueryKey key) {
        long expiresAt = System.currentTimeMillis() + MIN_TOMBSTONE_TTL_MS;
        tombstones.put(key, expiresAt);
        TIMEOUTS.schedule(() -> tombstones.remove(key, expiresAt),
                MIN_TOMBSTONE_TTL_MS, TimeUnit.MILLISECONDS);
    }

    public int size() {
        return active.size();
    }

    private RecordInfo process(QueryKey key, Entry entry, Element root) {
        synchronized (entry) {
            if (entry.future.isDone()) {
                return null;
            }
            try {
                Packet packet = parse(root, entry.channelId);
                if (entry.sumNum == null) {
                    entry.sumNum = packet.sumNum();
                } else if (entry.sumNum != packet.sumNum()) {
                    throw invalid("SumNum changed within one query");
                }
                if (entry.packetChars + packet.xmlChars() > MAX_PACKET_CHARS) {
                    throw invalid("RecordInfo query exceeds character limit");
                }
                entry.packetChars += packet.xmlChars();
                for (RecordInfo.RecordItem item : packet.items()) {
                    String identity = itemIdentity(item);
                    RecordInfo.RecordItem previous = entry.items.putIfAbsent(identity, item);
                    if (previous != null && !previous.equals(item)) {
                        throw invalid("RecordInfo item metadata conflicts for stable identity");
                    }
                }
                if (entry.items.size() > MAX_ITEMS) {
                    throw invalid("RecordInfo query exceeds item limit");
                }
                if (entry.sumNum == 0) {
                    return complete(key, entry, key.deviceId(), packet.channelId(), packet.sn());
                }
                if (entry.items.size() < entry.sumNum) {
                    return null;
                }
                if (entry.items.size() > entry.sumNum) {
                    throw invalid("RecordInfo item count exceeds SumNum");
                }
                return complete(key, entry, key.deviceId(), packet.channelId(), packet.sn());
            } catch (RuntimeException failure) {
                fail(key, entry, failure);
                return null;
            }
        }
    }

    private RecordInfo complete(QueryKey key, Entry entry, String deviceId,
                                String channelId, String sn) {
        List<RecordInfo.RecordItem> items = List.copyOf(entry.items.values());
        RecordInfo result = RecordInfo.builder().deviceIdentification(deviceId)
                .channelIdentification(channelId).sn(sn).sumNum(entry.sumNum)
                .recordList(items).build();
        if (active.remove(key, entry)) {
            markTombstone(key);
            ScheduledFuture<?> timeout = entry.timeout;
            if (timeout != null) {
                timeout.cancel(false);
            }
            entry.future.complete(result);
        }
        return result;
    }

    private void fail(QueryKey key, Entry entry, Throwable failure) {
        synchronized (entry) {
            if (entry.future.isDone()) {
                return;
            }
            if (active.remove(key, entry)) {
                markTombstone(key);
                ScheduledFuture<?> timeout = entry.timeout;
                if (timeout != null) {
                    timeout.cancel(false);
                }
                entry.future.completeExceptionally(failure);
            }
        }
    }

    private Packet parse(Element root, String expectedChannel) {
        if (root == null || !"Response".equals(root.getName())) {
            throw invalid("RecordInfo root is not Response");
        }
        rejectUnknown(root, RESPONSE_FIELDS, "Response");
        String cmdType = required(exactText(root, "CmdType"), "CmdType");
        if (!"RecordInfo".equals(cmdType)) {
            throw invalid("invalid CmdType");
        }
        String sn = positiveDecimal(exactText(root, "SN"), "SN");
        String channel = required(exactText(root, "DeviceID"), "DeviceID");
        if (!Objects.equals(channel, expectedChannel)) {
            throw invalid("RecordInfo channel does not match query");
        }
        String result = optionalExactText(root, "Result");
        if (result != null && !"OK".equals(result)) {
            throw invalid("RecordInfo result is not OK");
        }
        int sumNum = nonNegativeInt(exactText(root, "SumNum"), "SumNum");
        Element list = exactElement(root, "RecordList");
        if (list.attributeCount() != 1 || list.attribute("Num") == null) {
            throw invalid("RecordList must contain exactly Num attribute");
        }
        int declaredNum = nonNegativeInt(list.attributeValue("Num"), "RecordList Num");
        List<Element> children = list.elements();
        if (declaredNum != children.size()) {
            throw invalid("RecordList Num does not match Item count");
        }
        if (declaredNum > MAX_ITEMS || sumNum > MAX_ITEMS) {
            throw invalid("RecordInfo item limit exceeded");
        }
        if (sumNum == 0 && declaredNum != 0) {
            throw invalid("SumNum=0 must have an empty RecordList");
        }
        if (sumNum > 0 && declaredNum == 0) {
            throw invalid("positive SumNum cannot have an empty packet");
        }
        List<RecordInfo.RecordItem> items = new ArrayList<>(children.size());
        for (Element child : children) {
            if (!"Item".equals(child.getName())) {
                throw invalid("RecordList contains a non-Item element");
            }
            items.add(parseItem(child, channel));
        }
        long chars = root.asXML().length();
        if (chars > MAX_PACKET_CHARS) {
            throw invalid("RecordInfo packet exceeds character limit");
        }
        return new Packet(sn, channel, sumNum, List.copyOf(items), chars);
    }

    private RecordInfo.RecordItem parseItem(Element item, String expectedChannel) {
        rejectUnknown(item, ITEM_FIELDS, "Item");
        String deviceId = required(exactText(item, "DeviceID"), "Item DeviceID");
        if (!Objects.equals(expectedChannel, deviceId)) {
            throw invalid("RecordInfo item channel does not match query");
        }
        String name = optionalExactText(item, "Name");
        String filePath = optionalExactText(item, "FilePath");
        String address = optionalExactText(item, "Address");
        String start = required(exactText(item, "StartTime"), "StartTime");
        String end = required(exactText(item, "EndTime"), "EndTime");
        LocalDateTime startTime = parseTime(start, "StartTime");
        LocalDateTime endTime = parseTime(end, "EndTime");
        if (!startTime.isBefore(endTime)) {
            throw invalid("RecordInfo item time range is invalid");
        }
        String secrecyText = exactText(item, "Secrecy");
        if (!"0".equals(secrecyText) && !"1".equals(secrecyText)) {
            throw invalid("invalid Secrecy");
        }
        String type = required(exactText(item, "Type"), "Type");
        if (!ITEM_TYPES.contains(type)) {
            throw invalid("invalid Type");
        }
        String recorderId = optionalExactText(item, "RecorderID");
        Long fileSize = null;
        String fileSizeText = optionalExactText(item, "FileSize");
        if (fileSizeText != null) {
            fileSize = nonNegativeLong(fileSizeText, "FileSize");
        }
        return RecordInfo.RecordItem.builder().deviceIdentification(deviceId)
                .name(name).filePath(filePath).address(address).startTime(start)
                .endTime(end).secrecy(Integer.parseInt(secrecyText)).type(type)
                .recorderId(recorderId).fileSize(fileSize).build();
    }

    private ParsedEnvelope routeEnvelope(Element root) {
        if (root == null || !"Response".equals(root.getName())) {
            return null;
        }
        List<Element> sns = root.elements("SN");
        if (sns.size() != 1) {
            return null;
        }
        try {
            return new ParsedEnvelope(positiveDecimal(sns.getFirst().getText(), "SN"));
        } catch (RuntimeException invalid) {
            return null;
        }
    }

    private void rejectUnknown(Element parent, Set<String> allowed, String name) {
        for (Element child : parent.elements()) {
            if (!allowed.contains(child.getName())) {
                throw invalid(name + " contains unexpected element " + child.getName());
            }
        }
    }

    private String exactText(Element parent, String name) {
        List<Element> matches = parent.elements(name);
        if (matches.size() != 1) {
            throw invalid(name + " must occur exactly once");
        }
        return bounded(matches.getFirst().getText(), name);
    }

    private String optionalExactText(Element parent, String name) {
        List<Element> matches = parent.elements(name);
        if (matches.size() > 1) {
            throw invalid(name + " occurs more than once");
        }
        return matches.isEmpty() ? null : bounded(matches.getFirst().getText(), name);
    }

    private Element exactElement(Element parent, String name) {
        List<Element> matches = parent.elements(name);
        if (matches.size() != 1) {
            throw invalid(name + " must occur exactly once");
        }
        return matches.getFirst();
    }

    private String required(String value, String name) {
        if (value == null || value.isBlank()) {
            throw invalid(name + " is blank");
        }
        return value;
    }

    private String bounded(String value, String name) {
        if (value != null && value.length() > MAX_FIELD_LENGTH) {
            throw invalid(name + " exceeds field length limit");
        }
        return value;
    }

    private String positiveDecimal(String value, String name) {
        String text = required(value, name);
        if (text.length() > 19 || (text.length() > 1 && text.charAt(0) == '0')) {
            throw invalid("invalid " + name);
        }
        for (int index = 0; index < text.length(); index++) {
            if (!Character.isDigit(text.charAt(index))) {
                throw invalid("invalid " + name);
            }
        }
        try {
            if (Long.parseLong(text) <= 0) {
                throw invalid("invalid " + name);
            }
        } catch (NumberFormatException overflow) {
            throw invalid("invalid " + name);
        }
        return text;
    }

    private int nonNegativeInt(String value, String name) {
        String text = required(value, name);
        if (text.length() > 1 && text.charAt(0) == '0') {
            throw invalid("invalid " + name);
        }
        for (int index = 0; index < text.length(); index++) {
            if (!Character.isDigit(text.charAt(index))) {
                throw invalid("invalid " + name);
            }
        }
        try {
            int parsed = Integer.parseInt(text);
            if (parsed < 0) throw invalid("invalid " + name);
            return parsed;
        } catch (NumberFormatException overflow) {
            throw invalid("invalid " + name);
        }
    }

    private long nonNegativeLong(String value, String name) {
        String text = required(value, name);
        if (text.length() > 1 && text.charAt(0) == '0') {
            throw invalid("invalid " + name);
        }
        for (int index = 0; index < text.length(); index++) {
            if (!Character.isDigit(text.charAt(index))) {
                throw invalid("invalid " + name);
            }
        }
        try {
            long parsed = Long.parseLong(text);
            if (parsed < 0) throw invalid("invalid " + name);
            return parsed;
        } catch (NumberFormatException overflow) {
            throw invalid("invalid " + name);
        }
    }

    private LocalDateTime parseTime(String value, String name) {
        try {
            return LocalDateTime.parse(value, WIRE_TIME);
        } catch (DateTimeParseException invalid) {
            throw invalid("invalid " + name);
        }
    }

    private String itemIdentity(RecordInfo.RecordItem item) {
        // GB28181 has no record-item identifier.  Channel + interval + type is
        // the stable semantic identity; every other field is metadata and is
        // checked for conflicts when a duplicate arrives.
        return lengthPrefix(item.getDeviceIdentification())
                + lengthPrefix(item.getStartTime())
                + lengthPrefix(item.getEndTime())
                + lengthPrefix(item.getType());
    }

    private String lengthPrefix(Object value) {
        if (value == null) return "-";
        String text = String.valueOf(value);
        return text.length() + ":" + text;
    }

    private void validateIdentity(long tenantId, String deviceId, String channelId) {
        if (tenantId <= 0) throw new IllegalArgumentException("tenantId must be positive");
        bounded(required(deviceId, "deviceId"), "deviceId");
        bounded(required(channelId, "channelId"), "channelId");
    }

    private IllegalArgumentException invalid(String message) {
        return new IllegalArgumentException(message);
    }

    private record QueryKey(long tenantId, String deviceId, String sn) { }

    private record ParsedEnvelope(String sn) { }

    private record Packet(String sn, String channelId, int sumNum,
                          List<RecordInfo.RecordItem> items, long xmlChars) { }

    private static final class Entry {
        private final QueryKey key;
        private final String channelId;
        private final CompletableFuture<RecordInfo> future;
        private final Map<String, RecordInfo.RecordItem> items = new LinkedHashMap<>();
        private long packetChars;
        private Integer sumNum;
        private ScheduledFuture<?> timeout;

        private Entry(QueryKey key, String channelId, CompletableFuture<RecordInfo> future) {
            this.key = key;
            this.channelId = channelId;
            this.future = future;
        }
    }
}
