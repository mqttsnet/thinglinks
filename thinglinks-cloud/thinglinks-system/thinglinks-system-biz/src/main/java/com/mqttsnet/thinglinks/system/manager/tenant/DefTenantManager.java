package com.mqttsnet.thinglinks.system.manager.tenant;

import com.mqttsnet.basic.base.manager.SuperCacheManager;
import com.mqttsnet.basic.interfaces.echo.LoadService;
import com.mqttsnet.thinglinks.system.entity.tenant.DefTenant;
import com.mqttsnet.thinglinks.system.vo.result.tenant.DefTenantResultVO;

import java.util.List;

/**
 * <p>
 * 通用业务层
 * 企业
 * </p>
 *
 * @author mqttsnet
 * @version v1.0
 * @date 2021/9/29 1:26 下午
 * @create [2021/9/29 1:26 下午 ] [mqttsnet] [初始创建]
 */
public interface DefTenantManager extends SuperCacheManager<DefTenant>, LoadService {
    /**
     * 查询所有可用的租户
     *
     * @return
     */
    List<DefTenant> listNormal();

    String lockApplicationStatus(Long id, Long userId);

    /**
     * 失效"状态正常的租户"列表缓存
     * <p>
     * 凡是新增/删除租户，或改动 status 字段的写操作，都必须调用本方法，
     * 否则定时任务与网关会继续按旧的租户集合执行。
     */
    void delNormalCache();

    /**
     * 查询用户的可用企业
     *
     * @param userId 用户id
     * @return
     */
    List<DefTenantResultVO> listTenantByUserId(Long userId);
}
