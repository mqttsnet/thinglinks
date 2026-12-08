package com.mqttsnet.basic.condition.parse;

import com.mqttsnet.basic.condition.model.dto.ConditionOutputParam;

/**
 * 条件配置输出接口
 **/
public interface ConditionConfigOutput<T> {

    /**
     * 获取对象内容
     *
     * @param param 条件输出所需参数
     */
    T getContent(ConditionOutputParam param);
}
