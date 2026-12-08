package com.mqttsnet.thinglinks.system.facade.impl;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.system.converter.DefApplicationMcpConverter;
import com.mqttsnet.thinglinks.system.facade.DefApplicationFacade;
import com.mqttsnet.thinglinks.system.service.application.DefApplicationService;
import com.mqttsnet.thinglinks.system.vo.result.application.DefApplicationMcpResultVO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * @author mqttsnet
 * @date 2026-08-16
 */
@Service
@RequiredArgsConstructor
public class DefApplicationFacadeImpl implements DefApplicationFacade {

    private final DefApplicationService defApplicationService;

    @Override
    public R<List<DefApplicationMcpResultVO>> listSelf(Long tenantId) {
        return R.success(DefApplicationMcpConverter.toSelfList(
                defApplicationService.findMyApplication(tenantId, null)));
    }
}
