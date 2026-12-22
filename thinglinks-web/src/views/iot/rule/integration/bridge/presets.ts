/**
 * 桥接规则的"加载示例配置"预设。
 *
 * <p>按 direction 分两组：
 * <ul>
 *   <li>{@link outboundPresets} ── 平台 → 第三方常见场景（设备数据透传 / 告警分流 / 状态监听等）</li>
 *   <li>{@link inboundPresets} ── 第三方 → 平台常见场景（数据回写 / 跨平台联动）</li>
 * </ul>
 *
 * @author mqttsnet
 * @since 2026-04-28
 */

import type { OutboundExamplePreset, InboundExamplePreset } from './dto';
import { BridgeWildcard } from './dto';
import { useI18n } from '/@/hooks/web/useI18n';

const { t } = useI18n();

// ============================== 出站预设 ==============================

export const outboundPresets: OutboundExamplePreset[] = [
  {
    key: 'all_publish_kafka',
    label: t('iot.rule.integration.bridge.presets.all_publish_kafka.label'),
    description: t('iot.rule.integration.bridge.presets.all_publish_kafka.description'),
    requireSourceType: 'KAFKA',
    match: {
      productIdentifications: [BridgeWildcard.ALL],
      actionTypes: ['PUBLISH'],
      // topicPatterns 留空 = 不约束 topic,任意 topic 都命中
    },
    action: {
      payloadFormat: 'JSON',
      payloadTemplate: '${event.payload}',
      kafka: {
        partitionKey: '${deviceIdentification}',
        headers: '{"X-Source":"thinglinks","X-Tenant":"${tenantId}"}',
      },
    },
  },
  {
    key: 'alarm_temperature_kafka',
    label: t('iot.rule.integration.bridge.presets.alarm_temperature_kafka.label'),
    description: t('iot.rule.integration.bridge.presets.alarm_temperature_kafka.description'),
    requireSourceType: 'KAFKA',
    match: {
      productIdentifications: ['productA'],
      actionTypes: ['PUBLISH'],
      topicPatterns: ['$thing/up/property/+/+'],
      payloadFilter: {
        type: 'JSON_PATH',
        expression: '$.temperature > 80',
      },
    },
    action: {
      payloadFormat: 'JSON',
      kafka: {
        partitionKey: '${productIdentification}',
      },
    },
  },
  {
    key: 'heartbeat_redis',
    label: t('iot.rule.integration.bridge.presets.heartbeat_redis.label'),
    description: t('iot.rule.integration.bridge.presets.heartbeat_redis.description'),
    requireSourceType: 'REDIS',
    match: {
      productIdentifications: [BridgeWildcard.ALL],
      actionTypes: ['CONNECT', 'CLOSE', 'DISCONNECT'],
    },
    action: {
      payloadFormat: 'JSON',
      redis: {
        command: 'XADD',
        keyTemplate: 'iot:heartbeat:${tenantId}',
        ttlSeconds: 86400,
      },
    },
  },
  {
    key: 'all_to_http',
    label: t('iot.rule.integration.bridge.presets.all_to_http.label'),
    description: t('iot.rule.integration.bridge.presets.all_to_http.description'),
    requireSourceType: 'HTTP',
    match: {
      productIdentifications: [BridgeWildcard.ALL],
      actionTypes: ['PUBLISH'],
      // topicPatterns 留空 = 不约束 topic
    },
    action: {
      payloadFormat: 'JSON',
      http: {
        headers: '{"X-Source":"thinglinks"}',
        bodyWrap: false,
      },
    },
  },
  {
    key: 'webhook_dingtalk',
    label: t('iot.rule.integration.bridge.presets.webhook_dingtalk.label'),
    description: t('iot.rule.integration.bridge.presets.webhook_dingtalk.description'),
    requireSourceType: 'WEBHOOK',
    match: {
      productIdentifications: [BridgeWildcard.ALL],
      actionTypes: ['PUBLISH'],
      payloadFilter: {
        type: 'JSON_PATH',
        expression: '$.alarm == true',
      },
    },
    action: {
      payloadFormat: 'JSON',
      webhook: {
        headers: '{"Content-Type":"application/json"}',
      },
    },
  },
  {
    key: 'storage_mysql',
    label: t('iot.rule.integration.bridge.presets.storage_mysql.label'),
    description: t('iot.rule.integration.bridge.presets.storage_mysql.description'),
    requireSourceType: 'MYSQL',
    match: {
      productIdentifications: [BridgeWildcard.ALL],
      actionTypes: ['PUBLISH'],
    },
    action: {
      payloadFormat: 'JSON',
      mysql: {
        columnMapping:
          '{"device_id":"${deviceIdentification}","ts":"${timestamp}","payload":"${payload}"}',
        onDuplicate: 'INSERT',
      },
    },
  },
  {
    key: 'iot_to_tdengine',
    label: t('iot.rule.integration.bridge.presets.iot_to_tdengine.label'),
    description: t('iot.rule.integration.bridge.presets.iot_to_tdengine.description'),
    requireSourceType: 'TDENGINE',
    match: {
      productIdentifications: [BridgeWildcard.ALL],
      actionTypes: ['PUBLISH'],
    },
    action: {
      payloadFormat: 'JSON',
      tdengine: {
        childTableTemplate: 'd_${deviceIdentification}',
        tagsMapping: '{"productId":"${productId}","deviceId":"${deviceIdentification}"}',
        columnMapping: '{"ts":"${timestamp}","value":"${payload}"}',
      },
    },
  },
  {
    key: 'iot_to_clickhouse',
    label: t('iot.rule.integration.bridge.presets.iot_to_clickhouse.label'),
    description: t('iot.rule.integration.bridge.presets.iot_to_clickhouse.description'),
    requireSourceType: 'CLICKHOUSE',
    match: {
      productIdentifications: [BridgeWildcard.ALL],
      actionTypes: ['PUBLISH'],
    },
    action: {
      payloadFormat: 'JSON',
      clickhouse: {
        columnMapping:
          '{"ts":"${timestamp}","device_id":"${deviceIdentification}","payload":"${payload}"}',
      },
    },
  },
  {
    key: 'iot_to_influxdb',
    label: t('iot.rule.integration.bridge.presets.iot_to_influxdb.label'),
    description: t('iot.rule.integration.bridge.presets.iot_to_influxdb.description'),
    requireSourceType: 'INFLUXDB',
    match: {
      productIdentifications: [BridgeWildcard.ALL],
      actionTypes: ['PUBLISH'],
    },
    action: {
      payloadFormat: 'JSON',
      influxdb: {
        tagsMapping: '{"productId":"${productId}","deviceId":"${deviceIdentification}"}',
        fieldsMapping: '{"value":"${payload}"}',
      },
    },
  },
  {
    key: 'iot_to_iotdb',
    label: t('iot.rule.integration.bridge.presets.iot_to_iotdb.label'),
    description: t('iot.rule.integration.bridge.presets.iot_to_iotdb.description'),
    requireSourceType: 'IOTDB',
    match: {
      productIdentifications: [BridgeWildcard.ALL],
      actionTypes: ['PUBLISH'],
    },
    action: {
      payloadFormat: 'JSON',
      iotdb: {
        timeseriesTemplateOverride: 'root.iot.${productId}.${deviceIdentification}',
        columnMapping: '{"value":"${payload}"}',
      },
    },
  },
  {
    key: 'iot_to_postgresql',
    label: t('iot.rule.integration.bridge.presets.iot_to_postgresql.label'),
    description: t('iot.rule.integration.bridge.presets.iot_to_postgresql.description'),
    requireSourceType: 'POSTGRESQL',
    match: {
      productIdentifications: [BridgeWildcard.ALL],
      actionTypes: ['PUBLISH'],
    },
    action: {
      payloadFormat: 'JSON',
      postgresql: {
        columnMapping:
          '{"device_id":"${deviceIdentification}","ts":"${timestamp}","payload":"${payload}"}',
        onConflictOverride: 'UPSERT',
      },
    },
  },
  {
    key: 'iot_to_mongodb',
    label: t('iot.rule.integration.bridge.presets.iot_to_mongodb.label'),
    description: t('iot.rule.integration.bridge.presets.iot_to_mongodb.description'),
    requireSourceType: 'MONGODB',
    match: {
      productIdentifications: [BridgeWildcard.ALL],
      actionTypes: ['PUBLISH'],
    },
    action: {
      payloadFormat: 'JSON',
      mongodb: { writeModeOverride: 'UPSERT' },
    },
  },
  {
    key: 'iot_to_pulsar',
    label: t('iot.rule.integration.bridge.presets.iot_to_pulsar.label'),
    description: t('iot.rule.integration.bridge.presets.iot_to_pulsar.description'),
    requireSourceType: 'PULSAR',
    match: {
      productIdentifications: [BridgeWildcard.ALL],
      actionTypes: ['PUBLISH'],
    },
    action: {
      payloadFormat: 'JSON',
      pulsar: {
        messageKey: '${deviceIdentification}',
        sendModeOverride: 'ASYNC',
      },
    },
  },
];

