package com.mqttsnet.thinglinks.system.api.fallback;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.system.api.DefUserApi;
import com.mqttsnet.thinglinks.system.vo.result.tenant.DefUserDetailsResultVO;
import com.mqttsnet.thinglinks.system.vo.result.tenant.DefUserResultVO;

import java.io.Serializable;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * DefUserApi 降级实现。
 *
 * <p>实例由熔断器反射创建，不是 Spring Bean，因此不能声明任何依赖。
 *
 * @author mqttsnet
 */
public class DefUserApiFallback implements DefUserApi {

    @Override
    public R<List<Long>> findAllUserId() {
        return R.timeout();
    }

    /**
     * 回显接口降级为空映射：字段显示为空，不会把失败误当成"该用户不存在"。
     */
    @Override
    public Map<Serializable, Object> findByIds(Set<String> ids) {
        return Map.of();
    }

    @Override
    public R<List<DefUserResultVO>> queryIds(List<?> ids) {
        return R.timeout();
    }

    @Override
    public R<List<DefUserDetailsResultVO>> getDefUserByIds(List<Long> ids) {
        return R.timeout();
    }
}
