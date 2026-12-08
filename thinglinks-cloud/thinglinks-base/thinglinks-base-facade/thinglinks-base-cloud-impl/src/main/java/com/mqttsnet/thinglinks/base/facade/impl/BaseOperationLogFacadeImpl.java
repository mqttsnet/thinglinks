package com.mqttsnet.thinglinks.base.facade.impl;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.base.api.BaseOperationLogInnerApi;
import com.mqttsnet.thinglinks.base.facade.BaseOperationLogFacade;
import com.mqttsnet.thinglinks.base.vo.result.system.BaseOperationLogAuditMcpResultVO;
import com.mqttsnet.thinglinks.base.vo.result.system.BaseOperationLogHistoryMcpResultVO;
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
public class BaseOperationLogFacadeImpl implements BaseOperationLogFacade {

    @Autowired
    @Lazy  // 一定要延迟加载，否则 thinglinks-gateway-server 无法启动
    private BaseOperationLogInnerApi baseOperationLogInnerApi;

    @Override
    public R<BaseOperationLogHistoryMcpResultVO> findSelfHistory(Long userId, Integer days, Integer limit) {
        return baseOperationLogInnerApi.findSelfHistory(userId, days, limit);
    }

    @Override
    public R<BaseOperationLogAuditMcpResultVO> findAuditHistory(String operator, String description, String type,
                                                               Integer days, Integer limit) {
        return baseOperationLogInnerApi.findAuditHistory(operator, description, type, days, limit);
    }
}
