package com.mqttsnet.thinglinks.nacos.api.fallback;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.nacos.api.NacosApi;
import com.mqttsnet.thinglinks.nacos.vo.result.NacosInstanceResultVO;
import com.mqttsnet.thinglinks.nacos.vo.result.NacosListViewResultVO;

import java.util.List;

/**
 * NacosApi 降级实现。
 *
 * <p>实例由熔断器反射创建，不是 Spring Bean，因此不能声明任何依赖。
 *
 * @author mqttsnet
 */
public class NacosApiFallback implements NacosApi {

    @Override
    public R<List<NacosInstanceResultVO>> getAllInstances(String serviceName, String groupName) {
        return R.timeout();
    }

    @Override
    public R<NacosListViewResultVO<String>> getServicesOfServer(Integer pageNo, Integer pageSize) {
        return R.timeout();
    }
}
