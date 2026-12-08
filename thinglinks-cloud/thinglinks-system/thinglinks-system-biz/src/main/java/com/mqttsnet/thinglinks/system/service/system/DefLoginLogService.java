package com.mqttsnet.thinglinks.system.service.system;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.mqttsnet.basic.base.service.SuperService;
import com.mqttsnet.thinglinks.system.entity.system.DefLoginLog;

import java.time.LocalDateTime;

/**
 * <p>
 * 业务接口
 * 登录日志
 * </p>
 *
 * @author mqttsnet
 * @date 2021-11-12
 */
public interface DefLoginLogService extends SuperService<Long, DefLoginLog> {
    /**
     * 清理日志
     *
     * @param clearBeforeTime 多久之前的
     * @param clearBeforeNum  多少条
     * @return 是否成功
     */
    boolean clearLog(LocalDateTime clearBeforeTime, Integer clearBeforeNum);

    /**
     * 查询某个用户最近一段时间的登录记录，按时间倒序，已按白名单裁剪。
     *
     * <p>窗口内的真实条数与截断后的清单一并返回：调用方拿到静默截断的清单会当成全量来推断。
     *
     * <p>时间窗与条数的缺省值、上限都在实现里收口，不由调用方决定——
     * 否则 boot 直连与 cloud 走 HTTP 两条路径会各夹带一份边界值，迟早对不上。
     *
     * @param tenantId 租户ID
     * @param userId   用户ID
     * @param days     回溯天数，为空或非正数时取缺省值，超过上限时取上限
     * @param limit    返回条数上限，同上
     * @return 登录记录清单，含真实总数与截断标记
     */
    SelfHistory findSelfHistory(Long tenantId, Long userId, Integer days, Integer limit);

    /**
     * 时间窗查询结果。{@code since} 是服务端裁剪后实际生效的窗口起点，
     * 调用方要据此说明「查的是哪一段」，不能自行推算。
     *
     * @param since 实际生效的窗口起点
     * @param page  分页结果，{@code total} 为窗口内真实条数
     */
    record SelfHistory(java.time.LocalDateTime since, IPage<DefLoginLog> page) {
    }
}
