package com.mqttsnet.basic.rocketmq.config;

import com.mqttsnet.basic.rocketmq.EnableRocketmqStarter;
import com.mqttsnet.basic.rocketmq.producer.RocketmqTemplate;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.client.consumer.DefaultMQPushConsumer;
import org.apache.rocketmq.client.producer.DefaultMQProducer;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.apache.rocketmq.spring.support.DefaultRocketMQListenerContainer;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * RocketMQ starter 项目侧装配(RocketmqTemplate 包装 + client 超时补丁)。
 * <p><b>门禁</b>:本类在 {@code com.mqttsnet.basic} 包下、会被各服务 {@code @ComponentScan} 直接扫到,
 * 故必须自带 {@code @ConditionalOnBean(annotation=EnableRocketmqStarter.class)} 把门 ── 只有主类标了
 * {@link EnableRocketmqStarter} 才装配(否则 system/tds 等非 MQ 服务也会扫到本类,因缺少官方
 * RocketMQTemplate 而启动失败)。开关 {@code rocketmq.enabled=false} 时由 EPP 把 name-server 屏蔽,
 * 本类的 {@code @ConditionalOnProperty(name-server)} 随之失效;地址缺失的 fail-fast 由
 * {@link RocketmqGatedConfiguration} 的 validator 负责。
 * <p>底层 client 由 rocketmq-spring 根据 {@code access-channel} 自动选择(Apache / 阿里云),本类零品牌分支。
 * <p>所有 singleton 装配完成后(Container start 之前),把 upstream producer 和所有 consumer 的
 * {@code mqClientApiTimeout} 提到 {@value #MQ_CLIENT_API_TIMEOUT_MS}ms ── 补 upstream 默认 3000ms
 * 太紧导致跨公网首次 send / consumer 启动撞 namesrv 查询超时的 gap
 * (<a href="https://github.com/apache/rocketmq-spring/issues/485">Issue #485</a> 未修)。
 *
 * @author mqttsnet
 */
@Slf4j
@Configuration(proxyBeanMethods = false)
@ConditionalOnBean(annotation = EnableRocketmqStarter.class)
@ConditionalOnClass(RocketMQTemplate.class)
@ConditionalOnProperty(prefix = "rocketmq", name = "name-server")
@RequiredArgsConstructor
public class RocketmqAutoConfiguration implements SmartInitializingSingleton {

    /**
     * client 内部 RPC 超时 ── 控制 NameServer 路由查询 / 心跳 / trace 投递。
     * 给跨公网 / 弱网 / 容器 cold start 留足余量;内网正常情况几十 ms 即返回,不会触发。
     */
    private static final int MQ_CLIENT_API_TIMEOUT_MS = 10_000;

    private final ObjectProvider<RocketMQTemplate> rocketMQTemplateProvider;
    private final ObjectProvider<DefaultRocketMQListenerContainer> consumerContainerProvider;
    private final Environment environment;

    @Override
    public void afterSingletonsInstantiated() {
        Optional.ofNullable(rocketMQTemplateProvider.getIfAvailable())
                .map(RocketMQTemplate::getProducer)
                .ifPresent(this::patchProducer);
        AtomicInteger consumerCount = new AtomicInteger();
        consumerContainerProvider.forEach(container -> {
            DefaultMQPushConsumer consumer = container.getConsumer();
            if (consumer != null) {
                consumer.setMqClientApiTimeout(MQ_CLIENT_API_TIMEOUT_MS);
                consumerCount.incrementAndGet();
            }
        });
        log.info("✅ [thinglinks-rocketmq-starter] 组件初始化成功 (name-server={}, mqClientApiTimeout={}ms, consumers={})",
                environment.getProperty("rocketmq.name-server"), MQ_CLIENT_API_TIMEOUT_MS, consumerCount.get());
    }

    private void patchProducer(DefaultMQProducer producer) {
        producer.setMqClientApiTimeout(MQ_CLIENT_API_TIMEOUT_MS);
    }

    @Bean
    @ConditionalOnMissingBean
    public RocketmqTemplate rocketmqTemplate(RocketMQTemplate raw) {
        return new RocketmqTemplate(raw);
    }
}
