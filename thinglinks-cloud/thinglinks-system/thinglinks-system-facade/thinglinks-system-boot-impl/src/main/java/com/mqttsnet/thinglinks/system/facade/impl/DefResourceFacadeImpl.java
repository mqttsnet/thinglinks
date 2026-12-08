package com.mqttsnet.thinglinks.system.facade.impl;

import cn.hutool.core.util.StrUtil;
import com.mqttsnet.thinglinks.common.utils.ResourcePermissions;
import com.mqttsnet.thinglinks.system.facade.DefResourceFacade;
import com.mqttsnet.thinglinks.system.service.application.DefResourceService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.Map;
import java.util.Set;

/**
 *
 * @author tangyh
 * @since 2024/9/21 22:21
 */
@Service
@RequiredArgsConstructor
public class DefResourceFacadeImpl implements DefResourceFacade {
    private final DefResourceService defResourceService;

    @Override
    public Map<String, Set<String>> listAllApi() {
        return ResourcePermissions.indexRoutes(defResourceService.findAllApi(), uri ->
                StrUtil.startWithAny(uri, "/gateway") ? uri : StrUtil.subSuf(uri, StrUtil.indexOf(uri, '/', 1)));
    }
}
