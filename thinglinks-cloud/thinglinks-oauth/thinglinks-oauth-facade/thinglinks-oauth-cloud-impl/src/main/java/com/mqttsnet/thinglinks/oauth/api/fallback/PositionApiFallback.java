package com.mqttsnet.thinglinks.oauth.api.fallback;

import com.mqttsnet.thinglinks.oauth.api.PositionApi;

import java.io.Serializable;
import java.util.Map;
import java.util.Set;

/**
 * PositionApi 降级实现。
 *
 * <p>实例由熔断器反射创建，不是 Spring Bean，因此不能声明任何依赖。
 *
 * @author mqttsnet
 */
public class PositionApiFallback implements PositionApi {

    /**
     * 回显接口降级为空映射：字段显示为空，不会把失败误当成"该数据不存在"。
     */
    @Override
    public Map<Serializable, Object> findByIds(Set<String> ids) {
        return Map.of();
    }
}
