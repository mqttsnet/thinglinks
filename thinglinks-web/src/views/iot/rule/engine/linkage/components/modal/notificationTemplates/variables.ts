import type { RuleNotificationVariableGroup } from '/@/api/iot/rule/engine/linkage/notification';

import { useI18n } from '/@/hooks/web/useI18n';

const { t } = useI18n();
const consoleOrigin = typeof window === 'undefined' ? '' : window.location.origin;
const sampleRuleUrl = `${consoleOrigin}/#/engine/linkage/save?id=691884008387597318&type=handleView`;

export const FALLBACK_NOTIFICATION_VARIABLE_GROUPS: RuleNotificationVariableGroup[] = [
  {
    groupCode: 'rule',
    groupName: t('iot.link.engine.linkage.notificationVariableGroups.rule'),
    variables: [
      {
        key: 'rule.name',
        placeholder: '${rule.name}',
        label: t('iot.link.engine.linkage.notificationVariables.ruleName.label'),
        description: t('iot.link.engine.linkage.notificationVariables.ruleName.description'),
        // i18n-ignore: 示例数据，界面不显示
        sample: '设备离线告警联动',
      },
      {
        key: 'rule.identification',
        placeholder: '${rule.identification}',
        label: t('iot.link.engine.linkage.notificationVariables.ruleIdentification.label'),
        description: t(
          'iot.link.engine.linkage.notificationVariables.ruleIdentification.description',
        ),
        sample: '691884008387597318',
      },
      {
        key: 'rule.executionId',
        placeholder: '${rule.executionId}',
        label: t('iot.link.engine.linkage.notificationVariables.ruleExecutionId.label'),
        description: t('iot.link.engine.linkage.notificationVariables.ruleExecutionId.description'),
        sample: '764352343040583682',
      },
    ],
  },
  {
    groupCode: 'alarm',
    groupName: t('iot.link.engine.linkage.notificationVariableGroups.alarm'),
    variables: [
      {
        key: 'alarm.name',
        placeholder: '${alarm.name}',
        label: t('iot.link.engine.linkage.notificationVariables.alarmName.label'),
        description: t('iot.link.engine.linkage.notificationVariables.alarmName.description'),
        // i18n-ignore: 示例数据，界面不显示
        sample: '设备离线告警',
      },
      {
        key: 'alarm.identification',
        placeholder: '${alarm.identification}',
        label: t('iot.link.engine.linkage.notificationVariables.alarmIdentification.label'),
        description: t(
          'iot.link.engine.linkage.notificationVariables.alarmIdentification.description',
        ),
        sample: 'ALARM_DEVICE_OFFLINE',
      },
      {
        key: 'alarm.scene',
        placeholder: '${alarm.scene}',
        label: t('iot.link.engine.linkage.notificationVariables.alarmScene.label'),
        description: t('iot.link.engine.linkage.notificationVariables.alarmScene.description'),
        // i18n-ignore: 示例数据，界面不显示
        sample: '设备状态',
      },
      {
        key: 'alarm.level',
        placeholder: '${alarm.level}',
        label: t('iot.link.engine.linkage.notificationVariables.alarmLevel.label'),
        description: t('iot.link.engine.linkage.notificationVariables.alarmLevel.description'),
        sample: '2',
      },
    ],
  },
  {
    groupCode: 'device',
    groupName: t('iot.link.engine.linkage.notificationVariableGroups.device'),
    variables: [
      {
        key: 'product.name',
        placeholder: '${product.name}',
        label: t('iot.link.engine.linkage.notificationVariables.productName.label'),
        description: t('iot.link.engine.linkage.notificationVariables.productName.description'),
        // i18n-ignore: 示例数据，界面不显示
        sample: '全志F135水晶球',
      },
      {
        key: 'product.identification',
        placeholder: '${product.identification}',
        label: t('iot.link.engine.linkage.notificationVariables.productIdentification.label'),
        description: t(
          'iot.link.engine.linkage.notificationVariables.productIdentification.description',
        ),
        sample: '2992007290322944',
      },
      {
        key: 'device.name',
        placeholder: '${device.name}',
        label: t('iot.link.engine.linkage.notificationVariables.deviceName.label'),
        description: t('iot.link.engine.linkage.notificationVariables.deviceName.description'),
        // i18n-ignore: 示例数据，界面不显示
        sample: '测试普通设备01',
      },
      {
        key: 'device.identification',
        placeholder: '${device.identification}',
        label: t('iot.link.engine.linkage.notificationVariables.deviceIdentification.label'),
        description: t(
          'iot.link.engine.linkage.notificationVariables.deviceIdentification.description',
        ),
        sample: '3752151419551745',
      },
    ],
  },
  {
    groupCode: 'trigger',
    groupName: t('iot.link.engine.linkage.notificationVariableGroups.trigger'),
    variables: [
      {
        key: 'trigger.time',
        placeholder: '${trigger.time}',
        label: t('iot.link.engine.linkage.notificationVariables.triggerTime.label'),
        description: t('iot.link.engine.linkage.notificationVariables.triggerTime.description'),
        sample: '2026-07-05 01:45:46',
      },
      {
        key: 'trigger.actionType',
        placeholder: '${trigger.actionType}',
        label: t('iot.link.engine.linkage.notificationVariables.triggerActionType.label'),
        description: t(
          'iot.link.engine.linkage.notificationVariables.triggerActionType.description',
        ),
        sample: 'DISCONNECT',
      },
      {
        key: 'trigger.payloadKind',
        placeholder: '${trigger.payloadKind}',
        label: t('iot.link.engine.linkage.notificationVariables.triggerPayloadKind.label'),
        description: t(
          'iot.link.engine.linkage.notificationVariables.triggerPayloadKind.description',
        ),
        sample: 'THING_MODEL',
      },
      {
        key: 'trigger.rawMessage',
        placeholder: '${trigger.rawMessage}',
        label: t('iot.link.engine.linkage.notificationVariables.triggerRawMessage.label'),
        description: t(
          'iot.link.engine.linkage.notificationVariables.triggerRawMessage.description',
        ),
        sample: '{"status":"offline"}',
      },
    ],
  },
  {
    groupCode: 'link',
    groupName: t('iot.link.engine.linkage.notificationVariableGroups.link'),
    variables: [
      {
        key: 'link.ruleUrl',
        placeholder: '${link.ruleUrl}',
        label: t('iot.link.engine.linkage.notificationVariables.linkRuleUrl.label'),
        description: t('iot.link.engine.linkage.notificationVariables.linkRuleUrl.description'),
        sample: sampleRuleUrl,
      },
      {
        key: 'link.executionLogUrl',
        placeholder: '${link.executionLogUrl}',
        label: t('iot.link.engine.linkage.notificationVariables.linkExecutionLogUrl.label'),
        description: t(
          'iot.link.engine.linkage.notificationVariables.linkExecutionLogUrl.description',
        ),
        sample: sampleRuleUrl,
      },
    ],
  },
];
