package com.mqttsnet.thinglinks.system.facade.impl;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.system.converter.DefLoginLogMcpConverter;
import com.mqttsnet.thinglinks.system.facade.DefLoginLogFacade;
import com.mqttsnet.thinglinks.system.service.system.DefLoginLogService;
import com.mqttsnet.thinglinks.system.vo.result.system.DefLoginLogHistoryMcpResultVO;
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
public class DefLoginLogFacadeImpl implements DefLoginLogFacade {
    private final DefLoginLogService defLoginLogService;

    @Override
    public R<DefLoginLogHistoryMcpResultVO> findSelfHistory(Long tenantId, Long userId, Integer days, Integer limit) {
        // 与 InnerController 走同一个 Converter，两条部署路径的出参形状不会漂
        DefLoginLogService.SelfHistory history = defLoginLogService.findSelfHistory(tenantId, userId, days, limit);
        return R.success(DefLoginLogMcpConverter.toHistory(history.page(), history.since()));
    }
}
