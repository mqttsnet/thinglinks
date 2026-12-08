package com.mqttsnet.thinglinks.sop.service;

import com.mqttsnet.basic.base.service.SuperService;
import com.mqttsnet.thinglinks.sop.entity.SopDocApp;


/**
 * <p>
 * 业务接口
 * 文档应用
 * </p>
 *
 * @author zuihou
 * @since 2025-05-07 10:52:47
 *
 */
public interface SopDocAppService extends SuperService<Long, SopDocApp> {

    /**
     * 修改应用绑定的 Torna token
     * <p>
     * 换 token 等于把应用重新指向另一个 Torna 模块,原有文档已经失去归属,
     * 因此会先清空该应用下的文档(含文档内容),再按新 token 回填应用名称并重新同步。
     *
     * @param id    应用id
     * @param token 新的 Torna 应用token
     * @return 修改后的应用
     */
    SopDocApp changeToken(Long id, String token);
}


