package com.mqttsnet.thinglinks.system.facade;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.system.vo.result.system.DefLoginLogHistoryMcpResultVO;

/**
 * 登录日志对外能力。
 *
 * @author mqttsnet
 * @date 2026-08-16
 */
public interface DefLoginLogFacade {

    /**
     * 查询某个用户最近一段时间的登录记录，按时间倒序，已按白名单裁剪。
     *
     * <p>时间窗与条数的缺省值、上限由服务端收口，传空即取缺省。
     *
     * @param tenantId 租户ID
     * @param userId   用户ID
     * @param days     回溯天数，可空
     * @param limit    返回条数上限，可空
     * @return 登录记录清单，含窗口内真实总数与截断标记
     */
    R<DefLoginLogHistoryMcpResultVO> findSelfHistory(Long tenantId, Long userId, Integer days, Integer limit);
}
