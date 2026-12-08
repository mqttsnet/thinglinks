package com.mqttsnet.thinglinks.video.gb28181.service.cascade;

import com.mqttsnet.thinglinks.video.dto.gb28181.record.RecordInfo;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;

/** Versioned canonical SHA-256 fingerprints for durable RecordInfo packet/item deduplication. */
public final class CascadeRecordInfoFingerprint {

    private CascadeRecordInfoFingerprint() {
    }

    public static String item(RecordInfo.RecordItem item) {
        if (item == null) throw new IllegalArgumentException("record item is null");
        CanonicalDigest digest = new CanonicalDigest("record-item-v1");
        digest.field(item.getDeviceIdentification());
        digest.field(item.getName());
        digest.field(item.getFilePath());
        digest.field(item.getAddress());
        digest.field(item.getStartTime());
        digest.field(item.getEndTime());
        digest.field(item.getSecrecy());
        digest.field(item.getType());
        digest.field(item.getRecorderId());
        digest.field(item.getFileSize());
        return digest.hex();
    }

    public static String packet(RecordInfo packet, List<String> orderedItemFingerprints) {
        if (packet == null || orderedItemFingerprints == null) {
            throw new IllegalArgumentException("record packet fingerprint input is null");
        }
        CanonicalDigest digest = new CanonicalDigest("record-packet-v1");
        digest.field(packet.getSn());
        digest.field(packet.getChannelIdentification());
        digest.field(packet.getSumNum());
        digest.field(orderedItemFingerprints.size());
        orderedItemFingerprints.forEach(digest::field);
        return digest.hex();
    }

    private static final class CanonicalDigest {
        private final MessageDigest digest;

        private CanonicalDigest(String schema) {
            try {
                digest = MessageDigest.getInstance("SHA-256");
            } catch (NoSuchAlgorithmException impossible) {
                throw new IllegalStateException("SHA-256 unavailable", impossible);
            }
            field(schema);
        }

        private void field(Object value) {
            if (value == null) {
                digest.update((byte) 0);
                return;
            }
            byte[] bytes = String.valueOf(value).getBytes(StandardCharsets.UTF_8);
            digest.update((byte) 1);
            digest.update(ByteBuffer.allocate(Integer.BYTES).putInt(bytes.length).array());
            digest.update(bytes);
        }

        private String hex() {
            return HexFormat.of().formatHex(digest.digest());
        }
    }
}
