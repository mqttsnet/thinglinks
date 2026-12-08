package com.mqttsnet.thinglinks.card.vo.result;

import com.mqttsnet.thinglinks.card.entity.auto.IotCardAuthToken;
import com.mqttsnet.thinglinks.card.enumeration.OperatorTypeEnum;

/** 物联卡业务结果。保留既有业务字段名，运营商请求凭据只在服务端使用。 */
public record CardSimOpenResultVO(Long cardId, String cardNum, String iccid, String imsi,
                                  String apnName, String channelName, OperatorTypeEnum supportId,
                                  String requestType, Object resultObjct, IotCardAuthToken.ResultMap resultMap) {
    public static CardSimOpenResultVO from(IotCardAuthToken result) {
        return new CardSimOpenResultVO(result.getCardId(), result.getCardNum(), result.getIccid(),
                result.getImsi(), result.getApnName(), result.getChannelName(), result.getSupportId(),
                result.getRequestType(), result.getResultObjct(), result.getResultMap());
    }
}
