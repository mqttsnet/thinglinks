package com.mqttsnet.thinglinks.system.facade.impl;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.system.api.DefApplicationInnerApi;
import com.mqttsnet.thinglinks.system.facade.DefApplicationFacade;
import com.mqttsnet.thinglinks.system.vo.result.application.DefApplicationMcpResultVO;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * @author mqttsnet
 * @date 2026-08-16
 */
@Service
@RequiredArgsConstructor
public class DefApplicationFacadeImpl implements DefApplicationFacade {

    @Autowired
    @Lazy  // 一定要延迟加载，否则thinglinks-gateway-server无法启动
    private DefApplicationInnerApi defApplicationInnerApi;

    @Override
    public R<List<DefApplicationMcpResultVO>> listSelf(Long tenantId) {
        return defApplicationInnerApi.listSelf(tenantId);
    }
}
