package com.mqttsnet.thinglinks.base.facade;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.base.vo.result.system.BaseOperationLogAuditMcpResultVO;
import com.mqttsnet.thinglinks.base.vo.result.system.BaseOperationLogHistoryMcpResultVO;

/**
 * 操作日志对外能力。
 *
 * @author mqttsnet
 * @date 2026-08-16
 */
public interface BaseOperationLogFacade {

    /**
     * 查询某个用户最近一段时间的操作记录，按时间倒序，已按白名单裁剪。
     * 时间窗与条数的缺省值、上限由服务端收口，传空即取缺省。
     */
    R<BaseOperationLogHistoryMcpResultVO> findSelfHistory(Long userId, Integer days, Integer limit);

    /**
     * 查企业范围内的操作记录，回答「这个配置是谁改的」。
     *
     * <p>与 {@link #findSelfHistory} 的唯一区别是不限定操作人——那条锁定本人，
     * 这条按调用者的数据范围。只有操作元信息，不含请求参数与返回值。
     *
     * <p>操作人按姓名筛，服务端会先把姓名翻成 userId 再按 createdBy 过滤：
     * 表上的 user_name 字段平台没写过值，直接按它筛永远是 0 条。
     *
     * @param operator    操作人姓名关键字，模糊匹配，可空
     * @param description 操作描述关键字，模糊匹配，可空
     * @param type        日志类型（OPT 正常 / EX 异常），可空
     * @param days        回溯天数，可空
     * @param limit       返回条数上限，可空
     */
    R<BaseOperationLogAuditMcpResultVO> findAuditHistory(String operator, String description, String type,
                                                        Integer days, Integer limit);
}
