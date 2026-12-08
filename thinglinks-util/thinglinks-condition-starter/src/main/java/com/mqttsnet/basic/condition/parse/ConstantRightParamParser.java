package com.mqttsnet.basic.condition.parse;

import com.mqttsnet.basic.condition.convertor.RightParamValueConvertor;
import com.mqttsnet.basic.condition.enumeration.ParamTypeEnum;
import com.mqttsnet.basic.condition.model.dto.SingleConditionDTO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 常量实现类
 **/
@Slf4j
@Component
public class ConstantRightParamParser extends AbstractRightParamParser {

    @Autowired
    private RightParamValueConvertor valueConvertor;

    @Override
    public String getType() {
        return ParamTypeEnum.CONSTANT.name();
    }

    @Override
    public Object parseValue(SingleConditionDTO.LeftParamDTO leftParamDTO,
                             SingleConditionDTO.RightParamDTO rightParam,
                             Map<String, Object> data) {
        return valueConvertor.convert(leftParamDTO.getDataType(), rightParam.getValue());
    }
}
