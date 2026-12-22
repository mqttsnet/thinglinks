export default {
  table: { title: 'Bridge Rule List' },
  id: 'ID',
  appId: 'Application',
  ruleName: 'Rule Name',
  ruleCode: 'Rule Code',
  direction: 'Direction',
  dataSourceId: 'Data Source',
  matchConfigJson: 'Match Conditions',
  actionConfigJson: 'Action Config',
  qos: 'QoS',
  rateLimitQps: 'Rate Limit (QPS)',
  retryMaxTimes: 'Max Retries',
  retryBackoffMs: 'Retry Backoff (ms)',
  timeoutMs: 'Timeout (ms)',
  deadLetterDataSourceId: 'Dead Letter Source',
  enable: 'Enabled',
  priority: 'Priority',
  extendParams: 'Extra Params',
  remark: 'Remarks',
  createdTime: 'Created At',
  createdBy: 'Created By',
  updatedTime: 'Updated At',
  updatedBy: 'Updated By',
  switchView: 'Switch View',
  group: {
    basic: 'Basic Info',
    match: 'Match Conditions',
    action: 'Action Config',
    fallback: 'Flow Control / Retry Override',
    extras: 'Advanced',
  },
  helpMessage: {
    ruleName: 'Friendly rule name shown in lists & cards',
    ruleCode: 'Business code referenced by external systems; auto-generated if blank',
    appId: 'Owning application scope, for multi-tenant rule isolation',
    direction: 'Outbound = platform → 3rd party; Inbound = 3rd party → platform',
    dataSourceId:
      'Pick existing data source; the "Action Config" section adapts to its protocol type',
    qos: 'Rule-level QoS override; NULL = inherit data source default_qos',
    rateLimitQps: 'Rule-level QPS limit override; NULL = inherit; 0 = unlimited',
    retryMaxTimes: 'Rule-level max retries override; NULL = inherit data source default',
    retryBackoffMs: 'Rule-level initial backoff override; NULL = inherit data source default',
    timeoutMs: 'Rule-level send timeout override; NULL = inherit data source default',
    priority: 'Lower = matched first; ties broken by this value',
    remark: 'Optional, for your own reference',
    overrideTip:
      'NULL fields inherit data source defaults; the "Effective" column shows runtime values',
  },
  placeholder: {
    ruleName: 'e.g. Temp Alarm → Business A Kafka',
    ruleCode: 'Auto-generated if blank',
    fallbackNullDefault: 'NULL = inherit data source default',
    remark: 'Optional, for your own reference',
  },
  card: {
    nameFallback: 'Unnamed Rule',
  },
  detail: {
    title: 'Bridge Rule Details',
    metric: {
      direction: 'Direction',
      dataSource: 'Data Source',
      dataSourceName: 'Source Name',
      priority: 'Priority',
      enable: 'Status',
    },
    tabs: {
      match: 'Match',
      action: 'Action',
      override: 'Override',
      stats: '24h Stats',
      log: 'Recent Logs',
      meta: 'Metadata',
    },
    runTest: 'Test Send',
    refresh: 'Refresh',
    edit: 'Edit',
    enableSuccess: 'Enabled',
    disableSuccess: 'Disabled',
    overrideHint:
      'NULL = inherit the data source default; non-empty overrides it. The "Effective" column shows the runtime value.',
    actualEffective: 'Effective',
    field: 'Field',
    ruleValue: 'Rule Value',
    dsDefault: 'Data Source Default',
    statsEmpty: 'No 24h statistics',
    stats: {
      title: 'Execution Distribution (by Hour)',
      success: 'Success',
      failed: 'Failed',
      deadLetter: 'Dead Letter',
      avgLatency: 'Avg Latency',
      count: 'Count',
    },
    logEmpty: 'No logs',
    viewAllLogs: 'View All Logs',
    encryptedHint: 'Action config is encrypted at rest; sensitive fields are masked in production',
  },
  action: {
    add: 'New Rule',
    edit: 'Edit Rule',
    delete: 'Delete Rule',
    enable: 'Enable',
    disable: 'Disable',
    test: 'Test Send',
    copy: 'Copy',
    detail: 'Details',
  },
  status: {
    enabled: 'Enabled',
    disabled: 'Disabled',
  },
  tips: {
    enableMustTestPass: 'Run "Test Send" successfully before enabling.',
    enableSourceRequired: 'Linked data source is not enabled. Enable the data source first.',
    deleteEnabled: 'Cannot delete an enabled rule. Disable it first.',
    actionConfigEncrypted:
      'Note: Action Config is encrypted on disk; list API masks plaintext (prevents inline token leak).',
    testSinkSuccess: 'Send successful',
    testSinkFailed: 'Send failed',
    ruleIdMissing: 'Rule ID is missing',
    sampleJsonInvalid: 'Invalid sample envelope JSON: {message}',
    testSinkFailedReason: 'Send failed: {reason}',
  },
  testSink: {
    sampleLabel: 'Sample envelope (JSON, sent as byte[] body to the sink)',
    samplePlaceholder:
      'Enter a JSON envelope with tenantId / productIdentification / deviceIdentification / actionType / topic / payload / ts fields',
    result: 'Send Result',
    latency: 'Latency',
    unknownError: 'Unknown error',
  },
  // ============================== match config schema segments ==============================
  matchConfig: {
    outbound: {
      productIdentifications: {
        label: 'Product Identifiers',
        placeholder: 'Type identifier and press Enter; "all" matches all products',
        help: 'At least one; ["all"] = all products (also accepts "*"); comma- or space-separated',
      },
      actionTypes: {
        label: 'Event Types',
        placeholder: 'Multi-select; all or empty = match every action',
        help: 'PUBLISH / CONNECT / CLOSE / DISCONNECT etc.; at least one or pick all',
      },
      topicPatterns: {
        label: 'MQTT Topic Patterns',
        // contains literal ${} placeholders — message function avoids vue-i18n interpolation
        help: () =>
          'Multi-select; pick from product base topics via the "Pick Topic" button or write a custom MQTT pattern with +/# wildcards and ${app_id}/${device_identification} placeholders. Empty = no topic constraint, any topic matches.',
      },
      payloadKinds: {
        label: 'Payload Kinds',
        placeholder: 'Multi-select; empty = consume RAW payload only by default',
        help: 'Controls which payload kind the rule consumes. Empty = consume RAW payload only by default; tick "Thing-model data" (THING_MODEL) to bridge thing-model data.',
      },
      deviceIdentifications: {
        label: 'Device Identifier Filter',
        placeholder: 'Specific identifiers; empty = no restriction',
        help: 'Optional; only matches listed devices when filled',
      },
      deviceTagsAny: {
        label: 'Device Tag (Any)',
        placeholder: 'Match if device has any of these tags',
        help: 'Optional; requires the device to carry at least one of the tags',
      },
      payloadFilterType: {
        label: 'Payload Filter Type',
        help: 'Advanced; filter events by payload content',
      },
      payloadFilterExpression: {
        label: 'Payload Filter Expression',
        placeholder: '$.temperature > 80',
        help: 'JSON_PATH / SpEL / Groovy expression',
      },
      timeWindowCronExpr: {
        label: 'Time Window (Cron)',
        placeholder: '0 0 9-18 ? * MON-FRI',
        help: 'Optional; rule only matches when cron condition holds',
      },
    },
    inbound: {
      subscriptionSourceIds: {
        label: 'Subscription Sources',
        placeholder: 'Pick the subscription sources this rule consumes (multi)',
        help: 'Multi-select; rule consumes messages from these sources',
      },
      messageFilterType: { label: 'Message Filter Type' },
      messageFilterExpression: {
        label: 'Filter Expression',
        placeholder: "$.event_type == 'data_report'",
      },
    },
    payloadFilterOpts: {
      NONE: 'NONE (no filter)',
      JSON_PATH: 'JSON_PATH',
      SPEL: 'SPEL',
      GROOVY: 'GROOVY',
    },
  },
  // ============================== action config schema segments ==============================
  actionForm: {
    overrideSuffix: ' (Override)',
    dsDefaultPlaceholder: 'Empty = inherit data source default',
    enums: {
      INSERT: 'INSERT',
      UPDATE: 'UPDATE',
      UPSERT: 'UPSERT',
      IGNORE: 'IGNORE',
      SYNC: 'SYNC',
      ASYNC: 'ASYNC',
      LPUSH: 'LPUSH',
      RPUSH: 'RPUSH',
      XADD: 'XADD',
      PUBLISH: 'PUBLISH',
      SET: 'SET',
    },
    common: {
      payloadFormat: {
        label: 'Payload Format',
        opt_JSON: 'JSON',
        opt_STRING: 'STRING',
        opt_HEX: 'HEX',
        opt_RAW: 'RAW',
      },
      payloadTemplate: {
        label: 'Payload Template',
        placeholder: '[event.payload] (default passthrough)',
        help: 'Placeholder template; empty = pass envelope through; e.g. [event.payload] / [tenantId] / [productId]',
      },
    },
    inbound: {
      targetHandler: {
        label: 'Handler',
        help: 'Defines the downstream path for the inbound message',
        opt_MQTT_FORWARD: 'MQTT_FORWARD (impersonate device publish)',
        opt_RAW_INSERT: 'RAW_INSERT (write DeviceAction directly)',
        opt_RULE_TRIGGER: 'RULE_TRIGGER (trigger Scene Linkage)',
      },
      mqttForward: {
        targetProductIdentification: {
          label: 'Target Product Identifier',
          placeholder: 'productA',
          help: 'Product the impersonated device belongs to',
        },
        targetTopicTemplate: {
          label: 'Target Topic Template',
          placeholder: '$thing/up/property/[productId]/[msg.deviceId]',
          help: 'Placeholders: [productId] [msg.xxx]',
        },
        fieldMapping: {
          label: 'Field Mapping',
          placeholder:
            '["sourceField":"device_id","targetField":"deviceIdentification","sourceField":"ts","targetField":"timestamp","transform":"TIMESTAMP_TO_LONG"]',
          help: 'JSON array: 3rd-party field → platform field',
        },
      },
      rawInsert: {
        fieldMapping: {
          label: 'Field Mapping',
          placeholder: '["sourceField":"device_id","targetField":"deviceIdentification"]',
          help: 'JSON array; mapping for the DeviceAction table',
        },
      },
      ruleTrigger: {
        triggerRuleId: {
          label: 'Trigger Rule ID',
          placeholder: 'Scene Linkage rule ID',
          help: 'Inbound message is dispatched to the rule engine; fill the rule primary key',
        },
      },
    },
    proto: {
      kafka: {
        partitionKey: {
          label: 'Partition Key Template',
          help: 'For consistent-hash partitioning by device ID',
        },
        headers: { label: 'Custom Headers', help: 'JSON' },
      },
      redis: {
        command: { label: 'Write Command' },
        keyTemplate: { label: 'Key Template' },
        ttlSeconds: { label: 'TTL Seconds', placeholder: 'For SET / XADD; 0 = no expiry' },
      },
      rocketmq: {
        tag: { label: 'Tag Template' },
        hashKey: {
          label: 'Ordered hashKey',
          help: 'Same hashKey routes to the same queue; ensures ordered consumption',
        },
      },
      rabbitmq: {
        routingKey: { label: 'Routing Key' },
        properties: { label: 'Custom Properties', help: 'AMQP message properties JSON' },
      },
      mysql: {
        columnMapping: {
          label: 'Column Mapping',
          placeholder:
            '"device_id":"[deviceIdentification]","ts":"[timestamp]","payload":"[payload]"',
          help: 'JSON; empty = inherit data source default',
        },
        onDuplicate: { label: 'Conflict Strategy' },
      },
      http: {
        headers: { label: 'Custom Headers' },
        queryParams: { label: 'Query Params' },
        bodyWrap: {
          label: 'Body Wrap',
          help: () => 'false = send payload directly; true = wrap as {data: payload}',
        },
      },
      webhook: {
        headers: { label: 'Custom Headers' },
      },
      mqtt: {
        topicTemplate: { label: 'Topic Template' },
        qos: {
          label: 'QoS',
          opt_0: '0 - fire-forget',
          opt_1: '1 - at-least-once',
          opt_2: '2 - exactly-once',
        },
        retained: { label: 'Retained Message' },
      },
      tdengine: {
        superTableOverride: { label: 'Super Table' },
        childTableTemplate: { label: 'Child Table Template' },
        tagsMapping: { label: 'TAGS Mapping' },
        columnMapping: { label: 'Column Mapping' },
      },
      clickhouse: {
        tableOverride: { label: 'Target Table' },
        columnMapping: { label: 'Column Mapping' },
      },
      influxdb: {
        measurementOverride: { label: 'Measurement' },
        tagsMapping: { label: 'Tags Mapping' },
        fieldsMapping: { label: 'Fields Mapping' },
      },
      iotdb: {
        timeseriesTemplateOverride: { label: 'Timeseries Template' },
        columnMapping: { label: 'Column Mapping' },
      },
      postgresql: {
        tableOverride: {
          label: 'Target Table',
          placeholder: 'Empty = inherit data source default (schema.table)',
        },
        columnMapping: {
          label: 'Column Mapping',
          placeholder: '"device_id":"[deviceIdentification]","payload":"[payload]"',
        },
        onConflict: { label: 'Conflict Strategy' },
      },
      mongodb: {
        collectionOverride: { label: 'Collection' },
        writeModeOverride: { label: 'Write Mode' },
      },
      pulsar: {
        topicOverride: { label: 'Topic' },
        messageKey: {
          label: 'Message Key',
          help: 'Affects Pulsar routing / Key_Shared subscription',
        },
        messageProperties: { label: 'Message Properties' },
        sendModeOverride: { label: 'Send Mode' },
      },
      dm: {
        tableOverride: {
          label: 'Target Table',
          placeholder: 'Empty = inherit data source default (schema.table, e.g. IOT.iot_data)',
        },
        columnMapping: {
          label: 'Column Mapping',
          placeholder: '"device_id":"[deviceIdentification]","payload":"[payload]"',
        },
        onDuplicate: { label: 'Conflict Strategy' },
      },
      kingbase: {
        tableOverride: {
          label: 'Target Table',
          placeholder: 'Empty = inherit data source default (schema.table)',
        },
        columnMapping: {
          label: 'Column Mapping',
          placeholder: '"device_id":"[deviceIdentification]","payload":"[payload]"',
        },
        onConflict: { label: 'Conflict Strategy' },
      },
    },
  },
  presets: {
    all_publish_kafka: {
      label: 'All PUBLISH → Kafka',
      description: 'Mirror all device data to a third-party Kafka (most common, no setup)',
    },
    alarm_temperature_kafka: {
      label: 'Temperature Alarm → Kafka',
      description: 'Filter temperature > 80 with JSONPath and send to the alarm channel',
    },
    heartbeat_redis: {
      label: 'Heartbeat Events → Redis Stream',
      description: 'Write CONNECT/DISCONNECT events to a Redis Stream for monitoring dashboards',
    },
    all_to_http: {
      label: 'All Data → HTTP API',
      description: 'POST all PUBLISH events to your HTTP API',
    },
    webhook_dingtalk: {
      label: 'Alarm Events → DingTalk Webhook',
      description: 'Send high-temperature alarms to a DingTalk bot with an HMAC_SHA256 signature',
    },
    storage_mysql: {
      label: 'Device Data → MySQL History Table',
      description: 'Archive all PUBLISH events to MySQL, one table per product',
    },
    iot_to_tdengine: {
      label: 'IoT Data → TDengine',
      description:
        'Write device PUBLISH data to a TDengine super table (preferred for IoT time series)',
    },
    iot_to_clickhouse: {
      label: 'IoT Data → ClickHouse OLAP',
      description: 'Write device data to a ClickHouse wide table for real-time analytics',
    },
    iot_to_influxdb: {
      label: 'IoT Data → InfluxDB v2',
      description:
        'Write device data to an InfluxDB v2 measurement (open-source time series ecosystem)',
    },
    iot_to_iotdb: {
      label: 'IoT Data → Apache IoTDB',
      description: 'Write device data to IoTDB time series (edge and cloud)',
    },
    iot_to_postgresql: {
      label: 'IoT Data → PostgreSQL UPSERT',
      description: 'UPSERT device data into PostgreSQL (idempotent on the device_id + ts key)',
    },
    iot_to_mongodb: {
      label: 'IoT Data → MongoDB UPSERT',
      description: 'UPSERT into MongoDB by device (keeps the latest record per device)',
    },
    iot_to_pulsar: {
      label: 'IoT Data → Apache Pulsar',
      description: 'Deliver device data to a Pulsar topic (multi-tenant, high throughput)',
    },
    mqtt_forward: {
      label: 'MQTT Forward (Simulated Device Publish)',
      description:
        'Publish third-party messages as a platform device and reuse the existing data pipeline',
    },
    raw_insert: {
      label: 'Write DeviceAction Directly',
      description:
        'Skip the protocol pipeline and write to the device_action table (for backfilling external history)',
    },
    rule_trigger: {
      label: 'Trigger Scene Linkage',
      description: 'Hand inbound messages to the rule engine to trigger a predefined scene linkage',
    },
  },
};
