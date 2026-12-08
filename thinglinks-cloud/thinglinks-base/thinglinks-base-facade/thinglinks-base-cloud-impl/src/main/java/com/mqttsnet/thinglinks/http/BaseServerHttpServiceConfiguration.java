package com.mqttsnet.thinglinks.http;

import com.mqttsnet.thinglinks.base.api.BaseEmployeeApi;
import com.mqttsnet.thinglinks.base.api.BaseOperationLogInnerApi;
import com.mqttsnet.thinglinks.base.api.fallback.BaseEmployeeApiFallback;
import com.mqttsnet.thinglinks.base.api.fallback.BaseOperationLogInnerApiFallback;
import com.mqttsnet.thinglinks.file.api.FileApi;
import com.mqttsnet.thinglinks.file.api.fallback.FileApiFallback;
import com.mqttsnet.thinglinks.job.api.JobApi;
import com.mqttsnet.thinglinks.job.api.fallback.JobApiFallback;
import com.mqttsnet.thinglinks.msg.api.MsgApi;
import com.mqttsnet.thinglinks.msg.api.fallback.MsgApiFallback;
import com.mqttsnet.thinglinks.nacos.api.NacosApi;
import com.mqttsnet.thinglinks.nacos.api.fallback.NacosApiFallback;
import org.springframework.cloud.client.circuitbreaker.httpservice.HttpServiceFallback;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.service.registry.ImportHttpServices;

/**
 * 基础域 HTTP Service 客户端注册。
 * 分组名直接对应 Nacos serviceId，由 Spring Cloud LoadBalancer 解析实例。
 */
@Configuration(proxyBeanMethods = false)
@ImportHttpServices(
    group = "thinglinks-base-server",
    types = {FileApi.class, MsgApi.class, NacosApi.class, BaseEmployeeApi.class,
        BaseOperationLogInnerApi.class})
@ImportHttpServices(
    group = "thinglinks-job-admin",
    types = JobApi.class)
@HttpServiceFallback(group = "thinglinks-base-server",
    service = BaseEmployeeApi.class, value = BaseEmployeeApiFallback.class)
@HttpServiceFallback(group = "thinglinks-base-server",
    service = BaseOperationLogInnerApi.class, value = BaseOperationLogInnerApiFallback.class)
@HttpServiceFallback(group = "thinglinks-base-server",
    service = FileApi.class, value = FileApiFallback.class)
@HttpServiceFallback(group = "thinglinks-base-server",
    service = MsgApi.class, value = MsgApiFallback.class)
@HttpServiceFallback(group = "thinglinks-base-server",
    service = NacosApi.class, value = NacosApiFallback.class)
@HttpServiceFallback(group = "thinglinks-job-admin",
    service = JobApi.class, value = JobApiFallback.class)
public class BaseServerHttpServiceConfiguration {
}
