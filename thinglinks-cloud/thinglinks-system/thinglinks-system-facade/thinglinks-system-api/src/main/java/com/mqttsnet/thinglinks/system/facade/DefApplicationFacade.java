package com.mqttsnet.thinglinks.system.facade;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.system.vo.result.application.DefApplicationMcpResultVO;

import java.util.List;

/**
 * 应用对外能力。
 *
 * @author mqttsnet
 * @date 2026-08-16
 */
public interface DefApplicationFacade {

    /**
     * 查询租户已开通的应用，已按白名单裁剪并完成字典回显
     */
    R<List<DefApplicationMcpResultVO>> listSelf(Long tenantId);
}
