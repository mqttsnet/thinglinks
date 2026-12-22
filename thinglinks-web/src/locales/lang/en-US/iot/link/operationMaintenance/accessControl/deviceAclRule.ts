export default {
  table: { title: 'ACL Rules' },
  id: 'ID',
  ruleName: 'Rule Name',
  deviceIdentification: 'Device Identifier',
  actionType: 'Action Type',
  priority: 'Priority',
  topicPattern: 'MQTT Topic Pattern',
  ipWhitelist: 'IP Whitelist',
  decision: 'Decision',
  enabled: 'Enabled',
  remark: 'Remarks',
  createdTime: 'Created At',
  createdBy: 'Created By',
  updatedTime: 'Updated At',
  updatedBy: 'Updated By',
  createdOrgId: 'Creator Organization',
  productIdentification: 'Product Identifier',
  ruleLevel: 'Rule Level',
  allow: 'Allow',
  deny: 'Deny',

  /** Card view */
  card: {
    nameFallback: 'Unnamed Rule',
  },

  /** Status */
  status: {
    enabled: 'Enabled',
    disabled: 'Disabled',
  },

  /** Detail page */
  detail: {
    title: 'ACL Rule Detail',
    tabBasic: 'Basic Info',
    tabAudit: 'Audit Info',
    deviceLevelHint: 'Product-level rule, applies to all devices under this product',
    priorityLevel: {
      high: 'High Priority',
      normal: 'Normal Priority',
      low: 'Low Priority',
    },
  },

  /** Edit form sections */
  section: {
    base: 'Basic Information',
    scope: 'Scope Matching',
    decision: 'Permission Decision',
  },

  /** Action buttons */
  action: {
    pickTopic: 'Pick Topic',
    pickProduct: 'Pick Product',
    pickDevice: 'Pick Device',
    copy: 'Copy Rule',
  },

  /** Dialog titles */
  dialog: {
    pickTopic: 'Select MQTT Topic',
    pickProduct: 'Select Product',
    pickDevice: 'Select Device',
  },

  /** Placeholders */
  placeholder: {
    ruleName: 'e.g. Workshop temperature sensor subscription',
    priority: '0-1000, smaller = higher priority',
    productIdentification: 'Select a product',
    deviceIdentification: 'Enter the device identifier (required for device-level rules)',
    topicPattern: 'e.g. device/+/data or home/room/#',
    ipWhitelist: 'Press Enter to add IP, supports CIDR (e.g. 192.168.1.0/24)',
    searchTopic: 'Search topic',
  },

  /** Tips */
  tips: {
    pickProductFirst: 'Select a product before selecting a topic',
    ipWhitelistFormat: 'Single IP / CIDR; separate by Enter or comma',
    noTopicData: 'This product has no topics yet. Configure them in Product Management.',
    deviceCount: '{n} devices under this product. Pick from the list or type one.',
  },

  helpMessage: {
    ruleName: [
      'Note: give the ACL rule a name that is easy to recognize',
      'Example: subscribe permission for workshop temperature sensors',
      'Tip: use a business-related name, such as [Area]+[Device Type]+[Permission Type]',
    ],
    ruleLevel: [
      'Note: controls the scope of the rule',
      'Options: 0 - Product level: applies to all devices under the product (leave device identifier blank)',
      '1 - Device level: applies to one device (device identifier required)',
      'Tip: use product-level rules for general limits and device-level rules for exceptions',
    ],
    productIdentification: [
      'Note: unique identifier of the product that owns the rule',
      'Format: must match the identifier in Product Management',
      'Example: "PROD_TEMP_2023"',
    ],
    deviceIdentification: [
      'Note: required only for device-level rules; the rule applies to this device only',
      'Pick a registered device of this product, or type an identifier (unregistered devices are accepted)',
      'Leave blank for product-level rules',
    ],
    priority: [
      'Note: when rules conflict, the smaller value has higher priority',
      'Range: 0-1000 (default 500)',
      'Suggested values:',
      'System default rules: 1000',
      'Critical rules: 0-100',
      'Ordinary rules: 101-500',
    ],
    actionType: [
      'Note: the MQTT operation the rule applies to',
      'Options',
      '0 - All: publish, subscribe and unsubscribe',
      '1 - Publish: controls permission to publish messages',
      '2 - Subscribe: controls permission to subscribe to topics',
      '3 - Unsubscribe: controls permission to unsubscribe',
    ],
    topicPattern: [
      'Note: MQTT topic filter, wildcards supported',
      'Examples:',
      'Exact match: device/001/temperature',
      'Single-level match: factory/+/status',
      'Multi-level match: home/room/#',
    ],
    ipWhitelist: [
      'Note: list of allowed IP addresses (CIDR supported)',
      'Format:',
      'Separate multiple IPs with commas',
      'IP ranges are supported: 192.168.1.0/24',
    ],
    decision: [
      'Note: whether the rule allows or denies access',
      'Options:',
      '0 - Deny: block matching requests',
      '1 - Allow: let matching requests through',
      'Tip: deny rules should have higher priority than allow rules',
    ],
  },

  /** Tester entry */
  testerEntry: {
    button: 'Test Rule',
    tooltip: 'Pick a real product / device, simulate a device upload and inspect the decision',
  },
  list: 'List',
};
