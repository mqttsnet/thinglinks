package com.mqttsnet.basic.condition;

import com.mqttsnet.basic.constant.Constants;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import static com.mqttsnet.basic.condition.ConditionProperties.PREFIX;

/**
 * 条件组件参数
 **/
@Data
@ConfigurationProperties(prefix = PREFIX)
public class ConditionProperties {

    public static final String PREFIX = Constants.PROJECT_PREFIX + ".condition";

    private boolean enable = true;
}
