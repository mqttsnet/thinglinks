package com.mqttsnet.thinglinks.service.alarm;

import com.mqttsnet.basic.base.service.SuperService;
import com.mqttsnet.thinglinks.dto.alarm.RuleAlarmActionConfigDTO;
import com.mqttsnet.thinglinks.dto.linkage.execution.PolicyContext;
import com.mqttsnet.thinglinks.entity.alarm.RuleAlarmRecord;
import com.mqttsnet.thinglinks.protocol.vo.param.DeviceAlarmNotificationRequestParam;
import com.mqttsnet.thinglinks.vo.param.linkage.RuleAlarmRecordHandleParamVO;
import com.mqttsnet.thinglinks.vo.result.alarm.RuleAlarmRecordDetailsResultVO;
import com.mqttsnet.thinglinks.vo.result.alarm.RuleAlarmRecordResultVO;
import com.mqttsnet.thinglinks.vo.save.alarm.RuleAlarmRecordSaveVO;
import com.mqttsnet.thinglinks.vo.update.alarm.RuleAlarmRecordUpdateVO;

import java.time.LocalDateTime;
import java.util.List;


/**
 * <p>
 * 业务接口
 * 告警记录表
 * </p>
 *
 * @author mqttsnet
 * @date 2023-09-09 21:15:22
 * @create [2023-09-09 21:15:22] [mqttsnet]
 */
public interface RuleAlarmRecordService extends SuperService<Long, RuleAlarmRecord> {

    /**
     * Save the alarm record.
     *
     * @param alarmRecordSaveVO Save parameters for alarm record
     * @return {@link RuleAlarmRecordSaveVO} Saved alarm record entity
     */
    RuleAlarmRecordSaveVO saveAlarmRecord(RuleAlarmRecordSaveVO alarmRecordSaveVO);

    /**
     * Update the alarm record.
     *
     * @param alarmRecordUpdateVO Update parameters for alarm record
     * @return {@link RuleAlarmRecordUpdateVO} Updated alarm record entity
     */
    RuleAlarmRecordUpdateVO updateAlarmRecord(RuleAlarmRecordUpdateVO alarmRecordUpdateVO);

    /**
     * Delete the alarm record.
     *
     * @param id ID of the alarm record to be deleted
     * @return {@link Boolean} True if successful, false otherwise
     */
    Boolean deleteAlarmRecord(Long id);

    /**
     * Get details of a specific alarm record.
     *
     * @param id ID of the alarm record
     * @return {@link RuleAlarmRecordDetailsResultVO} Details of the alarm record
     */
    RuleAlarmRecordDetailsResultVO getAlarmRecordDetails(Long id);

    /**
     * Fill rule and channel details for alarm record list results.
     *
     * @param records alarm record list
     */
    void fillAlarmRuleDetails(List<RuleAlarmRecordResultVO> records);

    /**
     * 按时间窗倒序查告警记录，并填充各自的告警规则详情。
     *
     * <p>{@code RuleAlarmRecordPageQuery} 只支持 {@code occurredTime} 精确相等，无法表达时间窗，
     * 故本方法自建查询条件。告警按租户持续累积无上限，调用方必须给时间窗与条数上限。
     *
     * <p><b>返回里没有设备字段，这是平台的既有事实而非本方法的疏漏</b>：
     * {@code RuleAlarmRecord} 落库时只写 alarmIdentification / occurredTime / contentData 等，
     * 不含 deviceIdentification，也没有指回规则条件的外键。设备身份只可能出现在
     * {@code contentData} 这段<b>用户自定义模板渲染出的自由文本</b>里，取决于模板写没写。
     *
     * @param alarmIdentification 告警规则标识，可空
     * @param handledStatus       处理状态，可空
     * @param since               起始时间，不能为空
     * @param limit               返回条数上限，多取一条用于判断是否被截断
     * @return 告警记录，按发生时间倒序
     */
    List<RuleAlarmRecordResultVO> findRecentAlarmRecords(String alarmIdentification,
                                                        Integer handledStatus,
                                                        LocalDateTime since,
                                                        int limit);


    /**
     * handle or solve alarm record
     *
     * @param recordHandleParamVO parameters
     * @return {@link RuleAlarmRecordUpdateVO} updated alarm record entity
     */
    RuleAlarmRecordUpdateVO handleOrSolveAlarmRecord(RuleAlarmRecordHandleParamVO recordHandleParamVO);

    /**
     * Trigger device alarm.
     *
     * @param notificationParam Device alarm notification parameters
     * @return {@link Boolean} Boolean value: true: successful, false: failed
     */
    boolean triggerDeviceAlarm(DeviceAlarmNotificationRequestParam notificationParam);

    /**
     * 场景联动触发设备告警,支持渠道级模板。
     *
     * @param actionConfig 触发告警动作配置
     * @param policyContext 规则执行上下文
     * @return 是否触发成功
     */
    boolean triggerDeviceAlarm(RuleAlarmActionConfigDTO actionConfig, PolicyContext policyContext);
}
