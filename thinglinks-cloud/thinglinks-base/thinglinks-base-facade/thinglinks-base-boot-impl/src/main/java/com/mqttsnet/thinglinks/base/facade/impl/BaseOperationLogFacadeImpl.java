package com.mqttsnet.thinglinks.base.facade.impl;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.base.converter.BaseOperationLogMcpConverter;
import com.mqttsnet.thinglinks.base.facade.BaseOperationLogFacade;
import com.mqttsnet.thinglinks.base.service.system.BaseOperationLogService;
import com.mqttsnet.thinglinks.base.vo.result.system.BaseOperationLogAuditMcpResultVO;
import com.mqttsnet.thinglinks.base.vo.result.system.BaseOperationLogHistoryMcpResultVO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 单体部署下直调 Service。
 *
 * @author mqttsnet
 * @date 2026-08-16
 */
@Service
@RequiredArgsConstructor
public class BaseOperationLogFacadeImpl implements BaseOperationLogFacade {
    private final BaseOperationLogService baseOperationLogService;

    @Override
    public R<BaseOperationLogHistoryMcpResultVO> findSelfHistory(Long userId, Integer days, Integer limit) {
        // 与 InnerController 走同一个 Converter，两条部署路径的出参形状不会漂
        BaseOperationLogService.SelfHistory history = baseOperationLogService.findSelfHistory(userId, days, limit);
        return R.success(BaseOperationLogMcpConverter.toHistory(history.page(), history.since()));
    }

    @Override
    public R<BaseOperationLogAuditMcpResultVO> findAuditHistory(String operator, String description, String type,
                                                               Integer days, Integer limit) {
        // 与 InnerController 走同一个 Converter，两条部署路径的出参形状不会漂
        BaseOperationLogService.AuditHistory history =
                baseOperationLogService.findAuditHistory(operator, description, type, days, limit);
        return R.success(BaseOperationLogMcpConverter.toAudit(history.page(), history.since(),
                history.operatorNames(), history.operatorMatched(), operator, description, type));
    }
}