// ============================== 入站预设 ==============================

export const inboundPresets: InboundExamplePreset[] = [
  {
    key: 'mqtt_forward',
    label: t('iot.rule.integration.bridge.presets.mqtt_forward.label'),
    description: t('iot.rule.integration.bridge.presets.mqtt_forward.description'),
    match: {
      subscriptionSourceIds: [],
    },
    action: {
      targetHandler: 'MQTT_FORWARD',
      targetProductIdentification: 'productA',
      targetTopicTemplate: '$thing/up/property/${productId}/${msg.deviceId}',
      fieldMapping: JSON.stringify(
        [
          { sourceField: 'device_id', targetField: 'deviceIdentification' },
          { sourceField: 'ts', targetField: 'timestamp', transform: 'TIMESTAMP_TO_LONG' },
        ],
        null,
        2,
      ),
    },
  },
  {
    key: 'raw_insert',
    label: t('iot.rule.integration.bridge.presets.raw_insert.label'),
    description: t('iot.rule.integration.bridge.presets.raw_insert.description'),
    match: {
      subscriptionSourceIds: [],
    },
    action: {
      targetHandler: 'RAW_INSERT',
      fieldMapping: JSON.stringify(
        [{ sourceField: 'device_id', targetField: 'deviceIdentification' }],
        null,
        2,
      ),
    },
  },
  {
    key: 'rule_trigger',
    label: t('iot.rule.integration.bridge.presets.rule_trigger.label'),
    description: t('iot.rule.integration.bridge.presets.rule_trigger.description'),
    match: {
      subscriptionSourceIds: [],
    },
    action: {
      targetHandler: 'RULE_TRIGGER',
    },
  },
];
