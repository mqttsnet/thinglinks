package com.mqttsnet.thinglinks.system.facade.impl;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.system.api.DefLoginLogInnerApi;
import com.mqttsnet.thinglinks.system.facade.DefLoginLogFacade;
import com.mqttsnet.thinglinks.system.vo.result.system.DefLoginLogHistoryMcpResultVO;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;

/**
 * 微服务部署下走 HTTP Interface。
 *
 * @author mqttsnet
 * @date 2026-08-16
 */
@Service
@RequiredArgsConstructor
public class DefLoginLogFacadeImpl implements DefLoginLogFacade {

    @Autowired
    @Lazy  // 一定要延迟加载，否则 thinglinks-gateway-server 无法启动
    private DefLoginLogInnerApi defLoginLogInnerApi;

    @Override
    public R<DefLoginLogHistoryMcpResultVO> findSelfHistory(Long tenantId, Long userId, Integer days, Integer limit) {
        return defLoginLogInnerApi.findSelfHistory(tenantId, userId, days, limit);
    }
}
