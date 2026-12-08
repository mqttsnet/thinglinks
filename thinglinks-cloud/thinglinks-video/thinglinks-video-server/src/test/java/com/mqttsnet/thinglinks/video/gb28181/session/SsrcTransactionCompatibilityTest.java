package com.mqttsnet.thinglinks.video.gb28181.session;

import com.alibaba.fastjson2.JSON;
import com.mqttsnet.thinglinks.video.dto.gb28181.sip.SsrcTransaction;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class SsrcTransactionCompatibilityTest {

    @Test
    void legacySerializedTransactionKeepsPlatformSsrcAndHasNullDeviceSsrc() {
        String legacyJson = "{\"deviceIdentification\":\"synthetic-device\","
                + "\"callId\":\"synthetic-call\",\"stream\":\"0123400001\","
                + "\"ssrc\":\"0123400001\"}";

        SsrcTransaction transaction = JSON.parseObject(legacyJson, SsrcTransaction.class);

        assertEquals("0123400001", transaction.getSsrc());
        assertEquals("0123400001", transaction.getStream());
        assertNull(transaction.getDeviceSsrc());
    }

    @Test
    void roundTripKeepsPlatformAndDeviceSsrcAsSeparateFields() {
        SsrcTransaction transaction = new SsrcTransaction();
        transaction.setStream("0123400001");
        transaction.setSsrc("0123400001");
        transaction.setDeviceSsrc("9123400001");

        SsrcTransaction restored = JSON.parseObject(JSON.toJSONString(transaction), SsrcTransaction.class);

        assertEquals("0123400001", restored.getStream());
        assertEquals("0123400001", restored.getSsrc());
        assertEquals("9123400001", restored.getDeviceSsrc());
    }
}
