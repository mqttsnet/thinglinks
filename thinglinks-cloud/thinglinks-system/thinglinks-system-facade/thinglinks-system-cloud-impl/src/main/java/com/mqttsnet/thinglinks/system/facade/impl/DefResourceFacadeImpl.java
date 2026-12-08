package com.mqttsnet.thinglinks.system.facade.impl;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.common.utils.ResourcePermissions;
import com.mqttsnet.thinglinks.model.vo.result.ResourceApiVO;
import com.mqttsnet.thinglinks.system.api.DefResourceApi;
import com.mqttsnet.thinglinks.system.facade.DefResourceFacade;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 远程实现：向 system 服务取资源API清单。
 *
 * <p>不能直接注入 {@code DefResourceService} 查本地库：那样凡是引用远程实现的服务
 * （网关首当其冲）都要把 system-biz 与整套 mybatis 拖进进程，与远程实现的定位相悖。
 *
 * @author tangyh
 * @since 2024/9/21 22:21
 */
@Service
@RequiredArgsConstructor
public class DefResourceFacadeImpl implements DefResourceFacade {
    @Autowired
    @Lazy  // 一定要延迟加载，否则thinglinks-gateway-server无法启动
    private DefResourceApi defResourceApi;

    @Override
    public Map<String, Set<String>> listAllApi() {
        R<List<ResourceApiVO>> response = defResourceApi.findAllApi();
        if (response == null || !Boolean.TRUE.equals(response.getIsSuccess()) || response.getData() == null) {
            throw new IllegalStateException("无法加载资源权限清单");
        }
        return ResourcePermissions.indexRoutes(response.getData(), uri -> uri);
    }
}
