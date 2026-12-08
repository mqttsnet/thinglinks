package com.mqttsnet.thinglinks.service.execution.event.action.listener;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.cache.helper.LinkCacheDataHelper;
import com.mqttsnet.thinglinks.dto.alarm.RuleAlarmActionConfigDTO;
import com.mqttsnet.thinglinks.dto.linkage.RuleConditionActionPolicyDTO;
import com.mqttsnet.thinglinks.dto.linkage.execution.PolicyContext;
import com.mqttsnet.thinglinks.link.facade.DeviceCommandFacade;
import com.mqttsnet.thinglinks.protocol.vo.param.DeviceCommandWrapperParam;
import com.mqttsnet.thinglinks.service.alarm.RuleAlarmRecordService;
import com.mqttsnet.thinglinks.service.alarm.RuleNotificationTemplateService;
import com.mqttsnet.thinglinks.service.execution.event.action.AlertActionEvent;
import com.mqttsnet.thinglinks.service.execution.event.action.CommandActionEvent;
import com.mqttsnet.thinglinks.service.execution.event.action.ForwardActionEvent;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * -----------------------------------------------------------------------------
 * File Name: RuleConditionActionEventListener
 * -----------------------------------------------------------------------------
 * Description:
 * 规则条件动作事件监听
 * -----------------------------------------------------------------------------
 *
 * @author mqttsnet
 * @version 1.0
 * -----------------------------------------------------------------------------
 * Revision History:
 * Date         Author          Version     Description
 * --------      --------     -------   --------------------
 * 2023/12/17       mqttsnet        1.0        Initial creation
 * -----------------------------------------------------------------------------
 * @email
 * @date 2023/12/17 20:33
 */
@Slf4j
@Component
public class RuleConditionActionEventListener {

    private final ObjectMapper objectMapper = JsonMapper.builderWithJackson2Defaults()
                .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .build();


    private final LinkCacheDataHelper linkCacheDataHelper;

    @Autowired
    private DeviceCommandFacade deviceCommandApi;

    @Autowired
    private RuleAlarmRecordService ruleAlarmRecordService;

    @Autowired
    private RuleNotificationTemplateService ruleNotificationTemplateService;

    public RuleConditionActionEventListener(LinkCacheDataHelper linkCacheDataHelper) {
        this.linkCacheDataHelper = linkCacheDataHelper;
    }


    /**
     * 命令下发动作。
     *
     * <p>失败一律向上抛:调用方 {@code ActionProcessorService.executeAction} 按动作各自 try/catch,
     * 抛出只把本动作的执行日志记成失败,不影响同条件下的其它动作。
     */
    @EventListener
    public void onCommandActionEvent(CommandActionEvent event) {
        RuleConditionActionPolicyDTO actionPolicyDTO = event.getActionPolicyDTO();
        log.debug("规则条件动作事件监听：{}", actionPolicyDTO);

        DeviceCommandWrapperParam commandWrapper;
        try {
            // Convert actionContent to DeviceCommandWrapperParam
            commandWrapper = objectMapper.readValue(actionPolicyDTO.getActionContent(), DeviceCommandWrapperParam.class);
        } catch (JacksonException e) {
            log.error("JSON processing error while converting actionContent to DeviceCommandWrapperParam: {}", e.getMessage(), e);
            throw BizException.wrap("Invalid command action content", e);
        }

        // Call the issueCommands method with the converted object
        R<?> response = deviceCommandApi.issueCommands(commandWrapper);
        // 下游返回业务失败(设备离线/命令不存在)也是失败,不能只看有没有抛异常
        if (response == null || !Boolean.TRUE.equals(response.getIsSuccess())) {
            String msg = response == null ? "no response" : response.getMsg();
            log.error("Device command dispatch failed: {}", msg);
            throw BizException.wrap("Device command dispatch failed: " + msg);
        }
        log.debug("Issued commands: {}", response.getData());
    }

    @EventListener
    public void onAlertActionEvent(AlertActionEvent event) {
        RuleConditionActionPolicyDTO actionPolicyDTO = event.getActionPolicyDTO();
        PolicyContext policyContext = event.getPolicyContext();
        log.debug("规则条件动作事件监听：{}", actionPolicyDTO);

        try {
            RuleAlarmActionConfigDTO actionConfig = ruleNotificationTemplateService.parseActionConfig(actionPolicyDTO.getActionContent());
            ruleAlarmRecordService.triggerDeviceAlarm(actionConfig, policyContext);
        } catch (Exception e) {
            log.error("Error triggering device alarm: {}", e.getMessage(), e);
            if (e instanceof RuntimeException) {
                throw (RuntimeException) e;
            }
            throw new IllegalStateException("Error triggering device alarm", e);
        }
    }

    /**
     * 数据转发动作 —— 尚未实现。
     *
     * <p>显式抛出而不是空实现返回:空实现会被动作执行日志记成成功。
     * 需要把数据外推到第三方时用数据桥接(dataBridge)。
     */
    @EventListener
    public void onForwardActionEvent(ForwardActionEvent event) {
        RuleConditionActionPolicyDTO actionPolicyDTO = event.getActionPolicyDTO();
        log.error("FORWARD action is not implemented yet, use data bridge instead. actionContent={}",
                actionPolicyDTO.getActionContent());
        throw BizException.wrap("FORWARD action is not implemented yet");
    }


}
