package com.mqttsnet.thinglinks.system.facade.impl;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.model.constant.EchoApi;
import com.mqttsnet.thinglinks.system.api.DefUserApi;
import com.mqttsnet.thinglinks.system.api.DefUserInnerApi;
import com.mqttsnet.thinglinks.system.facade.DefUserFacade;
import com.mqttsnet.thinglinks.system.vo.result.tenant.DefUserDetailsResultVO;
import com.mqttsnet.thinglinks.system.vo.result.tenant.DefUserResultVO;
import com.mqttsnet.thinglinks.system.vo.result.tenant.DefUserMcpResultVO;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;

import java.io.Serializable;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 *
 * @author tangyh
 * @since 2024/9/20 23:33
 */
@Service(EchoApi.DEF_USER_ID_CLASS)
@RequiredArgsConstructor
public class DefUserFacadeImpl implements DefUserFacade {
    @Autowired
    @Lazy  // 一定要延迟加载，否则thinglinks-gateway-server无法启动
    private DefUserApi defUserApi;

    @Autowired
    @Lazy
    private DefUserInnerApi defUserInnerApi;

    @Override
    public R<List<Long>> findAllUserId() {
        return defUserApi.findAllUserId();
    }

    @Override
    public Map<Serializable, Object> findByIds(Set<Serializable> ids) {
        return defUserApi.findByIds(ids.stream()
                .map(String::valueOf)
                .collect(Collectors.toCollection(LinkedHashSet::new)));
    }

    @Override
    public R<List<DefUserDetailsResultVO>> getDefUserByIds(List<Long> ids) {
        return defUserApi.getDefUserByIds(ids);
    }

    @Override
    public R<List<DefUserResultVO>> queryIds(List<Long> ids) {
        return defUserApi.queryIds(ids);
    }

    @Override
    public R<DefUserMcpResultVO> findSelf(Long userId) {
        return defUserInnerApi.findSelf(userId);
    }
}
