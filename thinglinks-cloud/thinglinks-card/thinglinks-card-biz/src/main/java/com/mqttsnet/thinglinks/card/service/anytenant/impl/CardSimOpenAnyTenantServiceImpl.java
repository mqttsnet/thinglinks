package com.mqttsnet.thinglinks.card.service.anytenant.impl;

import cn.hutool.core.collection.CollUtil;
import com.baomidou.dynamic.datasource.annotation.DS;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.card.abstrac.AbstractCard;
import com.mqttsnet.thinglinks.card.entity.auto.IotCardAuthToken;
import com.mqttsnet.thinglinks.card.vo.result.CardSimOpenResultVO;
import com.mqttsnet.thinglinks.card.entity.channel.CardChannelInfo;
import com.mqttsnet.thinglinks.card.enumeration.OperatorTypeEnum;
import com.mqttsnet.thinglinks.card.service.anytenant.CardSimOpenAnyTenantService;
import com.mqttsnet.thinglinks.card.service.channel.CardChannelInfoService;
import com.mqttsnet.thinglinks.card.service.sim.CardSimInfoService;
import com.mqttsnet.thinglinks.card.supports.DefaultSupportManager;
import com.mqttsnet.thinglinks.card.utils.chinamobile.RequestType;
import com.mqttsnet.thinglinks.card.vo.param.CardSimOpenApiParam;
import com.mqttsnet.thinglinks.card.vo.query.sim.CardSimInfoPageQuery;
import com.mqttsnet.thinglinks.card.vo.result.sim.CardSimInfoResultVO;
import com.mqttsnet.thinglinks.common.constant.DsConstant;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * 对外提供API调用,逻辑控制
 *
 * @Author: shisen
 * @Date: 2024/06/28 20:37
 */
@DS(DsConstant.BASE_TENANT)
@Slf4j
@RequiredArgsConstructor
@Service
public class CardSimOpenAnyTenantServiceImpl implements CardSimOpenAnyTenantService {

    private final CardSimInfoService cardSimInfoService;
    private final CardChannelInfoService cardChannelInfoService;
    private final DefaultSupportManager defaultSupportManager;


    protected CardSimOpenApiParam cardIsExist(CardSimOpenApiParam param) {
        String cardNumber = normalizeIdentifier(param.getCardNumber(), 22);
        String iccid = normalizeIdentifier(param.getIccid(), 30);
        if (cardNumber == null && iccid == null) {
            throw new BizException("卡号信息错误，请检查MSISDN、ICCID、IMSI是否正确");
        }
        param.setCardNumber(cardNumber);
        param.setIccid(iccid);
        return param;
    }

