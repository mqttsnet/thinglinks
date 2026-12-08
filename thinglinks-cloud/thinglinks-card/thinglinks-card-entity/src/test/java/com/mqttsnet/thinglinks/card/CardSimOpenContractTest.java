package com.mqttsnet.thinglinks.card;

import com.mqttsnet.thinglinks.card.entity.auto.IotCardAuthToken;
import com.mqttsnet.thinglinks.card.enumeration.OperatorTypeEnum;
import com.mqttsnet.thinglinks.card.vo.param.CardSimOpenApiParam;
import com.mqttsnet.thinglinks.card.vo.result.CardSimOpenResultVO;
import jakarta.validation.Validation;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CardSimOpenContractTest {
    @Test
    void responseKeepsCardAndCarrierResultFields() {
        var source = IotCardAuthToken.builder().cardId(70L).cardNum("card").iccid("iccid").imsi("imsi")
                .apnName("apn").channelName("channel").supportId(OperatorTypeEnum.CHINA_MOBILE)
                .requestType("card-info").resultObjct(Map.of("state", "enabled"))
                .resultMap(new IotCardAuthToken.ResultMap("ok", "done", "record"))
                .apikey("internal").token("internal").sign("internal").keyParameterJson("internal")
                .headerParameters(Map.of("internal", "value")).build();
        var result = CardSimOpenResultVO.from(source);
        var json = new ObjectMapper().valueToTree(result);
        assertEquals(Set.of("cardId", "cardNum", "iccid", "imsi", "apnName", "channelName", "supportId",
                "requestType", "resultObjct", "resultMap"), Set.copyOf(json.propertyNames()));
        assertEquals("enabled", json.get("resultObjct").get("state").asString());
        assertEquals("record", json.get("resultMap").get("result").asString());
        assertEquals("card", result.cardNum());
        assertEquals(OperatorTypeEnum.CHINA_MOBILE, result.supportId());
    }

    @Test
    void cardIdentityIsRequiredAndLegacyTenantFieldRemainsOptional() {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            var validator = factory.getValidator();
            assertTrue(validator.validate(CardSimOpenApiParam.builder().iccid("iccid").build()).isEmpty());
            assertTrue(validator.validate(CardSimOpenApiParam.builder()
                    .tenantId("34").cardNumber("card").build()).isEmpty());
            var empty = validator.validate(CardSimOpenApiParam.builder().tenantId("34").iccid(" ").build());
            assertEquals(Set.of("iccid", "cardNumber"), empty.stream()
                    .map(violation -> violation.getPropertyPath().toString()).collect(Collectors.toSet()));
        }
    }
}
