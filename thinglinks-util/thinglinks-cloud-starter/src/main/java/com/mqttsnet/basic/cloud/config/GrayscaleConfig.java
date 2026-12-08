package com.mqttsnet.basic.cloud.config;

import com.mqttsnet.basic.constant.Constants;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.cloud.loadbalancer.annotation.LoadBalancerClients;

/**
 * 灰度配置
 * 默认开启，视情况关闭。
 *
 * @author mqttsnet
 * @date 2021年07月13日11:44:09
 */
@ConditionalOnProperty(value = Constants.PROJECT_PREFIX + ".grayscale.enabled", havingValue = "true", matchIfMissing = true)
@LoadBalancerClients(defaultConfiguration = GrayscaleLbConfig.class)
public class GrayscaleConfig {

}