    private static String normalizeIdentifier(String value, int legacyLength) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String normalized = value.strip();
        int suffix = normalized.indexOf('_');
        if (normalized.length() >= legacyLength && suffix >= 0) {
            normalized = normalized.substring(0, suffix).strip();
            if (normalized.isEmpty()) {
                throw new BizException("卡标识缺少有效前缀");
            }
        }
        return normalized;
    }

    private IotCardAuthToken getPlatformToken(CardSimOpenApiParam cardSimOpenApiParam) throws IOException {
        CardSimInfoPageQuery cardSimInfoPageQuery = new CardSimInfoPageQuery();
        cardSimInfoPageQuery.setIccid(cardSimOpenApiParam.getIccid());
        cardSimInfoPageQuery.setCardNumber(cardSimOpenApiParam.getCardNumber());
        List<CardSimInfoResultVO> cardSimInfoResultVOList = cardSimInfoService.getCardSimInfoResultVOList(cardSimInfoPageQuery);

        if (CollUtil.isEmpty(cardSimInfoResultVOList)) {
            throw new BizException("未匹配到正确的SIM卡信息");
        }

        CardSimInfoResultVO cardSimInfoResultVO = cardSimInfoResultVOList.get(0);

        CardChannelInfo channelInfo = cardChannelInfoService.getSuperManager().getById(cardSimInfoResultVO.getChannelId());
        if (Objects.isNull(channelInfo)) {
            log.warn("未查询到此卡绑定的运营商渠道 channelId:{}", cardSimInfoResultVO.getChannelId());
            throw new BizException("未查询到此卡绑定的运营商渠道");
        }
        IotCardAuthToken iotToken = authenticateAndRetrieveToken(cardSimInfoResultVO, channelInfo);
        if (iotToken == null) {
            log.error("卡源加载失败: {}", channelInfo.getChannelName());
            throw new BizException("查询结果为空");
        }
        return iotToken;
    }


    private IotCardAuthToken authenticateAndRetrieveToken(CardSimInfoResultVO cardSimInfoResultVO, CardChannelInfo channelInfo) throws IOException {
        IotCardAuthToken token = buildIotCardToken(cardSimInfoResultVO, channelInfo);
        IotCardAuthToken iotToken = defaultSupportManager.getSpecificProviders(OperatorTypeEnum.get(channelInfo.getOperatorType())).authenticate(channelInfo, token);
        if (!Objects.isNull(iotToken)) {
            iotToken.setPrivateParameters(Collections.singletonMap(channelInfo.getChannelName(), channelInfo));
        }
        return iotToken;
    }

    private IotCardAuthToken buildIotCardToken(CardSimInfoResultVO cardSimInfoResultVO, CardChannelInfo channelInfo) {
        return IotCardAuthToken.builder().cardNum(cardSimInfoResultVO.getCardNumber()).iccid(cardSimInfoResultVO.getIccid()).imsi(cardSimInfoResultVO.getImsi()).cardId(cardSimInfoResultVO.getId()).apnName(cardSimInfoResultVO.getApnName()).channelName(channelInfo.getChannelName()).supportId(OperatorTypeEnum.get(channelInfo.getOperatorType())).build();
    }

    private CardSimOpenResultVO executeStrategy(IotCardAuthToken iotToken) {
        AbstractCard abstractCard = defaultSupportManager.getSpecificProviders(iotToken.getSupportId());
        return CardSimOpenResultVO.from(abstractCard.prepareCollar(iotToken));
    }

    @Override
    public CardSimOpenResultVO simBasicInfo(CardSimOpenApiParam cardSimOpenApiParam) throws IOException {
        CardSimOpenApiParam tCardInfo = cardIsExist(cardSimOpenApiParam);
        IotCardAuthToken iotToken = getPlatformToken(tCardInfo);
        iotToken.setRequestType(RequestType.API23S00);
        return executeStrategy(iotToken);
    }

    @Override
    public CardSimOpenResultVO simChangeHistory(CardSimOpenApiParam cardSimOpenApiParam) throws IOException {
        CardSimOpenApiParam tCardInfo = cardIsExist(cardSimOpenApiParam);
        IotCardAuthToken iotToken = getPlatformToken(tCardInfo);
        iotToken.setRequestType(RequestType.API23S02);
        return executeStrategy(iotToken);
    }

    @Override
    public CardSimOpenResultVO simImei(CardSimOpenApiParam cardSimOpenApiParam) throws IOException {
        CardSimOpenApiParam tCardInfo = cardIsExist(cardSimOpenApiParam);
        IotCardAuthToken iotToken = getPlatformToken(tCardInfo);
        iotToken.setRequestType(RequestType.API23S04);
        return executeStrategy(iotToken);
    }

    @Override
    public CardSimOpenResultVO simPlatformBatch(CardSimOpenApiParam cardSimOpenApiParam) throws IOException {
        CardSimOpenApiParam tCardInfo = cardIsExist(cardSimOpenApiParam);
        IotCardAuthToken iotToken = getPlatformToken(tCardInfo);
        iotToken.setRequestType(RequestType.API23S05);
        return executeStrategy(iotToken);
    }

    @Override
    public CardSimOpenResultVO simMoSmsBatch(CardSimOpenApiParam cardSimOpenApiParam) throws Exception {
        CardSimOpenApiParam tCardInfo = cardIsExist(cardSimOpenApiParam);
        IotCardAuthToken iotToken = getPlatformToken(tCardInfo);
        iotToken.setRequestType(RequestType.API25C03);
        return executeStrategy(iotToken);
    }

    @Override
    public CardSimOpenResultVO simDataUsageInPool(CardSimOpenApiParam cardSimOpenApiParam) throws IOException {
        CardSimOpenApiParam tCardInfo = cardIsExist(cardSimOpenApiParam);
        IotCardAuthToken iotToken = getPlatformToken(tCardInfo);
        iotToken.setRequestType(RequestType.API23U12);
        return executeStrategy(iotToken);
    }

    @Override
    public CardSimOpenResultVO simDataUsage(CardSimOpenApiParam cardSimOpenApiParam) throws IOException {
        CardSimOpenApiParam tCardInfo = cardIsExist(cardSimOpenApiParam);
        IotCardAuthToken iotToken = getPlatformToken(tCardInfo);
        iotToken.setRequestType(RequestType.API25U04);
        return executeStrategy(iotToken);
    }

    @Override
    public CardSimOpenResultVO simStatus(CardSimOpenApiParam cardSimOpenApiParam) throws IOException {
        CardSimOpenApiParam tCardInfo = cardIsExist(cardSimOpenApiParam);
        IotCardAuthToken iotToken = getPlatformToken(tCardInfo);
        iotToken.setRequestType(RequestType.API25S04);
        return executeStrategy(iotToken);
    }

    @Override
    public CardSimOpenResultVO simSession(CardSimOpenApiParam cardSimOpenApiParam) throws IOException {
        CardSimOpenApiParam tCardInfo = cardIsExist(cardSimOpenApiParam);
        IotCardAuthToken iotToken = getPlatformToken(tCardInfo);
        iotToken.setRequestType(RequestType.API25M01);
        return executeStrategy(iotToken);
    }

    @Override
    public CardSimOpenResultVO simCommunicationFunctionStatus(CardSimOpenApiParam cardSimOpenApiParam) throws IOException {
        CardSimOpenApiParam tCardInfo = cardIsExist(cardSimOpenApiParam);
        IotCardAuthToken iotToken = getPlatformToken(tCardInfo);
        iotToken.setRequestType(RequestType.API23M08);
        return executeStrategy(iotToken);
    }

    @Override
    public CardSimOpenResultVO groupDataUsage(CardSimOpenApiParam cardSimOpenApiParam) throws IOException {
        CardSimOpenApiParam tCardInfo = cardIsExist(cardSimOpenApiParam);
        IotCardAuthToken iotToken = getPlatformToken(tCardInfo);
        iotToken.setRequestType(RequestType.API23U04);
        return executeStrategy(iotToken);
    }

    @Override
    public CardSimOpenResultVO groupDataMargin(CardSimOpenApiParam cardSimOpenApiParam) throws IOException {
        CardSimOpenApiParam tCardInfo = cardIsExist(cardSimOpenApiParam);
        IotCardAuthToken iotToken = getPlatformToken(tCardInfo);
        iotToken.setRequestType(RequestType.GROUP_DATA_MARGIN);
        return executeStrategy(iotToken);
    }

    @Override
    public CardSimOpenResultVO simApnFunction(CardSimOpenApiParam cardSimOpenApiParam) throws IOException {
        CardSimOpenApiParam tCardInfo = cardIsExist(cardSimOpenApiParam);
        IotCardAuthToken iotToken = getPlatformToken(tCardInfo);
        iotToken.setRequestType(RequestType.API23M07);
        return executeStrategy(iotToken);
    }

    @Override
    public CardSimOpenResultVO simGroupByMember(CardSimOpenApiParam cardSimOpenApiParam) throws IOException {
        CardSimOpenApiParam tCardInfo = cardIsExist(cardSimOpenApiParam);
        IotCardAuthToken iotToken = getPlatformToken(tCardInfo);
        iotToken.setRequestType(RequestType.API23E02);
        return executeStrategy(iotToken);
    }

    @Override
    public CardSimOpenResultVO simGprsStatusReset(CardSimOpenApiParam cardSimOpenApiParam) throws IOException {
        CardSimOpenApiParam tCardInfo = cardIsExist(cardSimOpenApiParam);
        IotCardAuthToken iotToken = getPlatformToken(tCardInfo);
        iotToken.setRequestType(RequestType.API25M03);
        return executeStrategy(iotToken);
    }

    @Override
    public CardSimOpenResultVO groupMemberDataUsage(CardSimOpenApiParam cardSimOpenApiParam) throws IOException {
        CardSimOpenApiParam tCardInfo = cardIsExist(cardSimOpenApiParam);
        IotCardAuthToken iotToken = getPlatformToken(tCardInfo);
        iotToken.setRequestType(RequestType.API23E04);
        return executeStrategy(iotToken);
    }

    @Override
    public CardSimOpenResultVO positionLocationMessage(CardSimOpenApiParam cardSimOpenApiParam) throws IOException {
        CardSimOpenApiParam tCardInfo = cardIsExist(cardSimOpenApiParam);
        IotCardAuthToken iotToken = getPlatformToken(tCardInfo);
        iotToken.setRequestType(RequestType.API25L00);
        return executeStrategy(iotToken);
    }

    @Override
    public CardSimOpenResultVO districtPositionLocationMessage(CardSimOpenApiParam cardSimOpenApiParam) throws IOException {
        CardSimOpenApiParam tCardInfo = cardIsExist(cardSimOpenApiParam);
        IotCardAuthToken iotToken = getPlatformToken(tCardInfo);
        iotToken.setRequestType(RequestType.API25L01);
        return executeStrategy(iotToken);
    }

    @Override
    public CardSimOpenResultVO lastPositionLocation(CardSimOpenApiParam cardSimOpenApiParam) throws IOException {
        CardSimOpenApiParam tCardInfo = cardIsExist(cardSimOpenApiParam);
        IotCardAuthToken iotToken = getPlatformToken(tCardInfo);
        iotToken.setRequestType(RequestType.API25L02);
        return executeStrategy(iotToken);
    }

    @Override
    public CardSimOpenResultVO locationRegeo(CardSimOpenApiParam cardSimOpenApiParam) throws IOException {
        CardSimOpenApiParam tCardInfo = cardIsExist(cardSimOpenApiParam);
        IotCardAuthToken iotToken = getPlatformToken(tCardInfo);
        iotToken.setRequestType(RequestType.API25L42);
        return executeStrategy(iotToken);
    }

    @Override
    public CardSimOpenResultVO changeSimStatus(CardSimOpenApiParam cardSimOpenApiParam) throws IOException {
        CardSimOpenApiParam tCardInfo = cardIsExist(cardSimOpenApiParam);
        IotCardAuthToken iotToken = getPlatformToken(tCardInfo);
        iotToken.setRequestType(RequestType.API23S03);
        return executeStrategy(iotToken);
    }

    @Override
    public CardSimOpenResultVO simStatusBatch(CardSimOpenApiParam cardSimOpenApiParam) throws IOException {
        CardSimOpenApiParam tCardInfo = cardIsExist(cardSimOpenApiParam);
        IotCardAuthToken iotToken = getPlatformToken(tCardInfo);
        iotToken.setRequestType(RequestType.API23S06);
        return executeStrategy(iotToken);
    }

    @Override
    public CardSimOpenResultVO simParameterNodeBatch(CardSimOpenApiParam cardSimOpenApiParam) throws IOException {
        CardSimOpenApiParam tCardInfo = cardIsExist(cardSimOpenApiParam);
        IotCardAuthToken iotToken = getPlatformToken(tCardInfo);
        iotToken.setRequestType(RequestType.API23M19);
        return executeStrategy(iotToken);
    }

    @Override
    public CardSimOpenResultVO simDataMargin(CardSimOpenApiParam cardSimOpenApiParam) throws IOException {
        CardSimOpenApiParam tCardInfo = cardIsExist(cardSimOpenApiParam);
        IotCardAuthToken iotToken = getPlatformToken(tCardInfo);
        iotToken.setRequestType(RequestType.API23U07);
        return executeStrategy(iotToken);
    }

    @Override
    public CardSimOpenResultVO simBatchResult(CardSimOpenApiParam cardSimOpenApiParam) throws IOException {
        CardSimOpenApiParam tCardInfo = cardIsExist(cardSimOpenApiParam);
        IotCardAuthToken iotToken = getPlatformToken(tCardInfo);
        iotToken.setRequestType(RequestType.API23M10);
        return executeStrategy(iotToken);
    }

    @Override
    public CardSimOpenResultVO simDataUsageDailyBatch(CardSimOpenApiParam cardSimOpenApiParam) throws IOException {
        CardSimOpenApiParam tCardInfo = cardIsExist(cardSimOpenApiParam);
        IotCardAuthToken iotToken = getPlatformToken(tCardInfo);
        iotToken.setRequestType(RequestType.API25U01);
        return executeStrategy(iotToken);
    }

    @Override
    public CardSimOpenResultVO simDataUsageMonthlyBatch(CardSimOpenApiParam cardSimOpenApiParam) throws IOException {
        CardSimOpenApiParam tCardInfo = cardIsExist(cardSimOpenApiParam);
        IotCardAuthToken iotToken = getPlatformToken(tCardInfo);
        iotToken.setRequestType(RequestType.API25U03);
        return executeStrategy(iotToken);
    }

    @Override
    public CardSimOpenResultVO cardBindStatus(CardSimOpenApiParam cardSimOpenApiParam) throws IOException {
        CardSimOpenApiParam tCardInfo = cardIsExist(cardSimOpenApiParam);
        IotCardAuthToken iotToken = getPlatformToken(tCardInfo);
        iotToken.setRequestType(RequestType.API23A04);
        return executeStrategy(iotToken);
    }

    @Override
    public CardSimOpenResultVO simCommunicationFunctionBatch(CardSimOpenApiParam cardSimOpenApiParam) throws IOException {
        CardSimOpenApiParam tCardInfo = cardIsExist(cardSimOpenApiParam);
        IotCardAuthToken iotToken = getPlatformToken(tCardInfo);
        iotToken.setRequestType(RequestType.API23M09);
        return executeStrategy(iotToken);
    }

    @Override
    public CardSimOpenResultVO simSmsMargin(CardSimOpenApiParam cardSimOpenApiParam) throws IOException {
        CardSimOpenApiParam tCardInfo = cardIsExist(cardSimOpenApiParam);
        IotCardAuthToken iotToken = getPlatformToken(tCardInfo);
        iotToken.setRequestType(RequestType.API23U06);
        return executeStrategy(iotToken);
    }

    @Override
    public CardSimOpenResultVO simSmsUsageMonthlyBatch(CardSimOpenApiParam cardSimOpenApiParam) throws IOException {
        CardSimOpenApiParam tCardInfo = cardIsExist(cardSimOpenApiParam);
        IotCardAuthToken iotToken = getPlatformToken(tCardInfo);
        iotToken.setRequestType(RequestType.API25U02);
        return executeStrategy(iotToken);
    }

    @Override
    public CardSimOpenResultVO simSmsUsageDailyBatch(CardSimOpenApiParam cardSimOpenApiParam) throws IOException {
        CardSimOpenApiParam tCardInfo = cardIsExist(cardSimOpenApiParam);
        IotCardAuthToken iotToken = getPlatformToken(tCardInfo);
        iotToken.setRequestType(RequestType.API25U00);
        return executeStrategy(iotToken);
    }

    @Override
    public CardSimOpenResultVO simMtSmsBatch(CardSimOpenApiParam cardSimOpenApiParam) throws IOException {
        CardSimOpenApiParam tCardInfo = cardIsExist(cardSimOpenApiParam);
        IotCardAuthToken iotToken = getPlatformToken(tCardInfo);
        iotToken.setRequestType(RequestType.API25C02);
        return executeStrategy(iotToken);
    }

    @Override
    public CardSimOpenResultVO onOffStatus(CardSimOpenApiParam cardSimOpenApiParam) throws IOException {
        CardSimOpenApiParam tCardInfo = cardIsExist(cardSimOpenApiParam);
        IotCardAuthToken iotToken = getPlatformToken(tCardInfo);
        iotToken.setRequestType(RequestType.API25M00);
        return executeStrategy(iotToken);
    }

    @Override
    public CardSimOpenResultVO balanceInfo(CardSimOpenApiParam cardSimOpenApiParam) throws IOException {
        CardSimOpenApiParam tCardInfo = cardIsExist(cardSimOpenApiParam);
        IotCardAuthToken iotToken = getPlatformToken(tCardInfo);
        iotToken.setRequestType(RequestType.API23B01);
        return executeStrategy(iotToken);
    }

    @Override
    public CardSimOpenResultVO ecBill(CardSimOpenApiParam cardSimOpenApiParam) throws IOException {
        CardSimOpenApiParam tCardInfo = cardIsExist(cardSimOpenApiParam);
        IotCardAuthToken iotToken = getPlatformToken(tCardInfo);
        iotToken.setRequestType(RequestType.API23B00);
        return executeStrategy(iotToken);
    }

    @Override
    public CardSimOpenResultVO lastDistrictPosition(CardSimOpenApiParam cardSimOpenApiParam) throws IOException {
        CardSimOpenApiParam tCardInfo = cardIsExist(cardSimOpenApiParam);
        IotCardAuthToken iotToken = getPlatformToken(tCardInfo);
        iotToken.setRequestType(RequestType.API25L04);
        return executeStrategy(iotToken);
    }

    @Override
    public CardSimOpenResultVO translate(CardSimOpenApiParam cardSimOpenApiParam) throws IOException {
        CardSimOpenApiParam tCardInfo = cardIsExist(cardSimOpenApiParam);
        IotCardAuthToken iotToken = getPlatformToken(tCardInfo);
        iotToken.setRequestType(RequestType.API25L06);
        return executeStrategy(iotToken);
    }


}
